package com.marianciuc.nexifly.billing.ksef.fa3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

/** The offline FA(3) validator: violations are reported, and nothing is ever fetched over the network. */
class Fa3SchemaTest {

    @Test
    void invalidDocumentIsRejectedWithViolations() throws Exception {
        String sample = new String(Fa3BuilderTest.sample("vat.xml"), StandardCharsets.UTF_8);
        byte[] invalid = sample.replace("<RodzajFaktury>VAT</RodzajFaktury>", "")
                .replace("<P_12>8</P_12>", "<P_12>ZW</P_12>")
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> Fa3Schema.validate(invalid))
                .isInstanceOfSatisfying(Fa3ValidationException.class, e -> {
                    assertThat(e.violations()).hasSizeGreaterThanOrEqualTo(2);
                    assertThat(e.violations()).anySatisfy(v -> assertThat(v).contains("RodzajFaktury"));
                    assertThat(e.violations()).anySatisfy(v -> assertThat(v).contains("ZW"));
                    assertThat(e.violations()).allSatisfy(v -> {
                        assertThat(v).contains("(line ").hasSizeLessThanOrEqualTo(Fa3Schema.MESSAGE_MAX + 60);
                        // the enumeration dump ('[23, 22, 8, …]') is replaced by a pointer to the XSD
                        assertThat(v).doesNotContain("[23");
                    });
                    assertThat(e.violations()).anySatisfy(v -> assertThat(v)
                            .startsWith("Fa/FaWiersz/P_12 ").contains("(the list in the XSD)"));
                    assertThat(e.getMessage()).contains("RodzajFaktury");
                });
    }

    @Test
    void longMessagesAreCut() {
        assertThat(Fa3Schema.shorten("x".repeat(1000))).hasSize(Fa3Schema.MESSAGE_MAX).endsWith("…");
        assertThat(Fa3Schema.shorten("Value 'ZZ' is not facet-valid with respect to enumeration '[AF, AX, AL]'."))
                .isEqualTo("Value 'ZZ' is not facet-valid with respect to enumeration (the list in the XSD).");
        assertThat(Fa3Schema.shorten(null)).isEqualTo("null");
    }

    /** The bounds the in-memory loosening lifts are enforced by counting: 10 001 FaWiersz is a clear violation. */
    @Test
    void elementsBeyondTheLiftedBoundsAreViolations() throws Exception {
        assertThat(Fa3Schema.limits()).containsEntry("FaWiersz", 10_000).containsEntry("ZamowienieWiersz", 10_000)
                .containsEntry("DaneFaKorygowanej", 50_000).containsEntry("WZ", 1_000).hasSize(12);
        String sample = new String(Fa3BuilderTest.sample("vat.xml"), StandardCharsets.UTF_8);
        int start = sample.indexOf("<FaWiersz>");
        int end = sample.indexOf("</FaWiersz>", start) + "</FaWiersz>".length();
        String row = sample.substring(start, end);
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < 10_000; i++) { // + the sample's second row
            rows.append(row);
        }
        String tooMany = sample.substring(0, start) + rows + sample.substring(end);
        String ok = sample.substring(0, start) + rows.substring(row.length()) + sample.substring(end);

        Fa3Schema.validate(ok.getBytes(StandardCharsets.UTF_8)); // exactly 10 000 (NrWierszaFa repeats: not unique in the XSD)
        assertThatThrownBy(() -> Fa3Schema.validate(tooMany.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(Fa3ValidationException.class, e -> assertThat(e.violations())
                        .containsExactly("Fa/FaWiersz: more than 10000 occurrences, the FA(3) limit"));
    }

    @Test
    void countryCodesAreTheSchemasAndWarmUpIsRepeatable() {
        assertThat(Fa3Schema.countryCodes()).contains("PL", "DE", "XI").doesNotContain("ZZ", "pl").hasSizeGreaterThan(200);
        Fa3Schema.warmUp();
        Fa3Schema.warmUp();
        assertThat(Fa3Schema.countryCodes()).isSameAs(Fa3Schema.countryCodes());
    }

    @Test
    void notWellFormedDocumentIsAViolationToo() {
        byte[] broken = "<Faktura xmlns=\"http://crd.gov.pl/wzor/2025/06/25/13775/\"><Naglowek>"
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> Fa3Schema.validate(broken))
                .isInstanceOfSatisfying(Fa3ValidationException.class, e -> assertThat(e.violations()).isNotEmpty());
    }

    @Test
    void sampleValidatesAndImportsComeFromTheClasspath() throws Exception {
        Fa3Schema.validate(Fa3BuilderTest.sample("vat.xml"));

        assertThat(Fa3Schema.resolvedImports()).containsExactlyInAnyOrder("StrukturyDanych_v10-0E.xsd",
                "ElementarneTypyDanych_v10-0E.xsd", "KodyKrajow_v10-0E.xsd");
    }

    /**
     * A document that points at a DTD, an external entity and another schema on a loopback HTTP server: the validator
     * refuses the DOCTYPE and reaches none of them; the schema location hint is ignored (the bundled schema is used).
     */
    @Test
    void validationNeverTouchesTheNetwork() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            byte[] body = "<!ENTITY x \"pwned\">".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            String sample = new String(Fa3BuilderTest.sample("vat.xml"), StandardCharsets.UTF_8);
            String body = sample.substring(sample.indexOf("<Faktura"));
            byte[] withDtd = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<!DOCTYPE Faktura SYSTEM \"" + base + "/x.dtd\" [<!ENTITY ext SYSTEM \"" + base + "/e\">]>\n"
                    + body.replace("Testowy Nabywca S.A.", "&ext;")).getBytes(StandardCharsets.UTF_8);
            byte[] withSchemaHint = body.replace("<Faktura xmlns=\"http://crd.gov.pl/wzor/2025/06/25/13775/\">",
                    "<Faktura xmlns=\"http://crd.gov.pl/wzor/2025/06/25/13775/\""
                            + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                            + " xsi:schemaLocation=\"http://crd.gov.pl/wzor/2025/06/25/13775/ " + base + "/s.xsd\">")
                    .getBytes(StandardCharsets.UTF_8);

            assertThatThrownBy(() -> Fa3Schema.validate(withDtd))
                    .isInstanceOfSatisfying(Fa3ValidationException.class,
                            e -> assertThat(String.join(" ", e.violations())).containsIgnoringCase("DOCTYPE"));
            Fa3Schema.validate(withSchemaHint);

            assertThat(hits.get()).isZero();
            assertThat(Fa3Schema.resolvedImports()).allSatisfy(f -> assertThat(f).doesNotContain(":"));
        } finally {
            server.stop(0);
        }
    }
}
