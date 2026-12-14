package com.marianciuc.nexifly.billing.invoice;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Resolves the invoice path parameter: the human number ({@code FV/2026/11/00127}, what the frontend uses as id)
 * or the UUID. Only invoices where the caller's company is the issuer or the buyer are visible (others → 404);
 * platform finance roles see all marketplace invoices
 * (never the direct invoices a company issues to its own customers).
 */
@Component
@RequiredArgsConstructor
public class InvoiceLookup {

    private static final java.util.Set<String> PLATFORM_ROLES = java.util.Set.of("FINANCE_OFFICER", "PLATFORM_ADMIN",
            "PLATFORM_MODERATOR");

    private final InvoiceRepository invoices;

    public Invoice require(String ref) {
        CurrentUser user = TenantContext.require();
        List<Invoice> candidates = parseUuid(ref).flatMap(invoices::findById).map(List::of)
                .orElseGet(() -> invoices.findByNumber(ref));
        return candidates.stream()
                .filter(i -> visible(i, user))
                .sorted(Comparator.comparing((Invoice i) -> !sameCompany(i.getBuyerCompanyId(), user))
                        .thenComparing(Invoice::getIssuedAt, Comparator.reverseOrder()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Invoice " + ref));
    }

    public static boolean visible(Invoice i, CurrentUser user) {
        return sameCompany(i.getBuyerCompanyId(), user) || sameCompany(i.getIssuerCompanyId(), user)
                || (isPlatformFinance(user) && !i.getKind().isDirect());
    }

    public static boolean isPlatformFinance(CurrentUser user) {
        return user.roles().stream().anyMatch(PLATFORM_ROLES::contains);
    }

    static boolean sameCompany(UUID company, CurrentUser user) {
        return company != null && company.equals(user.companyId());
    }

    private static Optional<UUID> parseUuid(String ref) {
        try {
            return Optional.of(UUID.fromString(ref));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
