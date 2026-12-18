package com.tixrush.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Who may read /actuator/prometheus (all the numbers for the monitoring dashboard).
 *
 * Prometheus and Grafana Cloud can't log in like a person, so they send a fixed password, METRICS_TOKEN:
 *   Authorization: Bearer <token>           (Prometheus' "authorization" setting)
 *   Authorization: Basic <any user>:<token> (Grafana Cloud's "Metrics Endpoint" with basic auth)
 * No METRICS_TOKEN set = closed to everyone. Everything else under /actuator stays ADMIN-only (SecurityConfig).
 *
 * This is its own small filter chain, checked BEFORE the main one (@Order(1)), and only for this one path.
 */
@Configuration
public class MetricsSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain metricsFilterChain(HttpSecurity http,
                                                  @Value("${tixrush.metrics.token:}") String token) throws Exception {
        byte[] expected = token.getBytes(StandardCharsets.UTF_8);
        http
                .securityMatcher("/actuator/prometheus")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().access((authentication, context) ->
                        new AuthorizationDecision(expected.length > 0 && matches(context.getRequest(), expected))))
                // A wrong or missing token gets a plain 401.
                .exceptionHandling(e -> e.authenticationEntryPoint((request, response, ex) -> {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                    response.sendError(401);
                }));
        return http.build();
    }

    /** Does the request carry the token? Compared in constant time, so timing doesn't give it away. */
    static boolean matches(HttpServletRequest request, byte[] expected) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null) {
            return false;
        }
        String given = null;
        if (header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            given = header.substring(7).trim();
        } else if (header.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String pair = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
                int colon = pair.indexOf(':');
                given = colon < 0 ? null : pair.substring(colon + 1);
            } catch (IllegalArgumentException notBase64) {
                return false;
            }
        }
        return given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), expected);
    }
}
