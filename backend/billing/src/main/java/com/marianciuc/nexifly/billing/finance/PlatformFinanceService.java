package com.marianciuc.nexifly.billing.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.commission.CommissionAccrual;
import com.marianciuc.nexifly.billing.commission.CommissionAccrualRepository;
import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.InvoiceViews;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.billing.payment.Refund;
import com.marianciuc.nexifly.billing.payment.RefundRepository;
import com.marianciuc.nexifly.billing.payment.RefundService;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform finance workspace (SCR-601…608). Revenue = commission accrued + TRANSPORT invoices net (the platform
 * is the issuer of transport; the carrier cost — hence the true logistics margin — is analytics' profit model,
 * vault 35 §7). GMV = GOODS invoices net issued in the month.
 */
@Service
@RequiredArgsConstructor
public class PlatformFinanceService {

    private final InvoiceRepository invoices;
    private final CommissionAccrualRepository accruals;
    private final CommissionService commissions;
    private final BankTransferRepository transfers;
    private final RefundRepository refunds;
    private final RefundService refundService;
    private final PaymentService paymentService;
    private final BillingProperties props;
    private final Clock clock;

    // ----------------------------------------------------------------------------------------- SCR-601

    @Transactional(readOnly = true)
    public FinanceDtos.PlatformFinanceSummary summary(String periodParam) {
        YearMonth current = YearMonth.now(clock.withZone(NexlifyTime.ZONE));
        YearMonth period = parsePeriod(periodParam, current);
        List<Invoice> window = invoices.findIssuedBetween(start(period.minusMonths(5)), start(period.plusMonths(1)));
        List<CommissionAccrual> allAccruals = accruals.findAllByOrderByAccruedAtDesc();

        Map<YearMonth, BigDecimal> gmv = sumBy(window, InvoiceKind.GOODS);
        Map<YearMonth, BigDecimal> transport = sumBy(window, InvoiceKind.TRANSPORT);
        Map<YearMonth, BigDecimal> commission = allAccruals.stream().collect(Collectors.groupingBy(
                a -> YearMonth.parse(a.getPeriod()), Collectors.reducing(Amounts.ZERO, CommissionAccrual::getCommission, BigDecimal::add)));

        BigDecimal gmvNow = gmv.getOrDefault(period, Amounts.ZERO);
        BigDecimal gmvPrev = gmv.getOrDefault(period.minusMonths(1), Amounts.ZERO);
        BigDecimal revNow = commission.getOrDefault(period, Amounts.ZERO).add(transport.getOrDefault(period, Amounts.ZERO));
        BigDecimal revPrev = commission.getOrDefault(period.minusMonths(1), Amounts.ZERO)
                .add(transport.getOrDefault(period.minusMonths(1), Amounts.ZERO));
        BigDecimal takeNow = pct(revNow, gmvNow);
        BigDecimal takePrev = pct(revPrev, gmvPrev);

        List<FinanceDtos.PlatformFinanceMonth> months = new ArrayList<>();
        for (int i = 5; i >= 0; i--) {
            YearMonth m = period.minusMonths(i);
            months.add(new FinanceDtos.PlatformFinanceMonth(m.toString(),
                    InvoiceViews.num(commission.getOrDefault(m, Amounts.ZERO)),
                    InvoiceViews.num(transport.getOrDefault(m, Amounts.ZERO)), 0));
        }
        List<CommissionAccrual> inPeriod = allAccruals.stream().filter(a -> a.getPeriod().equals(period.toString())).toList();
        int pending = (int) inPeriod.stream().filter(a -> a.getInvoiceId() == null).count();
        int sellersToInvoice = (int) allAccruals.stream().filter(a -> a.getInvoiceId() == null)
                .map(CommissionAccrual::getSellerCompanyId).distinct().count();
        List<CommissionService.RateView> rates = commissions.rates();
        String lastRateChange = commissions.history().stream().filter(h -> !h.scheduled())
                .map(CommissionService.RateChangeView::validFrom).findFirst().orElse("");
        int unassigned = (int) transfers.findAll().stream().filter(t -> !"ASSIGNED".equals(t.getStatus())).count();
        int refundsToDo = (int) refunds.countByModeAndStatus("MANUAL", Refund.TO_DO);
        LocalDate asOf = window.stream().filter(i -> YearMonth.from(i.getIssuedAt().atZone(NexlifyTime.ZONE)).equals(period))
                .map(i -> i.getIssuedAt().atZone(NexlifyTime.ZONE).toLocalDate()).max(LocalDate::compareTo)
                .orElse(period.equals(current) ? LocalDate.now(clock.withZone(NexlifyTime.ZONE)) : period.atEndOfMonth());
        List<Number> target = props.finance().takeRateTarget().stream().map(InvoiceViews::num).toList();
        return new FinanceDtos.PlatformFinanceSummary(period.toString(), asOf.toString(), Amounts.str(gmvNow),
                deltaPct(gmvNow, gmvPrev), Amounts.str(revNow), deltaPct(revNow, revPrev), InvoiceViews.num(takeNow),
                InvoiceViews.num(takeNow.subtract(takePrev)), target,
                (int) invoices.countByKindAndPeriod(InvoiceKind.COMMISSION, period.toString()), sellersToInvoice, months,
                new FinanceDtos.Shortcuts(inPeriod.size(), pending, rates.size(), lastRateChange, unassigned, refundsToDo));
    }

