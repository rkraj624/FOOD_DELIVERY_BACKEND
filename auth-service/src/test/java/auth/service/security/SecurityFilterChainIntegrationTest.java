package auth.service.security;

import auth.service.config.JwtConfig;
import auth.service.config.JwtProperties;
import auth.service.config.RateLimitProperties;
import auth.service.config.RsaKeyProperties;
import auth.service.config.SecurityConfig;
import auth.service.controllers.AuthController;
import auth.service.controllers.JwksController;
import auth.service.dto.UserResponse;
import auth.service.services.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, JwksController.class})
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        SecurityErrorResponseWriter.class,
        AuthRateLimitFilter.class,
        InMemoryAccessTokenRevocationService.class,
        SecurityFilterChainIntegrationTest.TestConfig.class
})
class SecurityFilterChainIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private AccessTokenRevocationService revocationService;

    @MockitoBean
    private AuthService authService;

    @Test
    void jwksEndpoint_isPublicAndReturnsOnlyPublicKey() throws Exception {
        mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=300, public"))
                .andExpect(jsonPath("$.keys[0].kid").value("test-key-1"))
                .andExpect(jsonPath("$.keys[0].alg").value("RS256"))
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }

    @Test
    void exceptionHandler_mapsMethodNotAllowedAndValidationBounds() throws Exception {
        mockMvc.perform(get("/v1/auth/login"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405));

        String multiByteOver72 = "é".repeat(40); // 40 chars, 80 UTF-8 bytes
        mockMvc.perform(post("/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Alice\",\"email\":\"alice@example.com\",\"password\":\"" + multiByteOver72 + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.password").exists());

        String oversizedRefresh = "a".repeat(300);
        mockMvc.perform(post("/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + oversizedRefresh + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.refreshToken").exists());
    }

    @Test
    void meEndpoint_rejectsMissingRevokedAndWrongAudienceTokensAndAcceptsValidToken() throws Exception {
        UUID userId = UUID.randomUUID();
        when(authService.getCurrentUser(any(Jwt.class))).thenReturn(
                UserResponse.builder()
                        .id(userId)
                        .name("Alice")
                        .email("alice@example.com")
                        .roles(Set.of("CUSTOMER"))
                        .build()
        );

        // Missing token -> 401 JSON
        mockMvc.perform(get("/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Valid token -> 200 OK
        String validToken = mintToken(userId, "jti-valid", List.of("food-delivery-api"));
        mockMvc.perform(get("/v1/auth/me").header("Authorization", "Bearer " + validToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()));

        // Revoked token -> 401 JSON
        String revokedToken = mintToken(userId, "jti-revoked", List.of("food-delivery-api"));
        revocationService.revoke("jti-revoked", Instant.now().plusSeconds(300));
        mockMvc.perform(get("/v1/auth/me").header("Authorization", "Bearer " + revokedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Wrong audience -> 401 JSON
        String wrongAudToken = mintToken(userId, "jti-wrong-aud", List.of("unrelated-service"));
        mockMvc.perform(get("/v1/auth/me").header("Authorization", "Bearer " + wrongAudToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    private String mintToken(UUID userId, String jti, List<String> audience) {
        Instant now = Instant.now();
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("test-key-1").build(),
                JwtClaimsSet.builder()
                        .issuer("food-delivery-auth")
                        .audience(audience)
                        .id(jti)
                        .subject(userId.toString())
                        .claim(JwtClaims.USER_ID, userId.toString())
                        .claim(JwtClaims.EMAIL, "alice@example.com")
                        .claim(JwtClaims.ROLES, List.of("CUSTOMER"))
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(300))
                        .build()
        )).getTokenValue();
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        RsaKeyProperties rsaKeyProperties() throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair kp = generator.generateKeyPair();
            return new RsaKeyProperties(
                    (RSAPrivateKey) kp.getPrivate(),
                    (RSAPublicKey) kp.getPublic(),
                    "test-key-1"
            );
        }

        @Bean
        JwtProperties jwtProperties() {
            return new JwtProperties("food-delivery-auth", List.of("food-delivery-api"));
        }

        @Bean
        RateLimitProperties rateLimitProperties() {
            return new RateLimitProperties(true, 60, 10, 5, 20, 5, 15);
        }
    }
}
