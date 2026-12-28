/*
 * Responsibility: turns a valid session cookie into the logged-in user on every request, and extends the
 * session while the user is active. Checks the account each time, so logout and role changes work at once.
 */
package com.smartfactory.auth;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.smartfactory.auth.SessionTokens.Session;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Created in SecurityConfig rather than as a bean, so it only ever runs inside the security chain. */
class SessionCookieFilter extends OncePerRequestFilter {

    private final SessionTokens tokens;
    private final AuthService auth;

    SessionCookieFilter(SessionTokens tokens, AuthService auth) {
        this.tokens = tokens;
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SessionCookie.read(request).flatMap(tokens::verify)
                .ifPresent(session -> auth.userOf(session).ifPresent(user -> accept(user, session, request, response)));
        chain.doFilter(request, response);
    }

    private void accept(CurrentUser user, Session session, HttpServletRequest request, HttpServletResponse response) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
        // Login and logout set the cookie themselves.
        if (!request.getRequestURI().startsWith("/api/auth/log")) {
            tokens.renew(session).ifPresent(token -> SessionCookie.write(response, token));
        }
    }
}
