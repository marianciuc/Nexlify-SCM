package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.BatchChangeInput;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.FulfillmentOrder;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.PickInput;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Picking queue SCR-316 / SCR-317 / DLG-313 / DLG-314. {@code {orderId}} = order id (UUID, the
 * {@code FulfillmentOrder.id}) or the order number ({@code ZAM/2026/11/0142}, URL-encoded). The body repeats the
 * hook input; the path is authoritative for the order.
 */
@RestController
@RequestMapping("/api/v1/fulfillment/orders")
public class FulfilmentController {

    private final FulfilmentService service;

    public FulfilmentController(FulfilmentService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.FULFILMENT_READ)
    public List<FulfillmentOrder> list() {
        return service.list();
    }

    @PostMapping("/{orderId}/picks")
    @PreAuthorize(Roles.FULFILMENT)
    public FulfillmentOrder pick(@PathVariable String orderId, @RequestBody PickInput input) {
        return service.pick(orderId, input);
    }

    @PostMapping("/{orderId}/batch-change")
    @PreAuthorize(Roles.FULFILMENT)
    public FulfillmentOrder changeBatch(@PathVariable String orderId, @RequestBody BatchChangeInput input) {
        return service.changeBatch(orderId, input);
    }

    @PostMapping("/{orderId}/handling-units")
    @PreAuthorize(Roles.FULFILMENT)
    public FulfillmentOrder createHandlingUnit(@PathVariable String orderId) {
        return service.createHandlingUnit(orderId);
    }

    @PostMapping("/{orderId}/ready")
    @PreAuthorize(Roles.FULFILMENT)
    public FulfillmentOrder ready(@PathVariable String orderId) {
        return service.markReady(orderId);
    }
}
