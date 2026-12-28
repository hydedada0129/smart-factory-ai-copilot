/*
 * Responsibility: answers requests stopped by the security filters with the shared error format:
 * 401 without a valid session, 403 for a missing CSRF token or an insufficient role.
 */
package com.smartfactory.auth;

import java.io.IOException;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.common.error.ErrorResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class SecurityErrorWriter implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper json;
    private final AuditLog audit;

    public SecurityErrorWriter(ObjectMapper json, AuditLog audit) {
        this.json = json;
        this.audit = audit;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        write(request, response, HttpStatus.UNAUTHORIZED, "NOT_LOGGED_IN", "Log in to use this endpoint");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        if (e instanceof CsrfException) {
            write(request, response, HttpStatus.FORBIDDEN, "INVALID_CSRF_TOKEN", "Missing or wrong CSRF token");
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            audit.record(user.id(), "ACCESS_DENIED", Outcome.DENIED, request.getRemoteAddr(),
                    Map.of("method", request.getMethod(), "path", request.getRequestURI()));
        }
        write(request, response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Your role does not allow this");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code,
                       String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(),
                new ErrorResponse(status.value(), code, message, request.getRequestURI()));
    }
}
