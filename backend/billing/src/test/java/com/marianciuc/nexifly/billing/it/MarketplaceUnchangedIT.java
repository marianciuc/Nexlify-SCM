package com.marianciuc.nexifly.billing.it;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

import com.marianciuc.nexifly.billing.BillingFixtures;
import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileRepository;
import com.marianciuc.nexifly.billing.finance.PlatformFinanceService;
import com.marianciuc.nexifly.billing.finance.SellerFinanceService;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The new invoice kinds stay out of overdue, seller finance, commission, buyer lists, payments and bank matching. */
@Testcontainers
@SpringBootTest(properties = {
        "billing.messaging.listeners-enabled=false",
        "billing.jobs.enabled=false",
        "nexlify.outbox.relay.enabled=false",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "billing.payments.allow-fake=true",
        "billing.users.base-url="})
@AutoConfigureMockMvc
@Tag("integration")
class MarketplaceUnchangedIT {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID SELLER_B = UUID.fromString("00000000-0000-0000-0000-000000000021");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");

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
    @Autowired InvoiceService invoiceService;
    @Autowired SellerFinanceService sellerFinance;
    @Autowired CommissionService commissionService;
    @Autowired PlatformFinanceService platformFinance;
    @Autowired CompanyProfileRepository companies;

    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void profiles() {
        save(PLATFORM, "Nexlify Platform sp. z o.o.", "5252812355", "ul. Prosta 20, 00-850 Warszawa", "PL61109010140000071219812874");
        save(SELLER, "Agro-Pol sp. z o.o.", "7122903451", "ul. Zemborzycka 112, 20-445 Lublin", "PL27114020040000300201355387");
        save(BUYER, "Hurtownia Bałtyk sp. z o.o.", "5833012343", "ul. Marynarki Polskiej 55, 80-557 Gdańsk", "");
    }

    @AfterEach
    void logout() {
        BillingFixtures.logout();
    }

