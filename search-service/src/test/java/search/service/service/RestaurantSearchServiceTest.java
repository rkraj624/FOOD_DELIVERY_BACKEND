package search.service.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import search.service.client.ElasticsearchRestClient;
import search.service.config.AppProperties;
import search.service.dto.SearchDtos.SearchQuery;
import search.service.dto.SearchDtos.SearchResponse;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RestaurantSearchServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void buildsGeoDistanceAndCompoundFilterDsl() {
        ElasticsearchRestClient client = new ElasticsearchRestClient(
                RestClient.builder(), new AppProperties(), new ObjectMapper());
        SearchQuery query = new SearchQuery("pizza", 12.9716, 77.5946, 5.0,
                "Italian", 4.0, 45, "MEDIUM", "rating", 0, 20);

        Map<String, Object> dsl = client.buildQueryDsl(query);

        Map<String, Object> bool = (Map<String, Object>) ((Map<String, Object>) dsl.get("query")).get("bool");
        assertTrue(bool.containsKey("must"));
        List<Object> filters = (List<Object>) bool.get("filter");
        assertEquals(6, filters.size());
        assertTrue(dsl.containsKey("aggs"));
    }

    @Test
    void clampsRadiusToConfiguredMaximum() {
        ElasticsearchRestClient esClient = mock(ElasticsearchRestClient.class);
        AppProperties props = new AppProperties();
        props.getSearch().setMaxRadiusKm(20.0);
        when(esClient.search(any())).thenReturn(new SearchResponse(List.of(), 0, Map.of(), Map.of(), 0, 20));

        RestaurantSearchService service = new RestaurantSearchService(
                esClient, mock(ObjectProvider.class), props, new ObjectMapper());

        service.search(new SearchQuery("biryani", 12.9716, 77.5946, 50.0,
                null, null, null, null, "distance", 0, 20));
        service.search(new SearchQuery("biryani", 12.9716, 77.5946, 8.0,
                null, null, null, null, "distance", 0, 20));

        ArgumentCaptor<SearchQuery> captor = ArgumentCaptor.forClass(SearchQuery.class);
        org.mockito.Mockito.verify(esClient, org.mockito.Mockito.times(2)).search(captor.capture());
        assertEquals(20.0, captor.getAllValues().get(0).radiusKm());
        assertEquals(8.0, captor.getAllValues().get(1).radiusKm());
    }

    @Test
    void cacheKeyIncludesSortByAndPreservesKeywordCase() {
        RestaurantSearchService service = new RestaurantSearchService(
                mock(ElasticsearchRestClient.class), mock(ObjectProvider.class), new AppProperties(), new ObjectMapper());

        String distanceKey = service.buildCacheKey(new SearchQuery("pizza", 12.97, 77.59, 5.0, "Italian", 4.0, 45, "MID", "distance", 0, 20));
        String ratingKey = service.buildCacheKey(new SearchQuery("pizza", 12.97, 77.59, 5.0, "Italian", 4.0, 45, "MID", "rating", 0, 20));
        String lowerCuisineKey = service.buildCacheKey(new SearchQuery("pizza", 12.97, 77.59, 5.0, "italian", 4.0, 45, "MID", "distance", 0, 20));

        assertNotEquals(distanceKey, ratingKey);
        assertNotEquals(distanceKey, lowerCuisineKey);
    }

    @Test
    void rejectsDeepPaginationExceedingResultWindow() {
        RestaurantSearchService service = new RestaurantSearchService(
                mock(ElasticsearchRestClient.class), mock(ObjectProvider.class), new AppProperties(), new ObjectMapper());

        assertThrows(ResponseStatusException.class, () -> service.search(
                new SearchQuery(null, 12.97, 77.59, 5.0, null, null, null, null, "distance", 500, 20)));
    }
}
