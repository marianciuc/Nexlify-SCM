package com.marianciuc.nexifly.users.company;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service read of invoice requisites (vault 11 §4.1, used by billing). Callers: a signed system identity
 * with role {@code SYSTEM_INTERNAL}, platform staff, or the company itself.
 */
@RestController
public class InternalCompanyController {

    public record Address(String street, String postalCode, String city, String country) {
    }

    public record BillingProfile(UUID companyId, String name, String nip, Address address, String iban, String bankName,
                                 String email, String kybRisk, boolean verified, String status, Instant verifiedAt,
                                 boolean blocked) {
    }

    private final CompanyRepository companies;

    public InternalCompanyController(CompanyRepository companies) {
        this.companies = companies;
    }

    @GetMapping("/api/v1/companies/{companyId}/billing-profile")
    @PreAuthorize("hasAnyRole('SYSTEM_INTERNAL','PLATFORM_ADMIN','FINANCE_OFFICER','VERIFICATION_OFFICER','PLATFORM_MODERATOR')"
            + " or (isAuthenticated() and principal.companyId() == #companyId)")
    @Transactional(readOnly = true)
    public BillingProfile billingProfile(@PathVariable UUID companyId) {
        Company c = companies.findById(companyId)
                .orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
        boolean verified = c.getStatus() == KybStatus.VERIFIED || c.getStatus() == KybStatus.REVERIFICATION_DUE;
        return new BillingProfile(c.getId(), c.getName(), c.getNip(),
                new Address(nz(c.getStreet()), nz(c.getPostalCode()), nz(c.getCity()), "PL"),
                nz(c.getBankIban()), nz(c.getBankName()),
                c.getInvoiceEmail() != null ? c.getInvoiceEmail() : c.getEmail(),
                c.getKybTier() == null ? "MEDIUM" : c.getKybTier().name(), verified, c.accountStatus(), c.getVerifiedAt(),
                c.isBlocked());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
