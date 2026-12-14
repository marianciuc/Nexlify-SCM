package com.marianciuc.nexifly.billing.web;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.SecurityConfig;
import com.marianciuc.nexifly.billing.credit.CreditProfileService;
import com.marianciuc.nexifly.billing.finance.PlatformFinanceService;
import com.marianciuc.nexifly.billing.finance.SellerFinanceService;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.InvoiceViews;
import com.marianciuc.nexifly.billing.payment.OrderPayment;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.billing.payment.StripeWebhookService;
import com.marianciuc.nexifly.billing.payment.gateway.StripeWebhookVerifier;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import com.marianciuc.nexifly.billing.web.dto.PaymentDtos;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wire shapes against the frontend TS types ({@code buyer-docs-types.ts}, {@code payments-types.ts},
 * {@code seller-finance.ts}, {@code finance/types.ts}), ProblemDetail codes and role checks.
 */
@WebMvcTest(controllers = {InvoiceController.class, PaymentController.class, PlatformFinanceController.class,
        StripeWebhookController.class, CreditProfileController.class})
@Import(SecurityConfig.class)
@ImportAutoConfiguration({NexlifyTimeAutoConfiguration.class, NexlifyWebAutoConfiguration.class,
        TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class})
class ControllerShapeTest {

    static final String BUYER = "00000000-0000-0000-0000-000000000010";
    static final String SELLER = "00000000-0000-0000-0000-000000000020";
    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";

    @Autowired
    MockMvc mvc;

    final JsonMapper json = JsonMapper.builder().build();

