package com.marianciuc.nexifly.billing.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyData;
import tools.jackson.databind.JsonNode;

/**
 * Payloads billing consumes, parsed leniently from the envelope {@code payload} (vault 06 §4.2, 35 §10).
 *
 * <p>Aligned with {@code docs/contracts/events/billing-commands.md} and {@code order-events.md} (orders lane):
 * {@code IssueInvoices.commission{ratePct, net}}, {@code expectedInvoiceKinds}, lines keyed by {@code offerId}
 * ({@code sku} falls back to it), {@code lineNet/lineVat/goodsNet/vat/totalGross} are informational (billing
 * recomputes and logs a mismatch); natural keys: IssueInvoices orderId+kind, IssueCreditNote orderId+disputeId
 * (or +reason ORDER_CANCELLED), RefundPayment orderId+reason. The contract sends only {@code seller/buyer.companyId},
 * so requisites come from users {@code billing-profile} / the local snapshot. Still accepted for compatibility: {@code seller}/{@code buyer} may carry {@code name, nip,
 * address, iban} (else users {@code billing-profile} is called); a line is {@code {sku, productId, name|productName,
 * qty|quantity, unit, unitPriceNet: money|string, vatRate, categoryId, commissionRatePct}}; {@code delivery} is
 * {@code {priceNet: money, vatRate, description?}}; root {@code commissionNet: money} and {@code sellerName} are
 * optional; {@code IssueCreditNote.disputeId} may be an id or a number ({@code disputeNumber} also accepted);
 * {@code RefundPayment} accepts optional {@code disputeId|disputeNumber}; money is {@code {"amount","currency"}} or
 * a decimal string/number.
 */
public final class Commands {

    private Commands() {
    }

    public record Line(String sku, String productId, String name, BigDecimal quantity, String unit,
                       BigDecimal unitPriceNet, BigDecimal vatRate, String categoryId, BigDecimal commissionRatePct) {
    }

    public record IssueInvoices(UUID orderId, String orderNumber, CompanyData seller, CompanyData buyer,
                                String sellerName, List<Line> lines, BigDecimal deliveryPriceNet,
                                BigDecimal deliveryVatRate, String deliveryDescription, LocalDate saleDate,
                                Instant paymentDueAt, BigDecimal commissionNet, BigDecimal commissionRatePct,
                                java.util.Set<String> expectedInvoiceKinds, BigDecimal totalGross) {

        /** {@code expectedInvoiceKinds} when sent (billing-commands.md), else TRANSPORT iff delivery price &gt; 0. */
        public boolean expectsTransport() {
            if (expectedInvoiceKinds != null && !expectedInvoiceKinds.isEmpty()) {
                return expectedInvoiceKinds.contains("TRANSPORT");
            }
            return deliveryPriceNet != null && deliveryPriceNet.signum() > 0;
        }
    }

    public record CancelInvoices(UUID orderId, String reason) {
    }

    /** {@code disputeNumber} carries {@code disputeId} (UUID per billing-commands.md) or a number. */
    public record IssueCreditNote(UUID orderId, String invoiceKind, BigDecimal amountGross, String reason,
                                  String disputeNumber) {

        /** Natural idempotency key: orderId + disputeId, or orderId + reason (ORDER_CANCELLED). */
        public String naturalKey() {
            return disputeNumber != null ? "DISPUTE:" + disputeNumber : "REASON:" + reason;
        }
    }

    public record RefundPayment(UUID orderId, BigDecimal amount, String reason, String disputeNumber) {

        /** Not a message: billing's own order, on CancelInvoices, to return all money it still holds (no amount). */
        public static RefundPayment allHeld(UUID orderId, String reason) {
            return new RefundPayment(orderId, null, reason, null);
        }
    }

    public record OrderCompleted(UUID orderId, String orderNumber, UUID sellerCompanyId, BigDecimal goodsNet,
                                 BigDecimal commissionNet, Instant completedAt) {
    }

    /** {@code ShipmentDelivered{kind=TRANSFER}} → TRANSPORT invoice to the warehouse owner (vault 39 §6, WP-29). */
    public record TransferDelivered(UUID transferId, String transferNumber, UUID ownerCompanyId, BigDecimal priceNet,
                                    Instant deliveredAt) {
    }

    // ------------------------------------------------------------------------------------- parsing

