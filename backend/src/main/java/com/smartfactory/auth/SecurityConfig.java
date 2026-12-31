/*
 * Responsibility: who may call which endpoint, plus CSRF protection and security headers.
 * Anything not listed here is refused, so a new endpoint is closed until someone decides who may use it.
 */
package com.smartfactory.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

@Configuration
public class SecurityConfig {

    static final String CSRF_COOKIE = "__Host-XSRF-TOKEN";
    static final String CSRF_HEADER = "X-XSRF-TOKEN";

    private static final String[] EVERY_ROLE = {Role.VIEWER.name(), Role.ENGINEER.name(), Role.ADMIN.name()};

    @Bean
    SecurityFilterChain security(HttpSecurity http, SessionTokens tokens, AuthService auth, SecurityErrorWriter errors)
            throws Exception {
        return http
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(HttpMethod.GET, "/api/health", "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/equipment", "/api/equipment/*/status-history",
                                "/api/equipment/*/measurements", "/api/alarms", "/api/dashboard/alarm-pareto",
                                "/api/dashboard/yield-trend", "/api/lots", "/api/lots/*/trace")
                        .hasAnyRole(EVERY_ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/ai/query").hasAnyRole(EVERY_ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/rag/ask").hasAnyRole(EVERY_ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/rag/documents").hasRole(Role.ADMIN.name())
                        .requestMatchers(HttpMethod.GET, "/api/ai/queries").hasAnyRole(EVERY_ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/alarms/*/acknowledge", "/api/alarms/*/clear")
                        .hasAnyRole(Role.ENGINEER.name(), Role.ADMIN.name())
                        .requestMatchers(HttpMethod.POST, "/api/imports")
                        .hasAnyRole(Role.ENGINEER.name(), Role.ADMIN.name())
                        .requestMatchers(HttpMethod.GET, "/api/imports", "/api/imports/*")
                        .hasAnyRole(Role.ENGINEER.name(), Role.ADMIN.name())
                        .requestMatchers(HttpMethod.GET, "/api/audit-logs").hasRole(Role.ADMIN.name())
                        .anyRequest().denyAll())
                .addFilterBefore(new SessionCookieFilter(tokens, auth), AnonymousAuthenticationFilter.class)
                .csrf(csrf -> csrf.csrfTokenRepository(csrfCookie()).csrfTokenRequestHandler(csrfHeader()))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /** Readable by our own page (not HttpOnly) so it can copy the value into the request header. */
    private static CookieCsrfTokenRepository csrfCookie() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(CSRF_COOKIE);
        repository.setHeaderName(CSRF_HEADER);
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Strict"));
        return repository;
    }

    /** Expects the plain cookie value in the header, and sets the cookie on the first request. */
    private static CsrfTokenRequestAttributeHandler csrfHeader() {
        CsrfTokenRequestAttributeHandler handler = new CsrfTokenRequestAttributeHandler();
        handler.setCsrfRequestAttributeName(null);
        return handler;
    }
}
