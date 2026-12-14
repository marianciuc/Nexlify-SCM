package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.http.KsefCrypto;
import org.junit.jupiter.api.Test;

class FakeKsefGatewayTest {

    private static final String SELLER = "7122903451";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-07T23:30:00Z"), ZoneOffset.UTC);

    private final FakeKsefGateway gateway = new FakeKsefGateway(CLOCK);
    private final AccessToken token = gateway.authenticate(new KsefCredentials("5833012343", null, null));

    static byte[] invoice(String seller, String number) {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Faktura xmlns=\"http://crd.gov.pl/wzor/2025/06/25/13775/\">"
                + "<Podmiot1><DaneIdentyfikacyjne><NIP>" + seller + "</NIP><Nazwa>A</Nazwa></DaneIdentyfikacyjne>"
                + "</Podmiot1><Podmiot2><DaneIdentyfikacyjne><NIP>2222222222</NIP></DaneIdentyfikacyjne></Podmiot2>"
                + "<Fa><P_2>" + number + "</P_2></Fa></Faktura>").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void acceptsWithStableNumberForTheSameXml() {
        byte[] xml = invoice(SELLER, "FV/2026/12/00001");
        OnlineSession session = gateway.openSession(token);

        String ref = gateway.sendInvoice(token, session, xml);
        InvoiceStatus status = gateway.status(token, session.reference(), ref);
        OnlineSession other = gateway.openSession(token);
        InvoiceStatus again = gateway.status(token, other.reference(),
                gateway.sendInvoice(token, other, xml.clone()));
        InvoiceStatus different = gateway.status(token, session.reference(),
                gateway.sendInvoice(token, session, invoice(SELLER, "FV/2026/12/00002")));

        assertThat(status.accepted()).isTrue();
        assertThat(status.code()).isEqualTo(200);
        String hex = HexFormat.of().withUpperCase().formatHex(sha256(xml)).substring(0, 12);
        // the date is the Polish calendar day: 23:30 UTC on 7 December is 8 December in Warsaw
        assertThat(status.ksefNumber()).startsWith(SELLER + "-20261208-" + hex + "-")
                .matches("\\d{10}-\\d{8}-[0-9A-F]{12}-[0-9A-F]{2}").hasSize(35);
        assertThat(status.ksefNumber().substring(33))
                .isEqualTo(FakeKsefGateway.checkSuffix(status.ksefNumber().substring(0, 32)));
        assertThat(again.ksefNumber()).isEqualTo(status.ksefNumber());
        assertThat(different.ksefNumber()).isNotEqualTo(status.ksefNumber());
        assertThat(token.expiresAt()).isAfter(Instant.parse("2100-01-01T00:00:00Z"));
        assertThat(gateway.refresh(token)).isEqualTo(token);
        gateway.closeSession(token, session.reference());
        // a reference that survives a restart still answers (the number travels in it)
        assertThat(new FakeKsefGateway(CLOCK).status(token, session.reference(), ref).ksefNumber())
                .isEqualTo(status.ksefNumber());
    }

    @Test
    void sellerFallsBackToTheContextNipWhenTheDocumentHasNone() {
        OnlineSession session = gateway.openSession(token);
        for (byte[] xml : List.of("not xml at all".getBytes(StandardCharsets.UTF_8),
                "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>".getBytes(StandardCharsets.UTF_8),
                new byte[0])) {
            InvoiceStatus status = gateway.status(token, session.reference(), gateway.sendInvoice(token, session, xml));
            assertThat(status.ksefNumber()).startsWith("5833012343-20261208-");
        }
        AccessToken anonymous = new AccessToken("x", Instant.MAX, null);
        InvoiceStatus status = gateway.status(anonymous, session.reference(), gateway.sendInvoice(anonymous, session,
                new byte[] {1}));
        assertThat(status.ksefNumber()).startsWith("0000000000-");
    }

    @Test
    void upoNamesNumberAndHash() {
        byte[] xml = invoice(SELLER, "FV/2026/12/00001");
        OnlineSession session = gateway.openSession(token);
        InvoiceStatus status = gateway.status(token, session.reference(), gateway.sendInvoice(token, session, xml));

        String upo = new String(gateway.upo(token, session.reference(), status.ksefNumber()).orElseThrow(),
                StandardCharsets.UTF_8);

        assertThat(upo).contains("<UPO fake=\"true\">")
                .contains("<NumerKSeFDokumentu>" + status.ksefNumber() + "</NumerKSeFDokumentu>")
                .contains("<SkrotDokumentu>" + new KsefCrypto().sha256Base64(xml) + "</SkrotDokumentu>")
                .contains("<NumerReferencyjnySesji>" + session.reference() + "</NumerReferencyjnySesji>");
        assertThat(gateway.upo(token, session.reference(), null)).isEmpty();
        assertThat(gateway.upo(token, session.reference(), "garbage")).isEmpty();
        // after a restart the number is still known by its shape; the hash is then its 12-hex prefix
        String restarted = new String(new FakeKsefGateway(CLOCK).upo(token, session.reference(), status.ksefNumber())
                .orElseThrow(), StandardCharsets.UTF_8);
        assertThat(restarted).contains(status.ksefNumber()).contains("<SkrotDokumentu>"
                + status.ksefNumber().substring(20, 32) + "</SkrotDokumentu>");
    }

    @Test
    void unknownReferenceIsRejected() {
        assertThatThrownBy(() -> gateway.status(token, "S", "nope")).isInstanceOf(KsefRejectedException.class);
    }

    @Test
    void concurrentSendsAreSafe() throws Exception {
        OnlineSession session = gateway.openSession(token);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        Set<String> numbers = ConcurrentHashMap.newKeySet();
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 64; i++) {
                int n = i;
                futures.add(pool.submit(() -> numbers.add(gateway.status(token, session.reference(),
                        gateway.sendInvoice(token, session, invoice(SELLER, "FV/" + n))).ksefNumber())));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(numbers).hasSize(64);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
