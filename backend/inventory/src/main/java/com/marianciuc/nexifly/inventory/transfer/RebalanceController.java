package com.marianciuc.nexifly.inventory.transfer;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RebalanceProposalView;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RebalanceThresholds;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RejectInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.WarehouseTransfer;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** SCR-315 / DLG-311 / DLG-312 / DRW-301. */
@RestController
@RequestMapping("/api/v1/inventory/rebalance")
public class RebalanceController {

    private final RebalanceService service;

    public RebalanceController(RebalanceService service) {
        this.service = service;
    }

    @GetMapping("/proposals")
    @PreAuthorize(Roles.STOCK_READ)
    public List<RebalanceProposalView> proposals() {
        return service.list();
    }

    @PostMapping("/proposals/{id}/accept")
    @PreAuthorize(Roles.REBALANCE_APPROVE)
    public WarehouseTransfer accept(@PathVariable String id) {
        return service.accept(id);
    }

    @PostMapping("/proposals/{id}/reject")
    @PreAuthorize(Roles.REBALANCE_APPROVE)
    public ResponseEntity<Void> reject(@PathVariable String id, @RequestBody(required = false) RejectInput input) {
        service.reject(id, input);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/thresholds")
    @PreAuthorize(Roles.STOCK_READ)
    public RebalanceThresholds thresholds() {
        return service.thresholds();
    }

    @PutMapping("/thresholds")
    @PreAuthorize(Roles.REBALANCE_APPROVE)
    public ResponseEntity<Void> saveThresholds(@RequestBody RebalanceThresholds input) {
        service.saveThresholds(input);
        return ResponseEntity.noContent().build();
    }
}
