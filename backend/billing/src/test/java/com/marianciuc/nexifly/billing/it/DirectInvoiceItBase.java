package com.marianciuc.nexifly.billing.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileRepository;
import com.marianciuc.nexifly.billing.direct.InventoryClient;
import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Direct invoices on a real PostgreSQL (Flyway, numbering, advisory lock, JDBC idempotency store) with
 * {@link InventoryClient} replaced by a mock: each test builds the sales-order snapshot it needs. Every test gets its
 * own seller company, so invoice numbers start at 1.
 */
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
abstract class DirectInvoiceItBase {

    static final String BASE = "/api/v1/billing";
    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");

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
    @Autowired CompanyProfileRepository companies;
    @MockitoBean InventoryClient inventory;

    final JsonMapper json = JsonMapper.builder().build();

    /** The seller of this test (fresh per test). */
    UUID seller;

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        companies.save(new CompanyProfile(seller, "Agro-Pol sp. z o.o.", "7122903451",
                "ul. Zemborzycka 112, 20-445 Lublin", "PL27114020040000300201355387"));
    }

    // ------------------------------------------------------------------------------------------ requests

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID company, String roles) {
        return b.header("Authorization", TestJwts.bearer(USER.toString(), company.toString(), roles, "SELL"))
                .accept(MediaType.APPLICATION_JSON);
    }

    ResultActions issue(UUID orderId, String kind) throws Exception {
        return issue(orderId, kind, null);
    }

    ResultActions issue(UUID orderId, String kind, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder b = as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"%s\"}".formatted(orderId, kind));
        if (idempotencyKey != null) {
            b.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(b);
    }

    /** PUT of the invoice settings by the company admin; {@code null} kind and text clear the exemption basis. */
    ResultActions putSettings(String method, String kind, String text) throws Exception {
        return putSettings(seller, "COMPANY_ADMIN", method, kind, text);
    }

    ResultActions putSettings(UUID company, String roles, String method, String kind, String text) throws Exception {
        return mvc.perform(as(put(BASE + "/invoice-settings"), company, roles).contentType(MediaType.APPLICATION_JSON)
                .content("{\"defaultPaymentMethod\":%s,\"exemptionBasisKind\":%s,\"exemptionBasisText\":%s}"
                        .formatted(quoted(method), quoted(kind), quoted(text))));
    }

    static String quoted(String v) {
        return v == null ? "null" : "\"" + v.replace("\"", "\\\"") + "\"";
    }

    ResultActions cancel(String invoiceId) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/cancel", invoiceId), seller, "COMPANY_FINANCE"));
    }

    ResultActions read(String invoiceId) throws Exception {
        return mvc.perform(as(get(BASE + "/direct-invoices/{id}", invoiceId), seller, "COMPANY_ADMIN"));
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    static String period() {
        YearMonth ym = YearMonth.now(NexlifyTime.ZONE);
        return "%04d/%02d".formatted(ym.getYear(), ym.getMonthValue());
    }

    int sequence(String series) {
        List<Integer> v = jdbc.queryForList("SELECT last_no FROM invoice_sequences WHERE issuer_company_id = ? AND series = ?",
                Integer.class, seller, series);
        return v.isEmpty() ? 0 : v.getFirst();
    }

    int invoiceRows() {
        return jdbc.queryForObject("SELECT count(*) FROM invoices WHERE issuer_company_id = ?", Integer.class, seller);
    }

    // ------------------------------------------------------------------------------------------ snapshots

    /** Mutable builder of a sales-order snapshot. */
    final class Order {
        final UUID id = UUID.randomUUID();
        String status = "CONFIRMED";
        String number = "ZS/2026/12/" + id.toString().substring(0, 4);
        int paymentTermDays = 14;
        InvoiceSource.Counterparty counterparty = new InvoiceSource.Counterparty(UUID.randomUUID(),
                "Hurtownia Bałtyk sp. z o.o.", "5833012343", "ul. Marynarki Polskiej 55", "80-557", "Gdańsk", "PL");
        final List<InvoiceSource.Line> lines = new ArrayList<>();
        final List<InvoiceSource.Issue> issues = new ArrayList<>();

        /** A line; {@code issuedBase} starts at 0 and follows {@link #wz}. */
        UUID line(String sku, String unit, int quantity, int baseQuantity, String unitNetPrice, String lineNet, String vat) {
            UUID lineId = UUID.randomUUID();
            lines.add(new InvoiceSource.Line(lineId, lines.size() + 1, UUID.randomUUID(), sku, "Towar " + sku, unit, "szt.",
                    quantity, baseQuantity, 0, unitNetPrice == null ? null : new BigDecimal(unitNetPrice),
                    lineNet == null ? null : new BigDecimal(lineNet), lineNet == null ? null : grossOf(lineNet, vat), vat));
            return lineId;
        }

        /** Line gross as inventory keeps it: the line net plus the VAT of that line. */
        private static BigDecimal grossOf(String lineNet, String vat) {
            BigDecimal net = new BigDecimal(lineNet);
            return net.add(com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.vatOf(net, vat));
        }

        /** Σ of a priced line field, as inventory's order totals (unpriced lines count nothing). */
        private BigDecimal total(java.util.function.Function<InvoiceSource.Line, BigDecimal> field) {
            return lines.stream().map(field).filter(java.util.Objects::nonNull).reduce(new BigDecimal("0.00"), BigDecimal::add);
        }

        /** A posted WZ of {@code base} units of one line on {@code date}. */
        Order wz(UUID lineId, int base, LocalDate date) {
            issues.add(new InvoiceSource.Issue(UUID.randomUUID(), "WZ/" + (issues.size() + 1), date,
                    date.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant(),
                    List.of(new InvoiceSource.IssueLine(lineId, base))));
            return setIssued(lineId, issued(lineId) + base);
        }

        /** Storno of the last WZ (it disappears from the snapshot). */
        Order stornoLast() {
            InvoiceSource.Issue last = issues.removeLast();
            last.lines().forEach(l -> setIssued(l.orderLineId(), issued(l.orderLineId()) - l.baseQuantity()));
            return this;
        }

        int issued(UUID lineId) {
            return lines.stream().filter(l -> l.orderLineId().equals(lineId)).findFirst().orElseThrow().issuedBase();
        }

        Order setIssued(UUID lineId, int issued) {
            for (int i = 0; i < lines.size(); i++) {
                InvoiceSource.Line l = lines.get(i);
                if (l.orderLineId().equals(lineId)) {
                    lines.set(i, new InvoiceSource.Line(l.orderLineId(), l.lineNo(), l.productId(), l.sku(), l.name(),
                            l.unit(), l.baseUnit(), l.quantity(), l.baseQuantity(), issued, l.unitNetPrice(), l.lineNet(),
                            l.lineGross(), l.vatRate()));
                }
            }
            return this;
        }

        InvoiceSource snapshot() {
            return new InvoiceSource(id, seller, "DRAFT".equals(status) ? null : number, status,
                    LocalDate.now(NexlifyTime.ZONE), null, paymentTermDays, null, total(InvoiceSource.Line::lineNet),
                    total(InvoiceSource.Line::lineGross), counterparty,
                    List.copyOf(lines), List.copyOf(issues));
        }

        /** Make the mock answer with the current state of this order. */
        Order publish() {
            org.mockito.Mockito.doReturn(snapshot()).when(inventory).fetch(seller, id);
            return this;
        }
    }
}
