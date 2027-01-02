package cart.service.config;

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
    private MenuService menuService = new MenuService();
    private Cart cart = new Cart();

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
            private String rolesClaim = "roles";
        }
    }

    @Getter
    @Setter
    public static class MenuService {
        private String baseUrl = "http://localhost:8086";
        private String lookupPath = "/internal/items/lookup";
        private int connectTimeoutMs = 2000;
        private int readTimeoutMs = 3000;
    }

    @Getter
    @Setter
    public static class Cart {
        private int maxItemQuantity = 20;
        private Cache cache = new Cache();

        @Getter
        @Setter
        public static class Cache {
            private boolean enabled = false;
            private long ttlHours = 24;
        }
    }
}
