package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportJob;
import com.marianciuc.nexifly.integration.importing.ImportDtos.StartImportInput;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/imports} — ERP file imports (SCR-807/810/811). Note 03 §5.1: COMPANY_ADMIN, machine clients. */
@RestController
@RequestMapping("/api/v1/imports")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN', 'INTEGRATION_CLIENT')")
public class ImportController {

    private final ImportService service;

    public ImportController(ImportService service) {
        this.service = service;
    }

    @GetMapping
    public List<ImportJob> list(@RequestParam(required = false) String connectionId) {
        return service.list(connectionId);
    }

    /** A warehouse supervisor may read only the report of an OPENING_STOCK job (checked in the service). */
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN', 'INTEGRATION_CLIENT', 'WAREHOUSE_SUPERVISOR')")
    @GetMapping("/{jobId}")
    public ImportJob get(@PathVariable String jobId) {
        return service.get(jobId);
    }

    /** Idempotent by {@code idempotencyKey} (= Idempotency-Key header) and by file hash: a repeat returns the job. */
    @PostMapping
    public ResponseEntity<ImportJob> start(@Valid @RequestBody StartImportInput input) {
        ImportService.StartResult result = service.start(input);
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(result.job());
    }
}
