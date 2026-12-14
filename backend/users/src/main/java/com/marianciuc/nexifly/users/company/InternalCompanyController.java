package com.marianciuc.nexifly.users.company;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyAddress;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.SaveAddress;
import jakarta.validation.Valid;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service read of invoice requisites (vault 11 §4.1, used by billing). Callers: a verified system token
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

    private static final String READERS =
            "hasAnyRole('SYSTEM_INTERNAL','PLATFORM_ADMIN','FINANCE_OFFICER','VERIFICATION_OFFICER','PLATFORM_MODERATOR')"
                    + " or (isAuthenticated() and principal.companyId() == #companyId)";

    private final CompanyRepository companies;
    private final LocationService locations;

    public InternalCompanyController(CompanyRepository companies, LocationService locations) {
        this.companies = companies;
        this.locations = locations;
    }

    /**
     * Delivery locations of a company by id, for service-to-service callers that act for a company other than their
     * own token's tenant (orders ERP import, RFQ award outside the buyer request). Same shape as
     * {@code GET /companies/me/locations}.
     */
    @GetMapping("/api/v1/companies/{companyId}/locations")
    @PreAuthorize(READERS)
    @Transactional(readOnly = true)
    public List<CompanyAddress> locations(@PathVariable UUID companyId) {
        companies.findById(companyId).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
        return locations.list(companyId);
    }

    /**
     * Upsert of a delivery location of a company by id (integration LOCATION import, system identity only). Body as
     * {@code PUT /companies/me/locations/{id}}; {@code id} set → update that location of the company (404 when it
     * belongs to another company), else create. Unknown fields (externalCode, source) are ignored.
     */
    @PostMapping("/api/v1/companies/{companyId}/locations")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public CompanyAddress upsertLocation(@PathVariable UUID companyId, @Valid @RequestBody SaveAddress body) {
        return locations.upsert(companyId, body);
    }

    @GetMapping("/api/v1/companies/{companyId}/billing-profile")
    @PreAuthorize(READERS)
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
