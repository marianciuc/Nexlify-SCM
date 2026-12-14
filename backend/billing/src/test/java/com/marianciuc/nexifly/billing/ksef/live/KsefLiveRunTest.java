package com.marianciuc.nexifly.billing.ksef.live;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Builder;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.AdvanceRef;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Correction;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Line;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderLine;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderValue;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Party;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Payment;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.RateTotal;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.billing.ksef.http.HttpKsefGateway;
import com.marianciuc.nexifly.billing.ksef.http.SelfSignedCertificates;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS-3 Task 16: one recorded run of the production client ({@link HttpKsefGateway}, {@link Fa3Builder},
 * {@link Fa3Schema}) against the public KSeF 2.0 TEST environment, to settle what Tasks 9 and 11 could only assume
 * (see {@code docs/contracts/ksef-test-findings.md}, "Recorded run"). Synthetic data only: random checksum-valid NIPs,
 * "Test Sp. z o.o.", a self-signed certificate that lives in memory. A handful of documents in one session: an
 * advance and a settlement invoice without {@code Rozliczenie}, a second advance covering the whole order and a
 * settlement with 0.00 due, one VAT invoice and its correction, a KOR_ZAL and a KOR_ROZ with {@code P_15ZK}.
 * {@code build/ksef-live/run.json} keeps the recorded invoice's KSeF number, the UPO reference, timestamps and HTTP
 * statuses only. Evidence, not a gate: only the sign-in and the recorded VAT invoice are asserted.
 * <pre>./gradlew ksefLiveTest --tests "*KsefLiveRunTest*" -Dksef.live=true</pre>
 */
