package com.fooddelivery.menu.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.math.BigDecimal;

public record UpdateMenuItemRequest(
        @NotBlank(message = "Item name is required")
        @Size(max = 150, message = "Item name must not exceed 150 characters")
        String name,

        @Size(max = 1000, message = "Description must not exceed 1000 characters")
        String description,

        @NotNull(message = "Price is required")
        @DecimalMin(value = "0.01", message = "Price must be greater than zero")
        @Digits(integer = 8, fraction = 2, message = "Price must have at most 8 integer digits and 2 decimal places")
        BigDecimal price,

        @Size(max = 500, message = "imageUrl must not exceed 500 characters")
        @URL(message = "imageUrl must be a valid URL")
        @Pattern(regexp = "^https?://.*", message = "imageUrl must start with http:// or https://")
        String imageUrl,

        @NotNull(message = "isVegetarian flag is required")
        Boolean isVegetarian,

        @Min(value = 0, message = "displayOrder must be zero or greater")
        Integer displayOrder
) {
}
