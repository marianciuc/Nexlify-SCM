package com.marianciuc.nexifly.billing.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SCR-125 own credit profile ({@code GET /api/v1/companies/me/credit-profile}): KYB tier from the users snapshot
 * and the credit tier A–D computed from billing's own payment history (vault 36 §2) — tier only, no factors.
 */
@Service
@RequiredArgsConstructor
public class CreditProfileService {

    private static final Duration WINDOW = Duration.ofDays(90);

    private final CompanyDirectory companies;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final Clock clock;

    @Transactional(readOnly = true)
    public InvoiceDtos.BuyerCreditProfile mine() {
        UUID company = TenantContext.requireCompanyId();
        CompanyProfile profile = companies.find(company).orElse(null);
        BuyerCreditScorer.Score s = BuyerCreditScorer.score(input(company, profile));
        return new InvoiceDtos.BuyerCreditProfile(profile == null ? "MEDIUM" : profile.getKybRisk(),
                profile != null && profile.isKybVerified(), s.tier(), s.paymentWindowHours());
    }

    BuyerCreditScorer.Input input(UUID company, CompanyProfile profile) {
        Instant now = clock.instant();
        Instant since = now.minus(WINDOW);
        List<Invoice> mine = invoices.findForBuyer(company, EnumSet.of(InvoiceKind.GOODS, InvoiceKind.TRANSPORT));
        List<Invoice> goods90 = mine.stream().filter(i -> i.getKind() == InvoiceKind.GOODS && i.getIssuedAt().isAfter(since)).toList();
        int orders = (int) goods90.stream().map(Invoice::getOrderId).distinct().count();
        int timeouts = (int) goods90.stream().filter(i -> i.getStatus() == InvoiceStatus.CANCELLED
                && i.getReason() != null && i.getReason().toUpperCase().contains("TIMEOUT")).count();
        java.util.Map<UUID, Instant> lastPaidAt = payments.findByInvoiceIdIn(mine.stream().map(Invoice::getId).toList()).stream()
                .filter(p -> p.getStatus().settled() && p.getBookedAt() != null)
                .collect(java.util.stream.Collectors.toMap(Payment::getInvoiceId, Payment::getBookedAt,
                        (a, b) -> a.isAfter(b) ? a : b));
        // O: invoices that are overdue now or were settled after their due date (one per order, GOODS + TRANSPORT count once)
        int overdue = (int) mine.stream().filter(i -> i.getIssuedAt().isAfter(since))
                .filter(i -> i.getStatus() == InvoiceStatus.OVERDUE
                        || (i.getStatus() == InvoiceStatus.PAID && i.getDueAt() != null && lastPaidAt.containsKey(i.getId())
                        && lastPaidAt.get(i.getId()).isAfter(i.getDueAt())))
                .map(Invoice::getOrderId).distinct().count();
        BigDecimal open = mine.stream().filter(i -> i.getStatus().isOpen()).map(Invoice::balance).reduce(Amounts.ZERO, BigDecimal::add);
        BigDecimal paid90 = mine.stream().filter(i -> i.getIssuedAt().isAfter(since)).map(Invoice::getPaid)
                .reduce(Amounts.ZERO, BigDecimal::add);
        Instant start = profile == null ? null : profile.getVerifiedAt();
        if (start == null) {
            start = mine.stream().map(Invoice::getIssuedAt).min(Instant::compareTo).orElse(now);
        }
        long ageDays = Duration.between(start, now).toDays();
        return new BuyerCreditScorer.Input(profile == null ? "MEDIUM" : profile.getKybRisk(), ageDays, timeouts, overdue,
                orders, open, paid90.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP));
    }
}
