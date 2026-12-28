/*
 * Responsibility: /api/alarms endpoints. Everyone may search; engineers and admins may act
 * (see SecurityConfig).
 */
package com.smartfactory.alarm;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/alarms")
public class AlarmController {

    public record ClearRequest(String note) {
    }

    private final AlarmService service;

    public AlarmController(AlarmService service) {
        this.service = service;
    }

    @GetMapping
    public Page<Alarm> search(
            @RequestParam(required = false) Long equipmentId,
            @RequestParam(required = false) AlarmStatus status,
            @RequestParam(required = false) Severity severity,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return service.search(equipmentId, status, severity, from, to, new PageRequest(page, size));
    }

    @PostMapping("/{id}/acknowledge")
    public Alarm acknowledge(@PathVariable long id, @AuthenticationPrincipal CurrentUser user,
                             HttpServletRequest request) {
        return service.acknowledge(id, user, request.getRemoteAddr());
    }

    /** The body, and the note in it, are optional. */
    @PostMapping("/{id}/clear")
    public Alarm clear(@PathVariable long id, @RequestBody(required = false) ClearRequest body,
                       @AuthenticationPrincipal CurrentUser user, HttpServletRequest request) {
        return service.clear(id, body == null ? null : body.note(), user, request.getRemoteAddr());
    }
}
