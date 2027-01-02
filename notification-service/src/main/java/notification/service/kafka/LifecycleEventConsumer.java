package notification.service.kafka;

import lombok.RequiredArgsConstructor;
import notification.service.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.notification.kafka-enabled", havingValue = "true")
public class LifecycleEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(LifecycleEventConsumer.class);

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = {
            "${app.notification.order-topic:order.events.v1}",
            "${app.notification.payment-topic:payment.events.v1}",
            "${app.notification.delivery-topic:delivery.events.v1}"
    })

    public void onEvent(String message) {
        JsonNode root = objectMapper.readTree(message);
        String eventId = text(root, "eventId");
        String eventType = text(root, "eventType");
        String userIdText = text(root, "userId");
        String orderId = text(root, "orderId");
        if (eventId == null || eventType == null || userIdText == null) {
            log.debug("Skipping notification event without recipient userId: {}", eventType);
            return;
        }
        String title = formatTitle(eventType);
        String body = orderId != null
                ? "Order " + orderId + " update: " + eventType
                : "Account update: " + eventType;
        notificationService.processAndSend(eventId, UUID.fromString(userIdText),
                "CUSTOMER", "PUSH", eventType, title, body);
    }

    private String formatTitle(String eventType) {
        return switch (eventType) {
            case "order.placed" -> "Order Placed";
            case "order.confirmed" -> "Order Confirmed";
            case "order.restaurant_accepted" -> "Restaurant Accepted Your Order";
            case "order.restaurant_rejected" -> "Order Rejected";
            case "order.food_preparing" -> "Your Food Is Being Prepared";
            case "order.ready_for_pickup" -> "Food Ready for Pickup";
            case "driver.assigned" -> "Delivery Partner Assigned";
            case "driver.picked_up" -> "Order Picked Up";
            case "driver.delivered", "order.delivered" -> "Order Delivered";
            case "order.cancelled" -> "Order Cancelled";
            case "payment.succeeded" -> "Payment Successful";
            case "payment.failed" -> "Payment Failed";
            case "payment.refund.completed" -> "Refund Completed";
            default -> "Order Update";
        };
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && !value.isNull() ? value.asString() : null;
    }
}
