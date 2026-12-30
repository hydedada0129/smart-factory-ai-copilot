/* Responsibility: /api/ai endpoints: ask a question, and the question history. Every role may ask (see SecurityConfig). */
package com.smartfactory.ai;

import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class AiQueryController {

    public record Question(String question) {
    }

    private final AiQueryService service;

    public AiQueryController(AiQueryService service) {
        this.service = service;
    }

    @PostMapping("/query")
    public AiAnswer ask(@RequestBody Question body, @AuthenticationPrincipal CurrentUser user) {
        return service.ask(body.question(), user);
    }

    /** Your own questions; admins see everybody's. */
    @GetMapping("/queries")
    public Page<AiQuestion> history(@RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size,
                                    @AuthenticationPrincipal CurrentUser user) {
        return service.history(user, new PageRequest(page, size));
    }
}
