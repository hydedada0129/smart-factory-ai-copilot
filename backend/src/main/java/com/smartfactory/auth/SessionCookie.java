/*
 * Responsibility: the only place that reads or writes the session cookie. HttpOnly hides it from scripts;
 * the __Host- prefix makes browsers insist on Secure, Path=/ and no Domain.
 */
package com.smartfactory.auth;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

import com.smartfactory.auth.SessionTokens.IssuedToken;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

final class SessionCookie {

    static final String NAME = "__Host-session";

    private SessionCookie() {
    }

    static Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies == null ? Optional.empty()
                : Arrays.stream(cookies).filter(c -> NAME.equals(c.getName())).map(Cookie::getValue).findFirst();
    }

    static void write(HttpServletResponse response, IssuedToken token) {
        add(response, token.value(), token.lifetime());
    }

    static void remove(HttpServletResponse response) {
        add(response, "", Duration.ZERO);
    }

    private static void add(HttpServletResponse response, String value, Duration maxAge) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(NAME, value)
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(maxAge).build().toString());
    }
}
