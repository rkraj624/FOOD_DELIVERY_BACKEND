package payments.microservice.dto;

import jakarta.validation.constraints.NotBlank;

public record ConfirmPaymentRequest(@NotBlank String gatewayTransactionId) {}
