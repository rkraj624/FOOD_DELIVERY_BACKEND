package payments.microservice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import payments.microservice.dto.*;
import payments.microservice.entity.*;
import payments.microservice.enums.*;
import payments.microservice.exception.*;
import payments.microservice.gateway.PaymentGateway;
import payments.microservice.gateway.GatewayException;
import payments.microservice.repository.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {
    @Mock PaymentRepository payments;
    @Mock RefundRepository refunds;
    @Mock PaymentWebhookEventRepository webhooks;
    @Mock OutboxEventRepository outbox;
    @Mock PaymentGateway gateway;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(payments, refunds, webhooks, outbox, gateway);
    }

    @Test
    void successfulPaymentIsCreatedAndOutboxEventIsWrittenOnConfirmation() {
        InitiatePaymentRequest request = request("25.00");
        when(payments.findByUserIdAndIdempotencyKey(request.userId(), "key-1")).thenReturn(Optional.empty());
        when(payments.findByOrderId(request.orderId())).thenReturn(Optional.empty());
        when(payments.save(any(Payment.class))).thenAnswer(call -> call.getArgument(0));
        when(gateway.createPayment(request.amount(), request.currency(), "key-1"))
                .thenReturn(new PaymentGateway.GatewayPayment("mock-tx-1"));

        PaymentResponse initiated = service.initiate(request, "key-1");
        assertEquals(PaymentStatus.PROCESSING, initiated.status());
        assertEquals("mock-tx-1", initiated.gatewayTransactionId());

        Payment payment = new Payment(request.orderId(), request.userId(), request.amount(), request.currency(),
                request.paymentMethod(), "key-1");
        payment.setGatewayTransactionId("mock-tx-1");
        payment.setStatus(PaymentStatus.PROCESSING);
        when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(gateway.verifyPayment("mock-tx-1")).thenReturn(true);
        PaymentResponse confirmed = service.confirm(payment.getId(), new ConfirmPaymentRequest("mock-tx-1"));

        assertEquals(PaymentStatus.SUCCESS, confirmed.status());
        verify(outbox).save(any(OutboxEvent.class));
    }

    @Test
    void duplicateInitiationReturnsOriginalPaymentWithoutCallingGatewayAgain() {
        InitiatePaymentRequest request = request("25.00");
        Payment prior = new Payment(request.orderId(), request.userId(), request.amount(), request.currency(),
                request.paymentMethod(), "key-1");
        when(payments.findByUserIdAndIdempotencyKey(request.userId(), "key-1")).thenReturn(Optional.of(prior));

        PaymentResponse response = service.initiate(request, "key-1");

        assertEquals(prior.getId(), response.paymentId());
        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsReuseOfIdempotencyKeyWithDifferentAmount() {
        InitiatePaymentRequest first = request("25.00");
        Payment prior = new Payment(first.orderId(), first.userId(), first.amount(), first.currency(),
                first.paymentMethod(), "key-1");
        when(payments.findByUserIdAndIdempotencyKey(first.userId(), "key-1")).thenReturn(Optional.of(prior));

        InitiatePaymentRequest changed = new InitiatePaymentRequest(first.orderId(), first.userId(),
                new BigDecimal("30.00"), first.currency(), first.paymentMethod());
        assertThrows(PaymentConflictException.class, () -> service.initiate(changed, "key-1"));
    }

    @Test
    void rejectsBlankIdempotencyKeyAsInvalidRequest() {
        assertThrows(InvalidPaymentRequestException.class, () -> service.initiate(request("10.00"), " "));
    }

    @Test
    void gatewayTimeoutLeavesPaymentProcessingAndDoesNotRepeatCharge() {
        InitiatePaymentRequest request = request("25.00");
        when(payments.findByUserIdAndIdempotencyKey(request.userId(), "timeout-key")).thenReturn(Optional.empty());
        when(payments.findByOrderId(request.orderId())).thenReturn(Optional.empty());
        when(payments.save(any(Payment.class))).thenAnswer(call -> call.getArgument(0));
        when(gateway.createPayment(request.amount(), request.currency(), "timeout-key"))
                .thenThrow(new GatewayException("gateway timeout", true));

        PaymentResponse response = service.initiate(request, "timeout-key");

        assertEquals(PaymentStatus.PROCESSING, response.status());
        assertNull(response.gatewayTransactionId());
    }

    @Test
    void partialRefundUpdatesPaymentAndDuplicateRequestIsIdempotent() {
        Payment payment = successfulPayment("100.00");
        when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(refunds.findByPaymentIdAndIdempotencyKey(payment.getId(), "refund-1")).thenReturn(Optional.empty());
        when(refunds.findAllByPaymentIdOrderByCreatedAtAsc(payment.getId())).thenReturn(List.of());
        when(refunds.save(any(Refund.class))).thenAnswer(call -> call.getArgument(0));
        when(gateway.processRefund("mock-tx", new BigDecimal("30.00"), "refund-1"))
                .thenReturn(new PaymentGateway.GatewayRefund("mock-refund-1"));

        RefundRequest request = new RefundRequest(new BigDecimal("30.00"), "Partial return");
        RefundResponse response = service.refund(payment.getId(), request, "refund-1");
        assertEquals(RefundStatus.SUCCESS, response.status());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.getStatus());
        verify(outbox, times(2)).save(any(OutboxEvent.class));

        Refund completedRefund = new Refund(payment.getId(), request.amount(), request.reason(), "refund-1");
        completedRefund.setStatus(RefundStatus.SUCCESS);
        when(refunds.findByPaymentIdAndIdempotencyKey(payment.getId(), "refund-1"))
                .thenReturn(Optional.of(completedRefund));
        assertEquals(RefundStatus.SUCCESS, service.refund(payment.getId(), request, "refund-1").status());
        verify(gateway, times(1)).processRefund(any(), any(), any());
    }

    @Test
    void rejectsRefundAboveRemainingBalance() {
        Payment payment = successfulPayment("100.00");
        when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(refunds.findByPaymentIdAndIdempotencyKey(payment.getId(), "refund-2")).thenReturn(Optional.empty());
        when(refunds.findAllByPaymentIdOrderByCreatedAtAsc(payment.getId()))
                .thenReturn(List.of(new Refund(payment.getId(), new BigDecimal("90.00"), "Already refunded", "old")));

        assertThrows(PaymentConflictException.class, () -> service.refund(payment.getId(),
                new RefundRequest(new BigDecimal("20.00"), "Too much"), "refund-2"));
        verifyNoInteractions(gateway);
    }

    @Test
    void retriesPendingRefundWithSameGatewayIdempotencyKeyAfterTimeout() {
        Payment payment = successfulPayment("100.00");
        Refund refund = new Refund(payment.getId(), new BigDecimal("25.00"), "Retry", "refund-timeout");
        when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment), Optional.of(payment));
        when(refunds.findByPaymentIdAndIdempotencyKey(payment.getId(), "refund-timeout"))
                .thenReturn(Optional.empty(), Optional.of(refund));
        when(refunds.findAllByPaymentIdOrderByCreatedAtAsc(payment.getId()))
                .thenReturn(List.of(), List.of(), List.of(refund), List.of(refund));
        when(refunds.existsByPaymentIdAndStatus(payment.getId(), RefundStatus.PENDING)).thenReturn(false);
        when(refunds.save(any(Refund.class))).thenAnswer(call -> call.getArgument(0));
        when(gateway.processRefund("mock-tx", new BigDecimal("25.00"), "refund-timeout"))
                .thenThrow(new GatewayException("timeout", true))
                .thenReturn(new PaymentGateway.GatewayRefund("refund-25"));
        RefundRequest request = new RefundRequest(new BigDecimal("25.00"), "Retry");

        assertEquals(RefundStatus.PENDING, service.refund(payment.getId(), request, "refund-timeout").status());
        assertEquals(PaymentStatus.REFUND_PENDING, payment.getStatus());
        assertEquals(RefundStatus.SUCCESS, service.refund(payment.getId(), request, "refund-timeout").status());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.getStatus());
        verify(gateway, times(2)).processRefund("mock-tx", new BigDecimal("25.00"), "refund-timeout");
    }

    @Test
    void duplicateWebhookIsIgnoredAndInvalidSignatureIsRejected() {
        WebhookRequest request = new WebhookRequest("provider-1", "payment.succeeded", UUID.randomUUID(), "mock-tx");
        when(gateway.verifyWebhook("mock", PaymentService.canonicalWebhook(request), "signature")).thenReturn(true);
        when(webhooks.existsByProviderAndProviderEventId("mock", request.providerEventId())).thenReturn(true);
        assertEquals("duplicate", service.handleWebhook("mock", "signature", request).status());

        when(gateway.verifyWebhook("mock", PaymentService.canonicalWebhook(request), "bad")).thenReturn(false);
        assertThrows(InvalidWebhookException.class, () -> service.handleWebhook("mock", "bad", request));
    }

    @Test
    void failedGatewayVerificationPersistsFailureAndPublishesFailureEvent() {
        Payment payment = successfulPayment("50.00");
        payment.setStatus(PaymentStatus.PROCESSING);
        when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(gateway.verifyPayment("mock-tx")).thenReturn(false);

        PaymentResponse response = service.confirm(payment.getId(), new ConfirmPaymentRequest("mock-tx"));

        assertEquals(PaymentStatus.FAILED, response.status());
        verify(outbox).save(argThat(event -> "payment.failed".equals(event.getEventType())));
    }

    private static InitiatePaymentRequest request(String amount) {
        return new InitiatePaymentRequest(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(amount), "USD", PaymentMethod.CARD);
    }

    private static Payment successfulPayment(String amount) {
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(amount), "USD", PaymentMethod.CARD, "payment-key");
        payment.setGatewayTransactionId("mock-tx");
        payment.setStatus(PaymentStatus.SUCCESS);
        return payment;
    }
}
