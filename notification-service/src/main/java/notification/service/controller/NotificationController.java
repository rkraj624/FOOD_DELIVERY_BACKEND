package notification.service.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import notification.service.entity.Notification;
import notification.service.service.NotificationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Validated
@RestController
@RequestMapping("/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @GetMapping
    public Page<Notification> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return notificationService.listForRecipient(userId(jwt), PageRequest.of(page, size));
    }

    @PatchMapping("/{notificationId}/read")
    public Notification markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID notificationId) {
        return notificationService.markRead(userId(jwt), notificationId);
    }

    private UUID userId(Jwt jwt) {
        String raw = jwt.getClaimAsString("userId");
        if (raw == null || raw.isBlank()) {
            raw = jwt.getSubject();
        }
        return UUID.fromString(raw.trim());
    }
}
