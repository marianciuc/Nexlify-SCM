package com.marianciuc.nexifly.billing.ksef.live;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import javax.crypto.SecretKey;

import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.billing.ksef.http.KsefCrypto;
import com.marianciuc.nexifly.billing.ksef.http.SelfSignedCertificates;
import com.marianciuc.nexifly.billing.ksef.http.XadesSigner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS-3 Task 1 — LIVE reconnaissance against KSeF 2.0 TEST (shared test environment, synthetic data only).
 * Random checksum-valid NIPs, a self-signed seal certificate generated in memory, own XAdES signature, own session
 * encryption. Everything learned (bodies without tokens, codes, timings, rate-limit headers) goes to
 * {@code build/ksef-live/probe-{run}.json}; the UPO to {@code upo-{run}.xml}. Evidence, not a gate.
 * <pre>./gradlew ksefLiveTest -Dksef.live=true [-Dksef.auth=own]</pre>
 */
@Tag("ksef-live")
@EnabledIfSystemProperty(named = "ksef.live", matches = "true")
class KsefLiveProbeTest {

    private static final String SAMPLE_SELLER = "1111111111";
    private static final String SAMPLE_BUYER = "2222222222";
    private static final String SAMPLE_KSEF_NUMBER = "1111111111-20261207-0A1B2C3D4E5F-6A";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> EVIDENCE_HEADERS = List.of("retry-after", "x-ratelimit-limit",
            "x-ratelimit-remaining", "x-ratelimit-reset", "x-system-warning", "x-ms-request-id", "x-request-id",
            "content-type");

    private final String base = System.getProperty("ksef.baseUrl", "https://api-test.ksef.mf.gov.pl/v2");
    private final String auth = System.getProperty("ksef.auth", "own");
    private final Path outDir = Path.of(System.getProperty("ksef.outDir", "build/ksef-live"));
    private final String run = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
            .format(Instant.now());
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final KsefCrypto crypto = new KsefCrypto();
    private final ObjectNode report = JSON.createObjectNode();
    private final ArrayNode exchanges = report.putArray("exchanges");

    @Test
    void authenticateOpenSessionSendInvoiceAndFetchUpo() throws Exception {
        String sellerNip = TestNips.random();
        String buyerNip = TestNips.random();
        report.put("run", run).put("baseUrl", base).put("auth", auth).put("sellerNip", sellerNip)
                .put("buyerNip", buyerNip).put("startedAt", Instant.now().toString());
        try {
            probe(sellerNip, buyerNip);
            report.put("result", "OK");
        } catch (Throwable e) {
            report.put("result", "FAILED: " + e);
            throw e;
        } finally {
            report.put("finishedAt", Instant.now().toString());
            Files.createDirectories(outDir);
            Path file = outDir.resolve("probe-" + run + ".json");
            Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
            System.out.println("KSeF probe evidence: " + file.toAbsolutePath());
        }
    }

