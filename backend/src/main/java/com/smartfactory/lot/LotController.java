/*
 * Responsibility: GET /api/lots and GET /api/lots/{lotCode}/trace.
 */
package com.smartfactory.lot;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;

@RestController
@RequestMapping("/api/lots")
public class LotController {

    private final LotService service;

    public LotController(LotService service) {
        this.service = service;
    }

    @GetMapping
    public Page<Lot> list(@RequestParam(required = false) String search,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "20") int size) {
        return service.search(search, new PageRequest(page, size));
    }

    @GetMapping("/{lotCode}/trace")
    public LotTrace trace(@PathVariable String lotCode) {
        return service.trace(lotCode);
    }
}
