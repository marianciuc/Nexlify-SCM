package com.marianciuc.nexifly.inventory.documents;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.documents.ProductMovementsService.MovementRow;

/** Movement journal of a company product (WS-1): receipts, issues and stocktake adjustments, newest first. */
@RestController
@RequestMapping("/api/v1/inventory/products")
public class ProductMovementsController {

    private final ProductMovementsService service;

    public ProductMovementsController(ProductMovementsService service) {
        this.service = service;
    }

    @GetMapping("/{id}/movements")
    @PreAuthorize(Roles.PRODUCT_READ)
    public PageResponse<MovementRow> movements(@PathVariable String id,
                                               @RequestParam(required = false) String from,
                                               @RequestParam(required = false) String to,
                                               @RequestParam(required = false) String warehouseId,
                                               @RequestParam(required = false) String counterpartyId,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        return service.movements(id, from, to, warehouseId, counterpartyId, page, size);
    }
}
