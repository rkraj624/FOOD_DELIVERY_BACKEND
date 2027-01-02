package search.service.kafka;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import search.service.client.ElasticsearchRestClient;
import search.service.dto.SearchDtos.RestaurantDocument;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.search.kafka-enabled", havingValue = "true")
public class CatalogEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(CatalogEventConsumer.class);

    private final ElasticsearchRestClient esClient;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${app.search.catalog-topic:restaurant.catalog.events.v1}")
    public void onCatalogEvent(String message) {
        JsonNode root = objectMapper.readTree(message);
        String eventType = root.path("eventType").asString("");
        String idText = root.path("restaurantId").asString(null);
        if (idText == null || idText.isBlank()) {
            return;
        }
        UUID restaurantId = UUID.fromString(idText);
        if ("restaurant.deleted".equals(eventType)) {
            esClient.delete(restaurantId);
            return;
        }
        if ("restaurant.status_changed".equals(eventType)) {
            esClient.ensureIndexExists();
            esClient.partialUpdate(restaurantId, Map.of("isActive", root.path("isActive").asBoolean(true)), false);
            log.info("Updated active status for restaurant {}", restaurantId);
            return;
        }
        if ("restaurant.upserted".equals(eventType)) {
            List<String> cuisines = new ArrayList<>();
            root.path("cuisines").forEach(n -> cuisines.add(n.asString()));
            List<String> menuItems = new ArrayList<>();
            root.path("menuItems").forEach(n -> menuItems.add(n.asString()));
            esClient.ensureIndexExists();
            esClient.upsert(new RestaurantDocument(
                    restaurantId,
                    root.path("name").asString(""),
                    root.path("lat").asDouble(0.0),
                    root.path("lon").asDouble(0.0),
                    cuisines,
                    menuItems,
                    root.path("rating").asDouble(0.0),
                    root.path("avgDeliveryTime").asInt(30),
                    root.path("priceRange").asString(null),
                    root.path("imageUrl").asString(null),
                    root.path("city").asString(""),
                    root.path("isActive").asBoolean(true)));
            log.info("Indexed restaurant {} from event {}", restaurantId, eventType);
        }
    }
}
