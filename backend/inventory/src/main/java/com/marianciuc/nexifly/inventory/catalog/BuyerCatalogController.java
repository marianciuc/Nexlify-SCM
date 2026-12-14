package com.marianciuc.nexifly.inventory.catalog;

import java.util.Arrays;
import java.util.List;

import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.CatalogPage;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;
import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Buyer master catalog (map §3.1). */
@RestController
@RequestMapping("/api/v1/catalog")
public class BuyerCatalogController {

    private final BuyerCatalogService service;

    public BuyerCatalogController(BuyerCatalogService service) {
        this.service = service;
    }

    @GetMapping("/master-products")
    @PreAuthorize(Roles.CATALOG_READ)
    public CatalogPage search(@RequestParam(required = false) String q,
                              @RequestParam(required = false) String category,
                              @RequestParam(required = false) String seller,
                              @RequestParam(required = false) String availability,
                              @RequestParam(required = false) String sort) {
        return service.search(q, category, seller, availability, sort);
    }

    @GetMapping("/master-products/{masterProductId}")
    @PreAuthorize(Roles.CATALOG_READ)
    public MasterProduct product(@PathVariable String masterProductId) {
        return service.product(masterProductId);
    }

    /** {@code ids} is comma-joined ({@code ?ids=a,b,c}); repeated keys are accepted too. */
    @GetMapping("/offers")
    @PreAuthorize(Roles.CATALOG_READ)
    public List<ProductOffer> offers(@RequestParam(name = "ids", required = false) List<String> ids) {
        if (ids == null) {
            return List.of();
        }
        return service.offersByIds(ids.stream().flatMap(s -> Arrays.stream(s.split(","))).map(String::trim)
                .filter(s -> !s.isEmpty()).toList());
    }
}
