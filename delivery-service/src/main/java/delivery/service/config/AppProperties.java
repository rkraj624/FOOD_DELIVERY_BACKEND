package delivery.service.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app")
@Getter
@Setter
public class AppProperties {

    private Security security = new Security();
    private Delivery delivery = new Delivery();

    @Getter
    @Setter
    public static class Security {
        private Jwt jwt = new Jwt();

        @Getter
        @Setter
        public static class Jwt {
            private String jwkSetUri;
            private Resource publicKeyLocation;
            private String issuer = "food-delivery-auth";
            private String audience = "food-delivery-api";
        }
    }

    @Getter
    @Setter
    public static class Delivery {
        private String restaurantServiceUrl = "http://localhost:8082";
        private boolean redisEnabled = false;
        private boolean kafkaEnabled = false;
        private String orderTopic = "order.events.v1";
        private String deliveryTopic = "delivery.events.v1";
        private String locationTopic = "driver.location.updates.v1";
        private double initialRadiusKm = 5.0;
        private double expandedRadiusKm = 10.0;
        private long lockTtlSeconds = 60;
        private long offerTimeoutSeconds = 30;
        private double minLocationDeltaMeters = 50;
        private double averageSpeedKmh = 25.0;
    }
}
