package notification.service.sender;

import notification.service.entity.Notification;

public interface NotificationSender {
    void send(Notification notification);
}
