package com.marianciuc.nexifly.billing.ksef;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.spec.MGF1ParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import com.marianciuc.nexifly.billing.ksef.http.SelfSignedCertificates;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A KSeF 2.0 TEST stand-in on loopback (JDK {@link HttpServer}, ephemeral port, no network): the API shapes of
 * {@code docs/contracts/ksef-test-findings.md} under {@code /v2}. It serves its own freshly generated RSA certificate as
 * the {@code SymmetricKeyEncryption} key, unwraps session keys and decrypts invoices with it, records every request, and
 * answers either from a script ({@link #script}) or with the happy path. Bearer tokens are checked per endpoint kind
 * (authentication token, access token, refresh token): a wrong one is 401.
 */
public final class KsefStubServer implements AutoCloseable {

    public static final String SYMMETRIC_KEY_ID = "c3ltbWV0cmljLWtleS1pZC1vZi10aGUtc3R1Yi0wMDE=";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern SESSION_INVOICES = Pattern.compile("/sessions/online/([^/]+)/invoices");
    private static final Pattern SESSION_CLOSE = Pattern.compile("/sessions/online/([^/]+)/close");
    private static final Pattern UPO = Pattern.compile("/sessions/([^/]+)/invoices/ksef/([^/]+)/upo");
    private static final Pattern INVOICE_STATUS = Pattern.compile("/sessions/([^/]+)/invoices/([^/]+)");
    private static final Pattern AUTH_STATUS = Pattern.compile("/auth/rev2/([^/]+)");

    /** One request as received; header names lower case (first value). */
    public record Recorded(String method, String path, String rawQuery, Map<String, String> headers, byte[] body) {

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        public JsonNode json() {
            return JSON.readTree(text());
        }
    }

    /** A scripted answer. */
    public record Reply(int status, Map<String, String> headers, byte[] body, Duration delay) {

        public static Reply json(int status, String json) {
            return new Reply(status, Map.of("Content-Type", "application/json"), json.getBytes(StandardCharsets.UTF_8),
                    Duration.ZERO);
        }

        public static Reply problem(int status, String json) {
            return new Reply(status, Map.of("Content-Type", "application/problem+json"),
                    json.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        public static Reply raw(int status, String contentType, byte[] body) {
            return new Reply(status, contentType == null ? Map.of() : Map.of("Content-Type", contentType), body,
                    Duration.ZERO);
        }

        public static Reply empty(int status) {
            return new Reply(status, Map.of(), new byte[0], Duration.ZERO);
        }

        public Reply withHeader(String name, String value) {
            Map<String, String> h = new LinkedHashMap<>(headers);
            h.put(name, value);
            return new Reply(status, h, body, delay);
        }

        public Reply after(Duration wait) {
            return new Reply(status, headers, body, wait);
        }
    }

    /** A session as the stub sees it: the AES key it unwrapped with its private key. */
    public record Session(String reference, SecretKey key, byte[] iv) {
    }

    /** An invoice as the stub received it: the decrypted document and the request body. */
    public record Received(String sessionRef, String invoiceRef, byte[] plain, byte[] encrypted, JsonNode request,
                           String ksefNumber) {
    }

    private record Script(String method, Pattern path, ConcurrentLinkedDeque<Reply> replies) {
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final SelfSignedCertificates.Generated ksefKey = SelfSignedCertificates.generate(TestNips.random(),
            "KSeF Stub Symmetric Key");
    private final SelfSignedCertificates.Generated tokenKey = SelfSignedCertificates.generate(TestNips.random(),
            "KSeF Stub Token Key");
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final List<Script> scripts = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();
    private final Map<String, String> authTokens = new ConcurrentHashMap<>(); // auth reference → token
    private final List<String> accessTokens = new CopyOnWriteArrayList<>();
    private final List<String> refreshTokens = new CopyOnWriteArrayList<>();
    private final List<String> challenges = new CopyOnWriteArrayList<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Received> invoices = new ConcurrentHashMap<>();
    private final List<String> closed = new CopyOnWriteArrayList<>();
    private volatile Duration accessLifetime = Duration.ofMinutes(15);

    public KsefStubServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    /** {@code http://127.0.0.1:{port}/v2} */
    public URI baseUrl() {
        return URI.create("http://" + server.getAddress().getAddress().getHostAddress() + ":"
                + server.getAddress().getPort() + "/v2");
    }

    /** Answers the next matching requests ({@code pathRegex} without {@code /v2}) with {@code replies}, in order. */
    public KsefStubServer script(String method, String pathRegex, Reply... replies) {
        scripts.add(new Script(method, Pattern.compile(pathRegex), new ConcurrentLinkedDeque<>(List.of(replies))));
        return this;
    }

    public KsefStubServer accessLifetime(Duration lifetime) {
        this.accessLifetime = lifetime;
        return this;
    }

    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    public List<Recorded> requests(String method, String pathRegex) {
        Pattern p = Pattern.compile(pathRegex);
        return requests.stream().filter(r -> r.method().equals(method) && p.matcher(r.path()).matches()).toList();
    }

    public List<String> paths() {
        return requests.stream().map(r -> r.method() + " " + r.path()).toList();
    }

    public void reset() {
        requests.clear();
        scripts.clear();
    }

    public java.security.cert.X509Certificate symmetricKeyCertificate() {
        return ksefKey.certificate();
    }

    public List<String> challenges() {
        return List.copyOf(challenges);
    }

    public List<String> accessTokens() {
        return List.copyOf(accessTokens);
    }

    public List<String> refreshTokens() {
        return List.copyOf(refreshTokens);
    }

    public Map<String, String> authTokens() {
        return Map.copyOf(authTokens);
    }

    public Session session(String reference) {
        return sessions.get(reference);
    }

    public Received invoice(String invoiceRef) {
        return invoices.get(invoiceRef);
    }

    public List<String> closedSessions() {
        return List.copyOf(closed);
    }

    /** The UPO the stub serves for an accepted invoice. */
    public static byte[] upoOf(String sessionRef, String ksefNumber) {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Potwierdzenie xmlns=\"http://upo.schematy.mf.gov.pl/KSeF/v4-3\">"
                + "<NumerReferencyjnySesji>" + sessionRef + "</NumerReferencyjnySesji><Dokument><NumerKSeFDokumentu>"
                + ksefNumber + "</NumerKSeFDokumentu></Dokument></Potwierdzenie>").getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------------------------------------- handling

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] body = exchange.getRequestBody().readAllBytes();
            Map<String, String> headers = new LinkedHashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.getFirst()));
            String raw = exchange.getRequestURI().getRawPath();
            String path = raw.startsWith("/v2") ? raw.substring(3) : raw;
            Recorded recorded = new Recorded(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                    headers, body);
            requests.add(recorded);
            Reply reply = scripted(recorded);
            if (reply == null) {
                reply = raw.startsWith("/v2/") ? happyPath(recorded) : Reply.empty(404);
            }
            if (!reply.delay().isZero()) {
                try {
                    Thread.sleep(reply.delay());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            if (reply.body().length == 0) {
                exchange.sendResponseHeaders(reply.status(), -1);
            } else {
                exchange.sendResponseHeaders(reply.status(), reply.body().length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(reply.body());
                }
            }
        } catch (IOException e) {
            // the client went away (timeout tests): nothing to answer
        }
    }

    private Reply scripted(Recorded r) {
        for (Script s : scripts) {
            if (s.method().equals(r.method()) && s.path().matcher(r.path()).matches()) {
                Reply reply = s.replies().poll();
                if (reply != null) {
                    return reply;
                }
            }
        }
        return null;
    }

    private Reply happyPath(Recorded r) {
        String p = r.path();
        String m = r.method();
        Matcher matcher;
        if (m.equals("GET") && p.equals("/security/public-key-certificates")) {
            return publicKeys();
        }
        if (m.equals("POST") && p.equals("/auth/challenge")) {
            String challenge = "20261207-CR-" + String.format("%010X", counter.incrementAndGet()) + "-STUB-01";
            challenges.add(challenge);
            return Reply.json(200, JSON.createObjectNode().put("challenge", challenge)
                    .put("timestamp", Instant.now().toString()).put("timestampMs", System.currentTimeMillis())
                    .put("clientIp", "127.0.0.1").toString());
        }
        if (m.equals("POST") && p.equals("/auth/xades-signature")) {
            if (!"application/xml".equals(r.header("content-type"))) {
                return Reply.problem(415, "{\"title\":\"Unsupported media type\",\"status\":415}");
            }
            String ref = "20261207-AU-" + String.format("%010X", counter.incrementAndGet()) + "-STUB-AU";
            String token = "stub-auth-" + counter.incrementAndGet();
            authTokens.put(ref, token);
            ObjectNode out = JSON.createObjectNode().put("referenceNumber", ref);
            out.putObject("authenticationToken").put("token", token)
                    .put("validUntil", Instant.now().plus(Duration.ofMinutes(45)).toString());
            return Reply.json(202, out.toString());
        }
        if (m.equals("GET") && (matcher = AUTH_STATUS.matcher(p)).matches()) {
            String expected = authTokens.get(matcher.group(1));
            if (expected == null || !bearer(r, expected)) {
                return unauthorized();
            }
            ObjectNode out = JSON.createObjectNode().put("startDate", Instant.now().toString());
            out.putObject("authenticationMethodInfo").put("code", "xades.qualified-seal");
            out.putObject("status").put("code", 200).put("description", "Uwierzytelnianie zakończone sukcesem");
            return Reply.json(200, out.toString());
        }
        if (m.equals("POST") && p.equals("/auth/token/redeem")) {
            if (!authTokens.containsValue(bearerToken(r))) {
                return unauthorized();
            }
            ObjectNode out = JSON.createObjectNode();
            out.set("accessToken", newAccess());
            String refresh = "stub-refresh-" + counter.incrementAndGet();
            refreshTokens.add(refresh);
            out.putObject("refreshToken").put("token", refresh)
                    .put("validUntil", Instant.now().plus(Duration.ofDays(7)).toString());
            return Reply.json(200, out.toString());
        }
        if (m.equals("POST") && p.equals("/auth/token/refresh")) {
            if (!refreshTokens.contains(bearerToken(r))) {
                return unauthorized();
            }
            ObjectNode out = JSON.createObjectNode();
            out.set("accessToken", newAccess());
            return Reply.json(200, out.toString());
        }
        if (!accessTokens.contains(bearerToken(r))) {
            return unauthorized();
        }
        if (m.equals("POST") && p.equals("/sessions/online")) {
            return openSession(r);
        }
        if (m.equals("POST") && (matcher = SESSION_INVOICES.matcher(p)).matches()) {
            return receiveInvoice(matcher.group(1), r);
        }
        if (m.equals("POST") && (matcher = SESSION_CLOSE.matcher(p)).matches()) {
            if (sessions.get(matcher.group(1)) == null) {
                return Reply.problem(404, "{\"title\":\"Not found\",\"status\":404}");
            }
            closed.add(matcher.group(1));
            return Reply.empty(204);
        }
        if (m.equals("GET") && (matcher = UPO.matcher(p)).matches()) {
            String session = matcher.group(1);
            String number = matcher.group(2);
            boolean known = invoices.values().stream()
                    .anyMatch(i -> i.sessionRef().equals(session) && number.equals(i.ksefNumber()));
            return known ? Reply.raw(200, "application/xml", upoOf(session, number))
                    : Reply.problem(404, "{\"title\":\"Not found\",\"status\":404}");
        }
        if (m.equals("GET") && (matcher = INVOICE_STATUS.matcher(p)).matches()) {
            Received received = invoices.get(matcher.group(2));
            if (received == null || !received.sessionRef().equals(matcher.group(1))) {
                return Reply.problem(404, "{\"title\":\"Not found\",\"status\":404}");
            }
            ObjectNode out = JSON.createObjectNode().put("ordinalNumber", 1).put("referenceNumber", received.invoiceRef())
                    .put("invoiceHash", received.request().path("invoiceHash").asString())
                    .put("invoicingDate", Instant.now().toString()).put("ksefNumber", received.ksefNumber())
                    .put("unknownFieldFromAFutureVersion", true);
            out.putObject("status").put("code", 200).put("description", "Sukces");
            return Reply.json(200, out.toString());
        }
        return Reply.problem(404, "{\"title\":\"Not found\",\"status\":404}");
    }

    private Reply publicKeys() {
        try {
            ArrayNode keys = JSON.createArrayNode();
            keys.addObject().put("certificate", Base64.getEncoder().encodeToString(tokenKey.certificate().getEncoded()))
                    .put("certificateId", "token-key").put("publicKeyId", "dG9rZW4ta2V5")
                    .put("validFrom", Instant.now().minus(Duration.ofDays(1)).toString())
                    .put("validTo", Instant.now().plus(Duration.ofDays(365)).toString())
                    .putArray("usage").add("KsefTokenEncryption");
            keys.addObject().put("certificate", Base64.getEncoder().encodeToString(ksefKey.certificate().getEncoded()))
                    .put("certificateId", "symmetric-key").put("publicKeyId", SYMMETRIC_KEY_ID)
                    .put("validFrom", Instant.now().minus(Duration.ofDays(1)).toString())
                    .put("validTo", Instant.now().plus(Duration.ofDays(365)).toString())
                    .putArray("usage").add("SymmetricKeyEncryption");
            return Reply.json(200, keys.toString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Reply openSession(Recorded r) {
        try {
            JsonNode body = r.json();
            Cipher unwrap = Cipher.getInstance("RSA/ECB/OAEPPadding");
            unwrap.init(Cipher.DECRYPT_MODE, ksefKey.privateKey(), new OAEPParameterSpec("SHA-256", "MGF1",
                    MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            byte[] key = unwrap.doFinal(Base64.getDecoder().decode(
                    body.path("encryption").path("encryptedSymmetricKey").asString()));
            byte[] iv = Base64.getDecoder().decode(body.path("encryption").path("initializationVector").asString());
            String ref = "20261207-SO-" + String.format("%010X", counter.incrementAndGet()) + "-STUB-SO";
            sessions.put(ref, new Session(ref, new SecretKeySpec(key, "AES"), iv));
            return Reply.json(201, JSON.createObjectNode().put("referenceNumber", ref)
                    .put("validUntil", Instant.now().plus(Duration.ofHours(12)).toString()).toString());
        } catch (Exception e) {
            return Reply.problem(400, "{\"title\":\"Bad session request\",\"status\":400}");
        }
    }

    private Reply receiveInvoice(String sessionRef, Recorded r) {
        Session session = sessions.get(sessionRef);
        if (session == null) {
            return Reply.problem(404, "{\"title\":\"Not found\",\"status\":404}");
        }
        try {
            JsonNode body = r.json();
            byte[] encrypted = Base64.getDecoder().decode(body.path("encryptedInvoiceContent").asString());
            Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
            aes.init(Cipher.DECRYPT_MODE, session.key(), new IvParameterSpec(session.iv()));
            byte[] plain = aes.doFinal(encrypted);
            String ref = "20261207-EE-" + String.format("%010X", counter.incrementAndGet()) + "-STUB-EE";
            String hex = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(plain))
                    .substring(0, 12);
            String number = "1111111111-20261207-" + hex + "-" + String.format("%02X", counter.get() & 0xFF);
            invoices.put(ref, new Received(sessionRef, ref, plain, encrypted, body, number));
            return Reply.json(202, JSON.createObjectNode().put("referenceNumber", ref).toString());
        } catch (Exception e) {
            return Reply.problem(400, "{\"title\":\"Bad invoice request\",\"status\":400}");
        }
    }

    private ObjectNode newAccess() {
        String token = "stub-access-" + counter.incrementAndGet();
        accessTokens.add(token);
        return JSON.createObjectNode().put("token", token)
                .put("validUntil", Instant.now().plus(accessLifetime).toString());
    }

    private static boolean bearer(Recorded r, String token) {
        return Objects.equals(bearerToken(r), token);
    }

    private static String bearerToken(Recorded r) {
        String h = r.header("authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7) : null;
    }

    private static Reply unauthorized() {
        return Reply.problem(401, "{\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"Brak autoryzacji\"}");
    }
}