    void save(UUID id, String name, String nip, String address, String iban) {
        if (companies.findById(id).isEmpty()) {
            companies.save(new CompanyProfile(id, name, nip, address, iban));
        }
    }

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String roles) {
        return b.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), tenant.toString(), roles, "BUY,SELL"));
    }

    static String unique(String prefix) {
        return prefix + "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    String statusOf(UUID id) {
        return jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?", String.class, id);
    }

    @Test
    void overdueJobIgnoresDirectKinds() {
        Instant yesterday = Instant.now().minus(Duration.ofDays(1));
        Instant longAgo = Instant.now().minus(Duration.ofDays(40));
        UUID direct = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "123.00", longAgo, yesterday);
        UUID advance = DirectInvoiceRows.direct(jdbc, "ADVANCE", SELLER, unique("FZ"), "123.00", longAgo, yesterday);
        UUID goods = DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, unique("FV"), "123.00", longAgo, yesterday, null);

        invoiceService.markOverdue();

        assertThat(statusOf(direct)).isEqualTo("ISSUED");
        assertThat(statusOf(advance)).isEqualTo("ISSUED");
        assertThat(statusOf(goods)).isEqualTo("OVERDUE");
    }

    @Test
    void sellerFinanceIgnoresDirectKinds() {
        DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, unique("FV"), "246.00", Instant.now(), null, null);
        BillingFixtures.login(BillingFixtures.user(SELLER, "SALES_MANAGER"));
        var before = sellerFinance.finance();
        DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "999.00", Instant.now(), null);
        var after = sellerFinance.finance();
        assertThat(after).isEqualTo(before);
        assertThat(after.invoices()).isNotEmpty();
    }

    @Test
    void commissionPeriodIgnoresDirectInvoices() {
        YearMonth period = YearMonth.of(2024, 2);
        jdbc.update("""
                INSERT INTO commission_accruals (id, order_id, order_number, seller_company_id, seller_name, kind, source_ref,
                    order_net, rate, commission, period, accrued_at)
                VALUES (?, ?, 'ZAM/IT/C1', ?, 'Agro-Pol', 'ACCRUAL', 'c1', 100.00, 10.00, 10.00, ?, now())
                """, UUID.randomUUID(), UUID.randomUUID(), SELLER, period.toString());
        DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, BUYER, unique("FV"), "999.00",
                period.atDay(10).atStartOfDay(java.time.ZoneOffset.UTC).toInstant(), null);

        assertThat(commissionService.invoicePeriod(period)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT net_amount FROM invoices WHERE kind = 'COMMISSION' AND period = ?",
                BigDecimal.class, period.toString())).isEqualByComparingTo("10.00");
    }

    @Test
    void sellerListIncludesDirectKindsBuyerListDoesNot() throws Exception {
        String direct = unique("FV");
        String goods = unique("FV");
        DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, SELLER, direct, "10.00", Instant.now(), null);
        DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER_B, SELLER, goods, "10.00", Instant.now(), null, null);

        String seller = mvc.perform(as(get("/api/v1/billing/invoices").param("role", "seller"), SELLER_B, "SALES_MANAGER"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ids(seller)).contains(direct, goods);

        // the direct row names the same buyer company as the GOODS row, yet only the GOODS row is a buyer invoice
        String buyer = mvc.perform(as(get("/api/v1/billing/invoices").param("role", "buyer"), SELLER, "PURCHASER"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ids(buyer)).contains(goods).doesNotContain(direct);
    }

    private java.util.List<String> ids(String body) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        JsonNode root = json.readTree(body);
        JsonNode items = root.isArray() ? root : root.path("items");
        items.forEach(n -> ids.add(n.path("number").asString()));
        return ids;
    }

    @Test
    void directInvoiceRefusesTransferPayment() throws Exception {
        UUID direct = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "100.00", Instant.now(), null);
        mvc.perform(as(post("/api/v1/billing/invoices/{id}/payments", direct), SELLER, "FINANCE_OFFICER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"10.00\",\"bookedAt\":\"2026-12-07\",\"reference\":\"R1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_PAYABLE"));
    }

    @Test
    void platformTransferAssignSkipsDirectInvoiceWithSameNumber() {
        String number = "FV/2026/12/00005";
        jdbc.update("DELETE FROM invoices WHERE number = ?", number);
        Instant earlier = Instant.now().minus(Duration.ofHours(2));
        UUID goods = DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, number, "100.00", earlier, null, null);
        UUID direct = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, number, "100.00", Instant.now(), null);
        UUID transfer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bank_transfers (id, booked_at, sender_account, sender_name, amount, status)
                VALUES (?, current_date, 'PL89102047950000980202341151', 'Buyer', 100.00, 'TO_ASSIGN')
                """, transfer);

        platformFinance.assign(transfer, number);

        assertThat(jdbc.queryForObject("SELECT paid_amount FROM invoices WHERE id = ?", BigDecimal.class, goods))
                .isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM invoices WHERE id = ?", BigDecimal.class, direct))
                .isEqualByComparingTo("0");
    }

    @Test
    void platformLookupByNumberIgnoresLaterDirectInvoiceOfAnotherIssuer() throws Exception {
        String number = "FV-" + UUID.randomUUID().toString().substring(0, 8); // no slash: it is a path variable
        UUID transport = DirectInvoiceRows.marketplace(jdbc, "TRANSPORT", PLATFORM, SELLER, number, "50.00",
                Instant.now().minus(Duration.ofHours(3)), null, null);
        DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, number, "50.00", Instant.now(), null);

        mvc.perform(as(get("/api/v1/billing/invoices/{id}", number), PLATFORM, "FINANCE_OFFICER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("TRANSPORT"));
        mvc.perform(as(post("/api/v1/billing/invoices/{id}/payments", number), PLATFORM, "FINANCE_OFFICER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"10.00\",\"bookedAt\":\"2026-12-07\",\"reference\":\"R-LOOKUP\"}"))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM invoices WHERE id = ?", BigDecimal.class, transport))
                .isEqualByComparingTo("10.00");
    }

    @Test
    void platformCannotReadDirectInvoiceButIssuerCan() throws Exception {
        String number = unique("FV");
        UUID direct = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, number, "50.00", Instant.now(), null);
        for (String role : new String[]{"FINANCE_OFFICER", "PLATFORM_ADMIN", "PLATFORM_MODERATOR"}) {
            mvc.perform(as(get("/api/v1/billing/invoices/{id}", direct), PLATFORM, role)).andExpect(status().isNotFound());
        }
        mvc.perform(as(get("/api/v1/billing/invoices/{id}", direct), SELLER_B, "SALES_MANAGER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("DIRECT"));
    }

    /**
     * Review F3: the marketplace endpoints show direct kinds only to the roles that may read direct invoices; the
     * other roles of the issuing company keep their marketplace invoices and get the direct ones refused like /xml.
     */
    @Test
    void sellerListAndGetShowDirectKindsOnlyToReadRoles() throws Exception {
        String direct = unique("FV");
        String proforma = unique("PRO");
        String goods = unique("FV");
        UUID directId = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, SELLER, direct, "10.00", Instant.now(), null);
        DirectInvoiceRows.direct(jdbc, "PROFORMA", SELLER_B, SELLER, proforma, "10.00", Instant.now(), null);
        UUID goodsId = DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER_B, SELLER, goods, "10.00", Instant.now(), null,
                null);

        for (String role : new String[]{"WAREHOUSE_OPERATOR", "PURCHASER"}) {
            String list = mvc.perform(as(get("/api/v1/billing/invoices").param("role", "seller"), SELLER_B, role))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(ids(list)).as(role).contains(goods).doesNotContain(direct, proforma);
            mvc.perform(as(get("/api/v1/billing/invoices/{id}", directId), SELLER_B, role))
                    .andExpect(status().isForbidden());
            mvc.perform(as(get("/api/v1/billing/invoices/{id}", goodsId), SELLER_B, role))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("GOODS"));
        }
        for (String role : new String[]{"SALES_MANAGER", "WAREHOUSE_SUPERVISOR", "COMPANY_ADMIN"}) {
            String list = mvc.perform(as(get("/api/v1/billing/invoices").param("role", "seller"), SELLER_B, role))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(ids(list)).as(role).contains(goods, direct, proforma);
            mvc.perform(as(get("/api/v1/billing/invoices/{id}", directId), SELLER_B, role))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("DIRECT"));
        }
        // another company does not see the direct invoice at all
        mvc.perform(as(get("/api/v1/billing/invoices/{id}", directId), SELLER, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound());
    }

    @Test
    void platformFinanceSummaryIgnoresDirectInvoices() {
        YearMonth period = YearMonth.of(2024, 3);
        Instant goodsAt = period.atDay(10).atStartOfDay(java.time.ZoneOffset.UTC).plusHours(12).toInstant();
        DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, unique("FV"), "100.00", goodsAt, null, null);
        var before = platformFinance.summary(period.toString());
        DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER_B, unique("FV"), "500.00", goodsAt.plus(Duration.ofDays(10)), null);
        DirectInvoiceRows.direct(jdbc, "PROFORMA", SELLER_B, unique("PRO"), "500.00", goodsAt.plus(Duration.ofDays(12)), null);
        var after = platformFinance.summary(period.toString());
        assertThat(before.asOf()).isEqualTo("2024-03-10");
        assertThat(after).isEqualTo(before);
    }

    @Test
    void sellerRoleCannotRegisterTransferOnOwnDirectInvoice() throws Exception {
        UUID direct = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "100.00", Instant.now(), null);
        for (String role : new String[]{"SALES_MANAGER", "COMPANY_FINANCE"}) {
            mvc.perform(as(post("/api/v1/billing/invoices/{id}/payments", direct), SELLER, role)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":\"10.00\",\"bookedAt\":\"2026-12-07\",\"reference\":\"R2\"}"))
                    .andExpect(status().isForbidden());
        }
    }
}
