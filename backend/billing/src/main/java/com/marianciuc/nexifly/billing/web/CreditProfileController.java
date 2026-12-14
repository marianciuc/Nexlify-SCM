package com.marianciuc.nexifly.billing.web;

import com.marianciuc.nexifly.billing.credit.CreditProfileService;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * SCR-125 credit profile — billing-owned. The gateway must route this exact path to billing ahead of the
 * {@code /api/v1/companies/**} → users route.
 */
@RestController
@RequiredArgsConstructor
public class CreditProfileController {

    private final CreditProfileService service;

    @GetMapping("/api/v1/companies/me/credit-profile")
    public InvoiceDtos.BuyerCreditProfile mine() {
        return service.mine();
    }
}
