package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;

import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.PurchaseOrderData;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** The supplier invoice register: registration, edits, corrections, payments and cancel (spec §5.10, §7.4, V8). */
@Tag("integration")
class PurchaseInvoiceIT extends SettlementItBase {

    private static final String PURCHASER = "PURCHASER";

    private LocalDate today;
    private UUID supplier;

    @BeforeEach
    void clockAndSupplier() {
        today = LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE);
        today(today); // 10:00 Warsaw: a whole second
        supplier = counterparty("Hurtownia Pasz sp. z o.o.", "5260250995", false, true);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    /** An invoice body: issued 3 days ago, net + vat = gross. */
    private Map<String, Object> input(UUID party, String number, String net, String vat, String gross) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("counterpartyId", party.toString());
        in.put("number", number);
        in.put("issueDate", today.minusDays(3).toString());
        in.put("net", net);
        in.put("vat", vat);
        in.put("gross", gross);
        return in;
    }

    private Map<String, Object> input(String number, String gross) {
        return input(supplier, number, gross, "0.00", gross);
    }

    private ResultActions register(Map<String, Object> in, String roles) throws Exception {
        return send(post(BASE + "/purchase-invoices"), in, roles);
    }

    private JsonNode registered(Map<String, Object> in) throws Exception {
        JsonNode v = body(register(in, FINANCE).andExpect(status().isCreated()));
        assertThat(v.get("status").asString()).isEqualTo("REGISTERED");
        return v;
    }

    private JsonNode view(String id, String roles) throws Exception {
        return body(send(get(BASE + "/purchase-invoices/{id}", id), null, roles).andExpect(status().isOk()));
    }

    private JsonNode view(String id) throws Exception {
        return view(id, FINANCE);
    }

    private ResultActions correct(String id, String number, String net, String vat, String gross) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("number", number);
        in.put("issueDate", today.toString());
        in.put("net", net);
        in.put("vat", vat);
        in.put("gross", gross);
        in.put("reason", "Rabat posprzedażowy");
        return send(post(BASE + "/purchase-invoices/{id}/corrections", id), in, FINANCE);
    }

    private JsonNode corrected(String id, String number, String gross) throws Exception {
        return body(correct(id, number, gross, "0.00", gross).andExpect(status().isCreated()));
    }

    private ResultActions cancelInvoice(String id, String reason) throws Exception {
        return send(post(BASE + "/purchase-invoices/{id}/cancel", id), reason == null ? "{}" : Map.of("reason", reason),
                FINANCE);
    }

    private ResultActions list(String query, String roles) throws Exception {
        return send(get(BASE + "/purchase-invoices" + query), null, roles);
    }

    private JsonNode list(String query) throws Exception {
        return body(list(query, FINANCE).andExpect(status().isOk()));
    }

    private static List<String> numbers(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.get("content").forEach(n -> out.add(n.get("number").asString()));
        return out;
    }

    /** A bank transfer to or from the supplier allocated to one purchase invoice. */
    private Map<String, Object> bankPay(String direction, String amount, String invoiceId, String rowAmount) {
        Map<String, Object> in = transfer(direction, supplier, amount, today);
        if (invoiceId != null) {
            in.put("allocations", List.of(row("PURCHASE_INVOICE", invoiceId, rowAmount)));
        }
        return in;
    }

    private JsonNode payOut(String amount, String invoiceId) throws Exception {
        return paid(bankPay("OUT", amount, invoiceId, amount));
    }

    private JsonNode payment(String paymentId) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", paymentId), null, FINANCE).andExpect(status().isOk()));
    }

    private int purchaseRows() {
        return jdbc.queryForObject("SELECT count(*) FROM purchase_invoices WHERE company_id = ?", Integer.class, seller);
    }

    private BigDecimal settledOfPurchase(String id) {
        return jdbc.queryForObject("SELECT settled_amount FROM purchase_invoices WHERE id = ?::uuid", BigDecimal.class, id);
    }

    private long auditCount(String action) {
        return jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ? AND action = ?", Long.class,
                seller, action);
    }

    private static DomainException down() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, "inventory down");
    }

    // ------------------------------------------------------------------------------------------ register

    @Test
    void registerWithDefaultDue() throws Exception {
        Map<String, Object> in = input(supplier, "FV/17/2026", "4000.00", "920.00", "4920.00");
        in.put("ksefNumber", "5260250995-20261204-AB12CD34EF56-7A");
        in.put("receivedDate", today.minusDays(2).toString());
        in.put("note", "Pasza luzem");
        JsonNode v = registered(in);

        assertThat(v.get("kind").asString()).isEqualTo("INVOICE");
        assertThat(v.get("number").asString()).isEqualTo("FV/17/2026");
        assertThat(v.get("dueDate").asString()).isEqualTo(today.minusDays(3).plusDays(14).toString());
        assertThat(v.get("issueDate").asString()).isEqualTo(today.minusDays(3).toString());
        assertThat(v.get("receivedDate").asString()).isEqualTo(today.minusDays(2).toString());
        assertThat(v.get("counterparty").get("id").asString()).isEqualTo(supplier.toString());
        assertThat(v.get("counterparty").get("name").asString()).isEqualTo("Hurtownia Pasz sp. z o.o.");
        assertThat(v.get("counterparty").get("nip").asString()).isEqualTo("5260250995");
        assertThat(v.get("net").asString()).isEqualTo("4000.00");
        assertThat(v.get("vat").asString()).isEqualTo("920.00");
        assertThat(v.get("gross").asString()).isEqualTo("4920.00");
        assertThat(v.get("adjustments").asString()).isEqualTo("0.00");
        assertThat(v.get("payable").asString()).isEqualTo("4920.00");
        assertThat(v.get("settled").asString()).isEqualTo("0.00");
        assertThat(v.get("open").asString()).isEqualTo("4920.00");
        assertThat(v.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(v.get("daysOverdue").asInt()).isZero();
        assertThat(v.get("splitPayment").asBoolean()).isFalse();
        assertThat(v.get("purchaseOrder").isNull()).isTrue();
        assertThat(v.get("note").asString()).isEqualTo("Pasza luzem");
        assertThat(v.get("allocations").size()).isZero();
        assertThat(v.get("corrections").size()).isZero();
        assertThat(v.get("createdAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(v.get("createdByEmail").isNull()).isFalse();
        assertThat(v.get("cancelledAt").isNull()).isTrue();
        JsonNode a = v.get("actions");
        assertThat(a.get("canEdit").asBoolean()).isTrue();
        assertThat(a.get("canEditAmounts").asBoolean()).isTrue();
        assertThat(a.get("canCorrect").asBoolean()).isTrue();
        assertThat(a.get("canCancel").asBoolean()).isTrue();
        assertThat(a.get("canPay").asBoolean()).isTrue();
        assertThat(a.get("canRefund").asBoolean()).isFalse();
        assertThat(auditActions()).containsExactly("PURCHASE_INVOICE_REGISTERED");

        // a supplier with another term, an explicit due date, MPP
        UUID slow = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(slow))).thenReturn(Optional.of(new CounterpartyData(slow, "Wolny", null,
                null, null, null, null, "PL", false, true, "ACTIVE", 30)));
        JsonNode thirty = registered(input(slow, "W/1", "10.00", "0.00", "10.00"));
        assertThat(thirty.get("dueDate").asString()).isEqualTo(today.minusDays(3).plusDays(30).toString());
        Map<String, Object> explicit = input("EXP/1", "10.00");
        explicit.put("dueDate", today.plusDays(60).toString());
        explicit.put("splitPayment", true);
        JsonNode e = registered(explicit);
        assertThat(e.get("dueDate").asString()).isEqualTo(today.plusDays(60).toString());
        assertThat(e.get("splitPayment").asBoolean()).isTrue();
        // GET and the list show the same
        assertThat(view(id(v)).get("number").asString()).isEqualTo("FV/17/2026");
    }

    @Test
    void notASupplierIs422() throws Exception {
        UUID customerOnly = counterparty("Tylko klient", "5833012343", true, false);
        register(input(customerOnly, "X/1", "10.00", "0.00", "10.00"), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("counterpartyId"));
        UUID unknown = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(unknown))).thenReturn(Optional.empty());
        register(input(unknown, "X/2", "10.00", "0.00", "10.00"), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"));
        assertThat(purchaseRows()).isZero();
        assertThat(auditActions()).isEmpty();
    }

    @Test
    void archivedSupplierAllowed() throws Exception {
        UUID archived = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(archived))).thenReturn(Optional.of(new CounterpartyData(archived,
                "Stary dostawca", null, "5260250995", null, null, null, "PL", false, true, "ARCHIVED", 14)));
        JsonNode v = registered(input(archived, "A/1", "10.00", "0.00", "10.00"));
        assertThat(v.get("counterparty").get("name").asString()).isEqualTo("Stary dostawca");
        assertThat(purchaseRows()).isEqualTo(1);
    }

    @Test
    void duplicateNumberPerSupplier409AllowedAfterCancel() throws Exception {
        JsonNode first = registered(input("FV/1", "100.00"));
        register(input("FV/1", "200.00"), FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_DUPLICATE"));
        assertThat(purchaseRows()).isEqualTo(1);
        // the same number at another supplier is fine
        UUID other = counterparty("Inny dostawca", "5833012343", false, true);
        registered(input(other, "FV/1", "100.00", "0.00", "100.00"));
        // a supplier correction uses the same number space
        correct(id(first), "FV/1", "-1.00", "0.00", "-1.00").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_DUPLICATE"));
        // after the cancel the number is free again; the cancelled row stays
        cancelInvoice(id(first), "Błąd rejestracji").andExpect(status().isOk());
        JsonNode again = registered(input("FV/1", "100.00"));
        assertThat(id(again)).isNotEqualTo(id(first));
        assertThat(purchaseRows()).isEqualTo(3);
        // an edit onto a taken number is refused too
        JsonNode second = registered(input("FV/2", "100.00"));
        send(put(BASE + "/purchase-invoices/{id}", id(second)), input("FV/1", "100.00"), FINANCE)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_DUPLICATE"));
    }

    @Test
    void poOfOtherSupplierIs422() throws Exception {
        UUID po = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        when(refs.purchaseOrder(eq(seller), eq(po))).thenReturn(Optional.of(new PurchaseOrderData(po, "ZZ/2026/0007",
                other, "CONFIRMED", new BigDecimal("100.00"))));
        Map<String, Object> in = input("FV/PO/1", "100.00");
        in.put("purchaseOrderId", po.toString());
        register(in, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("purchaseOrderId"));
        UUID unknown = UUID.randomUUID();
        when(refs.purchaseOrder(eq(seller), eq(unknown))).thenReturn(Optional.empty());
        in.put("purchaseOrderId", unknown.toString());
        register(in, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"));
        assertThat(purchaseRows()).isZero();

        UUID mine = UUID.randomUUID();
        when(refs.purchaseOrder(eq(seller), eq(mine))).thenReturn(Optional.of(new PurchaseOrderData(mine, "ZZ/2026/0008",
                supplier, "CONFIRMED", new BigDecimal("100.00"))));
        in.put("purchaseOrderId", mine.toString());
        JsonNode v = registered(in);
        assertThat(v.get("purchaseOrder").get("id").asString()).isEqualTo(mine.toString());
        assertThat(v.get("purchaseOrder").get("number").asString()).isEqualTo("ZZ/2026/0008");
        assertThat(list("").get("content").get(0).get("purchaseOrderNumber").asString()).isEqualTo("ZZ/2026/0008");
        // an edit may change the order (checked) or drop it
        send(put(BASE + "/purchase-invoices/{id}", id(v)), withOrder(in, other), FINANCE)
                .andExpect(status().isUnprocessableContent());
        in.remove("purchaseOrderId");
        assertThat(body(send(put(BASE + "/purchase-invoices/{id}", id(v)), in, FINANCE).andExpect(status().isOk()))
                .get("purchaseOrder").isNull()).isTrue();
    }

    private Map<String, Object> withOrder(Map<String, Object> in, UUID order) {
        Map<String, Object> copy = new LinkedHashMap<>(in);
        copy.put("purchaseOrderId", order.toString());
        when(refs.purchaseOrder(eq(seller), eq(order))).thenReturn(Optional.of(new PurchaseOrderData(order, "ZZ/9",
                UUID.randomUUID(), "CONFIRMED", BigDecimal.ONE)));
        return copy;
    }

    @Test
    void inventoryDownWithoutSnapshotIs503() throws Exception {
        UUID stranger = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(stranger))).thenThrow(down());
        register(input(stranger, "D/1", "10.00", "0.00", "10.00"), FINANCE).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(purchaseRows()).isZero();
        // with a snapshot (the supplier was resolved once) the register keeps working while inventory is down
        registered(input("D/2", "10.00"));
        when(refs.counterparty(eq(seller), any())).thenThrow(down());
        registered(input("D/3", "10.00"));
        // an unreachable purchase order is 503 as well
        UUID po = UUID.randomUUID();
        when(refs.purchaseOrder(eq(seller), eq(po))).thenThrow(down());
        Map<String, Object> in = input("D/4", "10.00");
        in.put("purchaseOrderId", po.toString());
        register(in, FINANCE).andExpect(status().isServiceUnavailable());
        assertThat(purchaseRows()).isEqualTo(2);
    }

    // ------------------------------------------------------------------------------------------ payments

    @Test
    void payByTransferAndKwUntilPaid() throws Exception {
        JsonNode inv = registered(input(supplier, "FV/17/2026", "4000.00", "920.00", "4920.00"));
        String k1 = cashRegister("K1", today.minusDays(10), "1000.00");

        JsonNode pb = payOut("1000.00", id(inv));
        assertThat(pb.get("direction").asString()).isEqualTo("OUT");
        assertThat(pb.get("allocated").asString()).isEqualTo("1000.00");
        JsonNode a = pb.get("allocations").get(0);
        assertThat(a.get("targetType").asString()).isEqualTo("PURCHASE_INVOICE");
        assertThat(a.get("targetId").asString()).isEqualTo(id(inv));
        assertThat(a.get("targetNumber").asString()).isEqualTo("FV/17/2026");
        JsonNode afterPb = view(id(inv));
        assertThat(afterPb.get("settled").asString()).isEqualTo("1000.00");
        assertThat(afterPb.get("open").asString()).isEqualTo("3920.00");
        assertThat(afterPb.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");

        Map<String, Object> kw = cash("OUT", k1, "500.00", today);
        kw.put("purpose", "COUNTERPARTY");
        kw.put("counterpartyId", supplier.toString());
        kw.put("allocations", List.of(row("PURCHASE_INVOICE", id(inv), "500.00")));
        JsonNode kwView = paid(kw);
        assertThat(kwView.get("docType").asString()).isEqualTo("KW");
        JsonNode afterKw = view(id(inv));
        assertThat(afterKw.get("open").asString()).isEqualTo("3420.00");
        assertThat(afterKw.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(afterKw.get("allocations").size()).isEqualTo(2);
        assertThat(afterKw.get("actions").get("canEditAmounts").asBoolean()).isFalse();
        assertThat(afterKw.get("actions").get("canPay").asBoolean()).isTrue();

        // more than is open → 409; the payment is not stored
        int before = paymentRows();
        pay(bankPay("OUT", "4000.00", id(inv), "4000.00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_OPEN"));
        assertThat(paymentRows()).isEqualTo(before);

        payOut("3420.00", id(inv));
        JsonNode paidInvoice = view(id(inv));
        assertThat(paidInvoice.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(paidInvoice.get("open").asString()).isEqualTo("0.00");
        assertThat(paidInvoice.get("settled").asString()).isEqualTo("4920.00");
        assertThat(paidInvoice.get("actions").get("canPay").asBoolean()).isFalse();
        // nothing more is accepted by a paid invoice
        JsonNode extra = paid(bankPay("OUT", "1.00", null, null));
        allocate(id(extra), List.of(row("PURCHASE_INVOICE", id(inv), "1.00")), null)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        // a payment cancelled gives its money back to the invoice
        cancelPayment(id(kwView), "pomyłka").andExpect(status().isOk());
        JsonNode reopened = view(id(inv));
        assertThat(reopened.get("open").asString()).isEqualTo("500.00");
        assertThat(reopened.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        // and a released allocation too
        String live = null;
        for (JsonNode al : reopened.get("allocations")) {
            if ("LIVE".equals(al.get("status").asString()) && "1000.00".equals(al.get("amount").asString())) {
                live = id(al);
            }
        }
        assertThat(live).isNotNull();
        release(live, "przeniesienie").andExpect(status().isOk());
        assertThat(view(id(inv)).get("open").asString()).isEqualTo("1500.00");
        assertThat(settledOfPurchase(id(inv))).isEqualByComparingTo("3420.00");
        assertThat(auditActions()).contains("ALLOCATION_CREATED", "ALLOCATION_RELEASED", "PAYMENT_CANCELLED");
    }

    @Test
    void allocationTargetRules() throws Exception {
        JsonNode inv = registered(input("FV/T/1", "100.00"));
        UUID other = counterparty("Inny dostawca", "5833012343", false, true);
        JsonNode foreign = registered(input(other, "FV/T/2", "100.00", "0.00", "100.00"));
        JsonNode cancelled = registered(input("FV/T/3", "100.00"));
        cancelInvoice(id(cancelled), "błąd").andExpect(status().isOk());
        JsonNode correction = corrected(id(inv), "KFV/T/1", "-10.00");
        String correctionId = id(correction.get("corrections").get(0));
        JsonNode p = paid(bankPay("OUT", "500.00", null, null));
        for (String target : new String[] {id(foreign), id(cancelled), correctionId, UUID.randomUUID().toString()}) {
            allocate(id(p), List.of(row("PURCHASE_INVOICE", target, "10.00")), null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        }
        // an IN payment cannot settle an invoice that is owed; an OUT payment more than is open is 409
        JsonNode in = paid(bankPay("IN", "50.00", null, null));
        allocate(id(in), List.of(row("PURCHASE_INVOICE", id(inv), "10.00")), null)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        allocate(id(p), List.of(row("PURCHASE_INVOICE", id(inv), "90.01")), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_OPEN"));
        allocate(id(p), List.of(row("PURCHASE_INVOICE", id(inv), "90.00")), null).andExpect(status().isOk());
        assertThat(view(id(inv)).get("paymentStatus").asString()).isEqualTo("PAID");
    }

    @Test
    void autoAllocateOutPaysOldestDue() throws Exception {
        Map<String, Object> a = input("FV/A", "100.00");
        a.put("dueDate", today.plusDays(10).toString());
        Map<String, Object> b = input("FV/B", "200.00");
        b.put("dueDate", today.minusDays(1).toString());
        Map<String, Object> c = input("FV/C", "300.00");
        c.put("dueDate", today.plusDays(1).toString());
        JsonNode va = registered(a);
        JsonNode vb = registered(b);
        JsonNode vc = registered(c);

        JsonNode proposal = body(send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal"
                + "?direction=OUT&amount=450.00", supplier), null, FINANCE).andExpect(status().isOk()));
        assertThat(proposal.size()).isEqualTo(2);
        assertThat(proposal.get(0).get("targetType").asString()).isEqualTo("PURCHASE_INVOICE");
        assertThat(proposal.get(0).get("targetNumber").asString()).isEqualTo("FV/B");
        assertThat(proposal.get(0).get("amount").asString()).isEqualTo("200.00");
        assertThat(proposal.get(1).get("targetNumber").asString()).isEqualTo("FV/C");
        assertThat(proposal.get(1).get("amount").asString()).isEqualTo("250.00");
        assertThat(allocationRows()).isZero();

        Map<String, Object> in = bankPay("OUT", "450.00", null, null);
        in.put("autoAllocate", true);
        JsonNode p = paid(in);
        assertThat(p.get("allocated").asString()).isEqualTo("450.00");
        assertThat(p.get("allocations").size()).isEqualTo(2);
        assertThat(p.get("allocations").get(0).get("origin").asString()).isEqualTo("AUTO");
        assertThat(view(id(vb)).get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(view(id(vc)).get("open").asString()).isEqualTo("50.00");
        assertThat(view(id(va)).get("paymentStatus").asString()).isEqualTo("UNPAID");

        // an incoming payment never auto-allocates to supplier invoices
        Map<String, Object> inbound = bankPay("IN", "20.00", null, null);
        inbound.put("autoAllocate", true);
        assertThat(paid(inbound).get("allocated").asString()).isEqualTo("0.00");
        // the rest: 150.00 is still open (50.00 of C and all of A), so 50.00 of a 200.00 payment stays unallocated
        Map<String, Object> rest = bankPay("OUT", "200.00", null, null);
        rest.put("autoAllocate", true);
        JsonNode r = paid(rest);
        assertThat(r.get("allocated").asString()).isEqualTo("150.00");
        assertThat(r.get("unallocated").asString()).isEqualTo("50.00");
    }

    // ------------------------------------------------------------------------------------------ corrections

    @Test
    void correctionReducesPayableAndReleasesLifo() throws Exception {
        // 4920.00 paid by 4000.00 (older) and 920.00 (newest); correction -1000.00 releases the newest in full and
        // splits the older one
        JsonNode inv = registered(input(supplier, "FV/L/1", "4000.00", "920.00", "4920.00"));
        JsonNode older = payOut("4000.00", id(inv));
        clock.advance(Duration.ofSeconds(1));
        JsonNode newest = payOut("920.00", id(inv));
        assertThat(view(id(inv)).get("paymentStatus").asString()).isEqualTo("PAID");
        clock.advance(Duration.ofSeconds(1));

        JsonNode after = body(correct(id(inv), "KFV/L/1", "-813.00", "-187.00", "-1000.00")
                .andExpect(status().isCreated()));
        assertThat(after.get("id").asString()).isEqualTo(id(inv));
        assertThat(after.get("adjustments").asString()).isEqualTo("-1000.00");
        assertThat(after.get("payable").asString()).isEqualTo("3920.00");
        assertThat(after.get("settled").asString()).isEqualTo("3920.00");
        assertThat(after.get("open").asString()).isEqualTo("0.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(after.get("corrections").size()).isEqualTo(1);
        JsonNode ref = after.get("corrections").get(0);
        assertThat(ref.get("number").asString()).isEqualTo("KFV/L/1");
        assertThat(ref.get("gross").asString()).isEqualTo("-1000.00");
        assertThat(ref.get("reason").asString()).isEqualTo("Rabat posprzedażowy");
        assertThat(ref.get("status").asString()).isEqualTo("REGISTERED");

        JsonNode newestAfter = payment(id(newest));
        assertThat(newestAfter.get("unallocated").asString()).isEqualTo("920.00");
        assertThat(newestAfter.get("allocations").get(0).get("status").asString()).isEqualTo("RELEASED");
        JsonNode olderAfter = payment(id(older));
        assertThat(olderAfter.get("unallocated").asString()).isEqualTo("80.00");
        assertThat(olderAfter.get("allocations").size()).isEqualTo(2);
        long replacing = jdbc.queryForObject("SELECT count(*) FROM payment_allocations WHERE company_id = ?"
                + " AND replaces_allocation_id IS NOT NULL AND origin = 'CORRECTION' AND status = 'LIVE'"
                + " AND amount = 3920.00", Long.class, seller);
        assertThat(replacing).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_allocations WHERE company_id = ?"
                + " AND release_origin = 'CORRECTION'", Long.class, seller)).isEqualTo(2);

        // a smaller correction splits only the newest payment: 4920.00 = 2000.00 + 2920.00, correction -920.00
        JsonNode inv2 = registered(input("FV/L/2", "4920.00"));
        payOut("2000.00", id(inv2));
        clock.advance(Duration.ofSeconds(1));
        JsonNode second = payOut("2920.00", id(inv2));
        clock.advance(Duration.ofSeconds(1));
        JsonNode after2 = corrected(id(inv2), "KFV/L/2", "-920.00");
        assertThat(after2.get("settled").asString()).isEqualTo("4000.00");
        assertThat(after2.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(payment(id(second)).get("unallocated").asString()).isEqualTo("920.00");
        assertThat(auditActions()).contains("ALLOCATION_RELEASED");

        // an increasing correction releases nothing: open grows
        JsonNode up = corrected(id(inv2), "KFV/L/3", "50.00");
        assertThat(up.get("settled").asString()).isEqualTo("4000.00");
        assertThat(up.get("open").asString()).isEqualTo("50.00");
        assertThat(up.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
    }

    /** §5.10 lets an archived supplier's invoice be registered, so it must also be payable (and fully settled). */
    @Test
    void invoiceOfAnArchivedSupplierCanBePaid() throws Exception {
        JsonNode inv = registered(input("FV/ARCH/1", "100.00"));
        when(refs.counterparty(eq(seller), eq(supplier))).thenReturn(Optional.of(new CounterpartyData(supplier,
                "Dostawca Pasz sp. z o.o.", null, "5260250995", "ul. Długa 5", "80-001", "Gdańsk", "PL", false, true,
                "ARCHIVED", 14)));
        payOut("100.00", id(inv));
        assertThat(view(id(inv)).get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    @Test
    void refundFromSupplierInAgainstNegativePayable() throws Exception {
        JsonNode inv = registered(input("FV/R/1", "1230.00"));
        JsonNode out = payOut("1230.00", id(inv));
        clock.advance(Duration.ofSeconds(1));
        JsonNode after = corrected(id(inv), "KFV/R/1", "-1500.00");
        assertThat(after.get("payable").asString()).isEqualTo("-270.00");
        assertThat(after.get("settled").asString()).isEqualTo("0.00");
        assertThat(after.get("open").asString()).isEqualTo("-270.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("TO_REFUND");
        assertThat(after.get("actions").get("canPay").asBoolean()).isFalse(); // nothing to pay: the supplier owes money
        assertThat(after.get("actions").get("canRefund").asBoolean()).isTrue();
        assertThat(payment(id(out)).get("unallocated").asString()).isEqualTo("1230.00");

        // the supplier sends the money back: an IN payment against the negative payable
        Map<String, Object> tooMuch = bankPay("IN", "300.00", id(inv), "300.00");
        pay(tooMuch).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_OPEN"));
        JsonNode refund = paid(bankPay("IN", "270.00", id(inv), "270.00"));
        assertThat(refund.get("allocations").get(0).get("targetType").asString()).isEqualTo("PURCHASE_INVOICE");
        JsonNode settled = view(id(inv));
        assertThat(settled.get("settled").asString()).isEqualTo("-270.00");
        assertThat(settled.get("open").asString()).isEqualTo("0.00");
        assertThat(settled.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(settled.get("actions").get("canPay").asBoolean()).isFalse();
        assertThat(settled.get("actions").get("canRefund").asBoolean()).isFalse();
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();

        // cancelling the correction brings the payable back to 1230.00: the refund is released (below the floor)
        String correctionId = id(settled.get("corrections").get(0));
        JsonNode undone = body(cancelInvoice(correctionId, "korekta pomyłkowa").andExpect(status().isOk()));
        assertThat(undone.get("id").asString()).isEqualTo(id(inv));
        assertThat(undone.get("adjustments").asString()).isEqualTo("0.00");
        assertThat(undone.get("payable").asString()).isEqualTo("1230.00");
        assertThat(undone.get("settled").asString()).isEqualTo("0.00");
        assertThat(undone.get("corrections").get(0).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(payment(id(refund)).get("unallocated").asString()).isEqualTo("270.00");
    }

    @Test
    void cancelReleasesAllocationsAndCancelsCorrections() throws Exception {
        JsonNode inv = registered(input(supplier, "FV/C/1", "4000.00", "920.00", "4920.00"));
        corrected(id(inv), "KFV/C/1", "-100.00");
        corrected(id(inv), "KFV/C/2", "-200.00");
        JsonNode p = payOut("4000.00", id(inv));
        clock.advance(Duration.ofSeconds(1));
        assertThat(view(id(inv)).get("payable").asString()).isEqualTo("4620.00");

        send(post(BASE + "/purchase-invoices/{id}/cancel", id(inv)), "{}", FINANCE)
                .andExpect(status().isBadRequest()); // the reason is required
        JsonNode c = body(cancelInvoice(id(inv), "Faktura wprowadzona omyłkowo").andExpect(status().isOk()));
        assertThat(c.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(c.get("cancelReason").asString()).isEqualTo("Faktura wprowadzona omyłkowo");
        assertThat(c.get("cancelledAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(c.get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(c.get("adjustments").asString()).isEqualTo("0.00");
        assertThat(c.get("settled").asString()).isEqualTo("0.00");
        assertThat(c.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(c.get("actions").get("canPay").asBoolean()).isFalse();
        assertThat(c.get("corrections").size()).isEqualTo(2);
        c.get("corrections").forEach(x -> assertThat(x.get("status").asString()).isEqualTo("CANCELLED"));
        assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("4000.00");
        assertThat(jdbc.queryForObject("SELECT release_origin FROM payment_allocations WHERE company_id = ?",
                String.class, seller)).isEqualTo("INVOICE_CANCELLED");
        assertThat(auditCount("PURCHASE_INVOICE_CANCELLED")).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM purchase_invoices WHERE company_id = ? AND status = 'CANCELLED'",
                Long.class, seller)).isEqualTo(3);

        // a correction cancelled alone gives its amount back; a live payment stays inside the bounds
        JsonNode inv2 = registered(input("FV/C/2", "1000.00"));
        payOut("600.00", id(inv2));
        clock.advance(Duration.ofSeconds(1));
        JsonNode lowered = corrected(id(inv2), "KFV/C/3", "-500.00");
        assertThat(lowered.get("settled").asString()).isEqualTo("500.00");
        assertThat(lowered.get("paymentStatus").asString()).isEqualTo("PAID");
        String correctionId = id(lowered.get("corrections").get(0));
        JsonNode restored = body(cancelInvoice(correctionId, "nie ta faktura").andExpect(status().isOk()));
        assertThat(restored.get("adjustments").asString()).isEqualTo("0.00");
        assertThat(restored.get("payable").asString()).isEqualTo("1000.00");
        assertThat(restored.get("open").asString()).isEqualTo("500.00");
        assertThat(restored.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        // the cancelled correction can be neither corrected nor cancelled again
        cancelInvoice(correctionId, "jeszcze raz").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_NOT_REGISTERED"));
        // a correction cannot be edited or corrected
        clock.advance(Duration.ofSeconds(1));
        JsonNode again = corrected(id(inv2), "KFV/C/4", "-10.00");
        assertThat(again.get("corrections").size()).isEqualTo(2);
        String liveCorrection = id(again.get("corrections").get(1));
        send(put(BASE + "/purchase-invoices/{id}", liveCorrection), input("KFV/C/4", "10.00"), FINANCE)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"));
        correct(liveCorrection, "KFV/C/5", "-1.00", "0.00", "-1.00").andExpect(status().isUnprocessableContent());
        JsonNode correctionView = view(liveCorrection);
        assertThat(correctionView.get("kind").asString()).isEqualTo("CORRECTION");
        assertThat(correctionView.get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(correctionView.get("actions").get("canPay").asBoolean()).isFalse();
        assertThat(correctionView.get("actions").get("canCancel").asBoolean()).isTrue();
    }

    @Test
    void editAmountsWithAllocations409EditTextAllowed() throws Exception {
        Map<String, Object> in = input(supplier, "FV/E/1", "100.00", "23.00", "123.00");
        JsonNode inv = registered(in);
        // no allocation yet: amounts and MPP may change
        Map<String, Object> bigger = new LinkedHashMap<>(in);
        bigger.put("net", "200.00");
        bigger.put("vat", "46.00");
        bigger.put("gross", "246.00");
        JsonNode edited = body(send(put(BASE + "/purchase-invoices/{id}", id(inv)), bigger, FINANCE)
                .andExpect(status().isOk()));
        assertThat(edited.get("gross").asString()).isEqualTo("246.00");
        assertThat(edited.get("actions").get("canEditAmounts").asBoolean()).isTrue();

        payOut("100.00", id(inv));
        clock.advance(Duration.ofSeconds(1));
        Map<String, Object> amounts = new LinkedHashMap<>(bigger);
        amounts.put("gross", "250.00");
        amounts.put("net", "203.25");
        amounts.put("vat", "46.75");
        send(put(BASE + "/purchase-invoices/{id}", id(inv)), amounts, FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_HAS_ALLOCATIONS"));
        Map<String, Object> mpp = new LinkedHashMap<>(bigger);
        mpp.put("splitPayment", true);
        send(put(BASE + "/purchase-invoices/{id}", id(inv)), mpp, FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_HAS_ALLOCATIONS"));
        assertThat(view(id(inv)).get("gross").asString()).isEqualTo("246.00");
        assertThat(view(id(inv)).get("actions").get("canEditAmounts").asBoolean()).isFalse();
        assertThat(view(id(inv)).get("actions").get("canEdit").asBoolean()).isTrue();

        // text, dates, KSeF number and note are free
        Map<String, Object> text = new LinkedHashMap<>(bigger);
        text.put("number", "FV/E/1A");
        text.put("ksefNumber", "5260250995-20261204-AB12CD34EF56-7A");
        text.put("note", "Poprawiona notatka");
        text.put("issueDate", today.minusDays(5).toString());
        text.put("receivedDate", today.minusDays(4).toString());
        text.put("dueDate", today.plusDays(30).toString());
        JsonNode t = body(send(put(BASE + "/purchase-invoices/{id}", id(inv)), text, FINANCE).andExpect(status().isOk()));
        assertThat(t.get("number").asString()).isEqualTo("FV/E/1A");
        assertThat(t.get("note").asString()).isEqualTo("Poprawiona notatka");
        assertThat(t.get("dueDate").asString()).isEqualTo(today.plusDays(30).toString());
        assertThat(t.get("settled").asString()).isEqualTo("100.00");
        assertThat(t.get("allocations").size()).isEqualTo(1);
        // before and after of the edit are in the audit log
        JsonNode details = json.readTree(jdbc.queryForObject("SELECT details::text FROM finance_audit WHERE company_id = ?"
                + " AND action = 'PURCHASE_INVOICE_UPDATED' AND entity_number = 'FV/E/1A'", String.class, seller));
        assertThat(details.get("before").get("number").asString()).isEqualTo("FV/E/1");
        assertThat(details.get("after").get("number").asString()).isEqualTo("FV/E/1A");
        assertThat(details.get("before").path("note").isNull()).isTrue();
        assertThat(details.get("after").get("note").asString()).isEqualTo("Poprawiona notatka");
        assertThat(details.get("after").get("gross").asString()).isEqualTo("246.00");

        // the supplier cannot change; another company's or an unknown id is 404
        UUID other = counterparty("Inny dostawca", "5833012343", false, true);
        Map<String, Object> moved = new LinkedHashMap<>(text);
        moved.put("counterpartyId", other.toString());
        send(put(BASE + "/purchase-invoices/{id}", id(inv)), moved, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("counterpartyId"));
        send(put(BASE + "/purchase-invoices/{id}", UUID.randomUUID()), text, FINANCE).andExpect(status().isNotFound());
        send(get(BASE + "/purchase-invoices/{id}", UUID.randomUUID()), null, FINANCE).andExpect(status().isNotFound());
        send(post(BASE + "/purchase-invoices/{id}/cancel", UUID.randomUUID()), Map.of("reason", "x"), FINANCE)
                .andExpect(status().isNotFound());
        assertThat(auditCount("PURCHASE_INVOICE_UPDATED")).isEqualTo(2);
    }

    @Test
    void actionsOnCancelledAre409() throws Exception {
        JsonNode inv = registered(input("FV/X/1", "100.00"));
        cancelInvoice(id(inv), "błąd").andExpect(status().isOk());
        send(put(BASE + "/purchase-invoices/{id}", id(inv)), input("FV/X/1", "100.00"), FINANCE)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_NOT_REGISTERED"));
        correct(id(inv), "KFV/X/1", "-10.00", "0.00", "-10.00").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_NOT_REGISTERED"));
        cancelInvoice(id(inv), "jeszcze raz").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_NOT_REGISTERED"));
        JsonNode p = paid(bankPay("OUT", "10.00", null, null));
        allocate(id(p), List.of(row("PURCHASE_INVOICE", id(inv), "10.00")), null)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        JsonNode v = view(id(inv));
        assertThat(v.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(v.get("actions").get("canEdit").asBoolean()).isFalse();
        assertThat(v.get("actions").get("canCorrect").asBoolean()).isFalse();
        assertThat(v.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(auditCount("PURCHASE_INVOICE_UPDATED")).isZero();
    }

    // ------------------------------------------------------------------------------------------ access

    @Test
    void purchaserReadsWithoutAllocationsAndCannotPay() throws Exception {
        // the purchaser registers; finance pays
        JsonNode inv = body(register(input("FV/P/1", "500.00"), PURCHASER).andExpect(status().isCreated()));
        payOut("200.00", id(inv));

        JsonNode asFinance = view(id(inv), FINANCE);
        assertThat(asFinance.get("allocations").size()).isEqualTo(1);
        assertThat(asFinance.get("actions").get("canPay").asBoolean()).isTrue();

        JsonNode asPurchaser = view(id(inv), PURCHASER);
        assertThat(asPurchaser.get("allocations").isArray()).isTrue();
        assertThat(asPurchaser.get("allocations").size()).isZero();
        assertThat(asPurchaser.get("actions").get("canPay").asBoolean()).isFalse();
        assertThat(asPurchaser.get("actions").get("canRefund").asBoolean()).isFalse();
        assertThat(asPurchaser.get("actions").get("canEdit").asBoolean()).isTrue();
        assertThat(asPurchaser.get("settled").asString()).isEqualTo("200.00");
        assertThat(list("", PURCHASER).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("FV/P/1");
        // the purchaser's own edits and corrections work, but nothing of the cash desk
        correct(id(inv), "KFV/P/1", "-10.00", "0.00", "-10.00").andExpect(status().isCreated());
        JsonNode afterCorrection = body(send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)),
                Map.of("number", "KFV/P/2", "issueDate", today.toString(), "net", "-5.00", "vat", "0.00", "gross", "-5.00",
                        "reason", "rabat"), PURCHASER).andExpect(status().isCreated()));
        assertThat(afterCorrection.get("allocations").size()).isZero();
        send(get(BASE + "/payment-journal"), null, PURCHASER).andExpect(status().isForbidden());
        send(get(BASE + "/payment-journal/{id}", UUID.randomUUID()), null, PURCHASER).andExpect(status().isForbidden());
        send(get(BASE + "/invoices/{id}/allocations", UUID.randomUUID()), null, PURCHASER).andExpect(status().isForbidden());
        send(post(BASE + "/payment-allocations/{id}/release", UUID.randomUUID()), Map.of("reason", "x"), PURCHASER)
                .andExpect(status().isForbidden());
        send(post(BASE + "/payment-journal"), transfer("OUT", supplier, "1.00", today), PURCHASER)
                .andExpect(status().isForbidden());
        // others: the sales manager reads but cannot register; the warehouse operator has nothing
        send(get(BASE + "/purchase-invoices/{id}", id(inv)), null, "SALES_MANAGER").andExpect(status().isOk());
        register(input("FV/P/2", "1.00"), "SALES_MANAGER").andExpect(status().isForbidden());
        send(get(BASE + "/purchase-invoices"), null, "WAREHOUSE_OPERATOR").andExpect(status().isForbidden());
        JsonNode salesView = view(id(inv), "SALES_MANAGER");
        assertThat(salesView.get("actions").get("canEdit").asBoolean()).isFalse();
        assertThat(salesView.get("actions").get("canPay").asBoolean()).isTrue();
        assertThat(salesView.get("allocations").size()).isEqualTo(1);
    }

    @Test
    void dateAndAmountInputValidatedAsText() throws Exception {
        for (String bad : new String[] {"1e5", "1E+9", "0E-999999999", "0.001", " 1 000", "12345678901234", "abc", ""}) {
            Map<String, Object> in = input("FV/V/1", "10.00");
            in.put("gross", bad);
            register(in, FINANCE).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        Map<String, Object> net = input("FV/V/1", "10.00");
        net.put("net", "1e5");
        register(net, FINANCE).andExpect(status().isBadRequest());
        // the correction amounts too
        JsonNode inv = registered(input("FV/V/2", "10.00"));
        correct(id(inv), "KFV/V/1", "1e5", "0.00", "-1.00").andExpect(status().isBadRequest());
        assertThat(purchaseRows()).isEqualTo(1);
        // dates
        Map<String, Object> old = input("FV/V/3", "10.00");
        old.put("issueDate", "0001-01-01");
        register(old, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("issueDate"));
        Map<String, Object> future = input("FV/V/3", "10.00");
        future.put("issueDate", today.plusDays(1).toString());
        register(future, FINANCE).andExpect(status().isUnprocessableContent());
        Map<String, Object> due = input("FV/V/3", "10.00");
        due.put("dueDate", today.minusDays(4).toString()); // issued 3 days ago
        register(due, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("dueDate"));
        Map<String, Object> received = input("FV/V/3", "10.00");
        received.put("receivedDate", today.minusDays(4).toString());
        register(received, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("receivedDate"));
        Map<String, Object> sum = input(supplier, "FV/V/3", "10.00", "1.00", "10.00");
        register(sum, FINANCE).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("gross"));
        Map<String, Object> negative = input("FV/V/3", "-10.00");
        register(negative, FINANCE).andExpect(status().isUnprocessableContent());
        Map<String, Object> text = input("FV/V/3", "10.00");
        text.put("number", "n".repeat(65));
        register(text, FINANCE).andExpect(status().isUnprocessableContent());
        text.put("number", "FV/V/3");
        text.put("note", "n".repeat(501));
        register(text, FINANCE).andExpect(status().isUnprocessableContent());
        // a correction needs its reason; the reason of a cancel is a 400
        send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)), Map.of("number", "KFV/V/2", "issueDate",
                today.toString(), "net", "-1.00", "vat", "0.00", "gross", "-1.00"), FINANCE)
                .andExpect(status().isUnprocessableContent());
        cancelInvoice(id(inv), "r".repeat(256)).andExpect(status().isBadRequest());
        cancelInvoice(id(inv), null).andExpect(status().isBadRequest());
        assertThat(purchaseRows()).isEqualTo(1);
        assertThat(view(id(inv)).get("status").asString()).isEqualTo("REGISTERED");
    }

    // ------------------------------------------------------------------------------------------ lists

    @Test
    void listFiltersAndConstantStatementCount() throws Exception {
        UUID dairy = counterparty("Zakłady Mleczarskie sp. z o.o.", "5833012343", false, true);
        Map<String, Object> a1 = input("FV/A/1", "100.00");
        a1.put("issueDate", today.minusDays(30).toString());
        a1.put("dueDate", today.minusDays(10).toString());
        Map<String, Object> a2 = input("FV/A/2", "200.00");
        a2.put("issueDate", today.minusDays(20).toString());
        a2.put("dueDate", today.plusDays(5).toString());
        Map<String, Object> a3 = input("FV/A/3", "300.00");
        a3.put("issueDate", today.minusDays(10).toString());
        a3.put("dueDate", today.plusDays(10).toString());
        Map<String, Object> b1 = input(dairy, "FV/B/1", "400.00", "0.00", "400.00");
        b1.put("issueDate", today.minusDays(5).toString());
        Map<String, Object> a4 = input("FV/A/4", "100.00");
        a4.put("issueDate", today.minusDays(2).toString());
        JsonNode v1 = registered(a1);
        JsonNode v2 = registered(a2);
        JsonNode v3 = registered(a3);
        JsonNode vb = registered(b1);
        JsonNode v4 = registered(a4);
        payOut("50.00", id(v2));
        payOut("300.00", id(v3));
        payOut("100.00", id(v4));
        clock.advance(Duration.ofSeconds(1));
        corrected(id(v4), "KFV/A/4", "-150.00");
        cancelInvoice(id(vb), "błąd").andExpect(status().isOk());

        JsonNode all = list("");
        assertThat(numbers(all)).containsExactly("FV/A/4", "FV/B/1", "FV/A/3", "FV/A/2", "FV/A/1"); // corrections inside
        assertThat(all.get("totalElements").asLong()).isEqualTo(5);
        JsonNode first = all.get("content").get(0);
        assertThat(first.get("kind").asString()).isEqualTo("INVOICE");
        assertThat(first.get("counterpartyName").asString()).isEqualTo("Hurtownia Pasz sp. z o.o.");
        assertThat(first.get("counterpartyId").asString()).isEqualTo(supplier.toString());
        assertThat(first.get("payable").asString()).isEqualTo("-50.00");
        assertThat(first.get("open").asString()).isEqualTo("-50.00");
        assertThat(first.get("paymentStatus").asString()).isEqualTo("TO_REFUND");
        assertThat(all.get("content").get(1).get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(all.get("content").get(1).get("daysOverdue").isNull()).isTrue();
        assertThat(all.get("content").get(2).get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(all.get("content").get(3).get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(all.get("content").get(3).get("open").asString()).isEqualTo("150.00");
        assertThat(all.get("content").get(4).get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(all.get("content").get(4).get("daysOverdue").asInt()).isEqualTo(10);
        assertThat(all.get("content").get(3).get("daysOverdue").asInt()).isZero();

        assertThat(numbers(list("?paymentStatus=UNPAID"))).containsExactly("FV/A/1");
        assertThat(numbers(list("?paymentStatus=PARTIALLY_PAID"))).containsExactly("FV/A/2");
        assertThat(numbers(list("?paymentStatus=PAID"))).containsExactly("FV/A/3");
        assertThat(numbers(list("?paymentStatus=TO_REFUND"))).containsExactly("FV/A/4");
        assertThat(numbers(list("?paymentStatus=NOT_APPLICABLE"))).containsExactly("FV/B/1");
        assertThat(numbers(list("?overdue=true"))).containsExactly("FV/A/1");
        assertThat(numbers(list("?overdue=false"))).hasSize(5);
        assertThat(numbers(list("?counterpartyId=" + supplier))).containsExactly("FV/A/4", "FV/A/3", "FV/A/2", "FV/A/1");
        assertThat(numbers(list("?counterpartyId=" + dairy))).containsExactly("FV/B/1");
        assertThat(numbers(list("?from=" + today.minusDays(10) + "&to=" + today.minusDays(5)))).containsExactly("FV/B/1",
                "FV/A/3");
        assertThat(numbers(list("?q=FV/b"))).containsExactly("FV/B/1");
        assertThat(numbers(list("?q=MLECZAR"))).containsExactly("FV/B/1");
        assertThat(numbers(list("?q=%"))).isEmpty();
        assertThat(numbers(list("?size=2&page=1"))).containsExactly("FV/A/3", "FV/A/2");
        assertThat(list("?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(list("?size=0").get("size").asInt()).isEqualTo(1);
        list("?paymentStatus=DONE", FINANCE).andExpect(status().isBadRequest());
        list("?from=" + today + "&to=" + today.minusDays(1), FINANCE).andExpect(status().isBadRequest());
        list("?q=" + "a".repeat(101), FINANCE).andExpect(status().isBadRequest());
        list("?counterpartyId=nope", FINANCE).andExpect(status().isBadRequest());
        // another company sees none of it
        JsonNode foreign = body(mvc.perform(as(get(BASE + "/purchase-invoices"), UUID.randomUUID(), FINANCE))
                .andExpect(status().isOk()));
        assertThat(foreign.get("totalElements").asLong()).isZero();

        // a list costs the same statements for one row and for five
        int one = statements.count(() -> quietly(BASE + "/purchase-invoices?q=FV/B/1"));
        int five = statements.count(() -> quietly(BASE + "/purchase-invoices"));
        assertThat(five).isEqualTo(one);

        // a card with 20 allocations costs the same as one with a single allocation
        JsonNode many = registered(input("FV/M/1", "1000.00"));
        payOut("1.00", id(many));
        int card1 = statements.count(() -> quietly(BASE + "/purchase-invoices/" + id(many)));
        for (int i = 0; i < 19; i++) {
            payOut("1.00", id(many));
        }
        assertThat(view(id(many)).get("allocations").size()).isEqualTo(20);
        int card20 = statements.count(() -> quietly(BASE + "/purchase-invoices/" + id(many)));
        assertThat(card20).isEqualTo(card1);
    }

    private void quietly(String url) {
        try {
            send(get(url), null, FINANCE).andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------------------------------ concurrency

    @Test
    void correctionAndAllocationInEitherOrderReconcile() throws Exception {
        for (boolean correctionFirst : new boolean[] {true, false}) {
            String number = "FV/K/" + correctionFirst;
            JsonNode inv = registered(input(number, "1000.00"));
            JsonNode p = paid(bankPay("OUT", "1000.00", null, null));
            clock.advance(Duration.ofSeconds(1));
            Callable<MockHttpServletResponse> correction = () -> send(post(BASE + "/purchase-invoices/{id}/corrections",
                    id(inv)), Map.of("number", "K" + number, "issueDate", today.toString(), "net", "-400.00", "vat", "0.00",
                    "gross", "-400.00", "reason", "rabat"), FINANCE).andReturn().getResponse();
            Callable<MockHttpServletResponse> allocation = () -> allocate(id(p),
                    List.of(row("PURCHASE_INVOICE", id(inv), "1000.00")), null).andReturn().getResponse();
            List<MockHttpServletResponse> out = overlappingInOrder(correctionFirst ? List.of(correction, allocation)
                    : List.of(allocation, correction));
            MockHttpServletResponse correctionResponse = out.get(correctionFirst ? 0 : 1);
            MockHttpServletResponse allocationResponse = out.get(correctionFirst ? 1 : 0);
            assertThat(correctionResponse.getStatus()).isEqualTo(201);
            JsonNode v = view(id(inv));
            if (correctionFirst) {
                assertThat(allocationResponse.getStatus()).as("allocation after the correction").isEqualTo(409);
                assertThat(v.get("settled").asString()).isEqualTo("0.00");
            } else {
                assertThat(allocationResponse.getStatus()).as("allocation before the correction").isEqualTo(200);
                assertThat(v.get("settled").asString()).isEqualTo("600.00");
                assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("400.00");
            }
            assertThat(v.get("payable").asString()).isEqualTo("600.00");
        }
    }

    // ------------------------------------------------------------------------------------------ reconciliation

    /** The purchase checks of {@link SettlementReconciliation} fire on planted violations (and the base class stays green). */
    @Test
    void reconciliationCatchesPurchaseInvoiceViolations() throws Exception {
        JsonNode inv = registered(input("FV/Z/1", "100.00"));
        JsonNode other = registered(input(counterparty("Inny dostawca", "5833012343", false, true), "FV/Z/2", "50.00",
                "0.00", "50.00"));
        JsonNode p = paid(bankPay("OUT", "30.00", id(inv), "30.00"));
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
        try {
            // settled above the payable and not backed by allocations: M1 and M3
            jdbc.update("UPDATE purchase_invoices SET settled_amount = 150.00 WHERE id = ?::uuid", id(inv));
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M1 purchase invoice FV/Z/1: settled 150.00 outside payable 100.00"))
                    .anyMatch(l -> l.startsWith("M3 purchase invoice FV/Z/1: settled 150.00 but live allocations give 30.00"));
            jdbc.update("UPDATE purchase_invoices SET settled_amount = 30.00 WHERE id = ?::uuid", id(inv));
            assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
            // an allocation of the payment to another supplier's invoice: M7
            jdbc.update("""
                    INSERT INTO payment_allocations (id, company_id, payment_id, target_type, purchase_invoice_id, amount, origin)
                    VALUES (?, ?, ?::uuid, 'PURCHASE_INVOICE', ?::uuid, 1.00, 'USER')
                    """, UUID.randomUUID(), seller, id(p), id(other));
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M7 allocation of ") && l.contains("to purchase invoice FV/Z/2"));
        } finally {
            jdbc.update("DELETE FROM payment_allocations WHERE company_id = ? AND purchase_invoice_id = ?::uuid", seller,
                    id(other));
            jdbc.update("UPDATE purchase_invoices SET settled_amount = 30.00 WHERE id = ?::uuid", id(inv));
        }
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ fix round 1

    @Test
    void cancellingACorrectionCannotOverflowAdjustments() throws Exception {
        JsonNode inv = registered(input("FV/O/1", "100.00"));
        String max = "9999999999999.99";
        clock.advance(Duration.ofSeconds(1));
        corrected(id(inv), "KO/1", max);
        clock.advance(Duration.ofSeconds(1));
        JsonNode second = corrected(id(inv), "KO/2", "-" + max);
        clock.advance(Duration.ofSeconds(1));
        corrected(id(inv), "KO/3", max);
        String c2 = null;
        for (JsonNode c : second.get("corrections")) {
            if ("KO/2".equals(c.get("number").asString())) {
                c2 = id(c);
            }
        }
        // giving back the negative one would make 2 * max: 422, nothing changes
        cancelInvoice(c2, "pomyłka").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"));
        assertThat(view(id(inv)).get("adjustments").asString()).isEqualTo(max);
        // cancelling the whole invoice still works whatever the order of the corrections
        cancelInvoice(id(inv), "błąd").andExpect(status().isOk());
        assertThat(view(id(inv)).get("adjustments").asString()).isEqualTo("0.00");
    }

    @Test
    void editOfACancelledInvoiceIs409BeforeAnyOtherCheck() throws Exception {
        JsonNode inv = registered(input("FV/Q/1", "100.00"));
        cancelInvoice(id(inv), "błąd").andExpect(status().isOk());
        UUID other = counterparty("Inny dostawca", "5833012343", false, true);
        send(put(BASE + "/purchase-invoices/{id}", id(inv)), input(other, "FV/Q/1", "100.00", "0.00", "100.00"), FINANCE)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_NOT_REGISTERED"));
    }

    @Test
    void editWithoutDueDateKeepsTheStoredOne() throws Exception {
        Map<String, Object> in = input("FV/D/1", "100.00");
        in.put("dueDate", today.plusDays(60).toString());
        JsonNode inv = registered(in);
        Map<String, Object> noDue = input("FV/D/1", "100.00");
        noDue.put("note", "tylko notatka");
        JsonNode edited = body(send(put(BASE + "/purchase-invoices/{id}", id(inv)), noDue, FINANCE)
                .andExpect(status().isOk()));
        assertThat(edited.get("dueDate").asString()).isEqualTo(today.plusDays(60).toString());
        assertThat(edited.get("note").asString()).isEqualTo("tylko notatka");
        // a new issue date after the stored due date needs an explicit due date
        noDue.put("issueDate", today.plusDays(0).toString());
        JsonNode later = body(send(put(BASE + "/purchase-invoices/{id}", id(inv)), noDue, FINANCE)
                .andExpect(status().isOk()));
        assertThat(later.get("dueDate").asString()).isEqualTo(today.plusDays(60).toString());
        Map<String, Object> early = input("FV/D/2", "100.00");
        early.put("dueDate", today.minusDays(1).toString());
        JsonNode e = registered(early);
        Map<String, Object> moved = input("FV/D/2", "100.00");
        moved.put("issueDate", today.toString());
        send(put(BASE + "/purchase-invoices/{id}", id(e)), moved, FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("dueDate"));
    }

    @Test
    void correctionDatedBeforeItsInvoiceIs422() throws Exception {
        JsonNode inv = registered(input("FV/Y/1", "100.00")); // issued 3 days ago
        send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)), Map.of("number", "KY/1", "issueDate",
                today.minusDays(4).toString(), "net", "-1.00", "vat", "0.00", "gross", "-1.00", "reason", "rabat"), FINANCE)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PURCHASE_INVOICE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("issueDate"));
        send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)), Map.of("number", "KY/1", "issueDate",
                today.minusDays(3).toString(), "net", "-1.00", "vat", "0.00", "gross", "-1.00", "reason", "rabat"), FINANCE)
                .andExpect(status().isCreated());
    }

    /** M8 of the reconciliation: cached adjustments and cancelled invoices. */
    @Test
    void reconciliationCatchesAdjustmentsAndCancelledInvoiceViolations() throws Exception {
        JsonNode inv = registered(input("FV/W/1", "100.00"));
        corrected(id(inv), "KW/1", "-10.00");
        JsonNode gone = registered(input("FV/W/2", "100.00"));
        JsonNode p = paid(bankPay("OUT", "20.00", id(gone), "20.00"));
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
        try {
            jdbc.update("UPDATE purchase_invoices SET adjustments_amount = -5.00 WHERE id = ?::uuid", id(inv));
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M8 purchase invoice FV/W/1: adjustments -5.00 but its live corrections give -10.00"));
            jdbc.update("UPDATE purchase_invoices SET adjustments_amount = -10.00 WHERE id = ?::uuid", id(inv));
            assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
            // cancelled without releasing its payment
            jdbc.update("UPDATE purchase_invoices SET status = 'CANCELLED' WHERE id = ?::uuid", id(gone));
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M8 purchase invoice FV/W/2: cancelled but settled 20.00"));
        } finally {
            jdbc.update("UPDATE purchase_invoices SET status = 'REGISTERED' WHERE id = ?::uuid", id(gone));
            jdbc.update("UPDATE purchase_invoices SET adjustments_amount = -10.00 WHERE id = ?::uuid", id(inv));
        }
        assertThat(id(p)).isNotNull();
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }
}