@Tag("ksef-live")
@EnabledIfSystemProperty(named = "ksef.live", matches = "true")
class KsefLiveRunTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final URI base = URI.create(System.getProperty("ksef.baseUrl", "https://api-test.ksef.mf.gov.pl/v2"));
    private final Path outDir = Path.of(System.getProperty("ksef.outDir", "build/ksef-live"));
    private final HttpClient raw = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final Fa3Builder builder = new Fa3Builder(Clock.systemUTC());
    private final ObjectNode report = JSON.createObjectNode();
    private final ObjectNode documents = report.putObject("documents");
    private final ObjectNode checks = report.putObject("checks");
    private final LocalDate today = LocalDate.now(WARSAW);
    private final String run = Long.toString(System.currentTimeMillis() / 1000, 36).toUpperCase();

    private HttpKsefGateway gateway;
    private AccessToken token;
    private OnlineSession session;
    private String sellerNip;
    private String buyerNip;

    @Test
    void recordedRunWithTheProductionClient() throws Exception {
        report.put("startedAt", Instant.now().toString());
        sellerNip = TestNips.random();
        buyerNip = TestNips.random();
        try {
            flow();
            report.put("result", "OK");
        } catch (Throwable e) {
            report.put("result", "FAILED: " + e.getClass().getSimpleName());
            throw e;
        } finally {
            report.put("finishedAt", Instant.now().toString());
            Files.createDirectories(outDir);
            Files.writeString(outDir.resolve("run.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        }
    }

    private void flow() throws Exception {
        SelfSignedCertificates.Generated cert = SelfSignedCertificates.generate(sellerNip, "Test Sp. z o.o.");
        gateway = new HttpKsefGateway(base, Clock.systemUTC());
        token = gateway.authenticate(new KsefCredentials(sellerNip, cert.certificate(), cert.privateKey()));
        session = gateway.openSession(token);
        report.put("sessionReference", session.reference());

        // 1. advance of 615.00 (order 1 230.00 gross), then the settlement invoice without Rozliczenie, 615.00 due
        InvoiceStatus zal1 = send("zal1", zal("ZAL/" + run + "/1", "500.00", "115.00", "615.00"));
        String zal1Ksef = zal1.ksefNumber();
        InvoiceStatus roz1 = zal1Ksef == null ? null : send("roz1", roz("ROZ/" + run + "/1",
                new RateTotal("23", new BigDecimal("500.00"), new BigDecimal("115.00")), "615.00",
                new AdvanceRef("ZAL/" + run + "/1", zal1Ksef)));

        // 2. an advance for the whole order and a settlement with nothing due (0.00)
        InvoiceStatus zal2 = send("zal2", zal("ZAL/" + run + "/2", "1000.00", "230.00", "1230.00"));
        if (zal2.ksefNumber() != null) {
            send("roz0", roz("ROZ/" + run + "/0", new RateTotal("23", ZERO, ZERO), "0.00",
                    new AdvanceRef("ZAL/" + run + "/2", zal2.ksefNumber())));
        }

        // 3. the recorded VAT invoice and its correction
        InvoiceStatus vat = send("vat", vat("FV/" + run + "/1"));
        String vatKsef = vat.ksefNumber();
        assertThat(vatKsef).as("KSeF number of the recorded VAT invoice").isNotBlank();
        send("kor", kor("KOR", "FK/" + run + "/1", new Correction("Zwrot części towaru", "FV/" + run + "/1", today,
                vatKsef, null)));

        // 4. corrections of the advance (KOR_ZAL, P_15ZK) and of the settlement invoice (KOR_ROZ, P_15ZK)
        if (zal1Ksef != null) {
            send("korZal", korZal("FK/" + run + "/2", new Correction("Zwrot części zaliczki", "ZAL/" + run + "/1", today,
                    zal1Ksef, new BigDecimal("615.00"))));
        }
        if (roz1 != null && roz1.ksefNumber() != null) {
            send("korRoz", kor("KOR_ROZ", "FK/" + run + "/3", new Correction("Rabat", "ROZ/" + run + "/1", today,
                    roz1.ksefNumber(), new BigDecimal("615.00"))));
        }

        // 5. what the client only assumed: error answers (a broken document and a bad token, before the close)
        check("sendBrokenBody", rawPost("/sessions/online/" + session.reference() + "/invoices",
                "{\"invoiceHash\":\"x\",\"invoiceSize\":1,\"encryptedInvoiceHash\":\"x\",\"encryptedInvoiceSize\":1,"
                        + "\"encryptedInvoiceContent\":\"x\"}", token.token()), true);
        check("badBearer", rawGet("/sessions/" + session.reference(), "not-a-token", null), true);
        check("unknownSession", rawGet("/sessions/20261207-SO-0000000000-0000000000-00/invoices/20261207-EE-0000000000-0000000000-00",
                token.token(), null), true);

        gateway.closeSession(token, session.reference());
        report.put("closedAt", Instant.now().toString());

        // 6. the UPO of the recorded invoice: with the client's Accept header and with Accept: application/xml
        byte[] upo = gateway.upo(token, session.reference(), vatKsef).orElse(null);
        report.put("upoViaClient", upo == null ? "none" : "200");
        String upoPath = "/sessions/" + session.reference() + "/invoices/ksef/" + vatKsef + "/upo";
        check("upoAcceptJson", rawGet(upoPath, token.token(), "application/json"), false);
        check("upoAcceptXml", rawGet(upoPath, token.token(), "application/xml"), false);
        check("upoOfUnknownInvoice", rawGet("/sessions/" + session.reference() + "/invoices/ksef/" + sellerNip
                + "-" + today.toString().replace("-", "") + "-000000000000-00/upo", token.token(), null), true);
        // the reference of the UPO: the session's upo page, once KSeF has prepared it
        for (int i = 0; i < 20; i++) {
            HttpResponse<byte[]> s = rawGet("/sessions/" + session.reference(), token.token(), null);
            var pages = JSON.readTree(new String(s.body(), StandardCharsets.UTF_8)).path("upo").path("pages");
            if (s.statusCode() == 200 && pages.size() > 0) {
                report.put("upoReference", pages.get(0).path("referenceNumber").asString());
                break;
            }
            Thread.sleep(1000);
        }
        // sending into the closed session (the client's KSEF_SESSION_GONE assumption): a status only, no valid payload
        check("sendIntoClosedSession", rawPost("/sessions/online/" + session.reference() + "/invoices",
                "{\"invoiceHash\":\"x\",\"invoiceSize\":1,\"encryptedInvoiceHash\":\"x\",\"encryptedInvoiceSize\":1,"
                        + "\"encryptedInvoiceContent\":\"x\"}", token.token()), true);

        report.put("recordedInvoice", "vat");
        report.put("recordedKsefNumber", vatKsef);
        if (upo != null) {
            Files.createDirectories(outDir);
            Files.write(outDir.resolve("upo.xml"), upo);
        }
        assertThat(upo).as("UPO of the recorded invoice").isNotNull();
    }

    // ------------------------------------------------------------------------------------------------ documents

    private Party seller() {
        return new Party(sellerNip, "Test Sp. z o.o.", "ul. Testowa 1", "00-001 Warszawa", "PL");
    }

    private Party buyer() {
        return new Party(buyerNip, "Test Nabywca Sp. z o.o.", "ul. Testowa 2", "30-001 Kraków", "PL");
    }

    private OrderValue order() {
        return new OrderValue(new BigDecimal("1230.00"), List.of(new OrderLine(1, "Towar testowy A", "szt.",
                BigDecimal.TEN, new BigDecimal("100.0000"), new BigDecimal("1000.00"), null, "23", false)));
    }

    private Fa3Invoice zal(String number, String net, String vat, String gross) {
        return new Fa3Invoice("ZAL", number, today, today, null, seller(), buyer(),
                List.of(new Line(1, "Zaliczka", "usł.", BigDecimal.ONE, new BigDecimal(net).setScale(4), new BigDecimal(net),
                        "23", false)),
                List.of(new RateTotal("23", new BigDecimal(net), new BigDecimal(vat))), new BigDecimal(gross),
                new Payment("PRZELEW", null, null), false, null, null, List.of(), order(), today);
    }

    /** A settlement invoice with the full delivered value in its lines and the amount due in P_13/P_14/P_15. */
    private Fa3Invoice roz(String number, RateTotal due, String gross, AdvanceRef advance) {
        return new Fa3Invoice("ROZ", number, today, today, null, seller(), buyer(),
                List.of(new Line(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                        new BigDecimal("1000.00"), "23", false)),
                List.of(due), new BigDecimal(gross), new Payment("PRZELEW", today.plusDays(14), null), false, null, null,
                List.of(advance), null, null);
    }

    private Fa3Invoice vat(String number) {
        return new Fa3Invoice("VAT", number, today, today, null, seller(), buyer(),
                List.of(new Line(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                        new BigDecimal("1000.00"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("1000.00"), new BigDecimal("230.00"))), new BigDecimal("1230.00"),
                new Payment("PRZELEW", today.plusDays(14), null), false, null, null, List.of(), null, null);
    }

    /** 10 → 8 pcs at 100.00: before row, after row, differences. */
    private Fa3Invoice kor(String kind, String number, Correction correction) {
        return new Fa3Invoice(kind, number, today, today, null, seller(), buyer(),
                List.of(new Line(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                                new BigDecimal("1000.00"), "23", true),
                        new Line(2, "Towar testowy A", "szt.", new BigDecimal("8.000"), new BigDecimal("100.0000"),
                                new BigDecimal("800.00"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("-200.00"), new BigDecimal("-46.00"))),
                new BigDecimal("-246.00"), new Payment("PRZELEW", today.plusDays(14), null), false, null, correction,
                List.of(), null, null);
    }

    private Fa3Invoice korZal(String number, Correction correction) {
        OrderLine before = new OrderLine(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                new BigDecimal("1000.00"), new BigDecimal("230.00"), "23", true);
        OrderLine after = new OrderLine(2, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                new BigDecimal("1000.00"), new BigDecimal("230.00"), "23", false);
        return new Fa3Invoice("KOR_ZAL", number, today, today, null, seller(), buyer(),
                List.of(new Line(1, "Zaliczka", "usł.", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("500.00"),
                        "23", true)),
                List.of(new RateTotal("23", new BigDecimal("-50.00"), new BigDecimal("-11.50"))), new BigDecimal("-61.50"),
                new Payment("PRZELEW", null, null), false, null, correction, List.of(),
                new OrderValue(new BigDecimal("1230.00"), List.of(before, after)), null);
    }

    // ------------------------------------------------------------------------------------------------ plumbing

    /** Builds (and validates with our XSD), sends and waits for the final status; records code and number. */
    private InvoiceStatus send(String label, Fa3Invoice invoice) throws Exception {
        byte[] xml = builder.build(invoice);
        Fa3Schema.validate(xml);
        String ref = gateway.sendInvoice(token, session, xml);
        InvoiceStatus status = gateway.status(token, session.reference(), ref);
        Instant deadline = Instant.now().plusSeconds(120);
        while (status.processing() && Instant.now().isBefore(deadline)) {
            Thread.sleep(1500);
            status = gateway.status(token, session.reference(), ref);
        }
        ObjectNode entry = documents.putObject(label);
        entry.put("kind", invoice.faKind()).put("statusCode", status.code());
        if (status.ksefNumber() != null) {
            entry.put("ksefNumber", status.ksefNumber());
        }
        // a refusal's description and details are KSeF's own texts about our synthetic document (never a secret)
        System.out.printf("KSeF run %-8s %-8s -> %d %s %s%n", label, invoice.faKind(), status.code(),
                status.description(), status.accepted() ? status.ksefNumber() : status.details());
        return status;
    }

    private HttpResponse<byte[]> rawGet(String path, String bearer, String accept) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + bearer).header("X-Error-Format", "problem-details");
        if (accept != null) {
            b.header("Accept", accept);
        }
        return raw.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> rawPost(String path, String body, String bearer) throws Exception {
        return raw.send(HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + bearer).header("Accept", "application/json")
                .header("Content-Type", "application/json").header("X-Error-Format", "problem-details")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** Records the HTTP status and content type; an error body (never a success body) is printed for the findings. */
    private void check(String label, HttpResponse<byte[]> response, boolean printBody) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("status", response.statusCode());
        entry.put("contentType", response.headers().firstValue("content-type").orElse(""));
        ObjectNode node = checks.putObject(label);
        node.put("status", response.statusCode());
        node.put("contentType", response.headers().firstValue("content-type").orElse(""));
        List<String> lines = new ArrayList<>();
        lines.add("KSeF run check " + label + " -> " + response.statusCode() + " " + entry.get("contentType"));
        if (printBody && response.body().length > 0) {
            String text = new String(response.body(), StandardCharsets.UTF_8);
            lines.add("  body: " + (text.length() > 1500 ? text.substring(0, 1500) + "…" : text));
        }
        lines.forEach(System.out::println);
    }
}
