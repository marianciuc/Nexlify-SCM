package com.marianciuc.nexifly.billing.it;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileRepository;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceCalculator;
import com.marianciuc.nexifly.billing.invoice.InvoiceFactory;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.billing.invoice.InvoiceSourceType;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.messaging.Commands;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Schema V2: defaults for marketplace rows, nullable buyer, correction paid check, 4-decimal prices, CHECKs. */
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
class DirectInvoiceSchemaIT {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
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

    @Autowired JdbcTemplate jdbc;
    @Autowired InvoiceService invoiceService;
    @Autowired InvoiceFactory factory;
    @Autowired InvoiceRepository invoices;
    @Autowired CompanyProfileRepository companies;
    @Autowired TransactionTemplate tx;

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

    static String unique(String prefix) {
        return prefix + "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    String column(UUID id, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM invoices WHERE id = ?", String.class, id);
    }

    @Test
    void marketplaceRowsDefaultToOrderAndNotApplicable() {
        UUID id = DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, unique("FV"), "123.00", Instant.now(), null, null);
        assertThat(column(id, "source_type")).isEqualTo("ORDER");
        assertThat(column(id, "ksef_status")).isEqualTo("NOT_APPLICABLE");
        assertThat(column(id, "split_payment")).isEqualTo("f");
    }

    @Test
    void backfillStatementClassifiesTransferAndCommission() throws IOException {
        UUID transport = DirectInvoiceRows.marketplace(jdbc, "TRANSPORT", PLATFORM, SELLER, unique("FV"), "10.00",
                Instant.now(), null, UUID.randomUUID());
        UUID commission = DirectInvoiceRows.marketplace(jdbc, "COMMISSION", PLATFORM, SELLER, unique("FK/COM"), "10.00",
                Instant.now(), null, null);
        UUID goods = DirectInvoiceRows.marketplace(jdbc, "GOODS", SELLER, BUYER, unique("FV"), "10.00", Instant.now(), null, null);
        jdbc.update("UPDATE invoices SET source_type = 'ORDER' WHERE id IN (?, ?, ?)", transport, commission, goods);

        String seed = new String(getClass().getResourceAsStream("/db/seed/R__billing_demo_seed.sql").readAllBytes(),
                StandardCharsets.UTF_8);
        String statement = seed.lines().filter(l -> l.startsWith("UPDATE invoices SET source_type")).findFirst().orElseThrow();
        jdbc.update(statement);

        assertThat(column(transport, "source_type")).isEqualTo("TRANSFER");
        assertThat(column(commission, "source_type")).isEqualTo("COMMISSION");
        assertThat(column(goods, "source_type")).isEqualTo("ORDER");
    }

    @Test
    void factorySetsCommissionSourceAndTransferPathSetsTransfer() {
        CompanyProfile platform = companies.findById(PLATFORM).orElseThrow();
        CompanyProfile seller = companies.findById(SELLER).orElseThrow();
        List<InvoiceCalculator.LineInput> lines = List.of(new InvoiceCalculator.LineInput(null, "Prowizja", BigDecimal.ONE,
                "usł.", new BigDecimal("10.00"), new BigDecimal("23"), null, null));
        Invoice commission = tx.execute(s -> factory.create(new InvoiceFactory.Spec(InvoiceKind.COMMISSION, platform, seller,
                platform.getName(), null, null, null, null, lines)));
        Invoice goods = tx.execute(s -> factory.create(new InvoiceFactory.Spec(InvoiceKind.GOODS, seller, platform,
                seller.getName(), UUID.randomUUID(), "ZAM/1", null, null, lines)));
        assertThat(commission.getSourceType()).isEqualTo(InvoiceSourceType.COMMISSION);
        assertThat(goods.getSourceType()).isEqualTo(InvoiceSourceType.ORDER);
        assertThat(commission.getKsefStatus()).isEqualTo(KsefStatus.NOT_APPLICABLE);

        UUID transferId = UUID.randomUUID();
        Invoice transfer = invoiceService.invoiceTransfer(new Commands.TransferDelivered(transferId, "TR/" + transferId,
                SELLER, new BigDecimal("50.00"), Instant.now())).orElseThrow();
        assertThat(invoices.findById(transfer.getId()).orElseThrow().getSourceType()).isEqualTo(InvoiceSourceType.TRANSFER);
        assertThat(column(transfer.getId(), "source_type")).isEqualTo("TRANSFER");
    }

    @Test
    void directInvoiceWithoutBuyerCompanyAndNipIsStorable() {
        UUID id = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "123.00", Instant.now(), null);
        Invoice inv = invoices.findById(id).orElseThrow();
        assertThat(inv.getBuyerCompanyId()).isNull();
        assertThat(inv.getBuyerNip()).isNull();
        assertThat(inv.getBuyerAddress()).isNull();
        assertThat(inv.getKind()).isEqualTo(InvoiceKind.DIRECT);
        assertThat(inv.getSourceType()).isEqualTo(InvoiceSourceType.SALES_ORDER);
        assertThat(inv.isSplitPayment()).isFalse();
    }

    @Test
    void directCorrectionWithNegativeGrossSatisfiesPaidCheck() {
        UUID id = DirectInvoiceRows.direct(jdbc, "DIRECT_CORRECTION", SELLER, unique("FK"), "-24.60", Instant.now(), null);
        assertThat(jdbc.queryForObject("SELECT gross_amount FROM invoices WHERE id = ?", BigDecimal.class, id))
                .isEqualByComparingTo("-24.60");
        assertThatThrownBy(() -> DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "-24.60", Instant.now(), null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unitPriceKeepsFourDecimals() {
        UUID invoice = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "10.00", Instant.now(), null);
        UUID line = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO invoice_lines (id, invoice_id, line_no, name, quantity, unit_price_net, net_amount, vat_amount,
                    gross_amount, vat_code)
                VALUES (?, ?, 1, 'x', 3, 3.3367, 10.01, 2.30, 12.31, '23')
                """, line, invoice);
        assertThat(jdbc.queryForObject("SELECT unit_price_net FROM invoice_lines WHERE id = ?", BigDecimal.class, line))
                .isEqualByComparingTo("3.3367");
        assertThat(jdbc.queryForObject("SELECT unit_price_net::text FROM invoice_lines WHERE id = ?", String.class, line))
                .isEqualTo("3.3367");
    }

    @Test
    void unknownVatCodeIsRejectedByCheck() {
        UUID invoice = DirectInvoiceRows.direct(jdbc, "DIRECT", SELLER, unique("FV"), "10.00", Instant.now(), null);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO invoice_lines (id, invoice_id, line_no, name, quantity, unit_price_net, net_amount, vat_amount,
                    gross_amount, vat_code)
                VALUES (?, ?, 1, 'x', 1, 1, 1, 0, 1, '7')
                """, UUID.randomUUID(), invoice)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