    private void probe(String sellerNip, String buyerNip) throws Exception {
        // 1. KSeF public keys
        JsonNode keys = json(call("public-keys", get("/security/public-key-certificates"), 200));
        JsonNode symmetric = first(keys, k -> k.path("usage").toString().contains("SymmetricKeyEncryption"));
        PublicKey ksefKey = certificate(symmetric.path("certificate").asString()).getPublicKey();

        // 2. challenge → signed AuthTokenRequest → status → redeem
        JsonNode challenge = json(call("auth-challenge", post("/auth/challenge", "application/json", "", null), 200));
        SelfSignedCertificates.Generated cert = SelfSignedCertificates.generate(sellerNip, "KSeF Probe Seller");
        report.put("certificateSubject", cert.certificate().getSubjectX500Principal().getName());
        String authRequest = """
                <?xml version="1.0" encoding="utf-8"?>
                <AuthTokenRequest xmlns="http://ksef.mf.gov.pl/auth/token/2.0">
                  <Challenge>%s</Challenge>
                  <ContextIdentifier>
                    <Nip>%s</Nip>
                  </ContextIdentifier>
                  <SubjectIdentifierType>certificateSubject</SubjectIdentifierType>
                </AuthTokenRequest>
                """.formatted(challenge.path("challenge").asString(), sellerNip);
        byte[] signed = sign(authRequest.getBytes(StandardCharsets.UTF_8), cert);
        Files.createDirectories(outDir);
        Files.write(outDir.resolve("auth-request-" + run + ".xml"), signed); // public cert + signature, no key
        JsonNode init = json(call("auth-xades-signature",
                post("/auth/xades-signature", "application/xml", new String(signed, StandardCharsets.UTF_8), null),
                202));
        String authRef = init.path("referenceNumber").asString();
        String authToken = init.path("authenticationToken").path("token").asString();
        report.put("authenticationTokenValidUntil", init.path("authenticationToken").path("validUntil").asString());

        JsonNode authStatus = poll("auth-status", () -> get("/auth/rev2/" + authRef, authToken),
                s -> s.path("status").path("code").asInt() != 100, Duration.ofSeconds(60));
        assertThat(authStatus.path("status").path("code").asInt()).as("auth status " + authStatus).isEqualTo(200);

        JsonNode tokens = json(call("auth-token-redeem", post("/auth/token/redeem", "application/json", "",
                authToken), 200));
        String accessToken = tokens.path("accessToken").path("token").asString();
        String refreshToken = tokens.path("refreshToken").path("token").asString();
        report.put("accessTokenValidUntil", tokens.path("accessToken").path("validUntil").asString());
        report.put("refreshTokenValidUntil", tokens.path("refreshToken").path("validUntil").asString());

        JsonNode refreshed = json(call("auth-token-refresh", post("/auth/token/refresh", "application/json", "",
                refreshToken), 200));
        accessToken = refreshed.path("accessToken").path("token").asString();
        report.put("refreshedAccessTokenValidUntil", refreshed.path("accessToken").path("validUntil").asString());

        // 3. online session
        SecretKey aes = crypto.newAesKey();
        byte[] iv = crypto.iv();
        ObjectNode open = JSON.createObjectNode();
        open.putObject("formCode").put("systemCode", "FA (3)").put("schemaVersion", "1-0E").put("value", "FA");
        open.putObject("encryption")
                .put("encryptedSymmetricKey", b64(crypto.wrapKeyRsaOaep(aes, ksefKey)))
                .put("initializationVector", b64(iv))
                .put("publicKeyId", symmetric.path("publicKeyId").asString());
        JsonNode session = json(call("session-open", post("/sessions/online", "application/json",
                open.toString(), accessToken), 201));
        String sessionRef = session.path("referenceNumber").asString();
        report.put("sessionReference", sessionRef).put("sessionValidUntil", session.path("validUntil").asString());

        // 4. send the VAT sample with this run's NIPs, number and dates
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        String invoiceNumber = "PROBE/" + run;
        String vat = sample("vat.xml", sellerNip, buyerNip, today)
                .replace("FV/2026/12/00001", invoiceNumber);
        String vatHash = crypto.sha256Base64(vat.getBytes(StandardCharsets.UTF_8));
        String vatRef = send("invoice-send-vat", sessionRef, vat, aes, iv, accessToken);
        String finalAccess = accessToken;
        JsonNode vatStatus = poll("invoice-status-vat", () -> get("/sessions/" + sessionRef + "/invoices/" + vatRef,
                finalAccess), s -> !List.of(100, 150).contains(s.path("status").path("code").asInt()),
                Duration.ofSeconds(120));
        String ksefNumber = text(vatStatus.path("ksefNumber"));
        report.put("invoiceReference", vatRef).put("invoiceHash", vatHash).put("ksefNumber", ksefNumber)
                .put("invoiceStatusCode", vatStatus.path("status").path("code").asInt());

        // 5. if accepted, a correction of it in the same session
        String korRef = null;
        if (ksefNumber != null) {
            String kor = sample("kor.xml", sellerNip, buyerNip, today)
                    .replace(SAMPLE_KSEF_NUMBER, ksefNumber)
                    .replace("FV/2026/12/00001", invoiceNumber)
                    .replace("FK/2026/12/00001", "PROBE-K/" + run);
            korRef = send("invoice-send-kor", sessionRef, kor, aes, iv, accessToken);
            String ref = korRef;
            JsonNode korStatus = poll("invoice-status-kor", () -> get("/sessions/" + sessionRef + "/invoices/" + ref,
                    finalAccess), s -> !List.of(100, 150).contains(s.path("status").path("code").asInt()),
                    Duration.ofSeconds(120));
            report.put("correctionReference", korRef)
                    .put("correctionKsefNumber", text(korStatus.path("ksefNumber")))
                    .put("correctionStatusCode", korStatus.path("status").path("code").asInt());
        }

        // 5b. the other golden samples: an advance, the settlement referencing it, a buyer without NIP
        String zalKsef = sendSample("zal", sessionRef, sample("zal.xml", sellerNip, buyerNip, today)
                .replace("FZ/2026/12/0001", "PROBE-Z/" + run), aes, iv, accessToken);
        if (zalKsef != null) {
            sendSample("roz", sessionRef, sample("roz.xml", sellerNip, buyerNip, today)
                    .replace(SAMPLE_KSEF_NUMBER, zalKsef)
                    .replace("FZ/2026/12/0001", "PROBE-Z/" + run)
                    .replace("FV/2026/12/00003", "PROBE-R/" + run), aes, iv, accessToken);
        }
        sendSample("vat-brakid", sessionRef, sample("vat-brakid.xml", sellerNip, buyerNip, today)
                .replace("FV/2026/12/00002", "PROBE-B/" + run), aes, iv, accessToken);

        // 6. close, then: can statuses still be polled? when is the UPO there?
        call("session-close", post("/sessions/online/" + sessionRef + "/close", "application/json", "", accessToken),
                204);
        HttpResponse<byte[]> afterClose = call("invoice-status-after-close",
                get("/sessions/" + sessionRef + "/invoices/" + vatRef, accessToken), -1);
        report.put("statusPollableAfterClose", afterClose.statusCode() == 200);
        poll("session-status", () -> get("/sessions/" + sessionRef, finalAccess),
                s -> !List.of(100, 150, 170).contains(s.path("status").path("code").asInt()),
                Duration.ofSeconds(180));
        call("session-invoices", get("/sessions/" + sessionRef + "/invoices", accessToken), -1);

        if (ksefNumber != null) {
            HttpResponse<byte[]> upo = call("upo-by-ksef-number",
                    get("/sessions/" + sessionRef + "/invoices/ksef/" + ksefNumber + "/upo", accessToken), -1);
            report.put("upoStatus", upo.statusCode());
            if (upo.statusCode() == 200) {
                Files.write(outDir.resolve("upo-" + run + ".xml"), upo.body());
                report.put("upoFile", "upo-" + run + ".xml").put("upoBytes", upo.body().length);
            }
            call("upo-by-invoice-reference",
                    get("/sessions/" + sessionRef + "/invoices/" + vatRef + "/upo", accessToken), -1);
            call("invoice-by-ksef-number", get("/invoices/ksef/" + ksefNumber, accessToken), -1);
        }
        call("rate-limits", get("/rate-limits", accessToken), -1);
        assertThat(ksefNumber).as("KSeF number of the probe invoice").isNotBlank();

        // 7. a second session: the same invoice again (duplicate → 440?), an XSD-invalid one, and the UPO of the
        //    first invoice asked through the wrong session
        SecretKey aes2 = crypto.newAesKey();
        byte[] iv2 = crypto.iv();
        ObjectNode open2 = open.deepCopy();
        ((ObjectNode) open2.path("encryption"))
                .put("encryptedSymmetricKey", b64(crypto.wrapKeyRsaOaep(aes2, ksefKey)))
                .put("initializationVector", b64(iv2));
        String session2 = json(call("session2-open", post("/sessions/online", "application/json", open2.toString(),
                accessToken), 201)).path("referenceNumber").asString();
        report.put("session2Reference", session2);
        String dupRef = send("invoice-send-duplicate", session2, vat, aes2, iv2, accessToken);
        JsonNode duplicate = poll("invoice-status-duplicate", () -> get("/sessions/" + session2 + "/invoices/" + dupRef,
                finalAccess), s -> !List.of(100, 150).contains(s.path("status").path("code").asInt()),
                Duration.ofSeconds(120));
        JsonNode extensions = duplicate.path("status").path("extensions");
        report.put("duplicateStatusCode", duplicate.path("status").path("code").asInt());
        if (text(extensions.path("originalSessionReferenceNumber")) != null) {
            HttpResponse<byte[]> upo440 = call("upo-of-duplicate-through-original-session",
                    get("/sessions/" + text(extensions.path("originalSessionReferenceNumber")) + "/invoices/ksef/"
                            + text(extensions.path("originalKsefNumber")) + "/upo", accessToken), -1);
            report.put("upoOfDuplicateStatus", upo440.statusCode());
        }
        String invalid = vat.replace(invoiceNumber, "PROBE-X/" + run).replaceFirst("<RodzajFaktury>VAT</RodzajFaktury>",
                "");
        String invalidRef = send("invoice-send-invalid", session2, invalid, aes2, iv2, accessToken);
        poll("invoice-status-invalid", () -> get("/sessions/" + session2 + "/invoices/" + invalidRef, finalAccess),
                s -> !List.of(100, 150).contains(s.path("status").path("code").asInt()), Duration.ofSeconds(120));
        call("session2-close", post("/sessions/online/" + session2 + "/close", "application/json", "", accessToken),
                204);
        call("session2-failed-invoices", get("/sessions/" + session2 + "/invoices/failed", accessToken), -1);
        call("upo-through-wrong-session",
                get("/sessions/" + session2 + "/invoices/ksef/" + ksefNumber + "/upo", accessToken), -1);
    }

