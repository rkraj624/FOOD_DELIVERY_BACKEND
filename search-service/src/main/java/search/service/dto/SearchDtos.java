package search.service.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SearchDtos {

    private SearchDtos() {
    }

    public record RestaurantDocument(
            UUID restaurantId,
            String name,
            double lat,
            double lon,
            List<String> cuisines,
            List<String> menuItems,
            double rating,
            int avgDeliveryTime,
            String priceRange,
            String imageUrl,
            String city,
            boolean isActive
    ) {
    }

    public record SearchResultItem(
            UUID restaurantId,
            String name,
            List<String> cuisines,
            double rating,
            int avgDeliveryTime,
            String priceRange,
            String imageUrl,
            double distanceKm
    ) {
    }

    public record SearchResponse(
            List<SearchResultItem> restaurants,
            long totalHits,
            Map<String, Long> cuisineFacets,
            Map<String, Long> priceRangeFacets,
            int page,
            int size
    ) {
    }

    public record SearchQuery(
            String query,
            double lat,
            double lng,
            double radiusKm,
            String cuisine,
            Double minRating,
            Integer maxDeliveryTime,
            String priceRange,
            String sortBy,
            int page,
            int size
    ) {
    }
}
