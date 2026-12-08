package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.Actions;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.AdvanceRefView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceSummary;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.LineView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.Party;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.RateTotalView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.RefView;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissions;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Invoice entity → wire shapes of direct invoices. */
@Component
@RequiredArgsConstructor
public class DirectInvoiceViews {

    private final InvoiceRepository invoices;
    private final InvoiceAdvanceRepository advances;
    private final InvoiceRateTotals rateTotals;
    private final KsefSubmissions ksef;
    private final EntityManager em;
    private final Clock clock;

    /** The five payment fields of a view or a list row (WS-4 spec §5.8.4); amounts null for a non-item. */
    record Payment(String payable, String settled, String open, String status, Integer daysOverdue) {

        static Payment of(Invoice inv, LocalDate today) {
            String status = InvoiceSettlementState.status(inv).name();
            if (!InvoiceSettlementState.isItem(inv)) {
                return new Payment(null, null, null, status, null);
            }
            return new Payment(Amounts.str(InvoiceSettlementState.payable(inv)),
                    Amounts.str(InvoiceSettlementState.settled(inv)), Amounts.str(InvoiceSettlementState.open(inv)),
                    status, InvoiceSettlementState.daysOverdue(inv, today));
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    /**
     * Cancel is allowed for a pro forma and while KSeF does not hold the invoice (spec §11.4). A rejection as
     * {@code KSEF_DUPLICATE_UNRESOLVED} is not cancellable: KSeF answered "duplicate", so a copy exists there — it can
     * only be sent again.
     */
    static boolean cancellable(Invoice inv) {
        return inv.getKind() == InvoiceKind.PROFORMA || inv.getKsefStatus() == KsefStatus.NOT_APPLICABLE
                || (inv.getKsefStatus() == KsefStatus.REJECTED
                && !KsefSubmissions.DUPLICATE_UNRESOLVED.equals(inv.getKsefErrorCode()));
    }

    /** KSeF rejected the invoice: it can be sent again (or cancelled); the very predicate of the retry endpoint. */
    static boolean canRetryKsef(Invoice inv) {
        return KsefSubmissions.retryable(inv);
    }

    /** VAT, settlement and advance invoices that KSeF holds or that are outside KSeF (the correction's own checks). */
    static boolean correctable(Invoice inv) {
        return (inv.getKind() == InvoiceKind.DIRECT || inv.getKind() == InvoiceKind.ADVANCE)
                && (inv.getKsefStatus() == KsefStatus.NOT_APPLICABLE || inv.getKsefStatus() == KsefStatus.ACCEPTED);
    }

    /** An advance that a non-cancelled settlement invoice deducts cannot be cancelled (plan decision 6). */
    boolean deductedByLiveSettlement(Invoice inv) {
        return inv.getKind() == InvoiceKind.ADVANCE
                && !advances.findLiveByAdvanceInvoiceIdIn(List.of(inv.getId())).isEmpty();
    }

    /**
     * An advance that a non-cancelled settlement invoice of its order issued no earlier than it names in its FA(3)
     * document (every counting advance issued before a ROZ is referenced there, whatever the ROZ deducted from it —
     * {@code Fa3Mapper.advanceRefs}) cannot be cancelled either (review M3), also when that ROZ deducted nothing.
     */
    boolean referencedByLiveSettlement(Invoice inv) {
        if (inv.getKind() != InvoiceKind.ADVANCE || inv.getSalesOrderId() == null) {
            return false;
        }
        Instant latest = latestLiveSettlements(List.of(inv)).get(inv.getSalesOrderId());
        return latest != null && !latest.isBefore(inv.getIssuedAt());
    }

    /** Issue time of the latest non-cancelled settlement invoice (ROZ) per sales order of the given advances. */
    private Map<UUID, Instant> latestLiveSettlements(List<Invoice> advanceRows) {
        List<UUID> orders = advanceRows.stream().map(Invoice::getSalesOrderId).filter(java.util.Objects::nonNull)
                .distinct().toList();
        if (orders.isEmpty()) {
            return Map.of();
        }
        List<UUID> companies = advanceRows.stream().map(Invoice::getIssuerCompanyId).distinct().toList();
        Map<UUID, Instant> out = new java.util.HashMap<>();
        em.createQuery("""
                        select i.salesOrderId, max(i.issuedAt) from Invoice i where i.issuerCompanyId in :companies
                        and i.salesOrderId in :orders and i.kind = :kind and i.faKind = 'ROZ' and i.status <> :cancelled
                        group by i.salesOrderId""", Object[].class)
                .setParameter("companies", companies)
                .setParameter("orders", orders)
                .setParameter("kind", InvoiceKind.DIRECT)
                .setParameter("cancelled", InvoiceStatus.CANCELLED)
                .getResultList()
                .forEach(r -> out.put((UUID) r[0], (Instant) r[1]));
        return out;
    }

    /** A live correction KSeF has not settled yet (PENDING, SENT or REJECTED): nothing may be built on it (review F2). */
    static boolean unsettledInKsef(Invoice correction) {
        KsefStatus s = correction.getKsefStatus();
        return CorrectionStates.live(correction)
                && (s == KsefStatus.PENDING || s == KsefStatus.SENT || s == KsefStatus.REJECTED);
    }

    /** What a settlement invoice deducted, per advance, oldest advance first. */
    private List<AdvanceRefView> deducted(Invoice inv) {
        if (inv.getKind() != InvoiceKind.DIRECT) {
            return List.of();
        }
        Map<UUID, BigDecimal> byAdvance = new LinkedHashMap<>();
        advances.findByInvoiceId(inv.getId()).forEach(a -> byAdvance.merge(a.getAdvanceInvoiceId(), a.getGross(),
                BigDecimal::add));
        if (byAdvance.isEmpty()) {
            return List.of();
        }
        return invoices.findAllById(byAdvance.keySet()).stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt).thenComparing(Invoice::getNumber))
                .map(a -> new AdvanceRefView(a.getId().toString(), a.getNumber(), Amounts.str(byAdvance.get(a.getId()))))
                .toList();
    }

