package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.Actions;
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
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Invoice entity → wire shapes of direct invoices. */
@Component
@RequiredArgsConstructor
public class DirectInvoiceViews {

    private final InvoiceRepository invoices;

    /** Cancel is allowed for a pro forma and while KSeF does not hold the invoice (spec §11.4). */
    static boolean cancellable(Invoice inv) {
        return inv.getKind() == InvoiceKind.PROFORMA
                || inv.getKsefStatus() == KsefStatus.NOT_APPLICABLE || inv.getKsefStatus() == KsefStatus.REJECTED;
    }

    public DirectInvoiceView view(Invoice inv, CurrentUser user) {
        boolean issuer = user.roles().stream().anyMatch(DirectInvoiceRoles.ISSUER_ROLES::contains);
        List<RefView> corrections = invoices.findByCorrectsInvoiceIdIn(List.of(inv.getId())).stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt))
                .map(c -> new RefView(c.getId().toString(), c.getNumber(), Amounts.str(c.getGross())))
                .toList();
        String correctsNumber = inv.getCorrectsInvoiceId() == null ? null
                : invoices.findById(inv.getCorrectsInvoiceId()).map(Invoice::getNumber).orElse(null);
        Map<String, BigDecimal> netByCode = new LinkedHashMap<>();
        inv.getLines().forEach(l -> netByCode.merge(l.getVatCode(), l.getNet(), BigDecimal::add));
        List<RateTotalView> totals = DirectInvoiceMath.totalsByCode(netByCode).stream()
                .map(t -> new RateTotalView(t.vatCode(), Amounts.str(t.net()), Amounts.str(t.vat()), Amounts.str(t.gross())))
                .toList();
        boolean open = inv.getStatus() != InvoiceStatus.CANCELLED;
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
                Amounts.str(inv.getNet()), Amounts.str(inv.getVat()), Amounts.str(inv.getGross()), Amounts.str(Amounts.ZERO),
                inv.getKsefStatus().name(), inv.getKsefNumber(), inv.getKsefErrorCode(), inv.getKsefErrorText(),
                str(inv.getKsefAcceptedAt()), str(inv.getCorrectsInvoiceId()), correctsNumber, inv.getReason(),
                inv.getLines().stream().map(DirectInvoiceViews::line).toList(), totals, corrections, List.of(),
                false, false,
                new Actions(issuer && open && cancellable(inv), false, false));
    }

    static DirectInvoiceSummary summary(Invoice inv) {
        return new DirectInvoiceSummary(inv.getId().toString(), inv.getNumber(), inv.getKind().name(), inv.getFaKind(),
                inv.getStatus().name(), str(inv.getSalesOrderId()), inv.getSalesOrderNumber(), inv.getBuyerName(),
                inv.getIssuedAt().toString(), Amounts.str(inv.getNet()), Amounts.str(inv.getGross()),
                inv.getKsefStatus().name(), inv.getKsefNumber());
    }

    static LineView line(InvoiceLine l) {
        return new LineView(l.getId().toString(), l.getLineNo(), str(l.getSalesOrderLineId()), l.getSku(), l.getName(),
                qty(l.getQuantity()), l.getUnit(), price(l.getUnitPriceNet()), l.getVatCode(), Amounts.str(l.getNet()),
                Amounts.str(l.getVat()), Amounts.str(l.getGross()), qty(l.getBeforeQuantity()),
                price(l.getBeforeUnitPriceNet()), l.getBeforeVatCode(), Amounts.strOrNull(l.getBeforeNet()));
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
