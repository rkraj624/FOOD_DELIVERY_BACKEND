package notification.service.service;

import notification.service.entity.Notification;
import notification.service.repository.NotificationRepository;
import notification.service.sender.NotificationSender;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final NotificationSender sender = mock(NotificationSender.class);
    private final NotificationService service = new NotificationService(repository, sender);

    @Test
    void deduplicatesAlreadyProcessedEvent() {
        when(repository.existsByEventId("evt-1")).thenReturn(true);

        boolean processed = service.processAndSend(
                "evt-1", UUID.randomUUID(), "CUSTOMER", "PUSH", "order.placed", "Title", "Body");

        assertFalse(processed);
        verify(sender, never()).send(any());
        verify(repository, never()).save(any());
    }

    @Test
    void sendsAndPersistsNewNotification() {
        when(repository.existsByEventId("evt-2")).thenReturn(false);

        boolean processed = service.processAndSend(
                "evt-2", UUID.randomUUID(), "CUSTOMER", "PUSH", "order.confirmed", "Confirmed", "Your order");

        assertTrue(processed);
        verify(sender).send(any(Notification.class));
        verify(repository).save(any(Notification.class));
    }

    @Test
    void rejectsMarkingAnotherUsersNotificationRead() {
        UUID notificationId = UUID.randomUUID();
        Notification n = Notification.builder()
                .id(notificationId)
                .eventId("evt-3")
                .recipientId(UUID.randomUUID())
                .build();
        when(repository.findById(notificationId)).thenReturn(Optional.of(n));

        var ex = assertThrows(ResponseStatusException.class,
                () -> service.markRead(UUID.randomUUID(), notificationId));
        assertEquals(403, ex.getStatusCode().value());
    }
}
