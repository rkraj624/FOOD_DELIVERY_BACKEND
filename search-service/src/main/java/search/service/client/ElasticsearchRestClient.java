package search.service.client;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import search.service.config.AppProperties;
import search.service.dto.SearchDtos.RestaurantDocument;
import search.service.dto.SearchDtos.SearchQuery;
import search.service.dto.SearchDtos.SearchResponse;
import search.service.dto.SearchDtos.SearchResultItem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ElasticsearchRestClient {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchRestClient.class);

    private final RestClient.Builder restClientBuilder;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    public void ensureIndexExists() {
        Map<String, Object> mapping = Map.of(
                "mappings", Map.of(
                        "properties", Map.ofEntries(
                                Map.entry("restaurantId", Map.of("type", "keyword")),
                                Map.entry("name", Map.of("type", "text")),
                                Map.entry("location", Map.of("type", "geo_point")),
                                Map.entry("cuisines", Map.of("type", "keyword")),
                                Map.entry("menuItems", Map.of("type", "text")),
                                Map.entry("rating", Map.of("type", "float")),
                                Map.entry("avgDeliveryTime", Map.of("type", "integer")),
                                Map.entry("priceRange", Map.of("type", "keyword")),
                                Map.entry("imageUrl", Map.of("type", "keyword")),
                                Map.entry("city", Map.of("type", "keyword")),
                                Map.entry("isActive", Map.of("type", "boolean")))));
        try {
            client().put()
                    .uri("/{index}", appProperties.getSearch().getIndexName())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapping)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            String body = ex.getResponseBodyAsString();
            if (ex.getStatusCode().value() == 400 && body.contains("resource_already_exists_exception")) {
                log.debug("Elasticsearch index '{}' already exists", appProperties.getSearch().getIndexName());
                return;
            }
            throw ex;
        }
    }

    public void upsert(RestaurantDocument doc) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("restaurantId", doc.restaurantId().toString());
        body.put("name", doc.name());
        body.put("location", Map.of("lat", doc.lat(), "lon", doc.lon()));
        body.put("cuisines", doc.cuisines() == null ? List.of() : doc.cuisines());
        body.put("menuItems", doc.menuItems() == null ? List.of() : doc.menuItems());
        body.put("rating", doc.rating());
        body.put("avgDeliveryTime", doc.avgDeliveryTime());
        body.put("priceRange", doc.priceRange());
        body.put("imageUrl", doc.imageUrl());
        body.put("city", doc.city());
        body.put("isActive", doc.isActive());

        client().put()
                .uri("/{index}/_doc/{id}", appProperties.getSearch().getIndexName(), doc.restaurantId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * Partial update that preserves fields not supplied (e.g. keeps indexed {@code menuItems}
     * untouched during admin sync, and keeps name/location intact during status-only events).
     */
    public void partialUpdate(UUID restaurantId, Map<String, Object> fields, boolean upsertIfMissing) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("doc", fields);
        if (upsertIfMissing) {
            body.put("doc_as_upsert", true);
        }
        try {
            client().post()
                    .uri("/{index}/_update/{id}", appProperties.getSearch().getIndexName(), restaurantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (!upsertIfMissing && ex.getStatusCode().value() == 404) {
                log.warn("Skipping partial update for unindexed restaurant {}", restaurantId);
                return;
            }
            throw ex;
        }
    }

    public void delete(UUID restaurantId) {
        try {
            client().delete()
                    .uri("/{index}/_doc/{id}", appProperties.getSearch().getIndexName(), restaurantId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                log.debug("Restaurant {} already absent from ES index", restaurantId);
                return;
            }
            throw ex;
        }
    }

    public SearchResponse search(SearchQuery query) {
        Map<String, Object> dsl = buildQueryDsl(query);
        String raw = client().post()
                .uri("/{index}/_search", appProperties.getSearch().getIndexName())
                .contentType(MediaType.APPLICATION_JSON)
                .body(dsl)
                .retrieve()
                .body(String.class);
        return parseResponse(raw, query.sortBy(), query.page(), query.size());
    }

    public Map<String, Object> buildQueryDsl(SearchQuery query) {
        List<Object> must = new ArrayList<>();
        if (query.query() != null && !query.query().isBlank()) {
            must.add(Map.of("multi_match", Map.of(
                    "query", query.query().trim(),
                    "fields", List.of("name^2", "menuItems"))));
        }

        List<Object> filters = new ArrayList<>();
        filters.add(Map.of("term", Map.of("isActive", true)));
        filters.add(Map.of("geo_distance", Map.of(
                "distance", query.radiusKm() + "km",
                "location", Map.of("lat", query.lat(), "lon", query.lng()))));
        if (query.cuisine() != null && !query.cuisine().isBlank()) {
            filters.add(Map.of("term", Map.of("cuisines", query.cuisine().trim())));
        }
        if (query.minRating() != null) {
            filters.add(Map.of("range", Map.of("rating", Map.of("gte", query.minRating()))));
        }
        if (query.maxDeliveryTime() != null) {
            filters.add(Map.of("range", Map.of("avgDeliveryTime", Map.of("lte", query.maxDeliveryTime()))));
        }
        if (query.priceRange() != null && !query.priceRange().isBlank()) {
            filters.add(Map.of("term", Map.of("priceRange", query.priceRange().trim())));
        }

        Map<String, Object> bool = new LinkedHashMap<>();
        if (!must.isEmpty()) {
            bool.put("must", must);
        }
        bool.put("filter", filters);

        Object sort = switch (query.sortBy() == null ? "distance" : query.sortBy()) {
            case "rating" -> Map.of("rating", Map.of("order", "desc"));
            case "deliveryTime" -> Map.of("avgDeliveryTime", Map.of("order", "asc"));
            default -> Map.of("_geo_distance", Map.of(
                    "location", Map.of("lat", query.lat(), "lon", query.lng()),
                    "order", "asc",
                    "unit", "km"));
        };

        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("from", query.page() * query.size());
        dsl.put("size", query.size());
        dsl.put("query", Map.of("bool", bool));
        dsl.put("sort", List.of(sort));
        dsl.put("aggs", Map.of(
                "cuisines", Map.of("terms", Map.of("field", "cuisines", "size", 20)),
                "priceRanges", Map.of("terms", Map.of("field", "priceRange", "size", 10))));
        return dsl;
    }

    private SearchResponse parseResponse(String raw, String sortBy, int page, int size) {
        if (raw == null || raw.isBlank()) {
            return new SearchResponse(List.of(), 0, Map.of(), Map.of(), page, size);
        }
        boolean sortedByDistance = sortBy == null || sortBy.isBlank() || "distance".equals(sortBy);
        JsonNode root = objectMapper.readTree(raw);
        JsonNode hitsNode = root.path("hits");
        long total = hitsNode.path("total").path("value").asLong(0);
        List<SearchResultItem> items = new ArrayList<>();
        for (JsonNode hit : hitsNode.path("hits")) {
            JsonNode src = hit.path("_source");
            double distKm = sortedByDistance && hit.path("sort").isArray() && !hit.path("sort").isEmpty()
                    ? hit.path("sort").get(0).asDouble(0.0)
                    : 0.0;
            List<String> cuisines = new ArrayList<>();
            src.path("cuisines").forEach(c -> cuisines.add(c.asString()));
            items.add(new SearchResultItem(
                    UUID.fromString(src.path("restaurantId").asString()),
                    src.path("name").asString(),
                    cuisines,
                    src.path("rating").asDouble(0.0),
                    src.path("avgDeliveryTime").asInt(30),
                    src.path("priceRange").asString(null),
                    src.path("imageUrl").asString(null),
                    Math.round(distKm * 100.0) / 100.0));
        }
        Map<String, Long> cuisineFacets = parseBuckets(root.path("aggregations").path("cuisines").path("buckets"));
        Map<String, Long> priceFacets = parseBuckets(root.path("aggregations").path("priceRanges").path("buckets"));
        return new SearchResponse(items, total, cuisineFacets, priceFacets, page, size);
    }

    private Map<String, Long> parseBuckets(JsonNode buckets) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (buckets.isArray()) {
            for (JsonNode b : buckets) {
                map.put(b.path("key").asString(), b.path("doc_count").asLong(0));
            }
        }
        return map;
    }

    private RestClient client() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        return restClientBuilder
                .baseUrl(appProperties.getSearch().getElasticsearchUri())
                .requestFactory(factory)
                .build();
    }
}
