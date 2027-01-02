package notification.service.sender;

import notification.service.entity.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationSender.class);

    @Override
    public void send(Notification notification) {
        log.info("[NOTIFICATION:{}] to={}({}) title='{}' body='{}'",
                notification.getChannel(),
                notification.getRecipientId(),
                notification.getRecipientType(),
                notification.getTitle(),
                notification.getBody());
    }
}
