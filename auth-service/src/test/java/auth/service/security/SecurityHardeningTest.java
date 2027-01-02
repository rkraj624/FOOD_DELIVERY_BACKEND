package auth.service.security;

import auth.service.config.RateLimitProperties;
import auth.service.dto.AuthResponse;
import auth.service.dto.LoginRequest;
import auth.service.dto.RefreshTokenRequest;
import auth.service.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityHardeningTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SecurityErrorResponseWriter errorWriter = new SecurityErrorResponseWriter(objectMapper);

    @Test
    void accessTokenRevocationService_revokesAndEvictsExpiredTokens() {
        InMemoryAccessTokenRevocationService service = new InMemoryAccessTokenRevocationService();

        assertThat(service.isRevoked("jti-active")).isFalse();
        service.revoke("jti-active", Instant.now().plusSeconds(60));
        assertThat(service.isRevoked("jti-active")).isTrue();

        service.revoke("jti-expired", Instant.now().minusSeconds(1));
        assertThat(service.isRevoked("jti-expired")).isFalse();
    }

    @Test
    void loginAttemptService_locksAfterThresholdAndResetsOnSuccess() {
        RateLimitProperties props = new RateLimitProperties(true, 60, 10, 5, 20, 3, 15);
        LoginAttemptService service = new LoginAttemptService(props);

        service.recordFailure("bob@example.com");
        service.recordFailure("bob@example.com");
        assertThat(service.isLocked("bob@example.com")).isFalse();

        service.recordFailure("bob@example.com");
        assertThat(service.isLocked("bob@example.com")).isTrue();

        service.recordSuccess("bob@example.com");
        assertThat(service.isLocked("bob@example.com")).isFalse();
    }

    @Test
    void authRateLimitFilter_returns429JsonWhenLimitExceededAndSkipsMeEndpoint() throws Exception {
        RateLimitProperties props = new RateLimitProperties(true, 60, 2, 5, 20, 5, 15);
        AuthRateLimitFilter filter = new AuthRateLimitFilter(props, errorWriter);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1/auth/login");
            req.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/v1/auth/login");
        blockedReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());

        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isNotBlank();
        assertThat(blockedRes.getContentType()).isEqualTo("application/json");
        assertThat(blockedRes.getContentAsString()).contains("\"status\":429", "\"path\":\"/v1/auth/login\"");

        // GET /v1/auth/me is not rate-limited by this filter
        MockHttpServletRequest meReq = new MockHttpServletRequest("GET", "/v1/auth/me");
        meReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse meRes = new MockHttpServletResponse();
        filter.doFilter(meReq, meRes, new MockFilterChain());
        assertThat(meRes.getStatus()).isEqualTo(200);
    }

    @Test
    void restAuthenticationEntryPoint_writes401ErrorResponseJson() throws Exception {
        RestAuthenticationEntryPoint entryPoint = new RestAuthenticationEntryPoint(errorWriter);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/auth/me");
        MockHttpServletResponse res = new MockHttpServletResponse();

        entryPoint.commence(req, res, new BadCredentialsException("Invalid JWT"));

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getHeader("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
        assertThat(res.getContentType()).isEqualTo("application/json");
        assertThat(res.getContentAsString())
                .contains("\"status\":401", "Invalid or expired access token", "\"path\":\"/v1/auth/me\"")
                .doesNotContain("Invalid JWT");
    }

    @Test
    void authRateLimitFilter_readsRightmostClientIpAndRejectsInvalidHeader() throws Exception {
        RateLimitProperties props = new RateLimitProperties(true, "in-memory", true, 1, 60, 1, 5, 20, 5, 15);
        AuthRateLimitFilter filter = new AuthRateLimitFilter(props, errorWriter);

        // Spoofed leftmost IP changes, real proxy-appended rightmost IP stays the same -> 2nd request blocked
        MockHttpServletRequest r1 = new MockHttpServletRequest("POST", "/v1/auth/login");
        r1.setRemoteAddr("10.0.0.2");
        r1.addHeader("X-Forwarded-For", "1.2.3.4, 198.51.100.7");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(r1, res1, new MockFilterChain());
        assertThat(res1.getStatus()).isEqualTo(200);

        MockHttpServletRequest r2 = new MockHttpServletRequest("POST", "/v1/auth/login");
        r2.setRemoteAddr("10.0.0.2");
        r2.addHeader("X-Forwarded-For", "5.6.7.8, 198.51.100.7");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(r2, res2, new MockFilterChain());
        assertThat(res2.getStatus()).isEqualTo(429);

        // Invalid X-Forwarded-For literal falls back to remoteAddr
        MockHttpServletRequest invalidHeader = new MockHttpServletRequest("POST", "/v1/auth/login");
        invalidHeader.setRemoteAddr("10.0.0.3");
        invalidHeader.addHeader("X-Forwarded-For", "not-an-ip-$$$");
        MockHttpServletResponse invalidRes = new MockHttpServletResponse();
        filter.doFilter(invalidHeader, invalidRes, new MockFilterChain());
        assertThat(invalidRes.getStatus()).isEqualTo(200);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisRateLimitAndLockout_useAtomicScriptAndSelfHealMissingTtl() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        RateLimitProperties props = new RateLimitProperties(true, "redis", false, 1, 60, 1, 5, 20, 2, 15);
        AuthRateLimitFilter filter = new AuthRateLimitFilter(props, errorWriter, redisTemplate);

        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("ratelimit:/v1/auth/login:10.0.0.5")), eq("60")))
                .thenReturn(2L);
        when(redisTemplate.getExpire("ratelimit:/v1/auth/login:10.0.0.5")).thenReturn(-1L);

        assertThatCode(() -> {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1/auth/login");
            req.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(429);
            assertThat(res.getHeader("Retry-After")).isEqualTo("60");
        });
        verify(redisTemplate).expire("ratelimit:/v1/auth/login:10.0.0.5", Duration.ofSeconds(60));

        LoginAttemptService attemptService = new LoginAttemptService(props, redisTemplate);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("login:fail:alice@example.com")), eq("900")))
                .thenReturn(2L);
        attemptService.recordFailure("alice@example.com");
        verify(valueOps).set("login:lock:alice@example.com", "1", Duration.ofMinutes(15));
        verify(redisTemplate).delete("login:fail:alice@example.com");
    }

    @Test
    void rateLimitProperties_rejectsUnknownStoreAndNonPositiveValues() {
        assertThatThrownBy(() -> new RateLimitProperties(true, "rediss", false, 1, 60, 10, 5, 20, 5, 15))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("store");

        assertThatThrownBy(() -> new RateLimitProperties(true, "in-memory", false, 0, 60, 10, 5, 20, 5, 15))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("trusted-proxy-hops");
    }

    @Test
    void sensitiveDtos_excludeSecretsFromToString() {
        assertThat(LoginRequest.builder().email("a@b.com").password("top-secret").build().toString())
                .doesNotContain("top-secret");
        assertThat(RegisterRequest.builder().name("A").email("a@b.com").password("top-secret").build().toString())
                .doesNotContain("top-secret");
        assertThat(RefreshTokenRequest.builder().refreshToken("refresh-secret").build().toString())
                .doesNotContain("refresh-secret");
        assertThat(AuthResponse.builder().accessToken("jwt-secret").refreshToken("refresh-secret").build().toString())
                .doesNotContain("jwt-secret")
                .doesNotContain("refresh-secret");
    }

    private void assertThatCode(ThrowingRunnable action) {
        try {
            action.run();
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    void restAccessDeniedHandler_writes403ErrorResponseJson() throws Exception {
        RestAccessDeniedHandler handler = new RestAccessDeniedHandler(errorWriter);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/auth/admin/users");
        MockHttpServletResponse res = new MockHttpServletResponse();

        handler.handle(req, res, new AccessDeniedException("Denied"));

        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentType()).isEqualTo("application/json");
        assertThat(res.getContentAsString()).contains("\"status\":403", "insufficient permissions", "\"path\":\"/v1/auth/admin/users\"");
    }

    @Test
    void authRateLimitFilter_ignoresSpoofedForwardedForWhenNotTrusted() throws Exception {
        RateLimitProperties props = new RateLimitProperties(true, "in-memory", false, 60, 1, 5, 20, 5, 15);
        AuthRateLimitFilter filter = new AuthRateLimitFilter(props, errorWriter);

        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/v1/auth/login");
        first.setRemoteAddr("10.0.0.9");
        first.addHeader("X-Forwarded-For", "1.1.1.1");
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        filter.doFilter(first, firstRes, new MockFilterChain());
        assertThat(firstRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest spoofed = new MockHttpServletRequest("POST", "/v1/auth/login");
        spoofed.setRemoteAddr("10.0.0.9");
        spoofed.addHeader("X-Forwarded-For", "2.2.2.2");
        MockHttpServletResponse spoofedRes = new MockHttpServletResponse();
        filter.doFilter(spoofed, spoofedRes, new MockFilterChain());
        assertThat(spoofedRes.getStatus()).isEqualTo(429);
    }
}
