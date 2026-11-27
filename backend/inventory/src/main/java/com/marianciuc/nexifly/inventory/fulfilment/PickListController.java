package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.fulfilment.PickListService.PickList;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Pick lists (vault note 34 §9, note 22 {@code orders/$orderId/fulfillment}; WAREHOUSE_OPERATOR 🔒own). */
@RestController
@RequestMapping("/api/v1/inventory/pick-lists")
public class PickListController {

    private final PickListService service;

    public PickListController(PickListService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.PICK_LIST)
    public List<PickList> list(@RequestParam(required = false) String orderId,
                               @RequestParam(required = false) String date,
                               @RequestParam(required = false) String warehouseId) {
        return service.list(orderId, date, warehouseId);
    }

    @GetMapping("/{orderId}")
    @PreAuthorize(Roles.PICK_LIST)
    public PickList get(@PathVariable String orderId) {
        return service.get(orderId);
    }
}