    public static IssueInvoices issueInvoices(JsonNode p) {
        List<Line> lines = new ArrayList<>();
        JsonNode arr = p.get("lines");
        if (arr != null && arr.isArray()) {
            for (JsonNode l : arr) {
                lines.add(new Line(firstText(l, "sku", "offerId"), text(l, "productId"), firstText(l, "name", "productName", "description", "sku"),
                        decimal(l, "qty", "quantity"), firstText(l, "unit", "uom"), Amounts.fromJson(first(l, "unitPriceNet", "unitPrice")),
                        decimal(l, "vatRate"), text(l, "categoryId"), decimal(l, "commissionRatePct")));
            }
        }
        JsonNode delivery = p.get("delivery");
        JsonNode commission = p.get("commission");
        BigDecimal commissionNet = Amounts.fromJson(p.get("commissionNet"));
        BigDecimal commissionRate = null;
        if (commission != null && commission.isObject()) {
            if (commissionNet == null) commissionNet = Amounts.fromJson(commission.get("net"));
            commissionRate = decimal(commission, "ratePct");
        }
        java.util.Set<String> kinds = new java.util.LinkedHashSet<>();
        JsonNode k = p.get("expectedInvoiceKinds");
        if (k != null && k.isArray()) {
            k.forEach(n -> kinds.add(n.asString()));
        }
        return new IssueInvoices(uuid(p, "orderId"), text(p, "orderNumber"), company(p.get("seller"), p, "sellerCompanyId"),
                company(p.get("buyer"), p, "buyerCompanyId"), firstText(p, "sellerName"), lines,
                delivery == null ? null : Amounts.fromJson(first(delivery, "priceNet", "price")),
                delivery == null ? null : decimal(delivery, "vatRate"),
                delivery == null ? null : text(delivery, "description"),
                date(text(p, "saleDate")), instant(text(p, "paymentDueAt")), commissionNet, commissionRate, kinds,
                Amounts.fromJson(p.get("totalGross")));
    }

    public static CancelInvoices cancelInvoices(JsonNode p) {
        return new CancelInvoices(uuid(p, "orderId"), text(p, "reason"));
    }

    public static IssueCreditNote issueCreditNote(JsonNode p) {
        return new IssueCreditNote(uuid(p, "orderId"), firstText(p, "invoiceKind"), Amounts.fromJson(first(p, "amountGross", "amount")),
                firstText(p, "reason"), firstText(p, "disputeNumber", "disputeId"));
    }

    public static RefundPayment refundPayment(JsonNode p) {
        BigDecimal amount = Amounts.fromJson(p.get("amount"));
        if (amount == null) {
            throw new IllegalArgumentException("RefundPayment without amount");
        }
        return new RefundPayment(uuid(p, "orderId"), amount, firstText(p, "reason"),
                firstText(p, "disputeNumber", "disputeId"));
    }

    public static OrderCompleted orderCompleted(JsonNode p) {
        return new OrderCompleted(uuid(p, "orderId"), text(p, "orderNumber"), uuid(p, "sellerCompanyId"),
                Amounts.fromJson(p.get("goodsNet")), Amounts.fromJson(p.get("commissionNet")), instant(text(p, "completedAt")));
    }

    public static TransferDelivered transferDelivered(JsonNode p) {
        return new TransferDelivered(uuid(p, "transferId"), firstText(p, "transferNumber", "shipmentNumber"),
                uuidAny(p, "ownerCompanyId", "sellerCompanyId"), Amounts.fromJson(first(p, "priceNet", "transportPriceNet")),
                instant(firstText(p, "deliveredAt", "at")));
    }

    // ------------------------------------------------------------------------------------- helpers

    private static CompanyData company(JsonNode node, JsonNode root, String rootIdField) {
        if (node == null || node.isNull()) {
            UUID id = uuid(root, rootIdField);
            return id == null ? null : new CompanyData(id, null, null, null, null);
        }
        if (!node.isObject()) {
            return new CompanyData(UUID.fromString(node.asString()), null, null, null, null);
        }
        return new CompanyData(uuidAny(node, "companyId", "id"), firstText(node, "name", "legalName"),
                firstText(node, "nip", "taxId"), firstText(node, "address"), firstText(node, "iban", "bankAccount"));
    }

    static JsonNode first(JsonNode n, String... names) {
        for (String name : names) {
            JsonNode v = n.get(name);
            if (v != null && !v.isNull()) {
                return v;
            }
        }
        return null;
    }

    static String text(JsonNode n, String name) {
        JsonNode v = n.get(name);
        return v == null || v.isNull() ? null : v.asString();
    }

    static String firstText(JsonNode n, String... names) {
        JsonNode v = first(n, names);
        if (v == null) {
            return null;
        }
        String s = v.isObject() ? null : v.asString();
        return s == null || s.isBlank() ? null : s;
    }

    static BigDecimal decimal(JsonNode n, String... names) {
        JsonNode v = first(n, names);
        if (v == null) {
            return null;
        }
        return v.isNumber() ? v.decimalValue() : new BigDecimal(v.asString().trim());
    }

    static UUID uuid(JsonNode n, String name) {
        String s = text(n, name);
        return s == null || s.isBlank() ? null : UUID.fromString(s);
    }

    static UUID uuidAny(JsonNode n, String... names) {
        String s = firstText(n, names);
        return s == null ? null : UUID.fromString(s);
    }

    static LocalDate date(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.length() > 10 ? instant(s).atZone(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toLocalDate()
                : LocalDate.parse(s);
    }

    static Instant instant(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            return OffsetDateTime.parse(s).toInstant();
        }
    }
}
