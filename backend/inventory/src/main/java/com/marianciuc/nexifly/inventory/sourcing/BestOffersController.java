package com.marianciuc.nexifly.inventory.sourcing;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;

/**
 * Offer ranking across sellers (vault 39 §2.2 / §5, note 33 §7). Both the frontend's {@code master-products} path and
 * the spec's {@code products} alias are served; {@code dropOff} is accepted as an alias of {@code dropOffLocationId}.
 */
@RestController
@RequestMapping("/api/v1/catalog")
public class BestOffersController {

    private final BestOffersService service;

    public BestOffersController(BestOffersService service) {
        this.service = service;
    }

    @GetMapping({"/master-products/{masterProductId}/best-offers", "/products/{masterProductId}/best-offers"})
    @PreAuthorize(Roles.BUYER_RANKING)
    public BestOffersService.BestOffers bestOffers(@PathVariable String masterProductId,
                                                   @RequestParam(required = false) Integer qty,
                                                   @RequestParam(required = false) String dropOffLocationId,
                                                   @RequestParam(required = false) String dropOff,
                                                   @RequestParam(required = false) String requiredBy) {
        return service.bestOffers(masterProductId, qty, dropOffLocationId != null ? dropOffLocationId : dropOff,
                requiredBy);
    }
}
