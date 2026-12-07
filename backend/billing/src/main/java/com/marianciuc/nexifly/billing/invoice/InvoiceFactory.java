package com.marianciuc.nexifly.billing.invoice;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Builds a numbered invoice with the parties' snapshot and server-computed totals. */
@Component
@RequiredArgsConstructor
public class InvoiceFactory {

    private final DocumentNumbers numbers;
    private final Clock clock;

    public record Spec(InvoiceKind kind, CompanyProfile issuer, CompanyProfile buyer, String sellerName, UUID orderId,
                       String orderNumber, LocalDate saleDate, Instant dueAt, List<InvoiceCalculator.LineInput> lines) {
    }

    public Invoice create(Spec spec) {
        InvoiceCalculator.Totals totals = InvoiceCalculator.calculate(spec.lines());
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setKind(spec.kind());
        inv.setSourceType(spec.kind() == InvoiceKind.COMMISSION ? InvoiceSourceType.COMMISSION : InvoiceSourceType.ORDER);
        inv.setStatus(spec.kind() == InvoiceKind.CORRECTION ? InvoiceStatus.CORRECTED : InvoiceStatus.ISSUED);
        inv.setNumber(numbers.next(spec.issuer().getCompanyId(), spec.kind().series()));
        inv.setOrderId(spec.orderId());
        inv.setOrderNumber(spec.orderNumber());
        inv.setIssuerCompanyId(spec.issuer().getCompanyId());
        inv.setIssuerName(spec.issuer().getName());
        inv.setIssuerNip(spec.issuer().getNip());
        inv.setIssuerAddress(nz(spec.issuer().getAddress()));
        inv.setIssuerIban(nz(spec.issuer().getIban()));
        inv.setBuyerCompanyId(spec.buyer().getCompanyId());
        inv.setBuyerName(spec.buyer().getName());
        inv.setBuyerNip(spec.buyer().getNip());
        inv.setBuyerAddress(nz(spec.buyer().getAddress()));
        inv.setSellerName(spec.sellerName() != null ? spec.sellerName() : spec.issuer().getName());
        inv.setIssuedAt(clock.instant());
        inv.setSaleDate(spec.saleDate() != null ? spec.saleDate() : LocalDate.now(clock));
        inv.setDueAt(spec.dueAt());
        inv.setNet(totals.net());
        inv.setVat(totals.vat());
        inv.setGross(totals.gross());
        inv.setPaid(Amounts.ZERO);
        inv.setCredited(Amounts.ZERO);
        for (InvoiceCalculator.LineResult r : totals.lines()) {
            InvoiceLine line = new InvoiceLine();
            line.setId(UUID.randomUUID());
            line.setSku(r.input().sku());
            line.setName(r.input().name());
            line.setQuantity(r.input().quantity());
            line.setUnit(r.input().unit() == null || r.input().unit().isBlank() ? "szt." : r.input().unit());
            line.setUnitPriceNet(Amounts.scale(r.input().unitPriceNet()));
            line.setVatRate(r.input().vatRate());
            line.setNet(r.net());
            line.setVat(r.vat());
            line.setGross(r.gross());
            line.setCategoryId(r.input().categoryId());
            line.setCommissionRatePct(r.input().commissionRatePct());
            inv.addLine(line);
        }
        return inv;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
