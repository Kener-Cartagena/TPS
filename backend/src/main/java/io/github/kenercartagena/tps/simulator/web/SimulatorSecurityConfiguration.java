package io.github.kenercartagena.tps.simulator.web;

import io.github.kenercartagena.tps.simulator.application.SimulatorProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Security of the simulated provider: its own filter chain for {@code /simulator/**},
 * checked before the TPS API chain, with an API key ({@value #API_KEY_HEADER}) instead of a
 * user's token, as a real provider would ask TPS (a system, not a person) to authenticate.
 * A missing or wrong key is {@code 401}. The key is compared in constant time, so the
 * response time does not reveal how much of it was right.
 */
@Configuration(proxyBeanMethods = false)
class SimulatorSecurityConfiguration {

    static final String API_KEY_HEADER = "X-Api-Key";

    @Bean
    @Order(1)
    SecurityFilterChain simulatorSecurityFilterChain(HttpSecurity http, SimulatorProperties properties) {
        http
                .securityMatcher(SimulatorController.BASE_PATH + "/**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new ApiKeyFilter(Objects.requireNonNull(properties.apiKey())),
                        AuthorizationFilter.class)
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((request, response, ex) -> {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("""
                            {"code":"INVALID_API_KEY","message":"A valid X-Api-Key header is required."}""");
                }));
        return http.build();
    }

    /** Authenticates the caller when it presents the right API key. Not a bean: only this chain uses it. */
    static final class ApiKeyFilter extends OncePerRequestFilter {

        private final byte[] apiKey;
        private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

        ApiKeyFilter(String apiKey) {
            this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain chain) throws ServletException, IOException {
            String presented = request.getHeader(API_KEY_HEADER);
            if (presented != null && MessageDigest.isEqual(apiKey, presented.getBytes(StandardCharsets.UTF_8))) {
                SecurityContext context = contexts.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "payment-provider-client", null, List.of()));
                contexts.setContext(context);
            }
            chain.doFilter(request, response);
        }
    }
}
