package com.marianciuc.nexifly.inventory.label;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.label.LabelDtos.BatchLabels;
import com.marianciuc.nexifly.inventory.label.LabelDtos.LocationLabels;
import com.marianciuc.nexifly.inventory.label.LabelDtos.ProductLabels;

/** Barcode labels (PDF) of products, locations and batches. */
@RestController
@RequestMapping("/api/v1/inventory/labels")
public class LabelController {

    private final LabelService service;

    public LabelController(LabelService service) {
        this.service = service;
    }

    @PostMapping("/products")
    @PreAuthorize(Roles.PRODUCT_READ)
    public ResponseEntity<byte[]> products(@RequestBody ProductLabels body) {
        return pdf(service.productLabels(body), "etykiety-produkty.pdf");
    }

    @PostMapping("/locations")
    @PreAuthorize(Roles.PRODUCT_READ)
    public ResponseEntity<byte[]> locations(@RequestBody LocationLabels body) {
        return pdf(service.locationLabels(body), "etykiety-lokalizacje.pdf");
    }

    @PostMapping("/batches")
    @PreAuthorize(Roles.PRODUCT_READ)
    public ResponseEntity<byte[]> batches(@RequestBody BatchLabels body) {
        return pdf(service.batchLabels(body), "etykiety-partie.pdf");
    }

    private static ResponseEntity<byte[]> pdf(byte[] content, String name) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(content);
    }
}
