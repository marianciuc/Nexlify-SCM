package com.marianciuc.nexifly.inventory.transfer;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.CreateTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.DispatchTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.ReceiveTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.WarehouseTransfer;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** SCR-313 / SCR-314 / DLG-310. {@code {id}} accepts the transfer id or its number ({@code MM/2026/11/0019}). */
@RestController
@RequestMapping("/api/v1/inventory/transfers")
public class TransferController {

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.STOCK_READ)
    public List<WarehouseTransfer> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.STOCK_READ)
    public WarehouseTransfer get(@PathVariable String id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public WarehouseTransfer create(@RequestBody CreateTransferInput input) {
        return service.create(input);
    }

    /** Not called by the UI yet: own-transport dispatch (MM−); logistics pickups arrive as events. */
    @PostMapping("/{id}/dispatch")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public WarehouseTransfer dispatch(@PathVariable String id,
                                      @RequestBody(required = false) DispatchTransferInput input) {
        return service.dispatch(id, input);
    }

    @PostMapping("/{id}/receive")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public WarehouseTransfer receive(@PathVariable String id,
                                     @RequestBody(required = false) ReceiveTransferInput input) {
        return service.receive(id, input);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public WarehouseTransfer cancel(@PathVariable String id) {
        return service.cancel(id);
    }
}
