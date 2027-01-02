package api.gateway.service;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class GatewayRequestFilter extends OncePerRequestFilter {

    static final String USER_ID_HEADER = "X-User-Id";
    static final String USER_ROLES_HEADER = "X-User-Roles";
    static final String REQUEST_ID_HEADER = "X-Request-Id";

    private final int limit;
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private long currentMinute;

    public GatewayRequestFilter(int limit) {
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        JwtAuthenticationToken jwt = auth instanceof JwtAuthenticationToken token ? token : null;

        String rateLimitKey = jwt != null ? "user:" + resolveUserId(jwt) : "ip:" + request.getRemoteAddr();
        if (!allow(rateLimitKey)) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            return;
        }

        String requestId = request.getHeader(REQUEST_ID_HEADER);
        if (requestId == null || requestId.isBlank() || requestId.length() > 64 || !requestId.matches("[A-Za-z0-9._-]+")) {
            requestId = UUID.randomUUID().toString();
        }
        response.setHeader(REQUEST_ID_HEADER, requestId);

        Map<String, String> injected = new HashMap<>();
        injected.put(REQUEST_ID_HEADER, requestId);
        if (jwt != null) {
            injected.put(USER_ID_HEADER, resolveUserId(jwt));
            List<String> roles = jwt.getToken().getClaimAsStringList("roles");
            if (roles != null && !roles.isEmpty()) {
                injected.put(USER_ROLES_HEADER, String.join(",", roles));
            }
        }
        chain.doFilter(withTrustedHeaders(request, injected), response);
    }

    private String resolveUserId(JwtAuthenticationToken jwt) {
        String userId = jwt.getToken().getClaimAsString("userId");
        return (userId != null && !userId.isBlank()) ? userId : jwt.getName();
    }

    private synchronized boolean allow(String key) {
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != currentMinute) {
            counts.clear();
            currentMinute = minute;
        }
        return counts.merge(key, 1, Integer::sum) <= limit;
    }

    private HttpServletRequest withTrustedHeaders(HttpServletRequest request, Map<String, String> injected) {
        return new HttpServletRequestWrapper(request) {
            @Override
            public String getHeader(String name) {
                return isManaged(name) ? find(name) : super.getHeader(name);
            }

            @Override
            public Enumeration<String> getHeaders(String name) {
                if (!isManaged(name)) {
                    return super.getHeaders(name);
                }
                String value = find(name);
                return Collections.enumeration(value == null ? List.of() : List.of(value));
            }

            @Override
            public Enumeration<String> getHeaderNames() {
                List<String> names = new ArrayList<>(Collections.list(super.getHeaderNames()));
                names.removeIf(this::isManaged);
                names.addAll(injected.keySet());
                return Collections.enumeration(names);
            }

            private boolean isManaged(String name) {
                return USER_ID_HEADER.equalsIgnoreCase(name)
                        || USER_ROLES_HEADER.equalsIgnoreCase(name)
                        || REQUEST_ID_HEADER.equalsIgnoreCase(name);
            }

            private String find(String name) {
                return injected.entrySet().stream()
                        .filter(e -> e.getKey().equalsIgnoreCase(name))
                        .map(Map.Entry::getValue)
                        .findFirst()
                        .orElse(null);
            }
        };
    }
}