    // ----------------------------------------------------------------------------------------- SCR-602

    @Transactional(readOnly = true)
    public List<FinanceDtos.CommissionAccrual> accruals() {
        List<CommissionAccrual> all = accruals.findAllByOrderByAccruedAtDesc();
        Map<UUID, String> numbers = invoices.findAllById(all.stream().map(CommissionAccrual::getInvoiceId)
                        .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Invoice::getId, Invoice::getNumber));
        return all.stream().map(a -> new FinanceDtos.CommissionAccrual(a.getId().toString(), a.getOrderNumber(),
                a.getSellerName(), Amounts.str(a.getOrderNet()), InvoiceViews.num(a.getRate()), Amounts.str(a.getCommission()),
                a.getInvoiceId() == null ? null : numbers.get(a.getInvoiceId()),
                CommissionAccrual.CORRECTION.equals(a.getKind()) ? "CORRECTION" : a.getInvoiceId() == null ? "ACCRUED" : "INVOICED",
                a.getPeriod(), a.getAccruedAt().toString())).toList();
    }

    // ----------------------------------------------------------------------------------------- SCR-603

    public List<FinanceDtos.CommissionRate> rates() {
        return commissions.rates().stream().map(PlatformFinanceService::rate).toList();
    }

    public List<FinanceDtos.CommissionRateChange> rateHistory() {
        return commissions.history().stream().map(h -> new FinanceDtos.CommissionRateChange(h.id(), h.category(),
                InvoiceViews.num(h.from()), InvoiceViews.num(h.to()), h.validFrom(), h.by(), h.scheduled())).toList();
    }

    public FinanceDtos.CommissionRate setRate(FinanceDtos.SetCommissionRateInput input, String by) {
        LocalDate validFrom;
        try {
            validFrom = LocalDate.parse(input.validFrom().length() > 10 ? input.validFrom().substring(0, 10) : input.validFrom());
        } catch (DateTimeParseException e) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "validFrom must be YYYY-MM-DD");
        }
        return rate(commissions.setRate(input.categoryId(), input.rate(), validFrom, by));
    }

    static FinanceDtos.CommissionRate rate(CommissionService.RateView v) {
        return new FinanceDtos.CommissionRate(v.categoryId(), v.category(), InvoiceViews.num(v.rate()), v.validFrom(),
                v.status(), v.previousRate() == null ? null : InvoiceViews.num(v.previousRate()), v.sellerCount());
    }

    // ----------------------------------------------------------------------------------------- SCR-604

    @Transactional(readOnly = true)
    public List<FinanceDtos.BankTransfer> transfers() {
        return transfers.findAllByOrderByBookedAtDescImportedAtDesc().stream().map(PlatformFinanceService::transfer).toList();
    }

    @Transactional(readOnly = true)
    public FinanceDtos.BankTransferStats transferStats() {
        List<BankTransfer> all = transfers.findAll();
        Instant weekAgo = clock.instant().minus(Duration.ofDays(7));
        List<BankTransfer> assigned7d = all.stream().filter(t -> t.getAssignedAt() != null && t.getAssignedAt().isAfter(weekAgo)).toList();
        List<BankTransfer> over = all.stream().filter(t -> t.getOverpayment().signum() > 0).toList();
        long importedUnassigned7d = all.stream().filter(t -> !"ASSIGNED".equals(t.getStatus()) && t.getImportedAt().isAfter(weekAgo)).count();
        Instant lastImport = all.stream().map(BankTransfer::getImportedAt).max(Instant::compareTo).orElse(clock.instant());
        return new FinanceDtos.BankTransferStats(lastImport.toString(), assigned7d.size(),
                Amounts.str(assigned7d.stream().map(BankTransfer::getAmount).reduce(Amounts.ZERO, BigDecimal::add)),
                over.size(), Amounts.str(over.stream().map(BankTransfer::getOverpayment).reduce(Amounts.ZERO, BigDecimal::add)),
                (int) (importedUnassigned7d - assigned7d.size()));
    }

    /**
     * Matches a statement line to an invoice by number and books it as a bank transfer (up to the balance; the
     * rest is recorded as overpayment).
     */
    @Transactional
    public FinanceDtos.BankTransfer assign(UUID transferId, String invoiceNumber) {
        BankTransfer t = transfers.findById(transferId).orElseThrow(() -> new NotFoundException("Transfer " + transferId));
        if ("ASSIGNED".equals(t.getStatus())) {
            throw new ConflictException(BillingErrors.TRANSFER_ALREADY_ASSIGNED, t.getAssignedInvoice());
        }
        Invoice inv = invoices.findByNumber(invoiceNumber.trim()).stream()
                .filter(i -> i.getKind() != InvoiceKind.CORRECTION)
                .max(java.util.Comparator.comparing(Invoice::getIssuedAt))
                .orElseThrow(() -> new NotFoundException("Invoice " + invoiceNumber));
        if (!inv.acceptsPayments() || inv.balance().signum() == 0) {
            throw BillingErrors.notPayable("Invoice " + inv.getNumber() + " is " + inv.getStatus());
        }
        BigDecimal booked = t.getAmount().min(inv.balance());
        paymentService.bookTransfer(inv, booked, t.getBookedAt().atTime(12, 0).atZone(NexlifyTime.ZONE).toInstant(),
                "MT940/" + t.getId().toString().substring(0, 8), TenantContext.current().map(u -> u.userId()).orElse(null));
        t.setOverpayment(Amounts.scale(t.getAmount().subtract(booked)));
        t.setAssignedInvoice(inv.getNumber());
        t.setStatus("ASSIGNED");
        t.setAssignedAt(clock.instant());
        t.setAssignedBy(TenantContext.current().map(u -> u.userId()).orElse(null));
        return transfer(t);
    }

    static FinanceDtos.BankTransfer transfer(BankTransfer t) {
        return new FinanceDtos.BankTransfer(t.getId().toString(), t.getBookedAt().toString(), t.getSenderAccount(),
                t.getSenderName(), Amounts.str(t.getAmount()), t.getSuggestedInvoice(), t.getAssignedInvoice(), t.getStatus());
    }

    // ----------------------------------------------------------------------------------------- SCR-608

    @Transactional(readOnly = true)
    public List<FinanceDtos.ManualRefund> manualRefunds() {
        return refunds.findByModeOrderByCreatedAtDesc("MANUAL").stream().map(PlatformFinanceService::refund).toList();
    }

    public FinanceDtos.ManualRefund execute(String refundRef) {
        UUID id;
        try {
            id = UUID.fromString(refundRef);
        } catch (IllegalArgumentException e) {
            id = refunds.findByNumber(refundRef).map(Refund::getId)
                    .orElseThrow(() -> new NotFoundException("Refund " + refundRef));
        }
        return refund(refundService.execute(id, TenantContext.current().map(u -> u.userId()).orElse(null)));
    }

    static FinanceDtos.ManualRefund refund(Refund r) {
        return new FinanceDtos.ManualRefund(r.getId().toString(), r.getNumber(), r.getBasis(), r.getBasisKind(),
                r.getBuyerName(), Amounts.str(r.getAmount()), r.getCardLast4() == null ? "" : r.getCardLast4(),
                Refund.REFUNDED.equals(r.getStatus()) ? "REFUNDED" : "TO_DO",
                r.getRefundedAt() == null ? null : r.getRefundedAt().toString());
    }

    // ----------------------------------------------------------------------------------------- helpers

    private Map<YearMonth, BigDecimal> sumBy(List<Invoice> list, InvoiceKind kind) {
        return list.stream().filter(i -> i.getKind() == kind && i.getStatus() != InvoiceStatus.CANCELLED && i.getTransferId() == null)
                .collect(Collectors.groupingBy(i -> YearMonth.from(i.getIssuedAt().atZone(NexlifyTime.ZONE)),
                        Collectors.reducing(Amounts.ZERO, Invoice::getNet, BigDecimal::add)));
    }

    private static Instant start(YearMonth m) {
        return m.atDay(1).atStartOfDay(NexlifyTime.ZONE).toInstant();
    }

    private static YearMonth parsePeriod(String raw, YearMonth fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return YearMonth.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "period must be YYYY-MM");
        }
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(Amounts.HUNDRED).divide(whole, 2, RoundingMode.HALF_UP);
    }

    private static Number deltaPct(BigDecimal now, BigDecimal prev) {
        return prev.signum() == 0 ? 0 : InvoiceViews.num(now.subtract(prev).multiply(Amounts.HUNDRED).divide(prev, 1, RoundingMode.HALF_UP));
    }
}
