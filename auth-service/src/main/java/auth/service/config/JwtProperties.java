package auth.service.config;

import auth.service.security.JwtClaims;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.List;

@ConfigurationProperties(prefix = "auth.jwt")
public record JwtProperties(
        String issuer,
        List<String> audiences,
        long accessTokenExpirySeconds
) {
    public JwtProperties(String issuer, List<String> audiences) {
        this(issuer, audiences, 900L);
    }

    @ConstructorBinding
    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = JwtClaims.ISSUER;
        }
        if (audiences == null || audiences.isEmpty()) {
            audiences = List.of("food-delivery-api");
        }
        if (accessTokenExpirySeconds <= 0) {
            accessTokenExpirySeconds = 900L;
        }
    }
}