    // ----------------------------------------------------------------------------------------------------------------

    private byte[] sign(byte[] xml, SelfSignedCertificates.Generated cert) {
        if ("own".equals(auth)) {
            return new XadesSigner().sign(xml, cert.certificate(), cert.privateKey());
        }
        throw new UnsupportedOperationException("ksef.auth=" + auth + " is not implemented (own signer path only)");
    }

    private String send(String step, String sessionRef, String xml, SecretKey aes, byte[] iv, String accessToken)
            throws Exception {
        byte[] plain = xml.getBytes(StandardCharsets.UTF_8);
        byte[] encrypted = crypto.encryptAesCbc(plain, aes, iv);
        ObjectNode body = JSON.createObjectNode()
                .put("invoiceHash", crypto.sha256Base64(plain))
                .put("invoiceSize", plain.length)
                .put("encryptedInvoiceHash", crypto.sha256Base64(encrypted))
                .put("encryptedInvoiceSize", encrypted.length)
                .put("encryptedInvoiceContent", b64(encrypted));
        Files.writeString(outDir.resolve(step + "-" + run + ".xml"), xml);
        return json(call(step, post("/sessions/online/" + sessionRef + "/invoices", "application/json",
                body.toString(), accessToken), 202)).path("referenceNumber").asString();
    }

