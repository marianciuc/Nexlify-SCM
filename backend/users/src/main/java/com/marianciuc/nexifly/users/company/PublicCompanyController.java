package com.marianciuc.nexifly.users.company;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.RegisterCompanyRequest;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.RegisterCompanyResult;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.TaxIdLookup;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Unauthenticated registration endpoints (SCR-005, {@code auth:false}) and the GDPR export request (DLG-002). */
@RestController
public class PublicCompanyController {

    private final CompanyService companies;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PublicCompanyController(CompanyService companies, JdbcTemplate jdbc, Clock clock) {
        this.companies = companies;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/api/v1/companies/validate-tax-id")
    public TaxIdLookup validateTaxId(@RequestParam("nip") String nip) {
        return companies.lookupTaxId(nip);
    }

    @PostMapping("/api/v1/companies/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterCompanyResult register(@Valid @RequestBody RegisterCompanyRequest body) {
        return companies.register(body);
    }

    /** Records the GDPR export request (art. 15/20 RODO); the export itself is mailed by an async job (deferred). */
    @PostMapping("/api/v1/users/me/export")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public Map<String, Boolean> requestExport() {
        UUID userId = TenantContext.require().userId();
        jdbc.update("INSERT INTO gdpr_logs (id, user_id, operation, gdpr_reason, details, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), userId, "EXPORT", "ART_15", "Data export requested from the profile",
                java.sql.Timestamp.from(clock.instant()));
        return Map.of("requested", true);
    }
}
