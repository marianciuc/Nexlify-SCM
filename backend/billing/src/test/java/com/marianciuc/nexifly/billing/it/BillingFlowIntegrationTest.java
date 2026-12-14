package com.marianciuc.nexifly.billing.it;

import org.junit.jupiter.api.Tag;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileRepository;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.billing.messaging.BillingMessageListener;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Billing on a real PostgreSQL (Flyway schema, outbox, idempotent consumer, row locks) with the FAKE gateway and
 * no Kafka broker (listeners and the outbox relay are off; events are asserted in {@code outbox_events}).
 * Covers T-BIL-02/03/04/05/08/09/10 and the late-payment edge case of vault 11 §4.4a.
 */
@Testcontainers
@SpringBootTest(properties = {
        "billing.messaging.listeners-enabled=false",
        "billing.jobs.enabled=false",
        "nexlify.outbox.relay.enabled=false",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "billing.payments.allow-fake=true",
        "billing.payments.webhook-secret=" + BillingFlowIntegrationTest.WHSEC,
        "billing.users.base-url="})
@AutoConfigureMockMvc
@Tag("integration")
class BillingFlowIntegrationTest {

    static final String WHSEC = "whsec_it_secret";
    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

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
    @Autowired InvoiceService invoiceService;
    @Autowired CommissionService commissionService;
    @Autowired DocumentNumbers numbers;
    @Autowired CompanyProfileRepository companies;
    @Autowired TransactionTemplate tx;
    @Autowired com.marianciuc.nexifly.billing.payment.RefundService refundService;

    final JsonMapper json = JsonMapper.builder().build();

    /** The contract carries company ids only: requisites come from the snapshot (users is disabled here). */
    @BeforeEach
    void profiles() {
        save(PLATFORM, "Nexlify Platform sp. z o.o.", "5252812355", "ul. Prosta 20, 00-850 Warszawa", "PL61109010140000071219812874");
        save(SELLER, "Agro-Pol sp. z o.o.", "7122903451", "ul. Zemborzycka 112, 20-445 Lublin", "PL27114020040000300201355387");
        save(BUYER, "Hurtownia Bałtyk sp. z o.o.", "5833012343", "ul. Marynarki Polskiej 55, 80-557 Gdańsk", "");
    }

    void save(UUID id, String name, String nip, String address, String iban) {
        if (companies.findById(id).isEmpty()) {
            companies.save(new CompanyProfile(id, name, nip, address, iban));
        }
    }

