package com.marianciuc.nexifly.users.credit;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.users.credit.CreditLimitService.CreditCheck;
import com.marianciuc.nexifly.users.credit.CreditLimitService.CreditLimitView;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Credit limit of a company (vault 32 §4). Callers: the company itself (any employee, tenant from the JWT) or a
 * service with the system identity ({@code SYSTEM_INTERNAL}); anyone else gets 404.
 */
@RestController
public class CreditLimitController {

    private final CreditLimitService limits;

    public CreditLimitController(CreditLimitService limits) {
        this.limits = limits;
    }

    /** Limit, used and available amount ({@code available = max(limit − used, 0)}); limit 0 when none granted. */
    @GetMapping("/api/v1/companies/{companyId}/credit-limit")
    @PreAuthorize("isAuthenticated()")
    public CreditLimitView get(@PathVariable UUID companyId) {
        return limits.get(companyId);
    }

    /** Whether a gross {@code amount} fits into the available limit (deferred payment, rule R7). */
    @GetMapping("/api/v1/companies/{companyId}/credit-limit/check")
    @PreAuthorize("isAuthenticated()")
    public CreditCheck check(@PathVariable UUID companyId, @RequestParam @NotNull @Positive BigDecimal amount) {
        return limits.check(companyId, amount);
    }
}
