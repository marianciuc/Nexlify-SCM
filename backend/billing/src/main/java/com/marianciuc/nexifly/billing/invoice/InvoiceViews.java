package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side for SCR-109 / SCR-110: invoices in the {@code BuyerInvoice} shape. */
@Service
@RequiredArgsConstructor
public class InvoiceViews {

    private static final EnumSet<InvoiceKind> BUYER_KINDS = EnumSet.of(InvoiceKind.GOODS, InvoiceKind.TRANSPORT, InvoiceKind.CORRECTION);
    private static final EnumSet<InvoiceKind> SELLER_KINDS = EnumSet.of(InvoiceKind.GOODS, InvoiceKind.CORRECTION,
            InvoiceKind.PROFORMA, InvoiceKind.ADVANCE, InvoiceKind.DIRECT, InvoiceKind.DIRECT_CORRECTION);

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final InvoiceLookup lookup;
    private final InvoiceDocuments documents;

    /**
     * {@code role=buyer} (default): invoices addressed to the caller; {@code role=seller}: invoices it issued — the
     * kinds a port guards (the direct ones) only for a caller the port lets read them, the others for every caller.
     */
    @Transactional(readOnly = true)
    public List<InvoiceDtos.BuyerInvoice> list(String role) {
        UUID company = TenantContext.requireCompanyId();
        List<Invoice> list = "seller".equalsIgnoreCase(role)
                ? invoices.findForIssuer(company, SELLER_KINDS).stream().filter(documents::readable).toList()
                : invoices.findForBuyer(company, BUYER_KINDS);
        return toDtos(list);
    }

    /** One invoice; one a port guards (the direct kinds) only for a caller the port lets read it (403 / 404). */
    @Transactional(readOnly = true)
    public InvoiceDtos.BuyerInvoice get(String ref) {
        Invoice inv = lookup.require(ref);
        documents.checkAccess(inv);
        return toDtos(List.of(inv)).getFirst();
    }

    @Transactional
    public Pdf pdf(String ref) {
        Invoice inv = lookup.require(ref);
        documents.checkAccess(inv);
        return new Pdf(inv.getNumber().replace('/', '_') + ".pdf", documents.pdf(inv));
    }

    public record Pdf(String fileName, byte[] content) {
    }

    List<InvoiceDtos.BuyerInvoice> toDtos(List<Invoice> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = list.stream().map(Invoice::getId).toList();
        Map<UUID, List<Payment>> paymentsByInvoice = payments.findByInvoiceIdIn(ids).stream()
                .collect(Collectors.groupingBy(Payment::getInvoiceId));
        Map<UUID, List<Invoice>> correctionsByInvoice = invoices.findByCorrectsInvoiceIdIn(ids).stream()
                .collect(Collectors.groupingBy(Invoice::getCorrectsInvoiceId));
        Map<UUID, String> correctedNumbers = invoices.findAllById(list.stream().map(Invoice::getCorrectsInvoiceId)
                        .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Invoice::getId, Invoice::getNumber));
        List<InvoiceDtos.BuyerInvoice> out = new ArrayList<>();
        for (Invoice inv : list) {
            out.add(toDto(inv, paymentsByInvoice.getOrDefault(inv.getId(), List.of()),
                    correctionsByInvoice.getOrDefault(inv.getId(), List.of()), correctedNumbers.get(inv.getCorrectsInvoiceId())));
        }
        return out;
    }

    public static InvoiceDtos.BuyerInvoice toDto(Invoice inv, Collection<Payment> payments, Collection<Invoice> corrections,
                                          String correctsNumber) {
        List<InvoiceDtos.BuyerInvoiceLine> lines = inv.getLines().stream()
                .map(l -> new InvoiceDtos.BuyerInvoiceLine(l.getName(), num(l.getQuantity()), l.getUnit(),
                        Amounts.str(l.getUnitPriceNet()), num(l.getVatRate()), Amounts.str(l.getNet())))
                .toList();
        List<InvoiceDtos.BuyerInvoicePayment> pays = payments.stream()
                .filter(p -> p.getStatus().settled() || p.getStatus().open())
                .sorted(Comparator.comparing(InvoiceViews::paymentTime))
                .map(p -> new InvoiceDtos.BuyerInvoicePayment(p.getId().toString(), paymentTime(p).toString(),
                        p.getChannel(), reference(p), Amounts.str(p.getAmount()), p.getStatus().settled() ? "BOOKED" : "PENDING"))
                .toList();
        List<InvoiceDtos.BuyerInvoiceCorrection> corr = corrections.stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt))
                .map(c -> new InvoiceDtos.BuyerInvoiceCorrection(c.getNumber(), Amounts.str(c.getGross()),
                        c.getIssuedAt().toString(), c.getDisputeNumber() == null ? "" : c.getDisputeNumber()))
                .toList();
        boolean payable = inv.getKind() != InvoiceKind.CORRECTION && inv.acceptsPayments() && inv.balance().signum() > 0;
        return new InvoiceDtos.BuyerInvoice(
                inv.getNumber(),
                inv.getNumber(),
                inv.getKind() == InvoiceKind.COMMISSION ? InvoiceKind.GOODS.name() : inv.getKind().name(),
                new InvoiceDtos.InvoiceParty(inv.getIssuerName(), inv.getIssuerNip(), inv.getIssuerIban()),
                inv.getOrderId() == null ? "" : inv.getOrderId().toString(),
                inv.getOrderNumber() == null ? "" : inv.getOrderNumber(),
                inv.getSellerName(),
                inv.getIssuedAt().toString(),
                inv.getSaleDate().toString(),
                inv.getDueAt() == null ? null : inv.getDueAt().toString(),
                lines,
                Amounts.str(inv.getNet()),
                Amounts.str(inv.getVat()),
                Amounts.str(inv.getGross()),
                Amounts.str(inv.getPaid()),
                Amounts.str(inv.balance()),
                inv.getStatus().name(),
                pays,
                corr,
                inv.getKind() == InvoiceKind.CORRECTION ? correctsNumber : null,
                inv.getKsefNumber() == null ? "" : inv.getKsefNumber(),
                payable);
    }

    static Instant paymentTime(Payment p) {
        return p.getBookedAt() != null ? p.getBookedAt() : p.getCreatedAt();
    }

    static String reference(Payment p) {
        if (p.getBankReference() != null) {
            return p.getBankReference();
        }
        if (p.getStripePaymentIntentId() != null) {
            return p.getStripePaymentIntentId();
        }
        return "Stripe";
    }

    /** JSON number without exponent notation: integers as long, otherwise double. */
    public static Number num(BigDecimal value) {
        if (value == null) {
            return 0;
        }
        BigDecimal v = value.stripTrailingZeros();
        if (v.scale() <= 0) {
            return Long.valueOf(v.longValue()); // no ternary: long/double would be promoted to double
        }
        return Double.valueOf(v.doubleValue());
    }
}
