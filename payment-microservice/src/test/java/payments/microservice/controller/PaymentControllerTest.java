package payments.microservice.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import payments.microservice.dto.*;
import payments.microservice.enums.PaymentMethod;
import payments.microservice.enums.PaymentStatus;
import payments.microservice.enums.RefundStatus;
import payments.microservice.exception.ApiExceptionHandler;
import payments.microservice.service.PaymentService;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PaymentController.class)
@Import(ApiExceptionHandler.class)
class PaymentControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean PaymentService service;

    private final UUID paymentId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID orderId = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private final UUID userId = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Test
    void initiatePaymentReturns201AndValidatesInput() throws Exception {
        when(service.initiate(any(), eq("request-1"))).thenReturn(payment());
        mvc.perform(post("/v1/payments").header("Idempotency-Key", "request-1")
                        .contentType("application/json")
                        .content("{\"orderId\":\"" + orderId + "\",\"userId\":\"" + userId
                                + "\",\"amount\":29.99,\"currency\":\"USD\",\"paymentMethod\":\"CARD\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentId").value(paymentId.toString()))
                .andExpect(jsonPath("$.status").value("PROCESSING"));

        mvc.perform(post("/v1/payments").header("Idempotency-Key", "request-2")
                        .contentType("application/json").content("{\"amount\":0,\"currency\":\"bad\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getPaymentAndPaymentByOrderReturn200() throws Exception {
        when(service.get(paymentId)).thenReturn(payment());
        when(service.getByOrder(orderId)).thenReturn(payment());
        mvc.perform(get("/v1/payments/" + paymentId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentId").value(paymentId.toString()));
        mvc.perform(get("/v1/payments/order/" + orderId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()));
    }

    @Test
    void confirmPaymentReturns200() throws Exception {
        when(service.confirm(eq(paymentId), any())).thenReturn(payment());
        mvc.perform(post("/v1/payments/" + paymentId + "/confirm").contentType("application/json")
                        .content("{\"gatewayTransactionId\":\"mock-transaction\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"));
    }

    @Test
    void refundAndRefundHistoryReturnExpectedShapes() throws Exception {
        RefundResponse refund = new RefundResponse(UUID.randomUUID(), paymentId, new BigDecimal("5.00"),
                "Customer request", RefundStatus.SUCCESS, "mock-refund", Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:00:00Z"));
        when(service.refund(eq(paymentId), any(), eq("refund-1"))).thenReturn(refund);
        when(service.refunds(paymentId)).thenReturn(List.of(refund));

        mvc.perform(post("/v1/payments/" + paymentId + "/refund").header("Idempotency-Key", "refund-1")
                        .contentType("application/json").content("{\"amount\":5.00,\"reason\":\"Customer request\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get("/v1/payments/" + paymentId + "/refunds"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].refundId").value(refund.refundId().toString()));
    }

    @Test
    void webhookReturns200WhenAccepted() throws Exception {
        when(service.handleWebhook(eq("mock"), eq("signature"), any())).thenReturn(new WebhookResponse("processed"));
        mvc.perform(post("/v1/payments/webhooks/mock").header("X-Webhook-Signature", "signature")
                        .contentType("application/json")
                        .content("{\"providerEventId\":\"event-1\",\"eventType\":\"payment.succeeded\","
                                + "\"paymentId\":\"" + paymentId + "\",\"gatewayTransactionId\":\"mock-transaction\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("processed"));
    }

    private PaymentResponse payment() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new PaymentResponse(paymentId, orderId, userId, new BigDecimal("29.99"), "USD", PaymentMethod.CARD,
                PaymentStatus.PROCESSING, "mock-transaction", now, now);
    }
}
