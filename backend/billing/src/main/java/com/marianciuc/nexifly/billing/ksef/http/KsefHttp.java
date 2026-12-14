package com.marianciuc.nexifly.billing.ksef.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException.Scope;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The transport of the KSeF client: every URI is the configured base URL plus a fixed path whose variable parts are
 * percent-encoded path segments (nothing from a response or from a user can change scheme, host, port or query);
 * redirects are never followed; bodies are read up to {@link #MAX_BODY}; the whole exchange is bounded by the request
 * timeout. Failures map to {@link KsefTransientException} (network, timeout, 429, 5xx, unexpected answer) or
 * {@link KsefRejectedException} (other 4xx). Only method, path template, reference numbers and status are logged —
 * never a header, a body or a token.
 */
@Slf4j
final class KsefHttp {

    /** Largest body read (UPO ≈ 5.5 kB, status JSON < 2 kB, public keys < 10 kB). */
    static final int MAX_BODY = 4 * 1024 * 1024;
    /** Longest KSeF text kept in a refusal. */
    static final int MAX_TEXT = 500;
    /** Retry-After of a 429 that names none (or nothing readable). */
    static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);
    /** Upper bound of any Retry-After honoured. */
    static final Duration MAX_RETRY_AFTER = Duration.ofHours(1);

    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\p{Cf}]+");
    private static final Pattern DIGITS = Pattern.compile("\\d{1,9}");
    private static final Pattern UNRESERVED = Pattern.compile("[A-Za-z0-9._~-]");

    /** A response as read: status, headers and the (capped) body. */
    record Response(int status, HttpHeaders headers, byte[] body) {
    }

    private final String base;
    private final HttpClient client;
    private final Duration requestTimeout;
    private final Clock clock;

    KsefHttp(URI baseUrl, HttpClient client, Duration requestTimeout, Clock clock) {
        String b = baseUrl.toString();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null) {
            throw new IllegalArgumentException("The KSeF base URL must not carry a query or fragment");
        }
        this.base = b;
        this.client = client;
        this.requestTimeout = requestTimeout;
        this.clock = clock;
    }

    /**
     * {@code template} with each {@code {}} replaced by the next segment, percent-encoded; a segment that is null,
     * empty, {@code .} or {@code ..} is refused ({@code KSEF_BAD_REFERENCE}).
     */
    URI uri(String template, String... segments) {
        StringBuilder path = new StringBuilder();
        int from = 0;
        int i = 0;
        int at;
        while ((at = template.indexOf("{}", from)) >= 0) {
            path.append(template, from, at).append(segment(i < segments.length ? segments[i] : null));
            i++;
            from = at + 2;
        }
        path.append(template.substring(from));
        URI uri = URI.create(base + path);
        // defensive, cannot fail with encoded segments: scheme, host, port and base path stay those configured, and
        // no '?' or '#' can appear (they are encoded), so there is no query or fragment
        if (!uri.toString().startsWith(base + "/") || uri.getRawQuery() != null) {
            throw new KsefRejectedException(KsefExceptions.BAD_REFERENCE, "The request would leave the KSeF base URL");
        }
        return uri;
    }

    static String segment(String value) {
        if (value == null || value.isEmpty() || value.equals(".") || value.equals("..")) {
            throw new KsefRejectedException(KsefExceptions.BAD_REFERENCE, "A KSeF reference number is missing or invalid");
        }
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (b >= 0 && UNRESERVED.matcher(String.valueOf(c)).matches()) {
                out.append(c);
            } else {
                out.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return out.toString();
    }

    Response get(String step, URI uri, String bearer) {
        return get(step, uri, bearer, requestTimeout);
    }

    /** {@code timeout} is used when shorter than the request timeout (the time left of a sign-in). */
    Response get(String step, URI uri, String bearer, Duration timeout) {
        Duration t = bounded(timeout);
        return send(step, request(uri, bearer, t).GET(), t);
    }

    Response post(String step, URI uri, String bearer, String contentType, byte[] body) {
        return post(step, uri, bearer, contentType, body, requestTimeout);
    }

    Response post(String step, URI uri, String bearer, String contentType, byte[] body, Duration timeout) {
        Duration t = bounded(timeout);
        return send(step, request(uri, bearer, t).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)), t);
    }

    private Duration bounded(Duration timeout) {
        Duration t = timeout.compareTo(requestTimeout) < 0 ? timeout : requestTimeout;
        return t.compareTo(Duration.ofMillis(1)) < 0 ? Duration.ofMillis(1) : t;
    }

    private HttpRequest.Builder request(URI uri, String bearer, Duration timeout) {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Accept", "application/json")
                .header("X-Error-Format", "problem-details");
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        return b;
    }

    private Response send(String step, HttpRequest.Builder builder, Duration timeout) {
        HttpRequest request = builder.build();
        long start = System.nanoTime();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, info -> new CappedBody(MAX_BODY));
        try {
            HttpResponse<byte[]> response = future.get(timeout.toMillis() + 1000, TimeUnit.MILLISECONDS);
            log.debug("KSeF {} {} {} -> {} ({} ms)", step, request.method(), request.uri().getRawPath(),
                    response.statusCode(), (System.nanoTime() - start) / 1_000_000);
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw transientFailure(step, request, KsefExceptions.TIMEOUT);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw transientFailure(step, request, KsefExceptions.NETWORK);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            String code = cause instanceof HttpTimeoutException ? KsefExceptions.TIMEOUT
                    : cause instanceof BodyTooLarge ? KsefExceptions.RESPONSE_TOO_LARGE
                    : KsefExceptions.NETWORK;
            throw transientFailure(step, request, code);
        }
    }

    private static KsefTransientException transientFailure(String step, HttpRequest request, String code) {
        log.info("KSeF {} {} {} failed: {}", step, request.method(), request.uri().getRawPath(), code);
        return new KsefTransientException(code, null);
    }

    /**
     * The response when its status is one of {@code expected}; otherwise the mapped failure: 429 and 5xx transient
     * (with Retry-After), 401 {@code KSEF_UNAUTHORIZED}, other 4xx rejected with KSeF's code and text, anything else
     * (1xx, 3xx — redirects are not followed — or an unexpected 2xx) transient {@code KSEF_BAD_RESPONSE}.
     */
    Response expect(Response r, int... expected) {
        return expect(r, Scope.CONTEXT, expected);
    }

    /** As {@link #expect(Response, int...)}; a 4xx other than 401/403 is rejected with {@code scope}. */
    Response expect(Response r, Scope scope, int... expected) {
        for (int e : expected) {
            if (r.status() == e) {
                return r;
            }
        }
        throw failure(r, scope);
    }

    RuntimeException failure(Response r) {
        return failure(r, Scope.CONTEXT);
    }

    RuntimeException failure(Response r, Scope scope) {
        int s = r.status();
        if (s == 429) {
            Duration after = retryAfter(r.headers().firstValue("Retry-After").orElse(null), clock.instant());
            return new KsefTransientException(KsefExceptions.RATE_LIMITED, after == null ? DEFAULT_RETRY_AFTER : after);
        }
        if (s >= 500 && s <= 599) {
            return new KsefTransientException(KsefExceptions.SERVER_ERROR,
                    retryAfter(r.headers().firstValue("Retry-After").orElse(null), clock.instant()));
        }
        if (s >= 400 && s <= 499) {
            Problem p = problem(r);
            String code = s == 401 ? KsefExceptions.UNAUTHORIZED
                    : p.code() != null ? "KSEF_" + p.code() : "KSEF_HTTP_" + s;
            return new KsefRejectedException(code, s, p.text().isBlank() ? "HTTP " + s : p.text(),
                    s == 401 || s == 403 ? Scope.CONTEXT : scope);
        }
        return new KsefTransientException(KsefExceptions.BAD_RESPONSE, null);
    }

    /** KSeF's error code (digits) and a safe text, from problem-details, the older exception format, or plain text. */
    record Problem(String code, String text) {
    }

    static Problem problem(Response r) {
        String raw = new String(r.body(), StandardCharsets.UTF_8);
        JsonNode node = null;
        try {
            node = raw.isBlank() ? null : JSON.readTree(raw);
        } catch (RuntimeException e) {
            node = null;
        }
        if (node == null || !node.isObject()) {
            return new Problem(null, safeText(raw));
        }
        String code = null;
        StringBuilder text = new StringBuilder();
        JsonNode errors = node.path("errors");
        if (errors.isArray() && !errors.isEmpty()) {
            JsonNode first = errors.get(0);
            code = digits(first.path("code"));
            append(text, KsefApi.text(first.path("description")));
            for (JsonNode d : first.path("details")) {
                append(text, KsefApi.text(d));
            }
        }
        JsonNode legacy = node.path("exception").path("exceptionDetailList");
        if (legacy.isArray() && !legacy.isEmpty()) {
            code = code != null ? code : digits(legacy.get(0).path("exceptionCode"));
            append(text, KsefApi.text(legacy.get(0).path("exceptionDescription")));
        }
        if (text.isEmpty()) {
            append(text, KsefApi.text(node.path("detail")));
            append(text, KsefApi.text(node.path("title")));
        }
        return new Problem(code, safeText(text.toString()));
    }

    private static void append(StringBuilder out, String part) {
        if (part != null && !part.isBlank()) {
            if (!out.isEmpty()) {
                out.append("; ");
            }
            out.append(part.trim());
        }
    }

    private static String digits(JsonNode node) {
        String v = KsefApi.text(node);
        return v != null && DIGITS.matcher(v.trim()).matches() ? v.trim() : null;
    }

    /** Control characters collapsed, anything JWT-like removed, at most {@link #MAX_TEXT} characters. */
    static String safeText(String text) {
        if (text == null) {
            return "";
        }
        String t = CONTROL.matcher(JWT.matcher(text).replaceAll("<redacted>")).replaceAll(" ").trim();
        return t.length() <= MAX_TEXT ? t : t.substring(0, MAX_TEXT - 1) + "…";
    }

    /**
     * {@code Retry-After} as delay seconds or an HTTP date, at most {@link #MAX_RETRY_AFTER}; a date in the past is
     * zero; null for a missing or unreadable value.
     */
    static Duration retryAfter(String value, Instant now) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        if (v.chars().allMatch(Character::isDigit)) {
            if (v.length() > 9) {
                return MAX_RETRY_AFTER;
            }
            Duration d = Duration.ofSeconds(Long.parseLong(v));
            return d.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : d;
        }
        try {
            Instant at = ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ROOT)).toInstant();
            Duration d = Duration.between(now, at);
            if (d.isNegative()) {
                return Duration.ZERO;
            }
            return d.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : d;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Thrown inside the body subscriber when the body passes the cap. */
    static final class BodyTooLarge extends IOException {
        BodyTooLarge() {
            super("response body too large", null);
        }
    }

    /** Collects at most {@code limit} bytes; more cancels the subscription and fails the response. */
    static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final int limit;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer b : items) {
                if (out.size() + b.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLarge());
                    return;
                }
                byte[] chunk = new byte[b.remaining()];
                b.get(chunk);
                out.writeBytes(chunk);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(out.toByteArray());
        }
    }
}
