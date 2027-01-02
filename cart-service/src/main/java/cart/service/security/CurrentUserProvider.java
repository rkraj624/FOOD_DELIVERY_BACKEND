package cart.service.security;

import cart.service.config.AppProperties;
import cart.service.exception.ForbiddenOperationException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CurrentUserProvider {

    private final AppProperties appProperties;

    public UUID getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new ForbiddenOperationException("Authenticated JWT principal is required");
        }
        String claimName = appProperties.getSecurity().getJwt().getUserIdClaim();
        String userId = jwt.getClaimAsString(claimName);
        if (!StringUtils.hasText(userId)) {
            userId = jwt.getSubject();
        }
        if (!StringUtils.hasText(userId)) {
            throw new ForbiddenOperationException("JWT does not contain a valid user identifier");
        }
        try {
            return UUID.fromString(userId.trim());
        } catch (IllegalArgumentException ex) {
            throw new ForbiddenOperationException("JWT user identifier is not a valid UUID");
        }
    }
}
