package com.marianciuc.nexifly.integration.export;

import com.marianciuc.nexifly.integration.export.ExportDtos.CreateExportInput;
import com.marianciuc.nexifly.integration.export.ExportDtos.ExportJob;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/exports} (SCR-812). COMPANY_ADMIN; machine clients may download. */
@RestController
@RequestMapping("/api/v1/exports")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN', 'INTEGRATION_CLIENT')")
public class ExportController {

    private final ExportService service;

    public ExportController(ExportService service) {
        this.service = service;
    }

    @GetMapping
    public List<ExportJob> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ExportJob create(@Valid @RequestBody CreateExportInput input) {
        return service.create(input);
    }

    /** Proposed in the map (TODO-only in the UI): the generated file. */
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id) {
        ExportJobEn job = service.file(id);
        MediaType type = "XLSX".equals(job.getFormat())
                ? MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                : new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(job.getFileName()).build().toString())
                .body(job.getContent());
    }
}
