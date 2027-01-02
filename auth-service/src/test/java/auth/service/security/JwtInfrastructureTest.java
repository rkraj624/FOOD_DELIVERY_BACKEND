package auth.service.security;

import auth.service.config.JwtConfig;
import auth.service.config.JwtProperties;
import auth.service.config.RsaKeyProperties;
import auth.service.controllers.JwksController;
import com.nimbusds.jose.jwk.JWKSet;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtInfrastructureTest {

    @Test
    @SuppressWarnings("unchecked")
    void jwksController_exposesOnlyPublicKeyWithKidAndAlg() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        RsaKeyProperties rsaProps = new RsaKeyProperties(
                (RSAPrivateKey) keyPair.getPrivate(),
                (RSAPublicKey) keyPair.getPublic(),
                "auth-key-1"
        );
        JwtConfig jwtConfig = new JwtConfig();
        JWKSet jwkSet = jwtConfig.jwkSet(rsaProps);
        JwksController controller = new JwksController(jwkSet);

        Map<String, Object> response = controller.jwks().getBody();
        assertThat(response).isNotNull();
        List<Map<String, Object>> keys = (List<Map<String, Object>>) response.get("keys");

        assertThat(keys).hasSize(1);
        Map<String, Object> key = keys.getFirst();
        assertThat(key).containsEntry("kty", "RSA");
        assertThat(key).containsEntry("kid", "auth-key-1");
        assertThat(key).containsEntry("alg", "RS256");
        assertThat(key).containsEntry("use", "sig");
        assertThat(key).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
    }

    @Test
    void jwtDecoder_validatesAudience() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        RsaKeyProperties rsaProps = new RsaKeyProperties(
                (RSAPrivateKey) keyPair.getPrivate(),
                (RSAPublicKey) keyPair.getPublic(),
                "auth-key-1"
        );
        JwtProperties jwtProps = new JwtProperties("food-delivery-auth", List.of("food-delivery-api"));
        JwtConfig jwtConfig = new JwtConfig();
        JWKSet jwkSet = jwtConfig.jwkSet(rsaProps);
        JwtEncoder encoder = jwtConfig.jwtEncoder(jwkSet);
        AccessTokenRevocationService revocationService = new InMemoryAccessTokenRevocationService();
        JwtDecoder decoder = jwtConfig.jwtDecoder(jwkSet, jwtProps, revocationService);

        Instant now = Instant.now();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId("auth-key-1").build();

        String validToken = encoder.encode(JwtEncoderParameters.from(header, JwtClaimsSet.builder()
                .issuer(jwtProps.issuer())
                .audience(List.of("food-delivery-api"))
                .id(UUID.randomUUID().toString())
                .subject(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build())).getTokenValue();

        String wrongAudToken = encoder.encode(JwtEncoderParameters.from(header, JwtClaimsSet.builder()
                .issuer(jwtProps.issuer())
                .audience(List.of("other-service"))
                .id(UUID.randomUUID().toString())
                .subject(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build())).getTokenValue();

        String missingAudToken = encoder.encode(JwtEncoderParameters.from(header, JwtClaimsSet.builder()
                .issuer(jwtProps.issuer())
                .id(UUID.randomUUID().toString())
                .subject(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build())).getTokenValue();

        assertThat(decoder.decode(validToken).getAudience()).containsExactly("food-delivery-api");
        assertThatThrownBy(() -> decoder.decode(wrongAudToken))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("audience");
        assertThatThrownBy(() -> decoder.decode(missingAudToken))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("audience");
    }

    @Test
    @SuppressWarnings("unchecked")
    void jwkSet_supportsPreviousPublicKeyGraceWindowDuringRotation() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair oldKeyPair = generator.generateKeyPair();
        KeyPair newKeyPair = generator.generateKeyPair();

        JwtConfig jwtConfig = new JwtConfig();
        JwtProperties jwtProps = new JwtProperties("food-delivery-auth", List.of("food-delivery-api"));

        // Sign a token with the OLD key before rotation
        RsaKeyProperties oldRsaProps = new RsaKeyProperties(
                (RSAPrivateKey) oldKeyPair.getPrivate(),
                (RSAPublicKey) oldKeyPair.getPublic(),
                "auth-key-1"
        );
        JwtEncoder oldEncoder = jwtConfig.jwtEncoder(jwtConfig.jwkSet(oldRsaProps));
        Instant now = Instant.now();
        String oldToken = oldEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("auth-key-1").build(),
                JwtClaimsSet.builder()
                        .issuer(jwtProps.issuer())
                        .audience(jwtProps.audiences())
                        .id(UUID.randomUUID().toString())
                        .subject(UUID.randomUUID().toString())
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(60))
                        .build()
        )).getTokenValue();

        // Rotate to NEW key while keeping OLD public key in previousKeys
        RsaKeyProperties rotatedProps = new RsaKeyProperties(
                (RSAPrivateKey) newKeyPair.getPrivate(),
                (RSAPublicKey) newKeyPair.getPublic(),
                "auth-key-2",
                List.of(new RsaKeyProperties.PreviousKey("auth-key-1", (RSAPublicKey) oldKeyPair.getPublic()))
        );
        JWKSet rotatedJwkSet = jwtConfig.jwkSet(rotatedProps);
        JwtEncoder newEncoder = jwtConfig.jwtEncoder(rotatedJwkSet);
        JwtDecoder rotatedDecoder = jwtConfig.jwtDecoder(
                rotatedJwkSet, jwtProps, new InMemoryAccessTokenRevocationService()
        );

        String newToken = newEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("auth-key-2").build(),
                JwtClaimsSet.builder()
                        .issuer(jwtProps.issuer())
                        .audience(jwtProps.audiences())
                        .id(UUID.randomUUID().toString())
                        .subject(UUID.randomUUID().toString())
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(60))
                        .build()
        )).getTokenValue();

        // Both old and new tokens verify cleanly
        assertThat(rotatedDecoder.decode(oldToken).getHeaders()).containsEntry("kid", "auth-key-1");
        assertThat(rotatedDecoder.decode(newToken).getHeaders()).containsEntry("kid", "auth-key-2");

        // JWKS exposes both public keys and no private material
        Map<String, Object> jwks = new JwksController(rotatedJwkSet).jwks().getBody();
        assertThat(jwks).isNotNull();
        List<Map<String, Object>> keys = (List<Map<String, Object>>) jwks.get("keys");
        assertThat(keys).hasSize(2);
        assertThat(keys).allSatisfy(k -> assertThat(k).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi"));
    }

    @Test
    void jwtDecoder_rejectsTokenWithoutJti() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        RsaKeyProperties rsaProps = new RsaKeyProperties(
                (RSAPrivateKey) keyPair.getPrivate(),
                (RSAPublicKey) keyPair.getPublic(),
                "auth-key-1"
        );
        JwtProperties jwtProps = new JwtProperties("food-delivery-auth", List.of("food-delivery-api"));
        JwtConfig jwtConfig = new JwtConfig();
        JWKSet jwkSet = jwtConfig.jwkSet(rsaProps);
        JwtEncoder encoder = jwtConfig.jwtEncoder(jwkSet);
        JwtDecoder decoder = jwtConfig.jwtDecoder(jwkSet, jwtProps, new InMemoryAccessTokenRevocationService());

        Instant now = Instant.now();
        String missingJtiToken = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("auth-key-1").build(),
                JwtClaimsSet.builder()
                        .issuer(jwtProps.issuer())
                        .audience(jwtProps.audiences())
                        .subject(UUID.randomUUID().toString())
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(60))
                        .build()
        )).getTokenValue();

        assertThatThrownBy(() -> decoder.decode(missingJtiToken))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("jti");
    }

    @Test
    void jwkSet_validatesKeypairAndSkipsNullPreviousKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair kp1 = generator.generateKeyPair();
        KeyPair kp2 = generator.generateKeyPair();

        JwtConfig jwtConfig = new JwtConfig();

        RsaKeyProperties mismatched = new RsaKeyProperties(
                (RSAPrivateKey) kp1.getPrivate(),
                (RSAPublicKey) kp2.getPublic(),
                "auth-key-1"
        );
        assertThatThrownBy(() -> jwtConfig.jwkSet(mismatched))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same keypair");

        RsaKeyProperties withNullPrev = new RsaKeyProperties(
                (RSAPrivateKey) kp1.getPrivate(),
                (RSAPublicKey) kp1.getPublic(),
                "auth-key-1",
                java.util.Arrays.asList((RsaKeyProperties.PreviousKey) null)
        );
        assertThat(jwtConfig.jwkSet(withNullPrev).getKeys()).hasSize(1);

        KeyPairGenerator smallGen = KeyPairGenerator.getInstance("RSA");
        smallGen.initialize(1024);
        KeyPair smallKp = smallGen.generateKeyPair();
        RsaKeyProperties weak = new RsaKeyProperties(
                (RSAPrivateKey) smallKp.getPrivate(),
                (RSAPublicKey) smallKp.getPublic(),
                "weak-key"
        );
        assertThatThrownBy(() -> jwtConfig.jwkSet(weak))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2048");
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisAccessTokenRevocationService_setsKeyWithTtlAndChecksExistence() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.hasKey("revoked:jti:jti-1")).thenReturn(true);
        when(redisTemplate.hasKey("revoked:jti:jti-2")).thenReturn(false);

        RedisAccessTokenRevocationService service = new RedisAccessTokenRevocationService(redisTemplate);

        service.revoke("jti-1", Instant.now().plusSeconds(120));
        verify(valueOps).set(eq("revoked:jti:jti-1"), eq("1"), any(Duration.class));

        service.revoke("jti-expired", Instant.now().minusSeconds(5));
        verify(valueOps, never()).set(eq("revoked:jti:jti-expired"), eq("1"), any(Duration.class));

        assertThat(service.isRevoked("jti-1")).isTrue();
        assertThat(service.isRevoked("jti-2")).isFalse();
        assertThat(service.isRevoked(null)).isFalse();
        assertThat(service.isRevoked(" ")).isFalse();
    }
}
