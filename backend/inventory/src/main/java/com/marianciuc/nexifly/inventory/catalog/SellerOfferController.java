package com.marianciuc.nexifly.inventory.catalog;

import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerOffer;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerOfferSummary;
import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seller offer list, summary and status actions (map §3.2). Offer detail/pricing: {@code pricing} package;
 * offer creation (wizard): {@code moderation} package.
 */
@RestController
@RequestMapping("/api/v1/seller/offers")
public class SellerOfferController {

    private final SellerOfferService service;

    public SellerOfferController(SellerOfferService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Roles.OFFER_READ)
    public PageResponse<SellerOffer> list(@RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        return service.list(page, size);
    }

    @GetMapping("/summary")
    @PreAuthorize(Roles.OFFER_READ)
    public SellerOfferSummary summary() {
        return service.summary();
    }

    @PostMapping("/{offerId}/{action:pause|archive|resume}")
    @PreAuthorize(Roles.OFFER_WRITE)
    public SellerOffer changeStatus(@PathVariable String offerId, @PathVariable String action) {
        return service.changeStatus(offerId, action);
    }
}
