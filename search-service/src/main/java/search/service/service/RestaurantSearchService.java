package search.service.service;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import search.service.client.ElasticsearchRestClient;
import search.service.config.AppProperties;
import search.service.dto.SearchDtos.SearchQuery;
import search.service.dto.SearchDtos.SearchResponse;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class RestaurantSearchService {

    static final int MAX_RESULT_WINDOW = 10_000;
    private static final Logger log = LoggerFactory.getLogger(RestaurantSearchService.class);

    private final ElasticsearchRestClient esClient;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    public SearchResponse search(SearchQuery rawQuery) {
        if (((long) rawQuery.page() + 1L) * rawQuery.size() > MAX_RESULT_WINDOW) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Requested page exceeds maximum result window of " + MAX_RESULT_WINDOW);
        }
        double radius = Math.min(
                Math.max(0.5, rawQuery.radiusKm() <= 0 ? appProperties.getSearch().getDefaultRadiusKm() : rawQuery.radiusKm()),
                appProperties.getSearch().getMaxRadiusKm());
        String sortBy = (rawQuery.sortBy() == null || rawQuery.sortBy().isBlank()) ? "distance" : rawQuery.sortBy();
        SearchQuery query = new SearchQuery(rawQuery.query(), rawQuery.lat(), rawQuery.lng(), radius,
                rawQuery.cuisine(), rawQuery.minRating(), rawQuery.maxDeliveryTime(),
                rawQuery.priceRange(), sortBy, rawQuery.page(), rawQuery.size());

        String cacheKey = buildCacheKey(query);
        SearchResponse cached = readCache(cacheKey);
        if (cached != null) {
            return cached;
        }
        SearchResponse response = esClient.search(query);
        writeCache(cacheKey, response);
        return response;
    }

    public String buildCacheKey(SearchQuery q) {
        return String.format(Locale.ROOT,
                "search:%.3f:%.3f:%.1f:%s:%s:%s:%s:%s:%s:%d:%d",
                q.lat(), q.lng(), q.radiusKm(),
                safeLower(q.query()),
                safeExact(q.cuisine()),
                safeExact(q.minRating()),
                safeExact(q.maxDeliveryTime()),
                safeExact(q.priceRange()),
                safeLower(q.sortBy()),
                q.page(), q.size());
    }

    private SearchResponse readCache(String key) {
        if (!appProperties.getSearch().isCacheEnabled()) {
            return null;
        }
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        if (redis == null) {
            return null;
        }
        try {
            String raw = redis.opsForValue().get(key);
            return raw != null ? objectMapper.readValue(raw, SearchResponse.class) : null;
        } catch (Exception ex) {
            log.warn("Search cache read failed: {}", ex.getMessage());
            return null;
        }
    }

    private void writeCache(String key, SearchResponse response) {
        if (!appProperties.getSearch().isCacheEnabled()) {
            return;
        }
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(response),
                    Duration.ofMinutes(appProperties.getSearch().getCacheTtlMinutes()));
        } catch (Exception ex) {
            log.warn("Search cache write failed: {}", ex.getMessage());
        }
    }

    private String safeLower(Object value) {
        return value == null ? "" : value.toString().toLowerCase(Locale.ROOT).trim();
    }

    private String safeExact(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