    @MockitoBean
    InvoiceViews views;
    @MockitoBean
    PaymentService payments;
    @MockitoBean
    SellerFinanceService sellerFinance;
    @MockitoBean
    InvoiceRepository invoices;
    @MockitoBean
    PlatformFinanceService platformFinance;
    @MockitoBean
    StripeWebhookService webhooks;
    @MockitoBean
    CreditProfileService creditProfile;

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String tenant, String roles, String caps) {
        return b.header("Authorization", TestJwts.bearer("11111111-1111-1111-1111-111111111111", tenant, roles, caps));
    }

    Set<String> keys(JsonNode node) {
        Set<String> out = new TreeSet<>();
        Iterator<String> it = node.propertyNames().iterator();
        it.forEachRemaining(out::add);
        return out;
    }

    JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    static Invoice goodsInvoice() {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber("FV/2026/11/00127");
        inv.setKind(InvoiceKind.GOODS);
        inv.setStatus(InvoiceStatus.PARTIALLY_PAID);
        inv.setOrderId(UUID.fromString("00000000-0000-0000-00a0-202611000140"));
        inv.setOrderNumber("ZAM/2026/11/0140");
        inv.setIssuerCompanyId(UUID.fromString(SELLER));
        inv.setBuyerCompanyId(UUID.fromString(BUYER));
        inv.setIssuerName("Agro-Pol sp. z o.o.");
        inv.setIssuerNip("7122903451");
        inv.setIssuerIban("PL27114020040000300201355387");
        inv.setBuyerName("Hurtownia Bałtyk sp. z o.o.");
        inv.setSellerName("Agro-Pol sp. z o.o.");
        inv.setIssuedAt(Instant.parse("2026-11-24T10:00:00Z"));
        inv.setSaleDate(LocalDate.parse("2026-11-26"));
        inv.setDueAt(Instant.parse("2026-11-26T10:00:00Z"));
        InvoiceLine l = new InvoiceLine();
        l.setName("Środek czyszczący Pro 5 l");
        l.setQuantity(new BigDecimal("80.000"));
        l.setUnit("szt.");
        l.setUnitPriceNet(new BigDecimal("34.50"));
        l.setVatRate(new BigDecimal("23.00"));
        l.setNet(new BigDecimal("2760.00"));
        inv.addLine(l);
        inv.setNet(new BigDecimal("2760.00"));
        inv.setVat(new BigDecimal("634.80"));
        inv.setGross(new BigDecimal("3394.80"));
        inv.setPaid(new BigDecimal("1000.00"));
        return inv;
    }

    static Payment transfer() {
        Payment p = new Payment();
        p.setId(UUID.randomUUID());
        p.setMethod(Payment.Method.BANK_TRANSFER);
        p.setChannel("transfer");
        p.setAmount(new BigDecimal("1000.00"));
        p.setStatus(Payment.Status.SUCCEEDED);
        p.setBankReference("MT940/2026/11/3290");
        p.setCreatedAt(Instant.parse("2026-11-25T10:00:00Z"));
        p.setBookedAt(Instant.parse("2026-11-25T10:00:00Z"));
        return p;
    }

    // ------------------------------------------------------------------------------------ invoices

    @Test
    void buyerInvoiceHasExactlyTheTsFields() throws Exception {
        InvoiceDtos.BuyerInvoice dto = InvoiceViews.toDto(goodsInvoice(), List.of(transfer()), List.of(), null);
        when(views.list("buyer")).thenReturn(List.of(dto));

        MvcResult r = mvc.perform(as(get("/api/v1/billing/invoices").param("role", "buyer").param("view", "buyer"),
                        BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk()).andReturn();

        JsonNode first = body(r).get(0);
        assertThat(keys(first)).containsExactlyInAnyOrder("id", "number", "kind", "issuer", "orderId", "orderNumber",
                "sellerName", "issuedAt", "saleDate", "dueAt", "lines", "net", "vat", "gross", "paid", "balance",
                "status", "payments", "corrections", "ksef", "payable"); // correctsNumber? omitted for non-corrections
        assertThat(keys(first.get("issuer"))).containsExactlyInAnyOrder("name", "nip", "iban");
        assertThat(keys(first.get("lines").get(0))).containsExactlyInAnyOrder("name", "quantity", "unit", "unitPrice", "vatRate", "net");
        assertThat(keys(first.get("payments").get(0))).containsExactlyInAnyOrder("id", "at", "method", "reference", "amount", "status");
        assertThat(first.get("id").asString()).isEqualTo("FV/2026/11/00127");
        assertThat(first.get("gross").asString()).isEqualTo("3394.80");
        assertThat(first.get("balance").asString()).isEqualTo("2394.80");
        assertThat(first.get("status").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(first.get("payable").asBoolean()).isTrue();
        assertThat(first.get("lines").get(0).get("quantity").isIntegralNumber()).isTrue();
        assertThat(first.get("lines").get(0).get("vatRate").asInt()).isEqualTo(23);
        assertThat(first.get("payments").get(0).get("method").asString()).isEqualTo("transfer");
        assertThat(first.get("payments").get(0).get("status").asString()).isEqualTo("BOOKED");
    }

    @Test
    void invoiceIdIsTheUrlEncodedNumber() throws Exception {
        when(views.get("FV/2026/11/00127")).thenReturn(InvoiceViews.toDto(goodsInvoice(), List.of(), List.of(), null));
        mvc.perform(as(get(URI.create("/api/v1/billing/invoices/FV%2F2026%2F11%2F00127")), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("FV/2026/11/00127"))
                .andExpect(jsonPath("$.dueAt").value("2026-11-26T10:00:00Z"));
        verify(views).get("FV/2026/11/00127");
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        mvc.perform(get("/api/v1/billing/invoices")).andExpect(status().isUnauthorized());
    }

    @Test
    void forgedExpiredOrWrongIssuerTokenIs401() throws Exception { // ADR-005
        for (String token : List.of(
                TestJwts.builder().companyId(BUYER).roles("PURCHASER").signedWithForeignKey().bearer(),
                TestJwts.builder().companyId(BUYER).roles("PURCHASER").expired().bearer(),
                TestJwts.builder().companyId(BUYER).roles("PURCHASER").issuer("http://evil/realms/nexlify").bearer())) {
            mvc.perform(get("/api/v1/billing/invoices").header("Authorization", token))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(views);
    }

    @Test
    void identityHeadersWithoutTokenAreIgnored() throws Exception { // ADR-005: X-User-* mean nothing
        mvc.perform(get("/api/v1/billing/invoices").header("X-User-Id", "11111111-1111-1111-1111-111111111111")
                        .header("X-Tenant-Id", BUYER).header("X-User-Roles", "PURCHASER"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void simulateNeedsAToken() throws Exception {
        mvc.perform(post("/api/v1/payments/{id}/simulate", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"success\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(payments);
    }

    @Test
    void buyerCannotRegisterABankTransfer() throws Exception { // T-BIL-07
        mvc.perform(as(post(URI.create("/api/v1/billing/invoices/FV%2F2026%2F11%2F00127/payments")), BUYER, "PURCHASER", "BUY")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invoiceId\":\"FV/2026/11/00127\",\"amount\":\"100.00\",\"bookedAt\":\"2026-11-25\",\"reference\":\"X\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_ROLE"));
        verifyNoInteractions(payments);
    }

    @Test
    void sellerRegistersTransfer_sellerPaymentShape_and422AboveBalance() throws Exception {
        Payment p = transfer();
        Invoice inv = goodsInvoice();
        p.setInvoiceId(inv.getId());
        when(payments.registerTransfer(eq("FV/2026/11/00127"), eq(new BigDecimal("1000.00")), anyString(), anyString())).thenReturn(p);
        when(invoices.findById(inv.getId())).thenReturn(java.util.Optional.of(inv));
        MvcResult r = mvc.perform(as(post(URI.create("/api/v1/billing/invoices/FV%2F2026%2F11%2F00127/payments")), SELLER, "SALES_MANAGER", "SELL")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invoiceId\":\"FV/2026/11/00127\",\"amount\":\"1000.00\",\"bookedAt\":\"2026-11-25\",\"reference\":\"MT940/2026/11/3290\"}"))
                .andExpect(status().isCreated()).andReturn();
        assertThat(keys(body(r))).containsExactlyInAnyOrder("id", "invoiceNumber", "buyer", "amount", "method", "bookedAt", "reference");
        assertThat(body(r).get("method").asString()).isEqualTo("TRANSFER");

        when(payments.registerTransfer(eq("FV/2026/11/00127"), eq(new BigDecimal("9999.00")), anyString(), anyString()))
                .thenThrow(BillingErrors.exceedsBalance(new BigDecimal("2394.80")));
        mvc.perform(as(post(URI.create("/api/v1/billing/invoices/FV%2F2026%2F11%2F00127/payments")), SELLER, "SALES_MANAGER", "SELL")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invoiceId\":\"FV/2026/11/00127\",\"amount\":\"9999.00\",\"bookedAt\":\"2026-11-25\",\"reference\":\"R2\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_EXCEEDS_BALANCE"))
                .andExpect(jsonPath("$.detail").value("2394.80"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void sellerFinanceShape() throws Exception {
        FinanceDtos.SellerPayout next = new FinanceDtos.SellerPayout("po-1", "2026-11-27T11:00:00Z", "100.00", "PLANNED", 1, "FORECAST", null, null);
        when(sellerFinance.finance()).thenReturn(new FinanceDtos.SellerFinance(
                List.of(new FinanceDtos.SellerInvoice("FV/1", "FV/1", null, null, "B", "GOODS", "1.00", "0.00", "1.00",
                        "TRANSFER", null, "ISSUED", "2026-11-24T10:00:00Z")),
                List.of(), List.of(next), "1.00", 1, "0.00", 0, "0.00", next));
        MvcResult r = mvc.perform(as(get("/api/v1/billing/seller/finance"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(r))).containsExactlyInAnyOrder("invoices", "payments", "payouts", "receivables",
                "receivablesCount", "inflowMonth", "inflowDeltaPct", "commissionMonth", "nextPayout");
        JsonNode inv = body(r).get("invoices").get(0);
        assertThat(keys(inv)).containsExactlyInAnyOrder("id", "number", "orderId", "orderNumber", "buyer", "kind", "gross",
                "paid", "balance", "method", "commission", "status", "issuedAt");
        assertThat(inv.get("commission").isNull()).isTrue();
        assertThat(keys(body(r).get("nextPayout"))).containsExactlyInAnyOrder("id", "date", "amount", "status", "invoices", "source");
    }

    // ------------------------------------------------------------------------------------ payments

    static OrderPayment pending() {
        OrderPayment op = new OrderPayment();
        op.setId(UUID.randomUUID());
        op.setOrderId(UUID.fromString("00000000-0000-0000-00a0-202611000142"));
        op.setOrderNumber("ZAM/2026/11/0142");
        op.setSellerName("Agro-Pol sp. z o.o.");
        op.setAmount(new BigDecimal("1000.00"));
        op.setMethod("card");
        op.setStatus(OrderPayment.PENDING);
        op.setPartial(true);
        op.setPayerEmail("zakupy@hurtowniabaltyk.pl");
        op.setCreatedAt(Instant.parse("2026-11-26T10:00:00Z"));
        op.setCheckoutUrl("https://checkout.stripe.com/c/pay/cs_test_1");
        return op;
    }

    @Test
    void createOrderPayment_orderPaymentShape() throws Exception {
        OrderPayment op = pending();
        when(payments.createOrderPayment(eq(op.getOrderId().toString()), eq(new BigDecimal("1000.00")), eq("card"), eq("ik-1"), any()))
                .thenReturn(new PaymentService.Created(op, false));
        when(payments.invoiceNumberOf(op)).thenReturn("FV/2026/11/00105");
        MvcResult r = mvc.perform(as(post("/api/v1/orders/{id}/payments", op.getOrderId()), BUYER, "PURCHASER", "BUY")
                        .header("Idempotency-Key", "ik-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + op.getOrderId() + "\",\"amount\":\"1000.00\",\"method\":\"card\"}"))
                .andExpect(status().isCreated()).andReturn();
        // required TS fields + optional ones only when set (cardLast4/completedAt/failureCode absent while PENDING)
        assertThat(keys(body(r))).containsExactlyInAnyOrder("id", "orderId", "orderNumber", "sellerName", "amount", "method",
                "status", "partial", "invoiceNumber", "payerEmail", "createdAt", "checkoutUrl");
        assertThat(body(r).get("status").asString()).isEqualTo("PENDING");
        assertThat(body(r).get("amount").asString()).isEqualTo("1000.00");
    }

    @Test
    void createOrderPayment_validation_role_and_problemCodes() throws Exception {
        String id = "00000000-0000-0000-00a0-202611000142";
        mvc.perform(as(post("/api/v1/orders/{id}/payments", id), BUYER, "PURCHASER", "BUY")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"x\",\"amount\":\"abc\",\"method\":\"card\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(as(post("/api/v1/orders/{id}/payments", id), SELLER, "SALES_MANAGER", "SELL")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"x\",\"amount\":\"1.00\",\"method\":\"card\"}"))
                .andExpect(status().isForbidden());
        when(payments.createOrderPayment(eq(id), any(), any(), any(), any())).thenThrow(BillingErrors.notPayable("paid"));
        mvc.perform(as(post("/api/v1/orders/{id}/payments", id), BUYER, "PURCHASER", "BUY")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"x\",\"amount\":\"1.00\",\"method\":\"p24\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_PAYABLE"));
    }

    @Test
    void paymentStatusShapeWhenSucceeded() throws Exception {
        OrderPayment op = pending();
        op.setStatus(OrderPayment.SUCCEEDED);
        op.setCardLast4("4242");
        op.setCompletedAt(Instant.parse("2026-11-26T10:01:00Z"));
        when(payments.get(op.getId())).thenReturn(op);
        when(payments.invoiceNumberOf(op)).thenReturn("FV/2026/11/00105");
        MvcResult r = mvc.perform(as(get("/api/v1/payments/{id}", op.getId()), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(r))).contains("cardLast4", "completedAt").doesNotContain("failureCode");
    }

    // ------------------------------------------------------------------------------------ webhook

    @Test
    void webhookIsPublicAndBadSignatureIs400() throws Exception {
        StripeWebhookVerifier verifier = new StripeWebhookVerifier("whsec_x", 300, Clock.fixed(Instant.now(), ZoneOffset.UTC));
        when(webhooks.handle(anyString(), any())).thenAnswer(inv -> {
            verifier.verify(inv.getArgument(0), inv.getArgument(1));
            return StripeWebhookService.Result.PROCESSED;
        });
        mvc.perform(post("/api/v1/billing/webhooks/stripe").header("Stripe-Signature", "t=1,v1=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"evt_1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BILLING_WEBHOOK_SIGNATURE_INVALID"));
    }

    // ------------------------------------------------------------------------------------ platform finance

    @Test
    void platformFinanceShapesAndRoles() throws Exception {
        when(platformFinance.rates()).thenReturn(List.of(
                new FinanceDtos.CommissionRate("cat-bhp", "Środki BHP", 3.5, "2026-12-01", "SCHEDULED", 3, 12),
                new FinanceDtos.CommissionRate("cat-chemia", "Chemia", 3.5, "2026-01-01", "ACTIVE", null, 9)));
        MvcResult r = mvc.perform(as(get("/api/v1/platform/finance/rates"), PLATFORM, "FINANCE_OFFICER", "PLATFORM"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(r).get(0))).containsExactlyInAnyOrder("categoryId", "category", "rate", "validFrom", "status",
                "previousRate", "sellerCount");
        assertThat(keys(body(r).get(1))).doesNotContain("previousRate");

        when(platformFinance.manualRefunds()).thenReturn(List.of(new FinanceDtos.ManualRefund("r1", "ZW/2026/11/0001",
                "SPR/2026/11/0004", "DISPUTE", "Hurtownia", "94.71", "4242", "TO_DO", null)));
        MvcResult refunds = mvc.perform(as(get("/api/v1/platform/finance/refunds"), PLATFORM, "FINANCE_OFFICER", "PLATFORM"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(refunds).get(0))).containsExactlyInAnyOrder("id", "number", "basis", "basisKind", "buyerName",
                "amount", "cardLast4", "status");

        when(platformFinance.transferStats()).thenReturn(new FinanceDtos.BankTransferStats("2026-11-21T06:00:00Z", 40,
                "173540.00", 1, "120.00", -3));
        MvcResult stats = mvc.perform(as(get("/api/v1/platform/finance/transfers/stats"), PLATFORM, "FINANCE_OFFICER", "PLATFORM"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(stats))).containsExactlyInAnyOrder("lastImportAt", "assigned7d", "assigned7dAmount",
                "overpayments", "overpaymentsAmount", "unassignedDelta");

        mvc.perform(as(get("/api/v1/platform/finance/summary").param("period", "2026-11"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/platform/finance/rates"), SELLER, "COMPANY_ADMIN", "SELL")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"categoryId\":\"c\",\"rate\":3,\"validFrom\":\"2026-12-01\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void creditProfileShape() throws Exception {
        when(creditProfile.mine()).thenReturn(new InvoiceDtos.BuyerCreditProfile("LOW", true, "A", 48));
        MvcResult r = mvc.perform(as(get("/api/v1/companies/me/credit-profile"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk()).andReturn();
        assertThat(keys(body(r))).containsExactlyInAnyOrder("kybRisk", "kybVerified", "tier", "paymentWindowHours");
    }

    @Test
    void simulateRequestValidation() throws Exception {
        mvc.perform(as(post("/api/v1/payments/{id}/simulate", UUID.randomUUID()), BUYER, "PURCHASER", "BUY")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"maybe\"}"))
                .andExpect(status().isBadRequest());
        PaymentDtos.SimulatePaymentInput ok = new PaymentDtos.SimulatePaymentInput("success", "4242");
        assertThat(ok.outcome()).isEqualTo("success");
    }
}
