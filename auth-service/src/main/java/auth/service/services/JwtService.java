package auth.service.services;

import auth.service.config.JwtProperties;
import auth.service.config.RsaKeyProperties;
import auth.service.security.JwtClaims;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

@Service
public class JwtService {
    private final JwtEncoder jwtEncoder;
    private final RsaKeyProperties rsaKeyProperties;
    private final JwtProperties jwtProperties;

    public JwtService(
            JwtEncoder jwtEncoder,
            RsaKeyProperties rsaKeyProperties,
            JwtProperties jwtProperties
    ) {
        this.jwtEncoder = jwtEncoder;
        this.rsaKeyProperties = rsaKeyProperties;
        this.jwtProperties = jwtProperties;
    }

    public String generateToken(UUID userId, String email, Collection<String> roles) {
        Instant now = Instant.now();
        long expirySeconds = jwtProperties.accessTokenExpirySeconds();

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwtProperties.issuer())
                .audience(jwtProperties.audiences())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(expirySeconds))
                .subject(userId.toString())
                .claim(JwtClaims.USER_ID, userId.toString())
                .claim(JwtClaims.EMAIL, email)
                .claim(JwtClaims.ROLES, roles)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(rsaKeyProperties.keyId())
                .build();

        Jwt encode = jwtEncoder.encode(JwtEncoderParameters.from(header, claims));
        return encode.getTokenValue();
    }

    public long getAccessTokenExpirySeconds() {
        return jwtProperties.accessTokenExpirySeconds();
    }
}
