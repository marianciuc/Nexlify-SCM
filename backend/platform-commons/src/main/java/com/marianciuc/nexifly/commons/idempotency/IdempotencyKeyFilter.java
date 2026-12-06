package com.marianciuc.nexifly.commons.idempotency;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.web.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import org.springframework.web.util.WebUtils;

/**
 * HTTP {@code Idempotency-Key} support (vault note 29 §5) for {@code POST}/{@code PUT}/{@code PATCH}.
 *
 * <p>Scope = (user, key, method, path). The first request executes; its 2xx/4xx response (except the transient
 * 408/429) is stored for {@code nexlify.idempotency.ttl} (24 h) and replayed byte-for-byte to repeats, with
 * {@code Idempotency-Replayed: true}. Same key with a different body (SHA-256) → 422
 * {@code IDEMPOTENCY_KEY_REUSED}; same key while the first is still running → 409 {@code IDEMPOTENCY_IN_PROGRESS}.
 * 5xx and exceptions release the key so the client can retry. Requests without the header, without a known user,
 * and form/multipart bodies pass through untouched.
 *
 * <p>Registered after the Spring Security filter chain, so the user comes from the authenticated principal.
 */
public class IdempotencyKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotency-Replayed";
    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH");
    private static final String PENDING_ATTRIBUTE = IdempotencyKeyFilter.class.getName() + ".PENDING";
    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyFilter.class);

    private record Pending(IdempotencyScope scope, String requestHash) {
    }

    private final IdempotencyStore store;
    private final IdempotencyProperties properties;
    private final Function<HttpServletRequest, Optional<String>> userResolver;

    /**
     * @param userResolver resolves the caller's user id after authentication; empty = skip idempotency
     */
    public IdempotencyKeyFilter(IdempotencyStore store, IdempotencyProperties properties,
                                Function<HttpServletRequest, Optional<String>> userResolver) {
        this.store = store;
        this.properties = properties;
        this.userResolver = userResolver;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isAsyncDispatch(request)) {
            continueAsync(request, response, chain);
            return;
        }
        String key = request.getHeader(HEADER);
        if (!METHODS.contains(request.getMethod()) || key == null || key.isBlank() || isFormOrMultipart(request)
                || properties.excludes(request.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        if (key.length() > properties.maxKeyLength()) {
            ProblemResponses.write(request, response, HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_FAILED,
                    HEADER + " must be at most " + properties.maxKeyLength() + " characters");
            return;
        }
        Optional<String> user = userResolver.apply(request);
        if (user.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }

        byte[] body = request.getInputStream().readAllBytes();
        String requestHash = IdempotencyScope.sha256Hex(body);
        IdempotencyScope scope = new IdempotencyScope(user.get(), request.getMethod(), request.getRequestURI(), key);

        Optional<IdempotencyRecord> existing = store.reserve(scope, requestHash, properties.lockTimeout());
        if (existing.isPresent()) {
            answerExisting(request, response, existing.get(), requestHash);
            return;
        }

        ContentCachingResponseWrapper wrapper = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(new CachedBodyRequest(request, body), wrapper);
        } catch (IOException | ServletException | RuntimeException e) {
            store.release(scope);
            throw e;
        }
        if (request.isAsyncStarted()) {
            request.setAttribute(PENDING_ATTRIBUTE, new Pending(scope, requestHash));
            return;
        }
        finish(new Pending(scope, requestHash), wrapper);
    }

    private void continueAsync(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Pending pending = (Pending) request.getAttribute(PENDING_ATTRIBUTE);
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            if (pending != null) {
                store.release(pending.scope());
            }
            throw e;
        }
        if (pending == null || request.isAsyncStarted()) {
            return;
        }
        request.removeAttribute(PENDING_ATTRIBUTE);
        ContentCachingResponseWrapper wrapper =
                WebUtils.getNativeResponse(response, ContentCachingResponseWrapper.class);
        if (wrapper == null) {
            store.release(pending.scope());
            return;
        }
        finish(pending, wrapper);
    }

    private void finish(Pending pending, ContentCachingResponseWrapper wrapper) throws IOException {
        int status = wrapper.getStatus();
        try {
            if (storable(status)) {
                store.complete(pending.scope(), pending.requestHash(), new StoredResponse(status,
                        wrapper.getContentType(), wrapper.getHeader(HttpHeaders.LOCATION),
                        wrapper.getContentAsByteArray()), properties.ttl());
            } else {
                store.release(pending.scope());
            }
        } catch (RuntimeException e) {
            log.error("Could not store idempotent response for key {}; releasing it", pending.scope().key(), e);
            store.release(pending.scope());
        } finally {
            wrapper.copyBodyToResponse();
        }
    }

    private static boolean storable(int status) {
        boolean success = status >= 200 && status < 300;
        boolean clientError = status >= 400 && status < 500 && status != 408 && status != 429;
        return success || clientError;
    }

    private static void answerExisting(HttpServletRequest request, HttpServletResponse response,
                                       IdempotencyRecord record, String requestHash) throws IOException {
        if (!record.requestHash().equals(requestHash)) {
            ProblemResponses.write(request, response, HttpStatus.UNPROCESSABLE_CONTENT,
                    ErrorCodes.IDEMPOTENCY_KEY_REUSED, HEADER + " was already used with a different request body");
            return;
        }
        if (record.inProgress()) {
            ProblemResponses.write(request, response, HttpStatus.CONFLICT, ErrorCodes.IDEMPOTENCY_IN_PROGRESS,
                    "A request with this " + HEADER + " is still being processed");
            return;
        }
        StoredResponse stored = record.response();
        response.setStatus(stored.status());
        if (stored.contentType() != null) {
            response.setContentType(stored.contentType());
        }
        if (stored.location() != null) {
            response.setHeader(HttpHeaders.LOCATION, stored.location());
        }
        response.setHeader(REPLAYED_HEADER, "true");
        response.setContentLength(stored.body().length);
        response.getOutputStream().write(stored.body());
        response.flushBuffer();
    }

    private static boolean isFormOrMultipart(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null) {
            return false;
        }
        try {
            MediaType type = MediaType.parseMediaType(contentType);
            return MediaType.APPLICATION_FORM_URLENCODED.includes(type) || "multipart".equals(type.getType());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Request whose body was read up front (for hashing) and is served again from memory. */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Non-blocking reads are not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
