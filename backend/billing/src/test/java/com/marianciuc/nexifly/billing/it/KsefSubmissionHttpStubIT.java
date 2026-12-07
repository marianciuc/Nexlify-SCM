package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.billing.ksef.KsefGateway;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer.Reply;
import com.marianciuc.nexifly.billing.ksef.http.TestHttpGateways;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * The submission job through the real HTTP client against the loopback {@link KsefStubServer} (WS-3 Task 12): rate
 * limits, server errors, a refused document, 24 h without KSeF, and a duplicate after a timed-out send. Time is the
 * test's {@link MutableClock}; the client times out after 1 s.
 */
@TestPropertySource(properties = {"billing.ksef.mode=test", "billing.ksef.allow-fake=true"})
@Import(KsefSubmissionHttpStubIT.Wiring.class)
class KsefSubmissionHttpStubIT extends KsefSubmissionItBase {

    static final KsefStubServer STUB = new KsefStubServer();
    static final String INVOICES = "/sessions/online/[^/]+/invoices";
    static final String STATUS = "/sessions/[^/]+/invoices/[^/]+";

    @DynamicPropertySource
    static void ksef(DynamicPropertyRegistry r) {
        r.add("billing.ksef.base-url", () -> STUB.baseUrl().toString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {

        @Bean
        MutableClock testClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        KsefGateway shortTimeoutGateway(Clock clock) {
            return TestHttpGateways.withTimeout(STUB.baseUrl(), Duration.ofSeconds(1), clock);
        }
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Autowired MutableClock clock;

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    Timestamp nextAttempt(String id) {
        return (Timestamp) submission(id).get("next_attempt_at");
    }

    @Test
    void http429ThenAccepted() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        STUB.script("POST", INVOICES, Reply.problem(429, "{\"title\":\"Too many requests\",\"status\":429}")
                .withHeader("Retry-After", "120"));

        run();
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("QUEUED");
        assertThat(sub.get("last_error_code")).isEqualTo("KSEF_RATE_LIMITED");
        assertThat(nextAttempt(id).toInstant()).isAfterOrEqualTo(clock.instant().plusSeconds(119));
        assertThat(run().sent()).isZero();

        clock.advance(Duration.ofMinutes(3));
        assertThat(run().sent()).isEqualTo(1);
        run();

        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(submission(id).get("state")).isEqualTo("DONE");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
        assertThat(STUB.closedSessions()).isNotEmpty();
    }

    @Test
    void http5xxBacksOffAndRecovers() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        run();
        STUB.script("GET", STATUS, Reply.problem(503, "{\"title\":\"Unavailable\",\"status\":503}"));

        run();
        assertThat(submission(id).get("state")).isEqualTo("SENT");
        assertThat(submission(id).get("attempts")).isEqualTo(1);
        assertThat(submission(id).get("last_error_code")).isEqualTo("KSEF_SERVER_ERROR");
        assertThat(ksefStatus(id)).isEqualTo("SENT");

        clock.advance(Duration.ofMinutes(2));
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(invoiceRow(id).get("ksef_number")).isNotNull();
    }

    static String sessionOf(KsefStubServer.Recorded send) {
        return send.path().split("/")[3]; // /sessions/online/{ref}/invoices
    }

    /** Live KSeF TEST answers 500 for a send into a closed or expired session: a new session and one more send. */
    @Test
    void http500OnSendReopensTheSessionAndSendsOnce() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        STUB.script("POST", INVOICES, Reply.problem(500, "{\"title\":\"Internal Server Error\",\"status\":500}"));

        assertThat(run().sent()).isEqualTo(1);

        assertThat(STUB.requests("POST", "/sessions/online")).hasSize(2);
        List<KsefStubServer.Recorded> sends = STUB.requests("POST", INVOICES);
        assertThat(sends).hasSize(2);
        assertThat(sessionOf(sends.get(1))).isNotEqualTo(sessionOf(sends.get(0)));
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("SENT");
        assertThat(sub.get("session_ref")).isEqualTo(sessionOf(sends.get(1)));
        assertThat(sub.get("last_error_code")).isNull();
        assertThat(STUB.closedSessions()).contains(sessionOf(sends.get(0)), sessionOf(sends.get(1)));

        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED"); // sent once as far as we book it
        assertThat(STUB.requests("POST", INVOICES)).hasSize(2);
    }

    /** A 500 again after the new session stays transient: backed off, nothing booked as sent, sent on a later run. */
    @Test
    void http500TwiceOnSendBacksOffWithoutBookingASend() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        Reply error = Reply.problem(500, "{\"title\":\"Internal Server Error\",\"status\":500}");
        STUB.script("POST", INVOICES, error, error);

        assertThat(run().sent()).isZero();

