package auth.service.config;

import auth.service.security.AccessTokenRevocationService;
import auth.service.security.JwtClaims;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class JwtConfig {

    @Bean
    public JWKSet jwkSet(RsaKeyProperties properties) {
        if (properties.publicKey() == null || properties.privateKey() == null) {
            throw new IllegalArgumentException("Both rsa.public-key and rsa.private-key must be configured");
        }
        if (properties.publicKey().getModulus().bitLength() < 2048) {
            throw new IllegalArgumentException("RSA public key must be at least 2048 bits");
        }
        if (!properties.publicKey().getModulus().equals(properties.privateKey().getModulus())) {
            throw new IllegalArgumentException("Configured RSA public and private keys do not belong to the same keypair");
        }

        List<JWK> keys = new ArrayList<>();
        keys.add(new RSAKey.Builder(properties.publicKey())
                .privateKey(properties.privateKey())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID(properties.keyId())
                .build());

        for (RsaKeyProperties.PreviousKey previous : properties.previousKeys()) {
            if (previous != null && previous.publicKey() != null
                    && previous.keyId() != null && !previous.keyId().isBlank()) {
                keys.add(new RSAKey.Builder(previous.publicKey())
                        .keyUse(KeyUse.SIGNATURE)
                        .algorithm(JWSAlgorithm.RS256)
                        .keyID(previous.keyId())
                        .build());
            }
        }

        return new JWKSet(keys);
    }

    @Bean
    public JwtEncoder jwtEncoder(JWKSet jwkSet) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(jwkSet));
    }

    @Bean
    public JwtDecoder jwtDecoder(
            JWKSet jwkSet,
            JwtProperties jwtProperties,
            AccessTokenRevocationService revocationService
    ) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSource(new ImmutableJWKSet<>(jwkSet.toPublicJWKSet()))
                .build();

        OAuth2TokenValidator<Jwt> defaultValidator = new DelegatingOAuth2TokenValidator<>(
                new org.springframework.security.oauth2.jwt.JwtTimestampValidator(java.time.Duration.ZERO),
                new org.springframework.security.oauth2.jwt.JwtIssuerValidator(jwtProperties.issuer())
        );
        OAuth2TokenValidator<Jwt> audienceValidator = audienceValidator(jwtProperties.audiences());
        OAuth2TokenValidator<Jwt> revocationValidator = jwt -> {
            String jti = jwt.getId();
            if (jti == null || jti.isBlank()) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Access token is missing jti claim", null)
                );
            }
            if (revocationService.isRevoked(jti)) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Access token has been revoked", null)
                );
            }
            return OAuth2TokenValidatorResult.success();
        };

        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(defaultValidator, audienceValidator, revocationValidator)
        );
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> audienceValidator(List<String> expectedAudiences) {
        return jwt -> {
            List<String> tokenAudiences = jwt.getAudience();
            if (tokenAudiences != null && tokenAudiences.stream().anyMatch(expectedAudiences::contains)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Access token audience is invalid", null)
            );
        };
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {

        JwtGrantedAuthoritiesConverter authoritiesConverter =
                new JwtGrantedAuthoritiesConverter();

        authoritiesConverter.setAuthoritiesClaimName(JwtClaims.ROLES);
        authoritiesConverter.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter converter =
                new JwtAuthenticationConverter();

        converter.setJwtGrantedAuthoritiesConverter(authoritiesConverter);

        return converter;
    }
}
