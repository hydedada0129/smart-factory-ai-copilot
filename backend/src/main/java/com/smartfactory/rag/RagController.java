/* Responsibility: /api/rag endpoints: import a manual (admins) and ask about the manuals (every role, see SecurityConfig). */
package com.smartfactory.rag;

import java.io.IOException;

import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.UploadedName;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/rag")
public class RagController {

    public record Question(String question) {
    }

    private final DocumentService documents;
    private final RagService questions;

    public RagController(DocumentService documents, RagService questions) {
        this.documents = documents;
        this.questions = questions;
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImportedDocument upload(@RequestParam MultipartFile file, @AuthenticationPrincipal CurrentUser user,
                                   HttpServletRequest request) throws IOException {
        return documents.importFile(UploadedName.of(file), file.getBytes(), user, request.getRemoteAddr());
    }

    @PostMapping("/ask")
    public RagAnswer ask(@RequestBody Question body, @AuthenticationPrincipal CurrentUser user, HttpServletRequest request) {
        return questions.ask(body.question(), user, request.getRemoteAddr());
    }
}
