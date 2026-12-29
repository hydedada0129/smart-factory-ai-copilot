/*
 * Responsibility: /api/auth endpoints. The session token only ever travels in the cookie, never in a body.
 */
package com.smartfactory.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.smartfactory.auth.AuthService.LoginResult;
import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.error.ApiException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final int MAX_USERNAME_LENGTH = 64;

    public record LoginRequest(String username, String password) {

        @Override
        public String toString() {
            return "LoginRequest[username=" + username + "]";
        }
    }

    /** {@code timeZone} is the factory's, so the web page shows times and days the way reports count them. */
    public record UserView(String username, String displayName, Role role, String timeZone) {
    }

    private final AuthService service;
    private final FactoryCalendar calendar;

    public AuthController(AuthService service, FactoryCalendar calendar) {
        this.service = service;
        this.calendar = calendar;
    }

    /** The CSRF cookie itself is added by the security filter chain. */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf() {
    }

    @PostMapping("/login")
    public UserView login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        if (body.username() == null || body.username().isBlank() || body.username().length() > MAX_USERNAME_LENGTH
                || body.username().indexOf('\0') >= 0   // PostgreSQL cannot store or compare this character
                || body.password() == null || body.password().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_BODY", "username and password are required");
        }
        LoginResult result = service.login(body.username(), body.password(), request.getRemoteAddr());
        SessionCookie.write(response, result.token());
        return view(result.user());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal CurrentUser user, HttpServletRequest request,
                       HttpServletResponse response) {
        service.logout(user, request.getRemoteAddr());
        SessionCookie.remove(response);
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal CurrentUser user) {
        return view(user);
    }

    private UserView view(CurrentUser user) {
        return new UserView(user.username(), user.displayName(), user.role(), calendar.zone().getId());
    }
}
