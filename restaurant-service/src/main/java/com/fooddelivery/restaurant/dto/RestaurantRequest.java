package com.fooddelivery.restaurant.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.UUID;

public record RestaurantRequest(
		@NotBlank @Size(max = 150) String name,
		@Size(max = 1000) String description,
		@NotNull UUID ownerId,
		@NotBlank @Email @Size(max = 254) String email,
		@NotBlank @Pattern(regexp = "^[+()0-9 .-]{7,30}$") String phone,
		@NotBlank @Size(max = 255) String address,
		@NotBlank @Size(max = 100) String city,
		@NotBlank @Size(max = 100) String state,
		@NotBlank @Size(max = 20) String postalCode,
		@DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
		@DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude,
		@NotNull LocalTime openingTime,
		@NotNull LocalTime closingTime) {
}
