package com.marianciuc.nexifly.inventory.stock;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockLevelRef;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.LowStockItem;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.ReorderPointInput;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockLevel;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockLevelBoundsInput;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StockLevelController {

    private final StockLevelService service;

    public StockLevelController(StockLevelService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/inventory/stock-levels")
    @PreAuthorize(Roles.STOCK_READ)
    public List<StockLevel> levels() {
        return service.levels();
    }

    @PutMapping("/api/v1/inventory/stock-levels/{id}/reorder-point")
    @PreAuthorize(Roles.WAREHOUSE_WRITE)
    public ResponseEntity<Void> reorderPoint(@PathVariable String id, @RequestBody ReorderPointInput input) {
        service.setReorderPoint(id, input);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/api/v1/inventory/stock-levels/{id}")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ResponseEntity<Void> bounds(@PathVariable String id, @RequestBody StockLevelBoundsInput input) {
        service.setBounds(id, input);
        return ResponseEntity.noContent().build();
    }

    /** Bounds for any ACTIVE product of the company in any of its warehouses; the row is created when missing. */
    @PutMapping("/api/v1/inventory/warehouses/{warehouseId}/stock-levels/{productId}")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public StockLevelRef boundsOf(@PathVariable String warehouseId, @PathVariable String productId,
                                  @RequestBody StockLevelBoundsInput input) {
        return service.setBounds(Ids.uuid(warehouseId), Ids.uuid(productId), input);
    }

    @GetMapping("/api/v1/inventory/products/{productId}/stock-level-changes")
    @PreAuthorize(Roles.STOCK_READ)
    public List<WarehouseDtos.StockLevelChangeView> changes(@PathVariable String productId,
                                                            @RequestParam(defaultValue = "50") int limit) {
        return service.changes(Ids.uuid(productId), limit);
    }

    @GetMapping("/api/v1/inventory/stock/low")
    @PreAuthorize(Roles.STOCK_READ)
    public List<LowStockItem> low() {
        return service.low();
    }
}