    // ------------------------------------------------------------------------------------------ helpers

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String roles) {
        return b.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), tenant.toString(), roles, "BUY,SELL"));
    }

    String envelope(String type, Object payload) {
        return json.writeValueAsString(java.util.Map.of("eventId", UUID.randomUUID().toString(), "eventType", type,
                "eventVersion", 1, "producer", "orders-service", "payload", payload));
    }

    static java.util.Map<String, String> money(String amount) {
        return java.util.Map.of("amount", amount, "currency", "PLN");
    }

    /** IssueInvoices exactly as docs/contracts/events/billing-commands.md (seller/buyer carry companyId only). */
    java.util.Map<String, Object> issuePayload(UUID orderId, String orderNumber, String deliveryNet, List<String> kinds) {
        java.util.Map<String, Object> p = new java.util.HashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", orderNumber);
        p.put("seller", java.util.Map.of("companyId", SELLER.toString()));
        p.put("buyer", java.util.Map.of("companyId", BUYER.toString()));
        p.put("lines", List.of(java.util.Map.of("offerId", "offer-fol", "name", "Folia stretch", "qty", 200, "unit", "szt.",
                "unitPriceNet", money("21.90"), "vatRate", 23, "lineNet", money("4380.00"), "lineVat", money("1007.40"))));
        p.put("delivery", java.util.Map.of("priceNet", money(deliveryNet), "vatRate", 23));
        p.put("goodsNet", money("4380.00"));
        p.put("vat", money("1007.40"));
        p.put("totalGross", money("5387.40"));
        p.put("commission", java.util.Map.of("ratePct", 3, "net", money("131.40")));
        p.put("saleDate", "2026-11-28");
        p.put("paymentDueAt", "2030-01-01T00:00:00Z");
        p.put("expectedInvoiceKinds", kinds);
        return p;
    }

    UUID issue(String orderNumber) {
        UUID orderId = UUID.randomUUID();
        String env = envelope("IssueInvoices", issuePayload(orderId, orderNumber, "312.00", List.of("GOODS", "TRANSPORT")));
        assertThat(listener.handle(env)).isTrue();
        assertThat(listener.handle(env)).as("same eventId is a no-op").isFalse();
        return orderId;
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

    int events(UUID orderId, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, orderId, type);
    }

    List<java.util.Map<String, Object>> invoices(UUID orderId) {
        return jdbc.queryForList("SELECT kind, status, gross_amount, paid_amount, credited_amount FROM invoices "
                + "WHERE order_id = ? ORDER BY kind", orderId);
    }

    static String signature(String payload) throws Exception {
        long t = System.currentTimeMillis() / 1000;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WHSEC.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "t=" + t + ",v1=" + HexFormat.of().formatHex(mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void issueInvoices_goodsAndTransport_withRealRequisitesAndCommission() {
        UUID orderId = issue("ZAM/IT/0001");
        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "SELECT kind, issuer_company_id, issuer_nip, buyer_nip, net_amount, vat_amount, gross_amount, commission_net "
                        + "FROM invoices WHERE order_id = ? ORDER BY kind", orderId);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("kind", "GOODS").containsEntry("issuer_company_id", SELLER)
                .containsEntry("issuer_nip", "7122903451").containsEntry("buyer_nip", "5833012343");
        assertThat((BigDecimal) rows.get(0).get("gross_amount")).isEqualByComparingTo("5387.40");
        assertThat((BigDecimal) rows.get(0).get("commission_net")).isEqualByComparingTo("131.40"); // 4380.00 × 3 %
        assertThat(rows.get(1)).containsEntry("kind", "TRANSPORT").containsEntry("issuer_company_id", PLATFORM);
        assertThat((BigDecimal) rows.get(1).get("gross_amount")).isEqualByComparingTo("383.76");
        assertThat(events(orderId, "InvoiceIssued")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice_documents d JOIN invoices i ON i.id = d.invoice_id "
                + "WHERE i.order_id = ?", Integer.class, orderId)).isEqualTo(2);
    }

    @Test
    void threePartialPayments_transportFirst_thenPaid_andOrderPaymentCompletedOnce() throws Exception { // T-BIL-02/03
        UUID orderId = issue("ZAM/IT/0002"); // total 5387.40 + 383.76 = 5771.16
        mvc.perform(as(post("/api/v1/orders/{id}/payments", orderId), BUYER, "PURCHASER")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"x\",\"amount\":\"5771.17\",\"method\":\"card\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_EXCEEDS_BALANCE"))
                .andExpect(jsonPath("$.detail").value("5771.16"));

        simulate(pay(orderId, "3000.00"), "success");
        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("PARTIALLY_PAID", "PAID");
        assertThat(events(orderId, "OrderPaymentCompleted")).isZero();

        String pending = pay(orderId, "2000.00");
        // the pending 2000.00 holds its amount: only 771.16 is still available
        mvc.perform(as(post("/api/v1/orders/{id}/payments", orderId), BUYER, "PURCHASER")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"x\",\"amount\":\"800.00\",\"method\":\"card\"}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.detail").value("771.16"));
        simulate(pending, "success");
        simulate(pay(orderId, "771.16"), "success");

        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("PAID", "PAID");
        assertThat(events(orderId, "PaymentReceived")).isEqualTo(4); // transport, goods, goods, goods
        assertThat(events(orderId, "OrderPaymentCompleted")).isEqualTo(1);
        mvc.perform(as(get("/api/v1/billing/invoices").param("role", "buyer"), BUYER, "PURCHASER"))
                .andExpect(status().isOk());
    }

    @Test
    void fullBalanceRetry_supersedesAbandonedPendingCheckout() throws Exception { // "Opłać teraz" after closing the tab
        UUID orderId = issue("ZAM/IT/0011"); // total 5387.40 + 383.76 = 5771.16
        String abandoned = pay(orderId, "5771.16");
        String retry = pay(orderId, "5771.16"); // without the supersede: 422 PAYMENT_AMOUNT_EXCEEDED (0.00 available)
        mvc.perform(as(get("/api/v1/payments/{id}", abandoned), BUYER, "PURCHASER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.failureCode").value("SUPERSEDED"));
        simulate(retry, "success");
        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("PAID", "PAID");
        assertThat(events(orderId, "PaymentFailed")).isZero();
    }

    @Test
    void foreignTenantSeesPaymentAs404_andNoTokenIs401() throws Exception { // ADR-005: tenant from the JWT claim
        UUID orderId = issue("ZAM/IT/0012");
        String paymentId = pay(orderId, "100.00");
        mvc.perform(as(get("/api/v1/payments/{id}", paymentId), UUID.randomUUID(), "PURCHASER"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/payments/{id}", paymentId)).andExpect(status().isUnauthorized());
        mvc.perform(as(get("/api/v1/payments/{id}", paymentId), BUYER, "PURCHASER")).andExpect(status().isOk());
    }

    @Test
    void stripeWebhook_signedAndDeduplicated() throws Exception { // T-BIL-05, IT-STRIPE-02/04
        UUID orderId = issue("ZAM/IT/0003");
        String paymentId = pay(orderId, "383.76");
        String payload = "{\"id\":\"evt_it_" + paymentId.substring(0, 8) + "\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"id\":\"cs_x\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_it_1\","
                + "\"metadata\":{\"paymentId\":\"" + paymentId + "\"}}}}";
        mvc.perform(post("/api/v1/billing/webhooks/stripe").header("Stripe-Signature", "t=1,v1=00")
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isBadRequest());
        for (String expected : new String[]{"PROCESSED", "DUPLICATE"}) {
            mvc.perform(post("/api/v1/billing/webhooks/stripe").header("Stripe-Signature", signature(payload))
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.result").value(expected));
        }
        assertThat(events(orderId, "PaymentReceived")).isEqualTo(1);
        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("ISSUED", "PAID");
        mvc.perform(as(get("/api/v1/payments/{id}", paymentId), BUYER, "PURCHASER"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void creditNoteAndRefund_moneyAddsUp() throws Exception { // T-BIL-08 (vault 41 invariant 3)
        UUID orderId = issue("ZAM/IT/0004");
        simulate(pay(orderId, "5771.16"), "success");
        java.util.Map<String, Object> creditNote = java.util.Map.of("orderId", orderId.toString(), "invoiceKind", "GOODS",
                "amountGross", money("94.71"), "reason", "DISPUTE_REFUND", "disputeId", UUID.randomUUID().toString());
        java.util.Map<String, Object> refund = java.util.Map.of("orderId", orderId.toString(),
                "amount", money("94.71"), "reason", "DISPUTE_REFUND_AUTO");
        listener.handle(envelope("IssueCreditNote", creditNote));
        listener.handle(envelope("RefundPayment", refund));
        // a dispute refund is a manual to-do (SCR-608): the finance officer executes it
        UUID refundId = jdbc.queryForObject("SELECT id FROM refunds WHERE order_id = ?", UUID.class, orderId);
        assertThat(jdbc.queryForObject("SELECT status FROM refunds WHERE id = ?", String.class, refundId)).isEqualTo("TO_DO");
        refundService.execute(refundId, UUID.randomUUID());
        // saga resends after a timeout: new eventIds, same natural keys → no second credit note / refund
        assertThat(listener.handle(envelope("IssueCreditNote", creditNote))).isTrue();
        assertThat(listener.handle(envelope("RefundPayment", refund))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoices WHERE order_id = ? AND kind = 'CORRECTION'",
                Integer.class, orderId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refunds WHERE order_id = ?", Integer.class, orderId)).isEqualTo(1);

        BigDecimal succeeded = jdbc.queryForObject("SELECT coalesce(sum(p.amount),0) FROM payments p JOIN invoices i "
                + "ON i.id = p.invoice_id WHERE i.order_id = ? AND p.status IN ('SUCCEEDED','PARTIALLY_REFUNDED','REFUNDED')",
                BigDecimal.class, orderId);
        BigDecimal refunded = jdbc.queryForObject("SELECT coalesce(sum(amount),0) FROM refunds WHERE order_id = ? AND status = 'REFUNDED'",
                BigDecimal.class, orderId);
        BigDecimal gross = jdbc.queryForObject("SELECT sum(gross_amount) FROM invoices WHERE order_id = ? AND kind IN ('GOODS','TRANSPORT')",
                BigDecimal.class, orderId);
        BigDecimal credits = jdbc.queryForObject("SELECT coalesce(sum(-gross_amount),0) FROM invoices WHERE order_id = ? AND kind = 'CORRECTION'",
                BigDecimal.class, orderId);
        assertThat(succeeded.subtract(refunded)).isEqualByComparingTo(gross.subtract(credits));
        assertThat(events(orderId, "CreditNoteIssued")).isEqualTo(2); // original + re-published reply
        assertThat(events(orderId, "RefundCompleted")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commission_accruals WHERE order_id = ? AND kind = 'CORRECTION'",
                Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    void cancelWithOpenSession_thenLatePaymentIsRefunded() throws Exception { // vault 11 §4.4a
        UUID orderId = issue("ZAM/IT/0005");
        String paymentId = pay(orderId, "100.00");
        listener.handle(envelope("CancelInvoices", java.util.Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT")));
        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("CANCELLED", "CANCELLED");
        assertThat(events(orderId, "InvoiceCancelled")).isEqualTo(2);
        mvc.perform(as(get("/api/v1/payments/{id}", paymentId), BUYER, "PURCHASER"))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Stripe completes after all (race with Session.expire): webhook → SUCCEEDED + immediate refund
        jdbc.update("UPDATE order_payments SET status = 'PENDING' WHERE id = ?::uuid", paymentId);
        jdbc.update("UPDATE payments SET status = 'PENDING' WHERE order_payment_id = ?::uuid", paymentId);
        String payload = "{\"id\":\"evt_late_" + paymentId.substring(0, 8) + "\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"id\":\"cs_late\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_late\","
                + "\"metadata\":{\"paymentId\":\"" + paymentId + "\"}}}}";
        mvc.perform(post("/api/v1/billing/webhooks/stripe").header("Stripe-Signature", signature(payload))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk());
        assertThat(events(orderId, "PaymentReceived")).isZero();
        assertThat(jdbc.queryForObject("SELECT reason FROM refunds WHERE order_id = ?", String.class, orderId))
                .isEqualTo("LATE_PAYMENT");
        assertThat(events(orderId, "RefundCompleted")).isEqualTo(1);
    }

    @Test
    void goodsOnlyWhenExpectedKindsSaySo_andIssueResendRepublishes() {
        UUID orderId = UUID.randomUUID();
        listener.handle(envelope("IssueInvoices", issuePayload(orderId, "ZAM/IT/0008", "0.00", List.of("GOODS"))));
        listener.handle(envelope("IssueInvoices", issuePayload(orderId, "ZAM/IT/0008", "0.00", List.of("GOODS"))));
        assertThat(invoices(orderId)).extracting(m -> m.get("kind")).containsExactly("GOODS");
        assertThat(events(orderId, "InvoiceIssued")).isEqualTo(2); // reply repeated, invoice not duplicated
        assertThat(jdbc.queryForObject("SELECT commission_net FROM invoices WHERE order_id = ?", BigDecimal.class, orderId))
                .isEqualByComparingTo("131.40");
    }

    @Test
    void cancelOfPaidOrder_thenOrderCancelledCreditNoteIsAnsweredNotDuplicated() throws Exception {
        UUID orderId = issue("ZAM/IT/0009");
        simulate(pay(orderId, "1000.00"), "success"); // TRANSPORT paid, GOODS partly paid
        listener.handle(envelope("CancelInvoices", java.util.Map.of("orderId", orderId.toString(), "reason", "PAYMENT_TIMEOUT")));
        listener.handle(envelope("IssueCreditNote", java.util.Map.of("orderId", orderId.toString(), "invoiceKind", "GOODS",
                "amountGross", money("5387.40"), "reason", "ORDER_CANCELLED")));
        assertThat(jdbc.queryForList("SELECT status FROM invoices WHERE order_id = ? AND kind IN ('GOODS','TRANSPORT') "
                + "ORDER BY kind", String.class, orderId)).containsExactly("CORRECTED", "CORRECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoices WHERE order_id = ? AND kind = 'CORRECTION' "
                + "AND corrects_invoice_id = (SELECT id FROM invoices WHERE order_id = ? AND kind = 'GOODS')",
                Integer.class, orderId, orderId)).isEqualTo(1);
        assertThat(events(orderId, "CreditNoteIssued")).isEqualTo(3); // GOODS + TRANSPORT by cancel, GOODS re-published
        assertThat(events(orderId, "InvoiceCancelled")).isEqualTo(2);
    }

    @Test
    void paymentFailedCarriesFailureMessage() throws Exception {
        UUID orderId = issue("ZAM/IT/0010");
        simulate(pay(orderId, "10.00"), "failed");
        JsonNode payload = json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'PaymentFailed'", String.class, orderId)).path("payload");
        assertThat(payload.path("failureCode").asString()).isEqualTo("CARD_DECLINED");
        assertThat(payload.path("failureMessage").asString()).isEqualTo("Card declined");
        assertThat(payload.has("invoiceId")).isTrue();
        assertThat(payload.has("paymentId")).isTrue();
    }

    @Test
    void overdueJobMarksOnceAndEmitsOneEvent() { // T-BIL-09
        UUID orderId = issue("ZAM/IT/0006");
        jdbc.update("UPDATE invoices SET due_at = now() - interval '3 days' WHERE order_id = ?", orderId);
        invoiceService.markOverdue();
        invoiceService.markOverdue();
        assertThat(invoices(orderId)).extracting(m -> m.get("status")).containsExactly("OVERDUE", "OVERDUE");
        assertThat(events(orderId, "InvoiceOverdue")).isEqualTo(2); // one per invoice, not repeated
        JsonNode payload = json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'InvoiceOverdue' LIMIT 1", String.class, orderId));
        assertThat(payload.path("payload").path("daysOverdue").asInt()).isEqualTo(3);
    }

    @Test
    void commissionAccrualAndMonthlyInvoiceAreIdempotent() throws Exception { // T-BIL-10
        UUID orderId = issue("ZAM/IT/0007");
        String completed = envelope("OrderCompleted", java.util.Map.of("orderId", orderId.toString(),
                "sellerCompanyId", SELLER.toString(), "completedAt", "2026-10-15T10:00:00Z"));
        listener.handle(completed);
        listener.handle(envelope("OrderCompleted", java.util.Map.of("orderId", orderId.toString(),
                "sellerCompanyId", SELLER.toString(), "completedAt", "2026-10-15T10:00:00Z"))); // other eventId, same order
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commission_accruals WHERE order_id = ?", Integer.class, orderId))
                .isEqualTo(1);
        YearMonth october = YearMonth.of(2026, 10);
        commissionService.invoicePeriod(october);
        commissionService.invoicePeriod(october);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoices WHERE kind = 'COMMISSION' AND buyer_company_id = ? "
                + "AND period = '2026-10'", Integer.class, SELLER)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commission_accruals WHERE order_id = ? AND invoice_id IS NULL",
                Integer.class, orderId)).isZero();
    }

    @Test
    void numberingHasNoGapsUnderConcurrency() throws Exception { // T-BIL-04
        UUID issuer = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            Callable<String> c = () -> tx.execute(s -> numbers.next(issuer, "FV"));
            futures.add(pool.submit(c));
        }
        Set<String> got = new TreeSet<>();
        for (Future<String> f : futures) {
            got.add(f.get());
        }
        pool.shutdown();
        YearMonth now = YearMonth.now(NexlifyTime.ZONE);
        Set<String> expected = new TreeSet<>();
        for (int i = 1; i <= 24; i++) {
            expected.add(DocumentNumbers.format("FV", now, i));
        }
        assertThat(got).isEqualTo(expected);
    }
}
