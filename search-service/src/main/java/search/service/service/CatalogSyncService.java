package search.service.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import search.service.client.ElasticsearchRestClient;
import search.service.config.AppProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CatalogSyncService {

    private final RestClient.Builder restClientBuilder;
    private final ElasticsearchRestClient esClient;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    public int syncAllRestaurants() {
        esClient.ensureIndexExists();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        RestClient client = restClientBuilder
                .baseUrl(appProperties.getSearch().getRestaurantServiceUrl())
                .requestFactory(factory)
                .build();

        int synced = 0;
        int page = 0;
        boolean hasNext = true;
        while (hasNext) {
            String raw = client.get()
                    .uri("/v1/restaurants?page={page}&size=100", page)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                break;
            }
            JsonNode root = objectMapper.readTree(raw);
            JsonNode content = root.path("content");
            if (!content.isArray() || content.isEmpty()) {
                break;
            }
            for (JsonNode r : content) {
                if (r.path("latitude").isMissingNode() || r.path("latitude").isNull()
                        || r.path("longitude").isMissingNode() || r.path("longitude").isNull()) {
                    continue;
                }
                UUID restaurantId = UUID.fromString(r.path("id").asString());
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("restaurantId", restaurantId.toString());
                fields.put("name", r.path("name").asString(""));
                fields.put("location", Map.of(
                        "lat", r.path("latitude").asDouble(),
                        "lon", r.path("longitude").asDouble()));
                fields.put("cuisines", parseCuisines(r.path("cuisines").asString(null)));
                fields.put("rating", r.path("rating").asDouble(0.0));
                fields.put("avgDeliveryTime", r.path("avgDeliveryTimeMinutes").asInt(30));
                fields.put("priceRange", r.path("priceRange").asString(null));
                fields.put("imageUrl", r.path("imageUrl").asString(null));
                fields.put("city", r.path("city").asString(""));
                fields.put("isActive", "ACTIVE".equalsIgnoreCase(r.path("restaurantStatus").asString("ACTIVE")));
                // Partial update preserves existing indexed menuItems
                esClient.partialUpdate(restaurantId, fields, true);
                synced++;
            }
            hasNext = !root.path("last").asBoolean(true);
            page++;
        }
        return synced;
    }

    private List<String> parseCuisines(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
