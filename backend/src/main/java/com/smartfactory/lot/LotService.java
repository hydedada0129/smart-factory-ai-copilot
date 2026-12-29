/*
 * Responsibility: lot search and traceability.
 */
package com.smartfactory.lot;

import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.error.ApiException;

@Service
public class LotService {

    /** The characters the import accepts in a code; nothing else can match a lot. */
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9._:-]{1,32}");

    private final LotRepository repository;

    public LotService(LotRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Page<Lot> search(String search, PageRequest page) {
        String text = search == null || search.isBlank() ? null : search.strip();
        if (text != null && !CODE.matcher(text).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER",
                    "search may contain only letters, digits and . _ : - (at most 32)");
        }
        return Page.of(repository.page(text, page), page, repository.count(text));
    }

    @Transactional(readOnly = true)
    public LotTrace trace(String code) {
        if (!CODE.matcher(code).matches()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Lot not found");
        }
        Lot lot = repository.findByCode(code).orElseThrow(() -> ApiException.notFound("Lot", code));
        return new LotTrace(lot, repository.runs(lot.id()));
    }
}
