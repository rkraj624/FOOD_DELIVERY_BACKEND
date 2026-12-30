package payments.microservice.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record RefundRequest(
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 15, fraction = 4) BigDecimal amount,
        @NotBlank @Size(max = 500) String reason
) {}
