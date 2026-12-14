package com.marianciuc.nexifly.users.company;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service company lookup by NIP (integration PRICE import with a {@code kontrahent} column, note 24
 * §5.3). System identity only: a NIP → company id oracle is not exposed to end users. Separate from
 * {@link InternalCompanyController} so that one keeps its repository-free-by-freeze constructor (T-ARCH-01).
 */
@RestController
public class InternalCompanyLookupController {

    private final CompanyService companies;

    public InternalCompanyLookupController(CompanyService companies) {
        this.companies = companies;
    }

    /** 200 {companyId, name, nip, status, blocked}; 422 NIP_INVALID; 404 COMPANY_NOT_FOUND. */
    @GetMapping("/api/v1/companies/by-nip/{nip}")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public CompanyService.CompanyByNip byNip(@PathVariable String nip) {
        return companies.byNip(nip);
    }
}
