package com.marianciuc.nexifly.users.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of the credit limit (vault 32 §4: {@code GET /companies/{id}/credit-limit} · {@code /check}, 🔒own and
 * SYSTEM_INTERNAL). A company without a granted limit has limit 0 (no deferred payment). Another tenant's company →
 * 404, like an unknown one (ADR-005 p. 4: ownership checks answer 404, not 403).
 */
@Service
public class CreditLimitService {

    static final String DEFAULT_CURRENCY = "PLN";
    private static final String SYSTEM_INTERNAL = "SYSTEM_INTERNAL";

    public record CreditLimitView(UUID companyId, BigDecimal creditLimit, BigDecimal creditUsed, BigDecimal available,
                                  String currency, Instant approvedAt) {
    }

    public record CreditCheck(UUID companyId, BigDecimal amount, BigDecimal available, String currency,
                              boolean allowed) {
    }

    private final CreditLimitRepository limits;
    private final CompanyRepository companies;

    public CreditLimitService(CreditLimitRepository limits, CompanyRepository companies) {
        this.limits = limits;
        this.companies = companies;
    }

    @Transactional(readOnly = true)
    public CreditLimitView get(UUID companyId) {
        requireReadable(companyId);
        return limits.findFirstByCompanyIdOrderByCreatedAtDesc(companyId)
                .map(l -> view(companyId, l.getCreditLimit(), l.getCreditUsed(), l.getCurrency(), l.getApprovedAt()))
                .orElseGet(() -> view(companyId, BigDecimal.ZERO, BigDecimal.ZERO, DEFAULT_CURRENCY, null));
    }

    /** Would an order of gross {@code amount} fit into the remaining limit (rule R7, vault 36 §4)? */
    @Transactional(readOnly = true)
    public CreditCheck check(UUID companyId, BigDecimal amount) {
        CreditLimitView v = get(companyId);
        BigDecimal gross = money(amount);
        return new CreditCheck(companyId, gross, v.available(), v.currency(), gross.compareTo(v.available()) <= 0);
    }

    private void requireReadable(UUID companyId) {
        CurrentUser caller = TenantContext.require();
        boolean own = companyId.equals(caller.companyId());
        if (!(own || caller.hasRole(SYSTEM_INTERNAL)) || !companies.existsById(companyId)) {
            throw new NotFoundException("COMPANY_NOT_FOUND", "Company not found");
        }
    }

    private static CreditLimitView view(UUID companyId, BigDecimal limit, BigDecimal used, String currency,
                                        Instant approvedAt) {
        BigDecimal l = money(limit);
        BigDecimal u = money(used);
        BigDecimal available = l.subtract(u).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        return new CreditLimitView(companyId, l, u, available, currency == null ? DEFAULT_CURRENCY : currency,
                approvedAt);
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }
}
