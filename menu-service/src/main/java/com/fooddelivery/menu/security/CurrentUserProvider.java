package com.fooddelivery.menu.security;

import com.fooddelivery.menu.config.AppProperties;
import com.fooddelivery.menu.exception.ForbiddenOperationException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CurrentUserProvider {

    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_RESTAURANT_OWNER = "ROLE_RESTAURANT_OWNER";

    private final AppProperties appProperties;

    public boolean isAuthenticated() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }

    public boolean isAdmin() {
        return hasAuthority(ROLE_ADMIN);
    }

    public boolean isRestaurantOwner() {
        return hasAuthority(ROLE_RESTAURANT_OWNER);
    }

    public Optional<UUID> getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwtAuth)) {
            return Optional.empty();
        }
        return extractUserId(jwtAuth.getToken());
    }

    public UUID requireCurrentUserId() {
        return getCurrentUserId()
                .orElseThrow(() -> new ForbiddenOperationException("Authenticated token is missing a valid user ID claim"));
    }

    public Optional<String> getCurrentUserEmail() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwtAuth)) {
            return Optional.empty();
        }
        String claimName = appProperties.getSecurity().getJwt().getEmailClaim();
        String email = jwtAuth.getToken().getClaimAsString(claimName);
        return (email == null || email.isBlank()) ? Optional.empty() : Optional.of(email.trim());
    }

    public Optional<String> getCurrentBearerToken() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return Optional.ofNullable(jwtAuth.getToken().getTokenValue());
        }
        return Optional.empty();
    }

    private boolean hasAuthority(String authority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority grantedAuthority : auth.getAuthorities()) {
            if (authority.equals(grantedAuthority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private Optional<UUID> extractUserId(Jwt jwt) {
        String claimName = appProperties.getSecurity().getJwt().getUserIdClaim();
        String userId = jwt.getClaimAsString(claimName);
        if (userId == null || userId.isBlank()) {
            userId = jwt.getSubject();
        }
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(userId.trim()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
