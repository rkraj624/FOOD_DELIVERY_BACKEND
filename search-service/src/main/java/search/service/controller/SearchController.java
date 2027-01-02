package search.service.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import search.service.client.ElasticsearchRestClient;
import search.service.dto.SearchDtos.SearchQuery;
import search.service.dto.SearchDtos.SearchResponse;
import search.service.service.CatalogSyncService;
import search.service.service.RestaurantSearchService;

import java.util.Map;

@Validated
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class SearchController {

    private final RestaurantSearchService searchService;
    private final ElasticsearchRestClient esClient;
    private final CatalogSyncService catalogSyncService;

    @GetMapping("/restaurants/nearby")
    public SearchResponse nearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "5.0") double radius,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return searchService.search(new SearchQuery(null, lat, lng, radius, null, null, null, null, "distance", page, size));
    }

    @GetMapping("/restaurants/search")
    public SearchResponse search(
            @RequestParam(required = false) String q,
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "5.0") double radius,
            @RequestParam(required = false) String cuisine,
            @RequestParam(required = false) Double minRating,
            @RequestParam(required = false) Integer maxDeliveryTime,
            @RequestParam(required = false) String priceRange,
            @RequestParam(defaultValue = "distance") String sortBy,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return searchService.search(new SearchQuery(q, lat, lng, radius, cuisine, minRating,
                maxDeliveryTime, priceRange, sortBy, page, size));
    }

    @PostMapping("/search/admin/index/init")
    public ResponseEntity<Map<String, String>> initIndex() {
        esClient.ensureIndexExists();
        return ResponseEntity.ok(Map.of("status", "ok", "message", "Elasticsearch index ensured"));
    }

    @PostMapping("/search/admin/sync")
    public ResponseEntity<Map<String, Object>> syncRestaurants() {
        int count = catalogSyncService.syncAllRestaurants();
        return ResponseEntity.ok(Map.of("status", "ok", "indexedRestaurants", count));
    }
}
