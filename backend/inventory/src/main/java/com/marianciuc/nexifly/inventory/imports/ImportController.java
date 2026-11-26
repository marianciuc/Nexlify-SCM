package com.marianciuc.nexifly.inventory.imports;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.imports.ImportService.ImportResult;
import com.marianciuc.nexifly.inventory.imports.ImportService.OfferImport;
import com.marianciuc.nexifly.inventory.imports.ImportService.ReceiptImport;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints called by the integration service (backend/integration HttpDomainGateway) with the system identity
 * and {@code X-Acting-Company-Id} (see ActingCompanyFilter). Not used by the frontend.
 */
@RestController
public class ImportController {

    private final ImportService service;

    public ImportController(ImportService service) {
        this.service = service;
    }

    @PutMapping("/api/v1/catalog/offers/by-external/{externalId}")
    @PreAuthorize(Roles.SYSTEM_IMPORT)
    public ResponseEntity<ImportResult> upsertOffer(@PathVariable String externalId, @RequestBody OfferImport body) {
        ImportResult r = service.upsertOffer(externalId, body);
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(r);
    }

    /** Import variant of POST /inventory/documents: only matches requests carrying X-Acting-Company-Id. */
    @PostMapping(path = "/api/v1/inventory/documents", headers = "X-Acting-Company-Id")
    @PreAuthorize(Roles.SYSTEM_IMPORT)
    public ResponseEntity<ImportResult> receipt(@RequestBody ReceiptImport body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.receipt(body));
    }
}
