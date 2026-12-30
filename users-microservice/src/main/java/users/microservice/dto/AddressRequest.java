package users.microservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import users.microservice.model.AddressLabel;

public record AddressRequest(
        @NotBlank(message = "Address name is required")
        @Size(max = 100, message = "Address name must not exceed 100 characters")
        String labelName,
        @NotNull(message = "Address label is required")
        AddressLabel label,
        @NotBlank(message = "Street is required")
        @Size(max = 200, message = "Street must not exceed 200 characters")
        String street,
        @NotBlank(message = "City is required")
        @Size(max = 100, message = "City must not exceed 100 characters")
        String city,
        @NotBlank(message = "State/region is required")
        @Size(max = 100, message = "State/region must not exceed 100 characters")
        String state,
        @NotBlank(message = "Postal code is required")
        @Size(max = 20, message = "Postal code must not exceed 20 characters")
        String postalCode,
        @NotBlank(message = "Country is required")
        @Pattern(regexp = "^[A-Za-z]{2}$", message = "Country must be a two-letter ISO code")
        String country,
        boolean defaultAddress
) {
}

