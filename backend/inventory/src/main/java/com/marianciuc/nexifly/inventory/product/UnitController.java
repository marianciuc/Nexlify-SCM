package com.marianciuc.nexifly.inventory.product;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.product.UnitDtos.ProductUnitInput;
import com.marianciuc.nexifly.inventory.product.UnitDtos.ProductUnitView;
import com.marianciuc.nexifly.inventory.product.UnitDtos.UnitView;

/** Units dictionary and the additional units of a company product. */
@RestController
@RequestMapping("/api/v1/inventory")
public class UnitController {

    private final UnitService service;

    public UnitController(UnitService service) {
        this.service = service;
    }

    @GetMapping("/units")
    @PreAuthorize(Roles.PRODUCT_READ)
    public List<UnitView> dictionary() {
        return service.dictionary();
    }

    @GetMapping("/products/{id}/units")
    @PreAuthorize(Roles.PRODUCT_READ)
    public List<ProductUnitView> units(@PathVariable String id) {
        return service.units(ProductService.id(id));
    }

    @PutMapping("/products/{id}/units")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public List<ProductUnitView> replace(@PathVariable String id, @RequestBody List<ProductUnitInput> units) {
        return service.replace(ProductService.id(id), units);
    }
}
