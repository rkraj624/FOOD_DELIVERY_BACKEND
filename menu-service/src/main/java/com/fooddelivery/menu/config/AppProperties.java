package com.fooddelivery.menu.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;

@Getter
@Setter
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Security security = new Security();
    private RestaurantService restaurantService = new RestaurantService();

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
            private String userIdClaim = "userId";
            private String emailClaim = "email";
            private String rolesClaim = "roles";
        }
    }

    @Getter
    @Setter
    public static class RestaurantService {
        private String baseUrl = "http://resturant-service:8099";
        private String ownershipPath = "/internal/restaurants/{restaurantId}/owner";
        private int connectTimeoutMs = 2000;
        private int readTimeoutMs = 3000;
    }
}
