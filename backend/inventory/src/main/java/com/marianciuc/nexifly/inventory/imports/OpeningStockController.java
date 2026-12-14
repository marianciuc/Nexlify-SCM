package com.marianciuc.nexifly.inventory.imports;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.imports.OpeningStockDtos.Report;
import com.marianciuc.nexifly.inventory.imports.OpeningStockDtos.Request;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Opening stock of a company that has just signed up: products and one posted PW per warehouse from the rows the
 * integration service parsed. 200 with the report when the file is valid; 422 with the same report body (not a
 * problem document) when it has issues.
 */
@RestController
@RequestMapping("/api/v1/inventory/opening-stock")
public class OpeningStockController {

    private final OpeningStockService service;

    public OpeningStockController(OpeningStockService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ResponseEntity<Report> run(@RequestParam(defaultValue = "true") boolean dryRun,
                                      @RequestHeader(value = "X-Opening-Stock-Key", required = false) String key,
                                      @Valid @RequestBody Request request) {
        Report report = service.run(request.rows(), dryRun, key);
        return ResponseEntity.status(report.valid() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_CONTENT).body(report);
    }
}
