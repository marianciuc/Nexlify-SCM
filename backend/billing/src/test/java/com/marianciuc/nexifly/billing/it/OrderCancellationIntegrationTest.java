package com.marianciuc.nexifly.billing.it;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileRepository;
import com.marianciuc.nexifly.billing.messaging.BillingMessageListener;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Order cancellation in billing (vault 11 §3 / §4.4, 41 F5–F7, billing-commands.md): an unpaid VAT invoice is
 * cancelled; a (partly) paid one is never deleted or cancelled — it gets a faktura korygująca (FK) over its remaining
 * gross → CORRECTED, the money goes back as refund records, and the money invariant of note 41 §3 holds.
 * The commands are fed exactly as the orders saga sends them (T16/T17 of note 08 §5.2).
 */
@Testcontainers
@SpringBootTest(properties = {
        "billing.messaging.listeners-enabled=false",
        "billing.jobs.enabled=false",
        "nexlify.outbox.relay.enabled=false",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "billing.payments.allow-fake=true",
        "billing.payments.webhook-secret=whsec_it_cancel",
        "billing.users.base-url="})
@AutoConfigureMockMvc
@Tag("integration")
class OrderCancellationIntegrationTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    /** GOODS 200 × 21.90 net + 23 % = 5387.40, TRANSPORT 312.00 net + 23 % = 383.76. */
    static final String GOODS_GROSS = "5387.40";
    static final String TRANSPORT_GROSS = "383.76";
    static final String ORDER_GROSS = "5771.16";

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=billing");
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired BillingMessageListener listener;
    @Autowired CompanyProfileRepository companies;

    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void profiles() {
        save(PLATFORM, "Nexlify Platform sp. z o.o.", "5252812355", "ul. Wały Chrobrego 1, 70-500 Szczecin", "PL61109010140000071219812874");
        save(SELLER, "Agro-Pol S.A.", "7122903451", "ul. Rolnicza 7, 70-001 Szczecin", "PL84101010230000261395123456");
        save(BUYER, "Hurtownia Bałtyk sp. z o.o.", "5833012343", "ul. Długie Pobrzeże 12, 80-888 Gdańsk", "");
    }

    void save(UUID id, String name, String nip, String address, String iban) {
        if (companies.findById(id).isEmpty()) {
            companies.save(new CompanyProfile(id, name, nip, address, iban));
        }
    }

    // ------------------------------------------------------------------------------------------ scenarios

    @Test
    @DisplayName("F6: cancel before any payment → both invoices CANCELLED, no FK, no refund")
    void cancelUnpaid_invoicesCancelled() {
        UUID orderId = issue("ZAM/IT/C001");

        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "BUYER_CANCELLED"));

        assertThat(statuses(orderId)).containsExactly("CANCELLED", "CANCELLED");
        assertThat(corrections(orderId)).isEmpty();
        assertThat(count("SELECT count(*) FROM refunds WHERE order_id = ?", orderId)).isZero();
        assertThat(replies(orderId, "InvoiceCancelled")).hasSize(2)
                .allSatisfy(p -> assertThat(p.path("invoiceStatus").asString()).isEqualTo("CANCELLED"));
    }

    @Test
    @DisplayName("F7: cancel a PAID order (IssueCreditNote ORDER_CANCELLED = order totalGross + RefundPayment) → FK per invoice, CORRECTED, refunded")
    void cancelPaid_creditNotePerInvoice_refund_invoiceCorrected() throws Exception {
        UUID orderId = issue("ZAM/IT/C002");
        simulate(pay(orderId, ORDER_GROSS), "success");
        assertThat(statuses(orderId)).containsExactly("PAID", "PAID");

        // exactly what orders T17 sends: one credit note command for the order total (GOODS kind) + the refund
        Map<String, Object> creditNote = new HashMap<>();
        creditNote.put("orderId", orderId.toString());
        creditNote.put("invoiceKind", "GOODS");
        creditNote.put("amountGross", money(ORDER_GROSS));
        creditNote.put("reason", "ORDER_CANCELLED");
        creditNote.put("disputeId", null);
        creditNote.put("disputeNumber", null);
        handle("IssueCreditNote", creditNote);
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money(ORDER_GROSS), "reason", "BUYER_CANCELLED"));

        // the paid invoices stay (VAT law), each corrected by its own FK over its full gross
        assertThat(statuses(orderId)).containsExactly("CORRECTED", "CORRECTED");
        List<Map<String, Object>> fk = corrections(orderId);
        assertThat(fk).hasSize(2);
        assertThat(fk).extracting(m -> ((String) m.get("number"))).allMatch(n -> n.startsWith("FK/"));
        assertThat(fk).extracting(m -> ((BigDecimal) m.get("gross_amount")).toPlainString())
                .containsExactlyInAnyOrder("-" + GOODS_GROSS, "-" + TRANSPORT_GROSS);
        assertThat(jdbc.queryForList("SELECT credited_amount FROM invoices WHERE order_id = ? AND kind IN ('GOODS','TRANSPORT') "
                + "ORDER BY kind", BigDecimal.class, orderId))
                .extracting(BigDecimal::toPlainString).containsExactly(GOODS_GROSS, TRANSPORT_GROSS);
        assertThat(count("SELECT count(*) FROM invoice_documents d JOIN invoices i ON i.id = d.invoice_id "
                + "WHERE i.order_id = ? AND i.kind = 'CORRECTION'", orderId)).as("FK PDFs stored").isEqualTo(2);

        // refund records: card money back automatically, payments marked REFUNDED
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId)).isEqualByComparingTo(ORDER_GROSS);
        assertThat(jdbc.queryForList("SELECT DISTINCT p.status FROM payments p JOIN invoices i ON i.id = p.invoice_id "
                + "WHERE i.order_id = ?", String.class, orderId)).containsExactly("REFUNDED");
        assertMoneyAddsUp(orderId);

        // replies to orders: CreditNoteIssued per invoice (with FK number + invoice status) and RefundCompleted
        List<JsonNode> notes = replies(orderId, "CreditNoteIssued");
        assertThat(notes).hasSize(2).allSatisfy(p -> {
            assertThat(p.path("creditNoteNumber").asString()).startsWith("FK/");
            assertThat(p.path("invoiceStatus").asString()).isEqualTo("CORRECTED");
        });
        assertThat(notes).extracting(p -> p.path("invoiceKind").asString()).containsExactlyInAnyOrder("GOODS", "TRANSPORT");
        assertThat(replies(orderId, "RefundCompleted")).isNotEmpty();
        assertThat(replies(orderId, "InvoiceCancelled")).isEmpty();

        // the buyer's invoice view reflects it: CORRECTED, nothing to pay, the FK listed as a correction
        UUID goodsId = jdbc.queryForObject("SELECT id FROM invoices WHERE order_id = ? AND kind = 'GOODS'",
                UUID.class, orderId);
        JsonNode view = json.readTree(mvc.perform(as(get("/api/v1/billing/invoices/{id}", goodsId), BUYER, "PURCHASER"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(view.path("status").asString()).isEqualTo("CORRECTED");
        assertThat(view.path("balance").asString()).isEqualTo("0.00");
        assertThat(view.path("payable").asBoolean()).isFalse();
        assertThat(view.path("corrections")).hasSize(1);
        assertThat(view.path("corrections").get(0).path("gross").asString()).isEqualTo("-" + GOODS_GROSS);

        // saga resend after its timeout (new eventIds, same natural keys) → nothing doubled, reply repeated once
        handle("IssueCreditNote", creditNote);
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money(ORDER_GROSS), "reason", "BUYER_CANCELLED"));
        assertThat(corrections(orderId)).hasSize(2);
        assertThat(replies(orderId, "CreditNoteIssued")).hasSize(3);
        assertMoneyAddsUp(orderId);
    }

    @Test
    @DisplayName("F5 partial: TRANSPORT paid, GOODS partly paid → both CORRECTED (FK over full gross), paid part refunded")
    void cancelPartiallyPaid_bothCorrected_paidPartRefunded() throws Exception {
        UUID orderId = issue("ZAM/IT/C003");
        simulate(pay(orderId, "1000.00"), "success"); // §4.2a: TRANSPORT first (383.76), GOODS 616.24
        assertThat(statuses(orderId)).containsExactly("PARTIALLY_PAID", "PAID");

        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money("1000.00"), "reason", "PAYMENT_TIMEOUT"));

        assertThat(statuses(orderId)).containsExactly("CORRECTED", "CORRECTED");
        assertThat(corrections(orderId)).extracting(m -> ((BigDecimal) m.get("gross_amount")).toPlainString())
                .containsExactlyInAnyOrder("-" + GOODS_GROSS, "-" + TRANSPORT_GROSS);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId)).isEqualByComparingTo("1000.00");
        assertThat(replies(orderId, "InvoiceCancelled")).hasSize(2)
                .allSatisfy(p -> assertThat(p.path("invoiceStatus").asString()).isEqualTo("CORRECTED"));
        assertMoneyAddsUp(orderId);
    }

    @Test
    @DisplayName("F5 partial: only TRANSPORT partly paid → GOODS CANCELLED, TRANSPORT CORRECTED, partial refund")
    void cancelWithOnlyTransportPartlyPaid_goodsCancelled_transportCorrected() throws Exception {
        UUID orderId = issue("ZAM/IT/C004");
        simulate(pay(orderId, "100.00"), "success");
        assertThat(statuses(orderId)).containsExactly("ISSUED", "PARTIALLY_PAID");

        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money("100.00"), "reason", "PAYMENT_TIMEOUT"));

        assertThat(statuses(orderId)).containsExactly("CANCELLED", "CORRECTED");
        assertThat(corrections(orderId)).extracting(m -> ((BigDecimal) m.get("gross_amount")).toPlainString())
                .containsExactly("-" + TRANSPORT_GROSS);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId)).isEqualByComparingTo("100.00");
        assertMoneyAddsUp(orderId);
    }

    @Test
    @DisplayName("ORDER_CANCELLED credit note on an order nobody paid → invoices CANCELLED, no FK")
    void orderCancelledCreditNoteOnUnpaidOrder_cancelsInsteadOfCorrecting() {
        UUID orderId = issue("ZAM/IT/C005");
        handle("IssueCreditNote", Map.of("orderId", orderId.toString(), "invoiceKind", "GOODS",
                "amountGross", money(ORDER_GROSS), "reason", "ORDER_CANCELLED"));
        assertThat(statuses(orderId)).containsExactly("CANCELLED", "CANCELLED");
        assertThat(corrections(orderId)).isEmpty();
        assertThat(replies(orderId, "InvoiceCancelled")).hasSize(2);
    }

    @Test
    @DisplayName("dispute credit after payment keeps PAID, the later full cancel corrects only the remainder")
    void partialDisputeCredit_thenCancel_correctsRemainder() throws Exception {
        UUID orderId = issue("ZAM/IT/C006");
        simulate(pay(orderId, ORDER_GROSS), "success");
        handle("IssueCreditNote", Map.of("orderId", orderId.toString(), "invoiceKind", "GOODS",
                "amountGross", money("387.40"), "reason", "DISPUTE_CREDIT", "disputeId", UUID.randomUUID().toString()));
        assertThat(statuses(orderId)).containsExactly("PAID", "PAID");

        handle("IssueCreditNote", Map.of("orderId", orderId.toString(), "invoiceKind", "GOODS",
                "amountGross", money(ORDER_GROSS), "reason", "ORDER_CANCELLED"));
        assertThat(statuses(orderId)).containsExactly("CORRECTED", "CORRECTED");
        assertThat(corrections(orderId)).extracting(m -> ((BigDecimal) m.get("gross_amount")).toPlainString())
                .containsExactlyInAnyOrder("-387.40", "-5000.00", "-" + TRANSPORT_GROSS);
    }

    @Test
    @DisplayName("ED-03-006: paid in billing, orders timed out before PaymentReceived (no RefundPayment) → CancelInvoices alone refunds in full, once")
    void cancelInvoicesAloneRefundsAPaymentOrdersNeverSaw() throws Exception {
        UUID orderId = issue("ZAM/IT/C007");
        simulate(pay(orderId, ORDER_GROSS), "success");
        assertThat(statuses(orderId)).containsExactly("PAID", "PAID");

        // paidGross is still 0 in orders, so T16 sends CancelInvoices without RefundPayment (OrderSagaIT)
        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));

        assertThat(statuses(orderId)).containsExactly("CORRECTED", "CORRECTED");
        assertThat(refunded(orderId)).isEqualByComparingTo(ORDER_GROSS);
        assertMoneyAddsUp(orderId);

        // the saga's resend (new eventId) and a RefundPayment that arrives after all → no second refund
        int parts = count("SELECT count(*) FROM refunds WHERE order_id = ?", orderId);
        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money(ORDER_GROSS), "reason", "PAYMENT_TIMEOUT"));
        assertThat(count("SELECT count(*) FROM refunds WHERE order_id = ?", orderId)).isEqualTo(parts);
        assertThat(refunded(orderId)).isEqualByComparingTo(ORDER_GROSS);
        assertMoneyAddsUp(orderId);
    }

    @Test
    @DisplayName("ED-03-006: money paid by bank transfer → one MANUAL refund to do, however often the command comes")
    void bankTransferGivesOneManualRefund() {
        UUID orderId = issue("ZAM/IT/C009");
        UUID transport = jdbc.queryForObject("SELECT id FROM invoices WHERE order_id = ? AND kind = 'TRANSPORT'", UUID.class, orderId);
        jdbc.update("INSERT INTO payments (id, invoice_id, method, channel, amount, status, bank_reference, created_at, booked_at) "
                + "VALUES (?, ?, 'BANK_TRANSFER', 'transfer', 383.76, 'SUCCEEDED', 'REF-C009', now(), now())", UUID.randomUUID(), transport);
        jdbc.update("UPDATE invoices SET paid_amount = 383.76, status = 'PAID' WHERE id = ?", transport);

        for (int i = 0; i < 3; i++) {
            handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        }
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money("383.76"), "reason", "ANOTHER_REASON"));

        assertThat(jdbc.queryForList("SELECT mode || ' ' || status || ' ' || amount FROM refunds WHERE order_id = ?", String.class, orderId))
                .containsExactly("MANUAL TO_DO 383.76");
        assertThat(refundRows(orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("CancelInvoices for an order without invoices is still a no-op")
    void cancelWithoutInvoicesIsANoOp() {
        UUID orderId = UUID.randomUUID();
        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        assertThat(refundRows(orderId)).isZero();
    }

    @Test
    @DisplayName("ED-03-006: orders saw only the first of two payments → its RefundPayment for that part does not hide the rest")
    void refundCoversThePaymentOrdersDidNotSee() throws Exception {
        UUID orderId = issue("ZAM/IT/C008");
        simulate(pay(orderId, "1000.00"), "success");
        simulate(pay(orderId, "4771.16"), "success");
        assertThat(statuses(orderId)).containsExactly("PAID", "PAID");

        handle("CancelInvoices", Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT"));
        handle("RefundPayment", Map.of("orderId", orderId.toString(), "amount", money("1000.00"), "reason", "PAYMENT_TIMEOUT"));

        assertThat(refunded(orderId)).isEqualByComparingTo(ORDER_GROSS);
        assertMoneyAddsUp(orderId);
        assertThat(replies(orderId, "RefundCompleted")).as("the saga gets its reply").isNotEmpty();
    }

    // ------------------------------------------------------------------------------------------ helpers

    int refundRows(UUID orderId) {
        return count("SELECT count(*) FROM refunds WHERE order_id = ?", orderId);
    }

    BigDecimal refunded(UUID orderId) {
        return jdbc.queryForObject("SELECT coalesce(sum(amount),0) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId);
    }

    UUID issue(String orderNumber) {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> p = new HashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", orderNumber);
        p.put("seller", Map.of("companyId", SELLER.toString()));
        p.put("buyer", Map.of("companyId", BUYER.toString()));
        p.put("lines", List.of(Map.of("offerId", "offer-fol", "name", "Folia stretch", "qty", 200, "unit", "szt.",
                "unitPriceNet", money("21.90"), "vatRate", 23, "lineNet", money("4380.00"), "lineVat", money("1007.40"))));
        p.put("delivery", Map.of("priceNet", money("312.00"), "vatRate", 23));
        p.put("goodsNet", money("4380.00"));
        p.put("vat", money("1007.40"));
        p.put("totalGross", money(ORDER_GROSS));
        p.put("commission", Map.of("ratePct", 3, "net", money("131.40")));
        p.put("saleDate", "2026-11-28");
        p.put("paymentDueAt", "2030-01-01T00:00:00Z");
        p.put("expectedInvoiceKinds", List.of("GOODS", "TRANSPORT"));
        handle("IssueInvoices", p);
        return orderId;
    }

    void handle(String type, Map<String, Object> payload) {
        Map<String, Object> env = new HashMap<>();
        env.put("eventId", UUID.randomUUID().toString());
        env.put("eventType", type);
        env.put("eventVersion", 1);
        env.put("producer", "orders-service");
        env.put("payload", payload);
        assertThat(listener.handle(json.writeValueAsString(env))).as(type + " applied").isTrue();
    }

    static Map<String, String> money(String amount) {
        return Map.of("amount", amount, "currency", "PLN");
    }

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String roles) {
        return b.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), tenant.toString(), roles, "BUY"));
    }

    String pay(UUID orderId, String amount) throws Exception {
        String body = mvc.perform(as(post("/api/v1/orders/{id}/payments", orderId), BUYER, "PURCHASER")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + orderId + "\",\"amount\":\"" + amount + "\",\"method\":\"card\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asString();
    }

    void simulate(String paymentId, String outcome) throws Exception {
        mvc.perform(as(post("/api/v1/payments/{id}/simulate", paymentId), BUYER, "PURCHASER")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"" + outcome + "\"}"))
                .andExpect(status().isOk());
    }

    /** GOODS, TRANSPORT order. */
    List<String> statuses(UUID orderId) {
        return jdbc.queryForList("SELECT status FROM invoices WHERE order_id = ? AND kind IN ('GOODS','TRANSPORT') ORDER BY kind",
                String.class, orderId);
    }

    List<Map<String, Object>> corrections(UUID orderId) {
        return jdbc.queryForList("SELECT number, gross_amount, status FROM invoices WHERE order_id = ? AND kind = 'CORRECTION'",
                orderId);
    }

    int count(String sql, UUID orderId) {
        return jdbc.queryForObject(sql, Integer.class, orderId);
    }

    List<JsonNode> replies(UUID orderId, String type) {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = ?",
                String.class, orderId, type).stream().map(s -> json.readTree(s).path("payload")).toList();
    }

    /** Vault 41 §3 invariant 3 / T-BIL-08: Σ succeeded payments − Σ refunds = Σ invoice gross − Σ credit notes. */
    void assertMoneyAddsUp(UUID orderId) {
        BigDecimal succeeded = jdbc.queryForObject("SELECT coalesce(sum(p.amount),0) FROM payments p JOIN invoices i "
                + "ON i.id = p.invoice_id WHERE i.order_id = ? AND p.status IN ('SUCCEEDED','PARTIALLY_REFUNDED','REFUNDED')",
                BigDecimal.class, orderId);
        BigDecimal refunded = jdbc.queryForObject("SELECT coalesce(sum(amount),0) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId);
        BigDecimal gross = jdbc.queryForObject("SELECT sum(gross_amount) FROM invoices WHERE order_id = ? "
                + "AND kind IN ('GOODS','TRANSPORT') AND status <> 'CANCELLED'", BigDecimal.class, orderId);
        BigDecimal credits = jdbc.queryForObject("SELECT coalesce(sum(-gross_amount),0) FROM invoices WHERE order_id = ? "
                + "AND kind = 'CORRECTION'", BigDecimal.class, orderId);
        assertThat(succeeded.subtract(refunded)).isEqualByComparingTo(gross.subtract(credits));
    }
}
