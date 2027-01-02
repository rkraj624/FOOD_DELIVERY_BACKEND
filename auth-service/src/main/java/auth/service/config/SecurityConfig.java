package auth.service.config;

import auth.service.security.AuthRateLimitFilter;
import auth.service.security.RestAccessDeniedHandler;
import auth.service.security.RestAuthenticationEntryPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private final JwtAuthenticationConverter jwtAuthenticationConverter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final AuthRateLimitFilter authRateLimitFilter;

    @Value("${springdoc.api-docs.enabled:true}")
    private boolean swaggerEnabled = true;

    public SecurityConfig(
            JwtAuthenticationConverter jwtAuthenticationConverter,
            RestAuthenticationEntryPoint authenticationEntryPoint,
            RestAccessDeniedHandler accessDeniedHandler,
            AuthRateLimitFilter authRateLimitFilter
    ) {
        this.jwtAuthenticationConverter = jwtAuthenticationConverter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
        this.authRateLimitFilter = authRateLimitFilter;
    }

    /**
     * Prevents Spring Boot from auto-registering the filter a second time outside
     * the Spring Security filter chain.
     */
    @Bean
    public FilterRegistrationBean<AuthRateLimitFilter> authRateLimitFilterRegistration(
            AuthRateLimitFilter filter
    ) {
        FilterRegistrationBean<AuthRateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                // Disable CSRF for stateless Bearer-token REST APIs
                .csrf(AbstractHttpConfigurer::disable)

                // No HTTP sessions; JWT-based authentication
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )

                // Rate limit public auth endpoints before authentication filters run
                .addFilterBefore(authRateLimitFilter, BearerTokenAuthenticationFilter.class)

                // Configure endpoint permissions
                .authorizeHttpRequests(auth -> auth

                        // Public endpoints
                        .requestMatchers(
                                "/v1/auth/register",
                                "/v1/auth/login",
                                "/v1/auth/refresh",
                                "/.well-known/jwks.json"
                        ).permitAll()

                        // Swagger UI / OpenAPI spec (enabled only when springdoc.api-docs.enabled=true)
                        .requestMatchers(request -> swaggerEnabled && (
                                request.getServletPath().startsWith("/swagger-ui/")
                                        || "/swagger-ui.html".equals(request.getServletPath())
                                        || request.getServletPath().startsWith("/v3/api-docs")
                        )).permitAll()

                        // Role-based access control
                        .requestMatchers("/v1/auth/admin/**").hasRole("ADMIN")

                        // All other endpoints require authentication
                        .anyRequest().authenticated()

                )

                // Consistent JSON ErrorResponse for filter-chain 401/403 errors
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )

                // Enable JWT validation (including revocation check in JwtConfig.jwtDecoder)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                );

        return http.build();
    }
}