        assertThat(STUB.requests("POST", "/sessions/online")).hasSize(2);
        assertThat(STUB.requests("POST", INVOICES)).hasSize(2);
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("QUEUED");
        assertThat(sub.get("attempts")).isEqualTo(1);
        assertThat(sub.get("last_error_code")).isEqualTo("KSEF_SEND_SERVER_ERROR");
        assertThat(sub.get("invoice_ref")).isNull();
        assertThat(sub.get("session_ref")).isNull();
        assertThat(nextAttempt(id).toInstant()).isAfter(clock.instant());
        assertThat(ksefStatus(id)).isEqualTo("PENDING");
        assertThat(ksefEvents(id)).isEmpty();
        assertThat(run().sent()).isZero(); // not due yet
        assertThat(STUB.requests("POST", INVOICES)).hasSize(2);

        clock.advance(Duration.ofMinutes(2));
        assertThat(run().sent()).isEqualTo(1);
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
    }

    @Test
    void rejectedStatusStoresCodeAndText() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        STUB.script("GET", STATUS, Reply.json(200, """
                {"ordinalNumber":1,"referenceNumber":"x","status":{"code":450,
                 "description":"Błąd weryfikacji semantyki dokumentu faktury",
                 "details":["Nieprawidłowa wartość elementu P_1"]}}"""));
        run();

        run();

        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_status")).isEqualTo("REJECTED");
        assertThat(row.get("ksef_error_code")).isEqualTo("KSEF_450");
        assertThat(row.get("ksef_error_text"))
                .isEqualTo("Błąd weryfikacji semantyki dokumentu faktury; Nieprawidłowa wartość elementu P_1");
        assertThat(submission(id).get("state")).isEqualTo("FAILED");
        assertThat(ksefEvents(id).getLast().get("errorCode").asString()).isEqualTo("KSEF_450");
    }

    @Test
    void unreachableFor24hBecomesRejectedKsefUnreachable() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        Reply down = Reply.problem(503, "{\"title\":\"Unavailable\",\"status\":503}");
        STUB.script("POST", "/sessions/online", down, down);

        run();
        assertThat(submission(id).get("state")).isEqualTo("QUEUED");
        assertThat(submission(id).get("first_attempt_at")).isNotNull();
        assertThat(ksefStatus(id)).isEqualTo("PENDING");

        clock.advance(Duration.ofHours(24).plusMinutes(1));
        run();

        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_status")).isEqualTo("REJECTED");
        assertThat(row.get("ksef_error_code")).isEqualTo("KSEF_UNREACHABLE");
        assertThat(submission(id).get("state")).isEqualTo("FAILED");
        assertThat(ksefStatuses(id)).containsExactly("REJECTED");
    }

    @Test
    void duplicate440AfterTimeoutAcceptsWithOriginalNumberOnce() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        String originalSession = "20261207-SO-00000000AA-STUB-SO";
        String originalNumber = "7122903451-20261207-0123456789AB-1F";
        STUB.script("POST", INVOICES,
                Reply.json(202, "{\"referenceNumber\":\"20261207-EE-0000000001-STUB-EE\"}").after(Duration.ofSeconds(3)),
                Reply.json(202, "{\"referenceNumber\":\"20261207-EE-0000000002-STUB-EE\"}"));
        STUB.script("GET", "/sessions/[^/]+/invoices/20261207-EE-0000000002-STUB-EE", Reply.json(200, """
                {"ordinalNumber":1,"referenceNumber":"20261207-EE-0000000002-STUB-EE","status":{"code":440,
                 "description":"Duplikat faktury","details":["Faktura została już przyjęta"],
                 "extensions":{"originalKsefNumber":"%s","originalSessionReferenceNumber":"%s"}}}"""
                .formatted(originalNumber, originalSession)));
        STUB.script("GET", "/sessions/" + originalSession + "/invoices/ksef/" + originalNumber + "/upo",
                Reply.raw(200, "application/xml", KsefStubServer.upoOf(originalSession, originalNumber)));

        run(); // the send times out: KSeF may have it, we do not know
        assertThat(submission(id).get("state")).isEqualTo("QUEUED");
        assertThat(submission(id).get("last_error_code")).isEqualTo("KSEF_TIMEOUT");

        clock.advance(Duration.ofMinutes(2));
        assertThat(run().sent()).isEqualTo(1);
        assertThat(submission(id).get("invoice_ref")).isEqualTo("20261207-EE-0000000002-STUB-EE");
        run();

        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_status")).isEqualTo("ACCEPTED");
        assertThat(row.get("ksef_number")).isEqualTo(originalNumber);
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("DONE");
        assertThat(sub.get("session_ref")).isEqualTo(originalSession);
        assertThat(jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid "
                + "AND doc_kind = 'UPO'", byte[].class, id)).isEqualTo(KsefStubServer.upoOf(originalSession,
                originalNumber));
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
        assertThat(ksefEvents(id).getLast().get("ksefNumber").asString()).isEqualTo(originalNumber);
        run();
        assertThat(ksefStatuses(id)).hasSize(2);
    }
}
