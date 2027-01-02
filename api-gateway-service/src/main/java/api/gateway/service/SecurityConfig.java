package api.gateway.service;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            @Value("${gateway.rate-limit.requests-per-minute:100}") int limit)
            throws Exception {
        String[] staff = {"RESTAURANT_OWNER", "ADMIN"};

        return http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/internal/**").denyAll()
                        .requestMatchers("/actuator/health/**", "/v1/auth/**", "/.well-known/jwks.json").permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/users/register", "/v1/payments/webhooks/*").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/v1/restaurants",
                                "/v1/restaurants/nearby",
                                "/v1/restaurants/search",
                                "/v1/restaurants/*",
                                "/v1/restaurants/*/menus",
                                "/v1/menus/*",
                                "/v1/menus/*/categories",
                                "/v1/categories/*/items",
                                "/v1/items/*").permitAll()
                        .requestMatchers("/v1/carts/**").hasAnyRole("CUSTOMER", "ADMIN")
                        .requestMatchers("/v1/search/admin/**").hasRole("ADMIN")
                        .requestMatchers("/v1/drivers/**").hasAnyRole("DELIVERY_PARTNER", "ADMIN")
                        .requestMatchers("/v1/restaurants/*/orders/**").hasAnyRole(staff)
                        .requestMatchers("/v1/restaurants/**", "/v1/menus/**", "/v1/categories/**", "/v1/items/**")
                        .hasAnyRole(staff)
                        .requestMatchers(HttpMethod.PATCH,
                                "/v1/orders/*/status",
                                "/v1/orders/*/accept",
                                "/v1/orders/*/reject",
                                "/v1/orders/*/preparing",
                                "/v1/orders/*/ready").hasAnyRole(staff)
                        .requestMatchers(HttpMethod.POST, "/v1/payments/*/refund").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(rolesConverter())))
                .addFilterAfter(new GatewayRequestFilter(limit), BearerTokenAuthenticationFilter.class)
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(
            @Value("${gateway.security.jwk-set-uri:}") String jwkSetUri,
            @Value("${gateway.security.public-key-location:}") Resource publicKeyLocation,
            @Value("${gateway.security.issuer:food-delivery-auth}") String issuer,
            @Value("${gateway.security.audience:food-delivery-api}") String audience) {
        NimbusJwtDecoder decoder;
        if (StringUtils.hasText(jwkSetUri)) {
            decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri.trim())
                    .jwsAlgorithm(SignatureAlgorithm.RS256)
                    .build();
        } else {
            decoder = NimbusJwtDecoder.withPublicKey(loadRsaPublicKey(publicKeyLocation))
                    .signatureAlgorithm(SignatureAlgorithm.RS256)
                    .build();
        }
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(StringUtils.hasText(issuer)
                ? JwtValidators.createDefaultWithIssuer(issuer.trim())
                : JwtValidators.createDefault());
        if (StringUtils.hasText(audience)) {
            String aud = audience.trim();
            validators.add(jwt -> jwt.getAudience() != null && jwt.getAudience().contains(aud)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Missing required audience '" + aud + "'", null)));
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    private JwtAuthenticationConverter rolesConverter() {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${gateway.cors.allowed-origins:http://localhost:3000}") String origins) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Request-Id"));
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    private RSAPublicKey loadRsaPublicKey(Resource resource) {
        if (resource == null || !resource.exists()) {
            throw new IllegalStateException("Neither gateway.security.jwk-set-uri nor valid public-key-location is configured");
        }
        try (InputStream is = resource.getInputStream()) {
            String pem = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            String cleaned = pem
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(cleaned)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to load RSA public key", ex);
        }
    }
}