    public DirectInvoiceView view(Invoice inv, CurrentUser user) {
        boolean issuer = user.roles().stream().anyMatch(DirectInvoiceRoles.ISSUER_ROLES::contains);
        List<Invoice> own = invoices.findByCorrectsInvoiceIdIn(List.of(inv.getId()));
        List<RefView> corrections = own.stream()
                .sorted(CorrectionStates.ISSUE_ORDER)
                .map(c -> new RefView(c.getId().toString(), c.getNumber(), Amounts.str(c.getGross())))
                .toList();
        Invoice original = inv.getCorrectsInvoiceId() == null ? null
                : invoices.findById(inv.getCorrectsInvoiceId()).orElse(null);
        String correctsNumber = original == null ? null : original.getNumber();
        List<Invoice> siblings = original == null ? List.of()
                : invoices.findByCorrectsInvoiceIdIn(List.of(original.getId()));
        List<RateTotalView> totals = inv.getKind() == InvoiceKind.DIRECT_CORRECTION ? correctionTotals(inv, rateTotals.find(inv.getId()))
                : totals(inv);
        List<AdvanceRefView> deducted = deducted(inv);
        BigDecimal deductedGross = deducted.stream().map(a -> new BigDecimal(a.deductedGross()))
                .reduce(Amounts.ZERO, BigDecimal::add);
        Payment payment = Payment.of(inv, today());
        return new DirectInvoiceView(
                inv.getId().toString(), inv.getNumber(), inv.getKind().name(), inv.getFaKind(), inv.getStatus().name(),
                str(inv.getSalesOrderId()), inv.getSalesOrderNumber(), str(inv.getBuyerCounterpartyId()),
                new Party(inv.getIssuerName(), blankToNull(inv.getIssuerNip()),
                        inv.getIssuerStreet() != null ? inv.getIssuerStreet() : blankToNull(inv.getIssuerAddress()),
                        inv.getIssuerPostalCode(), inv.getIssuerCity(), inv.getIssuerCountry()),
                new Party(inv.getBuyerName(), inv.getBuyerNip(), inv.getBuyerStreet(), inv.getBuyerPostalCode(),
                        inv.getBuyerCity(), inv.getBuyerCountry()),
                inv.getIssuedAt().toString(), inv.getSaleDate().toString(), str(inv.getSaleDateFrom()),
                inv.getDueAt() == null ? null : inv.getDueAt().atZone(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE)
                        .toLocalDate().toString(),
                inv.getPaymentMethod(), inv.isSplitPayment(), blankToNull(inv.getIssuerIban()),
                inv.getExemptionBasisKind(), inv.getExemptionBasisText(),
                Amounts.str(inv.getNet()), Amounts.str(inv.getVat()), Amounts.str(inv.getGross()), Amounts.str(deductedGross),
                inv.getKsefStatus().name(), inv.getKsefNumber(), inv.getKsefErrorCode(), inv.getKsefErrorText(),
                str(inv.getKsefAcceptedAt()), str(inv.getCorrectsInvoiceId()), correctsNumber, inv.getReason(),
                inv.getLines().stream().map(DirectInvoiceViews::line).toList(), totals, corrections, deducted,
                hasXml(inv), inv.getKsefStatus() == KsefStatus.ACCEPTED && ksef.hasUpo(inv.getId()),
                payment.payable(), payment.settled(), payment.open(), payment.status(), payment.daysOverdue(),
                actions(inv, issuer, () -> deductedByLiveSettlement(inv) || referencedByLiveSettlement(inv), own,
                        siblings));
    }

