package payments.microservice.dto;

import payments.microservice.enums.RefundStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RefundResponse(UUID refundId, UUID paymentId, BigDecimal amount, String reason, RefundStatus status,
                             String gatewayRefundId, Instant createdAt, Instant updatedAt) {}
