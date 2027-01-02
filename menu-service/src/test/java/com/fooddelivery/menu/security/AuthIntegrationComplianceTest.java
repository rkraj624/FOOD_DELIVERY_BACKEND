package com.fooddelivery.menu.security;

import com.fooddelivery.menu.config.AppProperties;
import com.fooddelivery.menu.config.SecurityConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuthIntegrationComplianceTest {

    private final AppProperties appProperties = new AppProperties();
    private final CurrentUserProvider currentUserProvider = new CurrentUserProvider(appProperties);

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void extractsUserIdFromUserIdClaimAndEmailIgnoringJti() {
        UUID expectedUserId = UUID.randomUUID();
        UUID jti = UUID.randomUUID();
        Jwt jwt = baseJwt()
                .claim("userId", expectedUserId.toString())
                .subject(UUID.randomUUID().toString())
                .claim("email", "owner@fooddelivery.test")
                .jti(jti.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(currentUserProvider.getCurrentUserId()).contains(expectedUserId);
        assertThat(currentUserProvider.getCurrentUserEmail()).contains("owner@fooddelivery.test");
    }

    @Test
    void fallsBackToSubjectWhenUserIdClaimMissingOrBlank() {
        UUID expectedSub = UUID.randomUUID();
        Jwt jwt = baseJwt()
                .claim("userId", "   ")
                .subject(expectedSub.toString())
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(currentUserProvider.getCurrentUserId()).contains(expectedSub);
    }

    @Test
    void validatorAcceptsValidIssuerAudienceAndExpiration() throws Exception {
        OAuth2TokenValidator<Jwt> validator = createValidator();
        Jwt jwt = baseJwt()
                .issuer("food-delivery-auth")
                .audience(List.of("food-delivery-api"))
                .issuedAt(Instant.now().minusSeconds(5))
                .expiresAt(Instant.now().plusSeconds(900))
                .build();

        assertThat(validator.validate(jwt).hasErrors()).isFalse();
    }

    @Test
    void validatorRejectsWrongIssuer() throws Exception {
        OAuth2TokenValidator<Jwt> validator = createValidator();
        Jwt jwt = baseJwt()
                .issuer("wrong-issuer")
                .audience(List.of("food-delivery-api"))
                .issuedAt(Instant.now().minusSeconds(5))
                .expiresAt(Instant.now().plusSeconds(900))
                .build();

        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void validatorRejectsMissingOrWrongAudience() throws Exception {
        OAuth2TokenValidator<Jwt> validator = createValidator();
        Jwt jwt = baseJwt()
                .issuer("food-delivery-auth")
                .audience(List.of("other-service"))
                .issuedAt(Instant.now().minusSeconds(5))
                .expiresAt(Instant.now().plusSeconds(900))
                .build();

        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void validatorRejectsExpiredToken() throws Exception {
        OAuth2TokenValidator<Jwt> validator = createValidator();
        Jwt jwt = baseJwt()
                .issuer("food-delivery-auth")
                .audience(List.of("food-delivery-api"))
                .issuedAt(Instant.now().minusSeconds(1000))
                .expiresAt(Instant.now().minusSeconds(100))
                .build();

        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private OAuth2TokenValidator<Jwt> createValidator() throws Exception {
        SecurityConfig config = new SecurityConfig(appProperties, new ObjectMapper());
        Method method = SecurityConfig.class.getDeclaredMethod("buildJwtValidator", AppProperties.Security.Jwt.class);
        method.setAccessible(true);
        return (OAuth2TokenValidator<Jwt>) method.invoke(config, appProperties.getSecurity().getJwt());
    }

    private Jwt.Builder baseJwt() {
        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .header("kid", "auth-key-1");
    }
}
