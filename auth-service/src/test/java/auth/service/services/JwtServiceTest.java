package auth.service.services;

import auth.service.config.JwtProperties;
import auth.service.config.RsaKeyProperties;
import auth.service.security.JwtClaims;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtServiceTest {

    @Test
    void generateToken_setsStandardKidAudienceAndExplicitUserIdClaims() {
        JwtEncoder jwtEncoder = mock(JwtEncoder.class);
        Jwt encodedJwt = Jwt.withTokenValue("encoded-token")
                .header("alg", "RS256")
                .claim("sub", "placeholder")
                .build();
        when(jwtEncoder.encode(any(JwtEncoderParameters.class))).thenReturn(encodedJwt);

        RsaKeyProperties rsaKeyProperties = new RsaKeyProperties(null, null, "auth-key-1");
        JwtProperties jwtProperties = new JwtProperties("food-delivery-auth", List.of("food-delivery-api"));
        JwtService jwtService = new JwtService(jwtEncoder, rsaKeyProperties, jwtProperties);

        UUID userId = UUID.randomUUID();
        List<String> roles = List.of("CUSTOMER");

        String token = jwtService.generateToken(userId, "alice@example.com", roles);

        assertThat(token).isEqualTo("encoded-token");

        ArgumentCaptor<JwtEncoderParameters> captor = ArgumentCaptor.forClass(JwtEncoderParameters.class);
        verify(jwtEncoder).encode(captor.capture());

        JwsHeader header = captor.getValue().getJwsHeader();
        assertThat(header.getKeyId()).isEqualTo("auth-key-1");
        assertThat(header.getAlgorithm().getName()).isEqualTo("RS256");

        JwtClaimsSet claims = captor.getValue().getClaims();
        assertThat(claims.getClaimAsString("iss")).isEqualTo(JwtClaims.ISSUER);
        assertThat(claims.getAudience()).containsExactly("food-delivery-api");
        assertThat(claims.getId()).isNotBlank().isNotEqualTo(userId.toString());
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.getClaimAsString(JwtClaims.USER_ID)).isEqualTo(userId.toString());
        assertThat(claims.getClaimAsString(JwtClaims.EMAIL)).isEqualTo("alice@example.com");
        assertThat(claims.getClaimAsStringList(JwtClaims.ROLES)).containsExactly("CUSTOMER");
        assertThat(claims.getExpiresAt()).isEqualTo(claims.getIssuedAt().plusSeconds(900L));
    }

    @Test
    void extractUserId_readsMatchingUserIdFallsBackToSubjectAndRejectsMismatch() {
        UUID matchingId = UUID.randomUUID();
        UUID subjectId = UUID.randomUUID();

        Jwt withMatchingUserId = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(matchingId.toString())
                .claim(JwtClaims.USER_ID, matchingId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        assertThat(JwtClaims.extractUserId(withMatchingUserId)).isEqualTo(matchingId);

        Jwt withSubjectOnly = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(subjectId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        assertThat(JwtClaims.extractUserId(withSubjectOnly)).isEqualTo(subjectId);

        Jwt mismatched = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(subjectId.toString())
                .claim(JwtClaims.USER_ID, matchingId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> JwtClaims.extractUserId(mismatched))
                .isInstanceOf(auth.service.exceptions.InvalidTokenException.class);
    }
}
