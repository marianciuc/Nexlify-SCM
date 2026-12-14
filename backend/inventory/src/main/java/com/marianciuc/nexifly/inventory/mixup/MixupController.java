package com.marianciuc.nexifly.inventory.mixup;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.mixup.MixupDtos.HintView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Mix-up hints (WS-1): read by warehouse staff, decided by approvers; a hint never posts anything by itself. */
@RestController
@RequestMapping("/api/v1/inventory")
public class MixupController {

    private final StocktakeMixupService service;

    public MixupController(StocktakeMixupService service) {
        this.service = service;
    }

    /** Builds the pairs not known yet for the stocktake and returns all of them. */
    @GetMapping("/stocktakes/{id}/mixup-hints")
    @PreAuthorize(Roles.MIXUP_READ)
    public List<HintView> ofStocktake(@PathVariable String id) {
        return service.forStocktake(id);
    }

    @GetMapping("/mixup-hints")
    @PreAuthorize(Roles.MIXUP_READ)
    public List<HintView> list(@RequestParam(required = false) String status,
                               @RequestParam(required = false) UUID warehouseId,
                               @RequestParam(defaultValue = "false") boolean includeClosed,
                               @RequestParam(required = false) Integer limit) {
        return service.list(status, warehouseId, includeClosed, limit);
    }

    @PostMapping("/mixup-hints/{id}/accept")
    @PreAuthorize(Roles.MIXUP_DECIDE)
    public HintView accept(@PathVariable String id) {
        return service.accept(id);
    }

    @PostMapping("/mixup-hints/{id}/dismiss")
    @PreAuthorize(Roles.MIXUP_DECIDE)
    public HintView dismiss(@PathVariable String id) {
        return service.dismiss(id);
    }
}