    /** True when the invoice has an FA(3) document or can build it on first read: every kind but a pro forma. */
    static boolean hasXml(Invoice inv) {
        return inv.getKind() != InvoiceKind.PROFORMA;
    }

    /**
     * The one rule set of {@code actions}, for the full view and the list rows alike. {@code own}: corrections of this
     * invoice; {@code siblings}: corrections of the original this one corrects (empty for a non-correction);
     * {@code deductedLive} (a live settlement invoice deducts or references the advance) is asked only when the other
     * conditions hold (it may cost a query). An invoice with a live correction KSeF has not settled (PENDING, SENT,
     * REJECTED) cannot be corrected again until that one is accepted or cancelled (review F2).
     */
    static Actions actions(Invoice inv, boolean issuer, java.util.function.BooleanSupplier deductedLive,
                           List<Invoice> own, List<Invoice> siblings) {
        boolean open = inv.getStatus() != InvoiceStatus.CANCELLED;
        return new Actions(issuer && open && cancellable(inv) && !deductedLive.getAsBoolean()
                && own.stream().noneMatch(CorrectionStates::live)
                && (inv.getKind() != InvoiceKind.DIRECT_CORRECTION || CorrectionStates.latestLive(inv, siblings)),
                issuer && open && correctable(inv) && own.stream().noneMatch(DirectInvoiceViews::unsettledInKsef),
                issuer && open && canRetryKsef(inv));
    }

    /**
     * Rows of a list with their actions, from three queries for the whole page (corrections of the rows, corrections
     * of the originals the correction rows correct, live settlements of the advance rows) — never one per row.
     */
    public List<DirectInvoiceSummary> summaries(List<Invoice> rows, CurrentUser user) {
        if (rows.isEmpty()) {
            return List.of();
        }
        boolean issuer = user.roles().stream().anyMatch(DirectInvoiceRoles.ISSUER_ROLES::contains);
        Map<UUID, List<Invoice>> corrections = invoices
                .findByCorrectsInvoiceIdIn(rows.stream().map(Invoice::getId).toList()).stream()
                .collect(java.util.stream.Collectors.groupingBy(Invoice::getCorrectsInvoiceId));
        List<UUID> originals = rows.stream().map(Invoice::getCorrectsInvoiceId).filter(java.util.Objects::nonNull)
                .distinct().toList();
        Map<UUID, List<Invoice>> byOriginal = originals.isEmpty() ? Map.of()
                : invoices.findByCorrectsInvoiceIdIn(originals).stream()
                .collect(java.util.stream.Collectors.groupingBy(Invoice::getCorrectsInvoiceId));
        List<UUID> advanceIds = rows.stream().filter(i -> i.getKind() == InvoiceKind.ADVANCE).map(Invoice::getId)
                .toList();
        java.util.Set<UUID> deducted = advanceIds.isEmpty() ? java.util.Set.of()
                : advances.findLiveByAdvanceInvoiceIdIn(advanceIds).stream().map(InvoiceAdvance::getAdvanceInvoiceId)
                .collect(java.util.stream.Collectors.toSet());
        Map<UUID, Instant> settlements = advanceIds.isEmpty() ? Map.of()
                : latestLiveSettlements(rows.stream().filter(i -> i.getKind() == InvoiceKind.ADVANCE).toList());
        java.util.function.Predicate<Invoice> referenced = i -> i.getKind() == InvoiceKind.ADVANCE
                && i.getSalesOrderId() != null && settlements.containsKey(i.getSalesOrderId())
                && !settlements.get(i.getSalesOrderId()).isBefore(i.getIssuedAt());
        LocalDate today = today();
        return rows.stream().map(i -> summary(i, today, actions(i, issuer,
                () -> deducted.contains(i.getId()) || referenced.test(i),
                corrections.getOrDefault(i.getId(), List.of()),
                i.getCorrectsInvoiceId() == null ? List.of() : byOriginal.getOrDefault(i.getCorrectsInvoiceId(), List.of())))).toList();
    }

