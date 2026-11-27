package com.marianciuc.nexifly.inventory.catalog;

import com.marianciuc.nexifly.inventory.catalog.MasterPackagingService.MasterPackagingView;
import com.marianciuc.nexifly.inventory.catalog.MasterPackagingService.SavePackagingInput;
import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Logistics profile of a master product (vault note 33 §3/§7). The seller endpoint
 * {@code PUT /api/v1/seller/offers/{id}/packaging} remains as a compatibility facade that delegates here.
 */
@RestController
@RequestMapping("/api/v1/catalog/products/{productId}/packaging")
public class MasterPackagingController {

    private final MasterPackagingService service;

    public MasterPackagingController(MasterPackagingService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.CATALOG_READ)
    public MasterPackagingView get(@PathVariable String productId) {
        return service.view(productId);
    }

    @PutMapping
    @PreAuthorize(Roles.PACKAGING_WRITE)
    public MasterPackagingView save(@PathVariable String productId, @RequestBody SavePackagingInput body) {
        return service.save(productId, body);
    }
}
