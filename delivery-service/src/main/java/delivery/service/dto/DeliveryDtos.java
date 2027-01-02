package delivery.service.dto;

import delivery.service.enums.DeliveryStatus;
import delivery.service.enums.DriverStatus;
import delivery.service.enums.VehicleType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class DeliveryDtos {

    private DeliveryDtos() {
    }

    public record RegisterDriverRequest(
            @NotBlank @Size(max = 150) String name,
            @NotBlank @Size(max = 30) String phone,
            @NotNull VehicleType vehicleType,
            @NotBlank @Size(max = 30) String vehicleNumber
    ) {
    }

    public record UpdateDriverStatusRequest(@NotNull DriverStatus status) {
    }

    public record UpdateLocationRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal lng,
            Double heading,
            Double speed
    ) {
    }

    public record DriverResponse(
            UUID id,
            UUID userId,
            String name,
            String phone,
            VehicleType vehicleType,
            String vehicleNumber,
            DriverStatus status,
            BigDecimal avgRating,
            int totalDeliveries,
            BigDecimal acceptanceRate,
            BigDecimal currentLat,
            BigDecimal currentLng,
            Instant lastLocationAt
    ) {
    }

    public record TrackingResponse(
            UUID orderId,
            UUID driverId,
            DeliveryStatus status,
            BigDecimal driverLat,
            BigDecimal driverLng,
            Integer etaMinutes,
            BigDecimal distanceRemainingKm,
            Instant updatedAt
    ) {
    }

    public record DeliveryResponse(
            UUID id,
            UUID orderId,
            UUID restaurantId,
            UUID driverId,
            DeliveryStatus status,
            Integer etaMinutes,
            BigDecimal distanceKm,
            BigDecimal earnings
    ) {
    }
}
