package delivery.service.controller;

import delivery.service.dto.DeliveryDtos.DeliveryResponse;
import delivery.service.dto.DeliveryDtos.DriverResponse;
import delivery.service.dto.DeliveryDtos.RegisterDriverRequest;
import delivery.service.dto.DeliveryDtos.TrackingResponse;
import delivery.service.dto.DeliveryDtos.UpdateDriverStatusRequest;
import delivery.service.dto.DeliveryDtos.UpdateLocationRequest;
import delivery.service.entity.DeliveryOffer;
import delivery.service.service.DeliveryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DeliveryController {

    private final DeliveryService deliveryService;

    @PostMapping("/drivers")
    public ResponseEntity<DriverResponse> registerDriver(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RegisterDriverRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(deliveryService.registerDriver(userId(jwt), request));
    }

    @GetMapping("/drivers/me")
    public DriverResponse getMyProfile(@AuthenticationPrincipal Jwt jwt) {
        return deliveryService.getMyProfile(userId(jwt));
    }

    @GetMapping("/drivers/offers")
    public List<DeliveryOffer> getPendingOffers(@AuthenticationPrincipal Jwt jwt) {
        return deliveryService.getPendingOffers(userId(jwt));
    }

    @PatchMapping("/drivers/status")
    public DriverResponse updateStatus(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateDriverStatusRequest request) {
        return deliveryService.updateDriverStatus(userId(jwt), request.status());
    }

    @PostMapping("/drivers/location")
    public ResponseEntity<Void> updateLocation(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateLocationRequest request) {
        deliveryService.updateLocation(userId(jwt), request);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/drivers/orders/{orderId}/accept")
    public DeliveryResponse acceptOffer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return deliveryService.acceptOffer(userId(jwt), orderId);
    }

    @PostMapping("/drivers/orders/{orderId}/reject")
    public ResponseEntity<Void> rejectOffer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        deliveryService.rejectOffer(userId(jwt), orderId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/drivers/orders/{orderId}/arrived")
    public DeliveryResponse markArrived(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return deliveryService.markArrived(userId(jwt), orderId);
    }

    @PostMapping("/drivers/orders/{orderId}/pickup")
    public DeliveryResponse markPickedUp(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return deliveryService.markPickedUp(userId(jwt), orderId);
    }

    @PostMapping("/drivers/orders/{orderId}/deliver")
    public DeliveryResponse markDelivered(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return deliveryService.markDelivered(userId(jwt), orderId);
    }

    @GetMapping("/delivery/{orderId}/tracking")
    public TrackingResponse getTracking(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return deliveryService.getTracking(orderId, userId(jwt), isAdmin(jwt));
    }

    private UUID userId(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        String raw = jwt.getClaimAsString("userId");
        if (raw == null || raw.isBlank()) {
            raw = jwt.getSubject();
        }
        return UUID.fromString(raw.trim());
    }

    private boolean isAdmin(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles != null && roles.contains("ADMIN");
    }
}
