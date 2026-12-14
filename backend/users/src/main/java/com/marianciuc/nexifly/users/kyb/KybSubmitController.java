package com.marianciuc.nexifly.users.kyb;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyVerification;
import com.marianciuc.nexifly.users.kyb.KybDtos.SubmitVerificationRequest;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/companies/me/verification/submit} with a JSON body (COMPANY_ADMIN, tenant = JWT claim
 * {@code company_id}): {@code {"capabilities":["BUY"]}} or {@code ["BUY","SELL"]} sets the requested capabilities for
 * this submission (WS-0: a warehouse-only company that switched MARKET on); absent/null capabilities = the stored
 * ones. A request without a JSON body is still served by {@code CompanyMeController.submit()} (stored capabilities),
 * which stays untouched so the frozen ArchUnit cycle report keeps its exact text.
 */
@RestController
public class KybSubmitController {

    private final KybService kyb;

    public KybSubmitController(KybService kyb) {
        this.kyb = kyb;
    }

    @PostMapping(path = "/api/v1/companies/me/verification/submit", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public CompanyVerification submit(@RequestBody SubmitVerificationRequest body) {
        return kyb.submit(TenantContext.requireCompanyId(), body == null ? null : body.capabilities());
    }
}
