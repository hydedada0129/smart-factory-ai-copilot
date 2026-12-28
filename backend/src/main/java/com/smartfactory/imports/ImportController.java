/*
 * Responsibility: /api/imports endpoints, and the checks on the upload itself. Engineers see their own
 * imports, admins see all; viewers have no access (see SecurityConfig).
 */
package com.smartfactory.imports;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.error.ApiException;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/imports")
public class ImportController {

    private static final int MAX_FILE_NAME = 255;

    /** The usual error format plus the import's id. */
    public record FailedImport(int status, String error, String message, String path, long importId) {
    }

    private final ImportService service;

    public ImportController(ImportService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportDetail> upload(@RequestParam ImportType type, @RequestParam MultipartFile file,
                                               @AuthenticationPrincipal CurrentUser user, HttpServletRequest request)
            throws IOException {
        String name = displayName(file.getOriginalFilename());
        if (!name.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_TYPE", "Only .csv files can be imported");
        }
        if (file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "The file is empty");
        }
        ImportDetail result = service.importFile(type, name, file.getBytes(), user, request.getRemoteAddr());
        return ResponseEntity.created(URI.create("/api/imports/" + result.batch().id())).body(result);
    }

    @GetMapping
    public Page<ImportBatch> list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size,
                                  @AuthenticationPrincipal CurrentUser user) {
        return service.list(user, new PageRequest(page, size));
    }

    @GetMapping("/{id}")
    public ImportDetail get(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
        return service.detail(id, user);
    }

    @ExceptionHandler(ImportFailedException.class)
    ResponseEntity<FailedImport> failed(ImportFailedException e, HttpServletRequest request) {
        return ResponseEntity.status(e.status()).body(new FailedImport(e.status().value(), e.code(), e.getMessage(),
                request.getRequestURI(), e.importId()));
    }

    /** For display only: the file is never stored under this name. Drops folders and control characters. */
    static String displayName(String original) {
        if (original == null) {
            return "";
        }
        String name = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1)
                .replaceAll("\\p{C}", "_");
        return name.length() <= MAX_FILE_NAME ? name : name.substring(name.length() - MAX_FILE_NAME);
    }
}
