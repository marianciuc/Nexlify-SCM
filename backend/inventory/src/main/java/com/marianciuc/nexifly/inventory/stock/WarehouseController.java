package com.marianciuc.nexifly.inventory.stock;

import java.util.List;

import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerWarehouseRef;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.SellerWarehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.SellerWarehouseInput;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Warehouses (SCR-301) and the slim list for the offer wizard (map §3.4, §14.1). */
@RestController
public class WarehouseController {

    private final WarehouseService service;

    public WarehouseController(WarehouseService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/warehouses")
    @PreAuthorize(Roles.WAREHOUSE_READ)
    public List<SellerWarehouse> list() {
        return service.list();
    }

    @PostMapping("/api/v1/warehouses")
    @PreAuthorize(Roles.WAREHOUSE_WRITE)
    public SellerWarehouse create(@RequestBody SellerWarehouseInput input) {
        return service.create(input);
    }

    @PutMapping("/api/v1/warehouses/{id}")
    @PreAuthorize(Roles.WAREHOUSE_WRITE)
    public SellerWarehouse update(@PathVariable String id, @RequestBody SellerWarehouseInput input) {
        return service.update(id, input);
    }

    @GetMapping("/api/v1/seller/warehouses")
    @PreAuthorize(Roles.OFFER_READ)
    public List<SellerWarehouseRef> sellerWarehouses() {
        return service.refs();
    }
}
