package payments.microservice.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import payments.microservice.dto.*;
import payments.microservice.entity.*;
import payments.microservice.enums.PaymentMethod;
import payments.microservice.enums.PaymentStatus;
import payments.microservice.enums.RefundStatus;
import payments.microservice.exception.InvalidWebhookException;
import payments.microservice.exception.InvalidPaymentRequestException;
import payments.microservice.exception.PaymentConflictException;
import payments.microservice.exception.PaymentNotFoundException;
import payments.microservice.gateway.GatewayException;
import payments.microservice.gateway.PaymentGateway;
import payments.microservice.repository.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentWebhookEventRepository webhooks;
    private final OutboxEventRepository outbox;
    private final PaymentGateway gateway;
    private final ObjectMapper objectMapper;

    public PaymentService(PaymentRepository payments, RefundRepository refunds, PaymentWebhookEventRepository webhooks,
                          OutboxEventRepository outbox, PaymentGateway gateway) {
        this(payments, refunds, webhooks, outbox, gateway, new ObjectMapper());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PaymentService(PaymentRepository payments, RefundRepository refunds, PaymentWebhookEventRepository webhooks,
                          OutboxEventRepository outbox, PaymentGateway gateway, ObjectMapper objectMapper) {
        this.payments = payments;
        this.refunds = refunds;
        this.webhooks = webhooks;
        this.outbox = outbox;
        this.gateway = gateway;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PaymentResponse initiate(InitiatePaymentRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new InvalidPaymentRequestException("Idempotency-Key header is required and must be at most 128 characters");
        }
        var existing = payments.findByUserIdAndIdempotencyKey(request.userId(), idempotencyKey);
        if (existing.isPresent()) {
            Payment payment = existing.get();
            if (!payment.getOrderId().equals(request.orderId()) || payment.getAmount().compareTo(request.amount()) != 0
                    || !payment.getCurrency().equals(request.currency()) || payment.getPaymentMethod() != request.paymentMethod()) {
                throw new PaymentConflictException("Idempotency key was already used with a different payment request");
            }
            return toResponse(payment);
        }
        if (payments.findByOrderId(request.orderId()).isPresent()) {
            throw new PaymentConflictException("A payment already exists for this order");
        }

        Payment payment = payments.save(new Payment(request.orderId(), request.userId(), request.amount(),
                request.currency(), request.paymentMethod(), idempotencyKey));
        if (request.paymentMethod() != PaymentMethod.COD) {
            try {
                PaymentGateway.GatewayPayment created = gateway.createPayment(request.amount(), request.currency(), idempotencyKey);
                payment.setGatewayTransactionId(created.transactionId());
                payment.setStatus(PaymentStatus.PROCESSING);
            } catch (GatewayException exception) {
                log.warn("Gateway did not complete payment initiation for payment {}: {}", payment.getId(), exception.getMessage());
                payment.setStatus(PaymentStatus.PROCESSING);
            }
        }
        return toResponse(payments.save(payment));
    }

    @Transactional(readOnly = true)
    public PaymentResponse get(UUID paymentId) { return toResponse(requirePayment(paymentId)); }

    @Transactional(readOnly = true)
    public PaymentResponse getByOrder(UUID orderId) {
        return payments.findByOrderId(orderId).map(PaymentService::toResponse)
                .orElseThrow(() -> new PaymentNotFoundException("No payment found for order " + orderId));
    }

    @Transactional
    public PaymentResponse confirm(UUID paymentId, ConfirmPaymentRequest request) {
        Payment payment = requirePaymentForUpdate(paymentId);
        if (payment.getStatus() == PaymentStatus.SUCCESS || payment.getStatus() == PaymentStatus.FAILED
                || payment.getStatus() == PaymentStatus.REFUNDED || payment.getStatus() == PaymentStatus.PARTIALLY_REFUNDED) {
            return toResponse(payment);
        }
        if (payment.getPaymentMethod() == PaymentMethod.COD) {
            throw new PaymentConflictException("COD payments cannot be confirmed through an online gateway");
        }
        if (payment.getGatewayTransactionId() == null || !payment.getGatewayTransactionId().equals(request.gatewayTransactionId())) {
            throw new PaymentConflictException("Gateway transaction does not match the initiated payment");
        }
        boolean success = gateway.verifyPayment(request.gatewayTransactionId());
        payment.setStatus(success ? PaymentStatus.SUCCESS : PaymentStatus.FAILED);
        payments.save(payment);
        addEvent(success ? "payment.succeeded" : "payment.failed", payment);
        return toResponse(payment);
    }

    @Transactional
    public RefundResponse refund(UUID paymentId, RefundRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new InvalidPaymentRequestException("Idempotency-Key header is required and must be at most 128 characters");
        }
        Payment payment = requirePaymentForUpdate(paymentId);
        var priorRefund = refunds.findByPaymentIdAndIdempotencyKey(paymentId, idempotencyKey);
        if (priorRefund.isPresent()) {
            Refund refund = priorRefund.get();
            if (refund.getAmount().compareTo(request.amount()) != 0 || !refund.getReason().equals(request.reason())) {
                throw new PaymentConflictException("Idempotency key was already used with a different refund request");
            }
            if (refund.getStatus() == RefundStatus.PENDING) {
                retryPendingRefund(payment, refund);
            }
            return toResponse(refund);
        }
        if (payment.getStatus() != PaymentStatus.SUCCESS && payment.getStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
            throw new PaymentConflictException("Only successful payments can be refunded");
        }
        if (payment.getPaymentMethod() == PaymentMethod.COD || payment.getGatewayTransactionId() == null) {
            throw new PaymentConflictException("COD payments cannot be refunded through an online gateway");
        }
        BigDecimal reserved = refunds.findAllByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                .filter(refund -> refund.getStatus() != RefundStatus.FAILED)
                .map(Refund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (request.amount().compareTo(payment.getAmount().subtract(reserved)) > 0) {
            throw new PaymentConflictException("Refund amount exceeds the remaining refundable amount");
        }

        boolean pendingRefundAlreadyExists = refunds.existsByPaymentIdAndStatus(paymentId, RefundStatus.PENDING);
        Refund refund = refunds.save(new Refund(paymentId, request.amount(), request.reason(), idempotencyKey));
        addEvent("payment.refund.initiated", payment);
        processGatewayRefund(payment, refund, successfulRefundTotal(paymentId), pendingRefundAlreadyExists);
        payments.save(payment);
        return toResponse(refund);
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> refunds(UUID paymentId) {
        requirePayment(paymentId);
        return refunds.findAllByPaymentIdOrderByCreatedAtAsc(paymentId).stream().map(PaymentService::toResponse).toList();
    }

    @Transactional
    public WebhookResponse handleWebhook(String provider, String signature, WebhookRequest request) {
        String canonical = canonicalWebhook(request);
        if (!gateway.verifyWebhook(provider, canonical, signature)) {
            throw new InvalidWebhookException("Webhook signature is invalid");
        }
        if (webhooks.existsByProviderAndProviderEventId(provider, request.providerEventId())) {
            return new WebhookResponse("duplicate");
        }
        PaymentWebhookEvent event = webhooks.save(new PaymentWebhookEvent(provider, request.providerEventId(), request.eventType()));
        Payment payment = requirePaymentForUpdate(request.paymentId());
        if (payment.getGatewayTransactionId() == null || !payment.getGatewayTransactionId().equals(request.gatewayTransactionId())) {
            throw new PaymentConflictException("Webhook transaction does not match the payment");
        }
        if ("payment.succeeded".equals(request.eventType())) {
            boolean alreadyApplied = payment.getStatus() == PaymentStatus.SUCCESS
                    || payment.getStatus() == PaymentStatus.PARTIALLY_REFUNDED || payment.getStatus() == PaymentStatus.REFUNDED;
            payment.setStatus(PaymentStatus.SUCCESS);
            if (!alreadyApplied) addEvent("payment.succeeded", payment);
        } else if ("payment.failed".equals(request.eventType())) {
            boolean alreadyApplied = payment.getStatus() == PaymentStatus.FAILED;
            payment.setStatus(PaymentStatus.FAILED);
            if (!alreadyApplied) addEvent("payment.failed", payment);
        } else {
            throw new PaymentConflictException("Unsupported webhook event type");
        }
        payments.save(payment);
        event.markProcessed();
        return new WebhookResponse("processed");
    }

    public static String canonicalWebhook(WebhookRequest request) {
        return request.providerEventId() + "|" + request.eventType() + "|" + request.paymentId() + "|" + request.gatewayTransactionId();
    }

    private void addEvent(String eventType, Payment payment) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", UUID.randomUUID().toString());
        body.put("eventType", eventType);
        body.put("version", 1);
        body.put("occurredAt", Instant.now().toString());
        body.put("paymentId", payment.getId().toString());
        body.put("orderId", payment.getOrderId().toString());
        body.put("userId", payment.getUserId().toString());
        body.put("status", payment.getStatus().name());
        try {
            String payload = objectMapper.writeValueAsString(body);
            outbox.save(new OutboxEvent(eventType, payment.getId(), payload));
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize payment outbox event", ex);
        }
    }

    private void retryPendingRefund(Payment payment, Refund refund) {
        BigDecimal successfulBeforeRetry = successfulRefundTotal(payment.getId());
        boolean otherPending = refunds.findAllByPaymentIdOrderByCreatedAtAsc(payment.getId()).stream()
                .anyMatch(existing -> !existing.getId().equals(refund.getId()) && existing.getStatus() == RefundStatus.PENDING);
        processGatewayRefund(payment, refund, successfulBeforeRetry, otherPending);
        refunds.save(refund);
        payments.save(payment);
    }

    private BigDecimal successfulRefundTotal(UUID paymentId) {
        return refunds.findAllByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                .filter(refund -> refund.getStatus() == RefundStatus.SUCCESS)
                .map(Refund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void processGatewayRefund(Payment payment, Refund refund, BigDecimal successfulBefore,
                                      boolean hasOtherPendingRefund) {
        try {
            PaymentGateway.GatewayRefund gatewayRefund = gateway.processRefund(payment.getGatewayTransactionId(),
                    refund.getAmount(), refund.getIdempotencyKey());
            refund.setGatewayRefundId(gatewayRefund.refundId());
            refund.setStatus(RefundStatus.SUCCESS);
            refunds.save(refund);
            BigDecimal completedTotal = successfulBefore.add(refund.getAmount());
            if (completedTotal.compareTo(payment.getAmount()) >= 0) {
                payment.setStatus(PaymentStatus.REFUNDED);
            } else if (hasOtherPendingRefund) {
                payment.setStatus(PaymentStatus.REFUND_PENDING);
            } else {
                payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
            }
            addEvent("payment.refund.completed", payment);
        } catch (GatewayException exception) {
            log.warn("Gateway refund processing did not complete for refund {}: {}", refund.getId(), exception.getMessage());
            if (exception.isRetryable()) {
                refund.setStatus(RefundStatus.PENDING);
                payment.setStatus(PaymentStatus.REFUND_PENDING);
            } else {
                refund.setStatus(RefundStatus.FAILED);
                payment.setStatus(successfulBefore.signum() > 0 ? PaymentStatus.PARTIALLY_REFUNDED : PaymentStatus.SUCCESS);
                addEvent("payment.refund.failed", payment);
            }
            refunds.save(refund);
        }
    }

    private Payment requirePayment(UUID id) {
        return payments.findById(id).orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + id));
    }

    private Payment requirePaymentForUpdate(UUID id) {
        return payments.findByIdForUpdate(id).orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + id));
    }

    private static PaymentResponse toResponse(Payment p) {
        return new PaymentResponse(p.getId(), p.getOrderId(), p.getUserId(), p.getAmount(), p.getCurrency(),
                p.getPaymentMethod(), p.getStatus(), p.getGatewayTransactionId(), p.getCreatedAt(), p.getUpdatedAt());
    }

    private static RefundResponse toResponse(Refund r) {
        return new RefundResponse(r.getId(), r.getPaymentId(), r.getAmount(), r.getReason(), r.getStatus(),
                r.getGatewayRefundId(), r.getCreatedAt(), r.getUpdatedAt());
    }
}
