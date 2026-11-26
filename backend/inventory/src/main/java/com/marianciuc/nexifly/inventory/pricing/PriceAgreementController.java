package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** SCR-124 buyer "Umowy cenowe": seller price contracts seen by the buyer company (read only). */
@RestController
@RequestMapping("/api/v1/pricing")
public class PriceAgreementController {

    private final ContractService contracts;

    public PriceAgreementController(ContractService contracts) {
        this.contracts = contracts;
    }

    @GetMapping("/agreements")
    @PreAuthorize("isAuthenticated()")
    public List<PricingDtos.PriceAgreement> agreements(@RequestParam(defaultValue = "buyer") String role) {
        return contracts.agreements(role);
    }
}
