package search.service.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app")
@Getter
@Setter
public class AppProperties {

    private Security security = new Security();
    private Search search = new Search();

    @Getter
    @Setter
    public static class Security {
        private String jwkSetUri = "http://localhost:8085/.well-known/jwks.json";
        private String issuer = "food-delivery-auth";
        private String audience = "food-delivery-api";
    }

    @Getter
    @Setter
    public static class Search {
        private String elasticsearchUri = "http://localhost:9200";
        private String indexName = "restaurants";
        private boolean cacheEnabled = false;
        private long cacheTtlMinutes = 5;
        private boolean kafkaEnabled = false;
        private String catalogTopic = "restaurant.catalog.events.v1";
        private String restaurantServiceUrl = "http://localhost:8082";
        private double defaultRadiusKm = 5.0;
        private double maxRadiusKm = 20.0;
    }
}
