package io.github.kenercartagena.tps.identity.security;

import io.github.kenercartagena.tps.shared.web.RequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Adds the id of the authenticated user to the logging context ({@code userId} in the MDC)
 * for the rest of the request, next to its request id: every log line of the request then
 * says who made it. Runs right after the access token is verified; anonymous requests get
 * no user id.
 *
 * <p>Not a bean: a {@code @Component} filter would also be registered for every request,
 * outside the security chain, before any user is known.
 */
final class UserIdLoggingFilter extends OncePerRequestFilter {

    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        Authentication authentication = contexts.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        MDC.put(RequestContext.USER_ID, token.getToken().getSubject());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(RequestContext.USER_ID);
        }
    }
}
