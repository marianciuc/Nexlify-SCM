package com.marianciuc.nexifly.integration.opening;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.ApplyResult;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.FileInput;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Report;
import jakarta.validation.Valid;
import java.util.Locale;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/imports/opening-stock}: products and opening stock from one CSV/XLSX. Needs no connection and no
 * API feature. 200 with the report when the file is valid, 422 with the same report body when it has issues.
 */
@RestController
@RequestMapping("/api/v1/imports/opening-stock")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR')")
public class OpeningStockController {

    static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final OpeningStockService service;

    public OpeningStockController(OpeningStockService service) {
        this.service = service;
    }

    @PostMapping("/validate")
    public ResponseEntity<Report> validate(@Valid @RequestBody FileInput input) {
        Report report = service.validate(input);
        return ResponseEntity.status(report.valid() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_CONTENT).body(report);
    }

    @PostMapping("/apply")
    public ResponseEntity<?> apply(@Valid @RequestBody FileInput input,
                                   @RequestHeader(value = "Idempotency-Key", required = false) String headerKey) {
        ApplyResult result = service.apply(input, headerKey);
        return result.report().valid() ? ResponseEntity.ok(result)
                : ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(result.report());
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> template(@RequestParam(defaultValue = "csv") String format) {
        boolean xlsx = "xlsx".equals(format.toLowerCase(Locale.ROOT));
        if (!xlsx && !"csv".equals(format.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("format must be csv or xlsx");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(xlsx ? "bilans-otwarcia.xlsx" : "bilans-otwarcia.csv").build().toString())
                .contentType(xlsx ? XLSX : new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(xlsx ? OpeningStockTemplate.xlsx() : OpeningStockTemplate.csv());
    }
}