    /**
     * Rate groups of the invoice's lines: VAT on the sum of the nets per code; for an advance the parts themselves
     * (their VAT is taken out of the gross, spec §4.5).
     */
    static List<RateTotalView> totals(Invoice inv) {
        if (inv.getKind() == InvoiceKind.ADVANCE) {
            return inv.getLines().stream()
                    .map(l -> new RateTotalView(l.getVatCode(), Amounts.str(l.getNet()), Amounts.str(l.getVat()),
                            Amounts.str(l.getGross())))
                    .toList();
        }
        Map<String, BigDecimal> netByCode = new LinkedHashMap<>();
        inv.getLines().forEach(l -> netByCode.merge(l.getVatCode(), l.getNet(), BigDecimal::add));
        return DirectInvoiceMath.totalsByCode(netByCode).stream().map(DirectInvoiceViews::total).toList();
    }

    private static RateTotalView total(DirectInvoiceMath.RateTotal t) {
        return new RateTotalView(t.vatCode(), Amounts.str(t.net()), Amounts.str(t.vat()), Amounts.str(t.gross()));
    }

    /**
     * Rate groups of a correction from what was stored at its issue only (never the current chain of corrections, which
     * later cancels change): the rows of {@code invoice_rate_totals} when it has them (every correction issued since
     * V3). A correction issued before that falls back to Δ net per code from its rows ({@code net_amount −
     * before_net_amount}); its Δ VAT is exact from the header when it touches one VAT code, and when it moves amounts
     * between codes it shows its per-code nets with {@code vat}/{@code gross} null (the header totals stay exact).
     */
    static List<RateTotalView> correctionTotals(Invoice inv, List<DirectInvoiceMath.RateTotal> stored) {
        if (!stored.isEmpty()) {
            return stored.stream().map(DirectInvoiceViews::total).toList();
        }
        Map<String, BigDecimal> netByCode = new LinkedHashMap<>();
        for (InvoiceLine r : inv.getLines()) {
            if (r.getBeforeVatCode() != null && r.getBeforeNet() != null) {
                netByCode.merge(r.getBeforeVatCode(), r.getBeforeNet().negate(), BigDecimal::add);
            }
            netByCode.merge(r.getVatCode(), r.getNet(), BigDecimal::add);
        }
        List<DirectInvoiceMath.RateTotal> codes = DirectInvoiceMath.totalsByCode(netByCode);
        if (codes.size() == 1) {
            return List.of(new RateTotalView(codes.getFirst().vatCode(), Amounts.str(inv.getNet()),
                    Amounts.str(inv.getVat()), Amounts.str(inv.getGross())));
        }
        return codes.stream().map(t -> new RateTotalView(t.vatCode(), Amounts.str(t.net()), null, null)).toList();
    }

    static DirectInvoiceSummary summary(Invoice inv, LocalDate today, Actions actions) {
        Payment payment = Payment.of(inv, today);
        return new DirectInvoiceSummary(inv.getId().toString(), inv.getNumber(), inv.getKind().name(), inv.getFaKind(),
                inv.getStatus().name(), str(inv.getSalesOrderId()), inv.getSalesOrderNumber(), inv.getBuyerName(),
                inv.getIssuedAt().toString(), Amounts.str(inv.getNet()), Amounts.str(inv.getGross()),
                inv.getKsefStatus().name(), inv.getKsefNumber(), inv.getKsefErrorCode(), inv.getKsefErrorText(),
                hasXml(inv), payment.payable(), payment.settled(), payment.open(), payment.status(),
                payment.daysOverdue(), actions);
    }

    static LineView line(InvoiceLine l) {
        return new LineView(l.getId().toString(), l.getLineNo(), str(l.getSalesOrderLineId()), l.getSku(), l.getName(),
                qty(l.getQuantity()), l.getUnit(), price(l.getUnitPriceNet()), l.getVatCode(), Amounts.str(l.getNet()),
                Amounts.str(l.getVat()), Amounts.str(l.getGross()), qty(l.getBeforeQuantity()),
                price(l.getBeforeUnitPriceNet()), l.getBeforeVatCode(), Amounts.strOrNull(l.getBeforeNet()),
                str(l.getCorrectsLineId()));
    }

    /** Quantity without trailing zeros ({@code "2"}, {@code "2.5"}). */
    static String qty(BigDecimal q) {
        if (q == null) {
            return null;
        }
        BigDecimal s = q.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    static String price(BigDecimal p) {
        return p == null ? null : p.setScale(4, java.math.RoundingMode.HALF_EVEN).toPlainString();
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
