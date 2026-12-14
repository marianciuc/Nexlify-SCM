package com.marianciuc.nexifly.billing.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.InvoiceViews;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.payment.SellerPayoutSource;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.billing.web.dto.PaymentDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SCR-226 Finanse sprzedawcy: GOODS invoices the caller issued (+ its corrections), buyer payments, commission and
 * payouts. Payouts are the real provider transfers / financing payouts / bank payouts of WS-8; only STRIPE payments
 * without a transfer row (older data) keep the weekly forecast (Fridays, net of commission).
 */
@Service
@RequiredArgsConstructor
public class SellerFinanceService {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final Clock clock;
    private final List<SellerPayoutSource> payoutSources;

    @Transactional(readOnly = true)
    public FinanceDtos.SellerFinance finance() {
        UUID seller = TenantContext.requireCompanyId();
        List<Invoice> issued = invoices.findForIssuer(seller, EnumSet.of(InvoiceKind.GOODS, InvoiceKind.CORRECTION)).stream()
                .filter(i -> i.getStatus() != InvoiceStatus.CANCELLED)
                .toList();
        Map<UUID, Invoice> byId = issued.stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        List<Payment> received = payments.findByInvoiceIdIn(byId.keySet()).stream()
                .filter(p -> p.getStatus().settled())
                .toList();
        Map<UUID, List<Payment>> paymentsByInvoice = received.stream().collect(Collectors.groupingBy(Payment::getInvoiceId));

        List<FinanceDtos.SellerInvoice> invoiceRows = issued.stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt).reversed().thenComparing(Invoice::getNumber, Comparator.reverseOrder()))
                .map(i -> sellerInvoice(i, paymentsByInvoice.getOrDefault(i.getId(), List.of()), byId))
                .toList();

        List<PaymentDtos.SellerPayment> paymentRows = received.stream()
                .sorted(Comparator.comparing(SellerFinanceService::bookedAt).reversed())
                .map(p -> sellerPaymentOf(p, byId.get(p.getInvoiceId())))
                .toList();

        List<Invoice> open = issued.stream().filter(i -> i.getKind() == InvoiceKind.GOODS && i.balance().signum() > 0).toList();
        BigDecimal receivables = open.stream().map(Invoice::balance).reduce(Amounts.ZERO, BigDecimal::add);

        ZonedDateTime now = clock.instant().atZone(NexlifyTime.ZONE);
        YearMonth month = YearMonth.from(now);
        BigDecimal inflow = sumIn(received, month);
        BigDecimal inflowPrev = sumIn(received, month.minusMonths(1));
        BigDecimal commissionMonth = invoiceRows.stream()
                .filter(r -> r.commission() != null && YearMonth.from(Instant.parse(r.issuedAt()).atZone(NexlifyTime.ZONE)).equals(month))
                .map(r -> new BigDecimal(r.commission()))
                .reduce(Amounts.ZERO, BigDecimal::add);

        List<FinanceDtos.SellerPayout> payouts = payouts(seller, received, byId, now);
        FinanceDtos.SellerPayout next = payouts.stream().filter(p -> "PLANNED".equals(p.status()))
                .min(Comparator.comparing(FinanceDtos.SellerPayout::date)).orElse(null);
        return new FinanceDtos.SellerFinance(invoiceRows, paymentRows, payouts, Amounts.str(receivables), open.size(),
                Amounts.str(inflow), deltaPct(inflow, inflowPrev), Amounts.str(commissionMonth), next);
    }

    static FinanceDtos.SellerInvoice sellerInvoice(Invoice i, List<Payment> paid, Map<UUID, Invoice> byId) {
        boolean correction = i.getKind() == InvoiceKind.CORRECTION;
        String status = switch (i.getStatus()) {
            case CORRECTED -> "CORRECTED";
            case PAID -> "PAID";
            case PARTIALLY_PAID -> "PARTIALLY_PAID";
            case OVERDUE -> i.getPaid().signum() > 0 ? "PARTIALLY_PAID" : "ISSUED";
            default -> "ISSUED";
        };
        String method = correction ? "CORRECTION"
                : paid.stream().anyMatch(p -> p.getMethod() == Payment.Method.FINANCING) ? "FINANCING"
                : paid.stream().anyMatch(p -> p.getMethod() == Payment.Method.STRIPE) ? "STRIPE" : "TRANSFER";
        String commission = null;
        if (correction) {
            Invoice original = byId.get(i.getCorrectsInvoiceId());
            if (original != null && original.getCommissionRate() != null) {
                commission = Amounts.str(CommissionCalculator.forCorrection(i.getNet(), original.getCommissionRate()).negate());
            }
        } else if (i.getPaid().signum() > 0 && i.getCommissionNet() != null) {
            commission = Amounts.str(i.getCommissionNet().negate());
        }
        return new FinanceDtos.SellerInvoice(i.getNumber(), i.getNumber(),
                i.getOrderId() == null ? null : i.getOrderId().toString(), i.getOrderNumber(), i.getBuyerName(),
                correction ? "CORRECTION" : "GOODS", Amounts.str(i.getGross()), Amounts.str(i.getPaid()),
                Amounts.str(i.balance()), method, commission, status, i.getIssuedAt().toString());
    }

    public static PaymentDtos.SellerPayment sellerPaymentOf(Payment p, Invoice inv) {
        boolean stripe = p.getMethod() == Payment.Method.STRIPE;
        boolean financing = p.getMethod() == Payment.Method.FINANCING;
        String reference = p.getBankReference() != null ? p.getBankReference()
                : financing ? "Odroczona płatność"
                : stripe ? "Stripe · " + ("p24".equals(p.getChannel()) ? "Przelewy24" : "blik".equals(p.getChannel()) ? "BLIK" : "karta") : "";
        return new PaymentDtos.SellerPayment(p.getId().toString(), inv == null ? "" : inv.getNumber(),
                inv == null ? "" : inv.getBuyerName(), Amounts.str(p.getAmount()),
                financing ? "FINANCING" : stripe ? "STRIPE" : "TRANSFER",
                bookedAt(p).toString(), reference);
    }

    /**
     * Real flows first (WS-8: provider transfers, financing payouts, Stripe bank payouts); the weekly forecast (money
     * booked in a Mon–Sun week is paid out on the following Friday, minus commission) stays only for provider (STRIPE)
     * payments that have no transfer row — data from before WS-8. Bank-transfer payments reach the seller directly,
     * so they are no payout and not forecast.
     */
    private List<FinanceDtos.SellerPayout> payouts(UUID seller, List<Payment> received, Map<UUID, Invoice> byId, ZonedDateTime now) {
        List<FinanceDtos.SellerPayout> out = new ArrayList<>();
        Set<UUID> covered = new HashSet<>();
        for (SellerPayoutSource source : payoutSources) {
            covered.addAll(source.coveredPayments(seller));
            for (SellerPayoutSource.PayoutRow r : source.payoutsOf(seller)) {
                out.add(new FinanceDtos.SellerPayout(r.id(), r.date().toString(), Amounts.str(r.amount()), r.status(),
                        r.source().equals("FINANCING") || r.source().equals("STRIPE_TRANSFER") ? 1 : 0, r.source(),
                        r.orderNumber(), r.reference()));
            }
        }
        out.addAll(forecast(received.stream().filter(p -> p.getMethod() == Payment.Method.STRIPE)
                .filter(p -> !covered.contains(p.getId())).toList(), byId, now));
        out.sort(Comparator.comparing(FinanceDtos.SellerPayout::date).reversed());
        return out;
    }

    private List<FinanceDtos.SellerPayout> forecast(List<Payment> received, Map<UUID, Invoice> byId, ZonedDateTime now) {
        Map<LocalDate, List<Payment>> byFriday = new TreeMap<>(Comparator.reverseOrder());
        for (Payment p : received) {
            LocalDate booked = bookedAt(p).atZone(NexlifyTime.ZONE).toLocalDate();
            LocalDate friday = booked.with(TemporalAdjusters.next(DayOfWeek.FRIDAY));
            byFriday.computeIfAbsent(friday, k -> new ArrayList<>()).add(p);
        }
        List<FinanceDtos.SellerPayout> out = new ArrayList<>();
        LocalDate today = now.toLocalDate();
        for (Map.Entry<LocalDate, List<Payment>> e : byFriday.entrySet()) {
            BigDecimal amount = Amounts.ZERO;
            for (Payment p : e.getValue()) {
                Invoice inv = byId.get(p.getInvoiceId());
                BigDecimal share = inv != null && inv.getCommissionNet() != null && inv.getGross().signum() > 0
                        ? inv.getCommissionNet().multiply(p.getAmount()).divide(inv.getGross(), 2, RoundingMode.HALF_UP)
                        : Amounts.ZERO;
                amount = amount.add(p.getAmount().subtract(p.getRefundedAmount())).subtract(share);
            }
            int count = (int) e.getValue().stream().map(Payment::getInvoiceId).distinct().count();
            String date = e.getKey().atTime(12, 0).atZone(NexlifyTime.ZONE).toInstant().toString();
            out.add(new FinanceDtos.SellerPayout("po-" + e.getKey(), date, Amounts.str(amount),
                    e.getKey().isAfter(today) ? "PLANNED" : "PAID", count, "FORECAST", null, null));
        }
        return out;
    }

    private static BigDecimal sumIn(List<Payment> list, YearMonth month) {
        return list.stream().filter(p -> YearMonth.from(bookedAt(p).atZone(NexlifyTime.ZONE)).equals(month))
                .map(Payment::getAmount).reduce(Amounts.ZERO, BigDecimal::add);
    }

    static Number deltaPct(BigDecimal current, BigDecimal previous) {
        if (previous.signum() == 0) {
            return 0;
        }
        return InvoiceViews.num(current.subtract(previous).multiply(Amounts.HUNDRED).divide(previous, 1, RoundingMode.HALF_UP));
    }

    private static Instant bookedAt(Payment p) {
        return p.getBookedAt() != null ? p.getBookedAt() : p.getCreatedAt();
    }
}
