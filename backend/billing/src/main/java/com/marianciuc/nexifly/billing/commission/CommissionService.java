package com.marianciuc.nexifly.billing.commission;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceCalculator;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.billing.invoice.InvoiceFactory;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commission rates (SCR-603), accruals from completed orders (SCR-602) and the monthly COMMISSION invoice. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommissionService {

    private final CommissionCategoryRepository categories;
    private final CommissionRateChangeRepository changes;
    private final CommissionAccrualRepository accruals;
    private final InvoiceRepository invoices;
    private final InvoiceFactory factory;
    private final InvoiceDocuments documents;
    private final CompanyDirectory companies;
    private final BillingEventPublisher events;
    private final BillingProperties props;
    private final Clock clock;

    // ------------------------------------------------------------------------------------------- rates

    /** Rate in force for a category on a date; the base rate when the category has no schedule. */
    @Transactional(readOnly = true)
    public BigDecimal rateFor(String categoryId, LocalDate date) {
        if (categoryId == null) {
            return props.commission().defaultRatePct();
        }
        return changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc(categoryId).stream()
                .filter(c -> !c.getValidFrom().isAfter(date))
                .findFirst()
                .map(CommissionRateChange::getToRate)
                .orElse(props.commission().defaultRatePct());
    }

    public record RateView(String categoryId, String category, BigDecimal rate, String validFrom, String status,
                           BigDecimal previousRate, int sellerCount) {
    }

    public record RateChangeView(String id, String category, BigDecimal from, BigDecimal to, String validFrom,
                                 String by, boolean scheduled) {
    }

    @Transactional(readOnly = true)
    public List<RateView> rates() {
        LocalDate today = today();
        List<RateView> out = new ArrayList<>();
        for (CommissionCategory cat : categories.findAll(org.springframework.data.domain.Sort.by("name"))) {
            out.add(view(cat, changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc(cat.getCategoryId()), today));
        }
        return out;
    }

    private RateView view(CommissionCategory cat, List<CommissionRateChange> history, LocalDate today) {
        Optional<CommissionRateChange> current = history.stream().filter(c -> !c.getValidFrom().isAfter(today)).findFirst();
        Optional<CommissionRateChange> scheduled = history.stream().filter(c -> c.getValidFrom().isAfter(today))
                .min(Comparator.comparing(CommissionRateChange::getValidFrom));
        BigDecimal currentRate = current.map(CommissionRateChange::getToRate).orElse(props.commission().defaultRatePct());
        if (scheduled.isPresent()) {
            return new RateView(cat.getCategoryId(), cat.getName(), scheduled.get().getToRate(),
                    scheduled.get().getValidFrom().toString(), "SCHEDULED", currentRate, cat.getSellerCount());
        }
        return new RateView(cat.getCategoryId(), cat.getName(), currentRate,
                current.map(c -> c.getValidFrom().toString()).orElse(today.withDayOfYear(1).toString()), "ACTIVE", null,
                cat.getSellerCount());
    }

    @Transactional(readOnly = true)
    public List<RateChangeView> history() {
        LocalDate today = today();
        Map<String, String> names = new LinkedHashMap<>();
        categories.findAll().forEach(c -> names.put(c.getCategoryId(), c.getName()));
        return changes.findAllByOrderByValidFromDescCreatedAtDesc().stream()
                .filter(c -> c.getFromRate() != null)
                .map(c -> new RateChangeView(c.getId().toString(), names.getOrDefault(c.getCategoryId(), c.getCategoryId()),
                        c.getFromRate(), c.getToRate(), c.getValidFrom().toString(), c.getChangedBy(),
                        c.getValidFrom().isAfter(today)))
                .toList();
    }

    /** DLG-601: 2–5 % (ADR-028), from today or a future date; replaces a pending scheduled change of the category. */
    @Transactional
    public RateView setRate(String categoryId, BigDecimal rate, LocalDate validFrom, String changedBy) {
        CommissionCategory cat = categories.findById(categoryId)
                .orElseThrow(() -> new NotFoundException("Commission category " + categoryId));
        BillingProperties.Commission c = props.commission();
        if (rate == null || rate.compareTo(c.minRatePct()) < 0 || rate.compareTo(c.maxRatePct()) > 0) {
            throw new ValidationException(BillingErrors.COMMISSION_RATE_OUT_OF_RANGE,
                    "Rate must be between " + c.minRatePct() + " and " + c.maxRatePct() + " %");
        }
        LocalDate today = today();
        if (validFrom == null || validFrom.isBefore(today)) {
            throw new ValidationException(BillingErrors.COMMISSION_RATE_DATE_IN_PAST, "validFrom must be today or later");
        }
        List<CommissionRateChange> history = changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc(categoryId);
        history.stream().filter(h -> h.getValidFrom().isAfter(today)).forEach(changes::delete);
        BigDecimal from = rateFor(categoryId, validFrom.minusDays(1));
        CommissionRateChange change = new CommissionRateChange();
        change.setId(UUID.randomUUID());
        change.setCategoryId(categoryId);
        change.setFromRate(from);
        change.setToRate(rate.setScale(2, java.math.RoundingMode.HALF_UP));
        change.setValidFrom(validFrom);
        change.setChangedBy(changedBy);
        change.setCreatedAt(clock.instant());
        changes.saveAndFlush(change);
        events.commissionRateChanged(categoryId, from, change.getToRate(), validFrom, change.getId());
        return view(cat, changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc(categoryId), today);
    }

    // ---------------------------------------------------------------------------------------- accruals

    /**
     * {@code OrderCompleted} → accrual (idempotent by order). Commission is the snapshot from the event
     * ({@code commissionNet}), else the GOODS invoice snapshot, else computed from goods net at the base rate.
     */
    @Transactional
    public void accrueForCompletedOrder(UUID orderId, String orderNumber, UUID sellerCompanyId, BigDecimal goodsNet,
                                        BigDecimal commissionNet, Instant completedAt) {
        if (accruals.findByOrderIdAndKindAndSourceRef(orderId, CommissionAccrual.ACCRUAL, orderId.toString()).isPresent()) {
            return;
        }
        Optional<Invoice> goods = invoices.findByOrderIdAndKind(orderId, InvoiceKind.GOODS);
        BigDecimal net = goodsNet != null ? goodsNet : goods.map(Invoice::getNet).orElse(null);
        if (net == null) {
            log.warn("OrderCompleted {} without goodsNet and without a GOODS invoice — no accrual", orderId);
            return;
        }
        BigDecimal commission = commissionNet != null ? commissionNet
                : goods.map(Invoice::getCommissionNet).orElseGet(() -> CommissionCalculator.forOrder(
                        List.of(new CommissionCalculator.Line(net, null)), props.commission().defaultRatePct(),
                        props.commission().minPerOrder()).commission());
        UUID seller = sellerCompanyId != null ? sellerCompanyId : goods.map(Invoice::getIssuerCompanyId).orElseThrow();
        Instant at = completedAt != null ? completedAt : clock.instant();
        CommissionAccrual a = new CommissionAccrual();
        a.setId(UUID.randomUUID());
        a.setOrderId(orderId);
        a.setOrderNumber(orderNumber != null ? orderNumber : goods.map(Invoice::getOrderNumber).orElse(orderId.toString()));
        a.setSellerCompanyId(seller);
        a.setSellerName(goods.map(Invoice::getIssuerName).orElseGet(() -> companies.nameOf(seller)));
        a.setKind(CommissionAccrual.ACCRUAL);
        a.setSourceRef(orderId.toString());
        a.setOrderNet(Amounts.scale(net));
        a.setRate(CommissionCalculator.effectiveRate(commission, net));
        a.setCommission(Amounts.scale(commission));
        a.setPeriod(YearMonth.from(at.atZone(NexlifyTime.ZONE)).toString());
        a.setAccruedAt(at);
        accruals.save(a);
        events.commissionAccrued(orderId, seller, a.getOrderNet(), a.getCommission(), a.getPeriod());
    }

    /** GOODS credit note → negative accrual in the current period (vault 35 §4: commission reduced proportionally). */
    @Transactional
    public void accrueCorrection(Invoice original, Invoice correction) {
        if (original.getKind() != InvoiceKind.GOODS || original.getCommissionRate() == null) {
            return;
        }
        String ref = correction.getId().toString();
        if (accruals.findByOrderIdAndKindAndSourceRef(original.getOrderId(), CommissionAccrual.CORRECTION, ref).isPresent()) {
            return;
        }
        CommissionAccrual a = new CommissionAccrual();
        a.setId(UUID.randomUUID());
        a.setOrderId(original.getOrderId());
        a.setOrderNumber(original.getOrderNumber());
        a.setSellerCompanyId(original.getIssuerCompanyId());
        a.setSellerName(original.getIssuerName());
        a.setKind(CommissionAccrual.CORRECTION);
        a.setSourceRef(ref);
        a.setOrderNet(correction.getNet());
        a.setRate(original.getCommissionRate());
        a.setCommission(CommissionCalculator.forCorrection(correction.getNet(), original.getCommissionRate()));
        a.setAccruedAt(correction.getIssuedAt());
        a.setPeriod(YearMonth.from(correction.getIssuedAt().atZone(NexlifyTime.ZONE)).toString());
        accruals.save(a);
    }

    // ------------------------------------------------------------------------------- monthly invoice

    /**
     * One COMMISSION invoice per seller for all not yet invoiced accruals up to {@code period} (normally the
     * previous month). A non-positive sum (corrections only) is carried over. Re-running is a no-op
     * ({@code uq_commission_invoice}, accruals linked to the invoice).
     *
     * @return number of invoices issued
     */
    @Transactional
    public int invoicePeriod(YearMonth period) {
        Map<UUID, List<CommissionAccrual>> bySeller = new LinkedHashMap<>();
        for (CommissionAccrual a : accruals.findUninvoicedUpTo(period.toString())) {
            bySeller.computeIfAbsent(a.getSellerCompanyId(), k -> new ArrayList<>()).add(a);
        }
        UUID platformId = props.platform().companyId();
        int issued = 0;
        for (Map.Entry<UUID, List<CommissionAccrual>> e : bySeller.entrySet()) {
            Optional<Invoice> existing = invoices.findByKindAndIssuerCompanyIdAndBuyerCompanyIdAndPeriod(
                    InvoiceKind.COMMISSION, platformId, e.getKey(), period.toString());
            if (existing.isPresent()) {
                e.getValue().forEach(a -> a.setInvoiceId(existing.get().getId()));
                continue;
            }
            BigDecimal total = e.getValue().stream().map(CommissionAccrual::getCommission)
                    .reduce(Amounts.ZERO, BigDecimal::add);
            if (total.signum() <= 0) {
                continue;
            }
            CompanyProfile platform = companies.resolve(new CompanyData(platformId, null, null, null, null));
            CompanyProfile seller = companies.resolve(new CompanyData(e.getKey(), null, null, null, null));
            List<InvoiceCalculator.LineInput> lines = e.getValue().stream()
                    .map(a -> new InvoiceCalculator.LineInput(null,
                            (CommissionAccrual.CORRECTION.equals(a.getKind()) ? "Korekta prowizji — " : "Prowizja platformy — ")
                                    + a.getOrderNumber() + " (" + a.getRate().stripTrailingZeros().toPlainString() + " %)",
                            BigDecimal.ONE, "usł.", a.getCommission(), props.commission().invoiceVatRate(), null, null))
                    .toList();
            Instant due = clock.instant().plus(java.time.Duration.ofDays(props.commission().invoicePaymentDays()));
            Invoice inv = factory.create(new InvoiceFactory.Spec(InvoiceKind.COMMISSION, platform, seller, platform.getName(),
                    null, null, period.atEndOfMonth(), due, lines));
            inv.setPeriod(period.toString());
            invoices.save(inv);
            e.getValue().forEach(a -> a.setInvoiceId(inv.getId()));
            documents.store(inv);
            events.invoiceIssued(inv);
            issued++;
        }
        return issued;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }
}
