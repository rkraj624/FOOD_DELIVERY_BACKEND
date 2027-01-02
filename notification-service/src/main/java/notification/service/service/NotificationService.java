package notification.service.service;

import lombok.RequiredArgsConstructor;
import notification.service.entity.Notification;
import notification.service.repository.NotificationRepository;
import notification.service.sender.NotificationSender;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository repository;
    private final NotificationSender sender;

    @Transactional
    public boolean processAndSend(String eventId, UUID recipientId, String recipientType,
                                  String channel, String eventType, String title, String body) {
        if (repository.existsByEventId(eventId)) {
            return false;
        }
        Notification notification = Notification.builder()
                .eventId(eventId)
                .recipientId(recipientId)
                .recipientType(recipientType)
                .channel(channel)
                .eventType(eventType)
                .title(title)
                .body(body)
                .status("PENDING")
                .read(false)
                .build();
        try {
            sender.send(notification);
            notification.setStatus("SENT");
            notification.setSentAt(Instant.now());
        } catch (Exception ex) {
            notification.setStatus("FAILED");
            notification.setErrorMessage(ex.getMessage());
        }
        repository.save(notification);
        return true;
    }

    @Transactional(readOnly = true)
    public Page<Notification> listForRecipient(UUID recipientId, Pageable pageable) {
        return repository.findByRecipientIdOrderByCreatedAtDesc(recipientId, pageable);
    }

    @Transactional
    public Notification markRead(UUID userId, UUID notificationId) {
        Notification notification = repository.findById(notificationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        if (!notification.getRecipientId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        notification.setRead(true);
        return repository.save(notification);
    }
}
