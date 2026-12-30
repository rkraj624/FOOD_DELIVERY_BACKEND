package payments.microservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record WebhookRequest(@NotBlank String providerEventId, @NotBlank String eventType,
                             @NotNull UUID paymentId, @NotBlank String gatewayTransactionId) {}