    /** Sends one more sample, waits for its final status, records it; returns its KSeF number or null. */
    private String sendSample(String kind, String sessionRef, String xml, SecretKey aes, byte[] iv,
                              String accessToken) throws Exception {
        String ref = send("invoice-send-" + kind, sessionRef, xml, aes, iv, accessToken);
        JsonNode status = poll("invoice-status-" + kind, () -> get("/sessions/" + sessionRef + "/invoices/" + ref,
                accessToken), s -> !List.of(100, 150).contains(s.path("status").path("code").asInt()),
                Duration.ofSeconds(120));
        String ksefNumber = text(status.path("ksefNumber"));
        report.put(kind + "StatusCode", status.path("status").path("code").asInt()).put(kind + "KsefNumber", ksefNumber);
        return ksefNumber;
    }

    private String sample(String name,String sellerNip, String buyerNip, LocalDate today) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/ksef/fa3/samples/" + name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace(SAMPLE_SELLER, sellerNip)
                    .replace(SAMPLE_BUYER, buyerNip)
                    .replace("2026-12-07T09:00:00Z", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
                    .replace("2026-12-21", today.plusDays(14).toString())
                    .replace("2026-12-07", today.toString());
        }
    }

    private JsonNode poll(String step, ThrowingSupplier<HttpRequest> request, Predicate<JsonNode> done,
                          Duration timeout) throws Exception {
        Instant deadline = Instant.now().plus(timeout);
        int attempt = 0;
        while (true) {
            attempt++;
            HttpResponse<byte[]> response = call(step + "#" + attempt, request.get(), -1);
            if (response.statusCode() == 429) {
                Thread.sleep(Duration.ofSeconds(response.headers().firstValueAsLong("retry-after").orElse(5)));
                continue;
            }
            JsonNode body = json(response);
            if (response.statusCode() >= 400 || done.test(body) || Instant.now().isAfter(deadline)) {
                report.put(step + "Attempts", attempt);
                return body;
            }
            Thread.sleep(Math.min(1000L * attempt, 5000L));
        }
    }

    private HttpRequest get(String path) {
        return get(path, null);
    }

    private HttpRequest get(String path, String bearer) {
        return builder(path, bearer).GET().build();
    }

    private HttpRequest post(String path, String contentType, String body, String bearer) {
        return builder(path, bearer).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
    }

    private HttpRequest.Builder builder(String path, String bearer) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/json")
                .header("X-Error-Format", "problem-details");
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return builder;
    }

    /** Sends, records the exchange (tokens redacted), and checks the status unless {@code expected < 0}. */
    private HttpResponse<byte[]> call(String step, HttpRequest request, int expected) throws Exception {
        Instant start = Instant.now();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        long millis = Duration.between(start, Instant.now()).toMillis();
        ObjectNode exchange = exchanges.addObject()
                .put("step", step)
                .put("method", request.method())
                .put("path", request.uri().getPath().replaceFirst("^/v2", ""))
                .put("status", response.statusCode())
                .put("millis", millis);
        ObjectNode headers = exchange.putObject("headers");
        response.headers().map().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (EVIDENCE_HEADERS.contains(lower) || lower.contains("limit")) {
                headers.put(lower, String.join(", ", values));
            }
        });
        exchange.set("response", redacted(response));
        System.out.printf("KSeF %-28s %s %s → %d (%d ms)%n", step, request.method(), request.uri().getPath(),
                response.statusCode(), millis);
        if (expected >= 0) {
            assertThat(response.statusCode()).as(step + " → " + new String(response.body(), StandardCharsets.UTF_8))
                    .isEqualTo(expected);
        }
        return response;
    }

    private static JsonNode redacted(HttpResponse<byte[]> response) {
        String text = new String(response.body(), StandardCharsets.UTF_8);
        String type = response.headers().firstValue("content-type").orElse("");
        if (type.contains("json") && !text.isBlank()) {
            JsonNode node = JSON.readTree(text);
            redact(node);
            return node;
        }
        return JSON.createObjectNode().put("raw", text.length() > 4000 ? text.substring(0, 4000) + "…" : text);
    }

    private static void redact(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> field : object.properties()) {
                if (field.getKey().equals("token")) {
                    object.put("token", "<redacted>");
                } else {
                    redact(field.getValue());
                }
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(KsefLiveProbeTest::redact);
        }
    }

    private static JsonNode json(HttpResponse<byte[]> response) {
        String text = new String(response.body(), StandardCharsets.UTF_8);
        return text.isBlank() ? JSON.createObjectNode() : JSON.readTree(text);
    }

    private static String text(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asString();
    }

    private static JsonNode first(JsonNode array, Predicate<JsonNode> predicate) {
        for (JsonNode node : array) {
            if (predicate.test(node)) {
                return node;
            }
        }
        throw new AssertionError("no matching element in " + array);
    }

    private static X509Certificate certificate(String base64Der) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(base64Der)));
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
