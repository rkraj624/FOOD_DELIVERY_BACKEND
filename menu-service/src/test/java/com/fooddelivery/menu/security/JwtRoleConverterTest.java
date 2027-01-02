package com.fooddelivery.menu.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class JwtRoleConverterTest {

    private final JwtRoleConverter converter = new JwtRoleConverter("roles");

    @Test
    void convertsListRolesToPrefixedAuthorities() {
        Jwt jwt = buildJwt(List.of("restaurant_owner", "ROLE_CUSTOMER", "ADMIN"));
        Collection<GrantedAuthority> authorities = converter.convert(jwt);
        Set<String> names = authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("ROLE_RESTAURANT_OWNER", "ROLE_CUSTOMER", "ROLE_ADMIN");
    }

    @Test
    void convertsCommaSeparatedStringRoles() {
        Jwt jwt = buildJwt("customer, restaurant_owner");
        Collection<GrantedAuthority> authorities = converter.convert(jwt);
        Set<String> names = authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("ROLE_CUSTOMER", "ROLE_RESTAURANT_OWNER");
    }

    @Test
    void returnsEmptyWhenClaimMissing() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("user")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        assertThat(converter.convert(jwt)).isEmpty();
    }

    private Jwt buildJwt(Object roles) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claim("roles", roles)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }
}
