package payments.microservice.dto;

import payments.microservice.enums.PaymentMethod;
import payments.microservice.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(UUID paymentId, UUID orderId, UUID userId, BigDecimal amount, String currency,
                              PaymentMethod paymentMethod, PaymentStatus status, String gatewayTransactionId,
                              Instant createdAt, Instant updatedAt) {}
