package delivery.service.client;

import delivery.service.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Component
public class RestaurantLocationClient {

    private static final Logger log = LoggerFactory.getLogger(RestaurantLocationClient.class);

    private final RestClient restClient;

    public RestaurantLocationClient(RestClient.Builder builder, AppProperties appProperties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = builder
                .baseUrl(appProperties.getDelivery().getRestaurantServiceUrl())
                .requestFactory(factory)
                .build();
    }

    public Optional<Coordinates> getRestaurantLocation(UUID restaurantId) {
        try {
            RestaurantLocationResponse response = restClient.get()
                    .uri("/v1/restaurants/{restaurantId}", restaurantId)
                    .retrieve()
                    .body(RestaurantLocationResponse.class);
            if (response == null || response.latitude() == null || response.longitude() == null) {
                return Optional.empty();
            }
            return Optional.of(new Coordinates(response.latitude(), response.longitude()));
        } catch (RestClientException ex) {
            log.warn("Could not fetch coordinates for restaurant {}: {}", restaurantId, ex.getMessage());
            return Optional.empty();
        }
    }

    public record Coordinates(BigDecimal lat, BigDecimal lng) {
    }

    private record RestaurantLocationResponse(UUID id, BigDecimal latitude, BigDecimal longitude) {
    }
}
