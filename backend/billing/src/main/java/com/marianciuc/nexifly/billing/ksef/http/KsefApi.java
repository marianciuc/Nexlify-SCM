package com.marianciuc.nexifly.billing.ksef.http;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSON of KSeF API v2 (2.11.0) as verified on TEST — field names from {@code docs/contracts/ksef-test-findings.md}
 * §"API shapes". Parsing reads the tree and ignores unknown fields; a body without a field the flow needs is an
 * unexpected answer ({@code KSEF_BAD_RESPONSE}, transient). Records holding a token hide it in {@code toString()}.
 */
final class KsefApi {

    static final String FORM_SYSTEM_CODE = "FA (3)";
    static final String FORM_SCHEMA_VERSION = "1-0E";
    static final String FORM_VALUE = "FA";
    static final String SYMMETRIC_KEY_USAGE = "SymmetricKeyEncryption";

    private KsefApi() {
    }

    /** {@code GET /security/public-key-certificates} entry. */
    record PublicKeyCertificate(String certificate, String publicKeyId, List<String> usage, Instant validTo) {
    }

    /** A token with its end of validity ({@code {token, validUntil}}). */
    record Token(String token, Instant validUntil) {

        @Override
        public String toString() {
            return "Token[validUntil=" + validUntil + "]";
        }
    }

    /** {@code POST /auth/xades-signature} → 202. */
    record AuthInit(String referenceNumber, Token authenticationToken) {
    }

    /** {@code POST /auth/token/redeem} → 200. */
    record Tokens(Token accessToken, Token refreshToken) {
    }

    /** {@code status {code, description, details?}} of an authentication. */
    record AuthStatus(int code, String description, List<String> details) {
    }

    // ------------------------------------------------------------------------------------------------ parsing

    static JsonNode read(KsefHttp.Response r) {
        try {
            JsonNode node = KsefHttp.JSON.readTree(new String(r.body(), StandardCharsets.UTF_8));
            if (node == null || node.isMissingNode() || node.isNull()) {
                throw bad();
            }
            return node;
        } catch (KsefTransientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw bad();
        }
    }

    static List<PublicKeyCertificate> publicKeys(JsonNode node) {
        if (!node.isArray()) {
            throw bad();
        }
        List<PublicKeyCertificate> out = new ArrayList<>();
        for (JsonNode k : node) {
            List<String> usage = new ArrayList<>();
            for (JsonNode u : k.path("usage")) {
                String s = text(u);
                if (s != null) {
                    usage.add(s);
                }
            }
            out.add(new PublicKeyCertificate(text(k.path("certificate")), text(k.path("publicKeyId")), usage,
                    instant(k.path("validTo"), null)));
        }
        return out;
    }

    static String challenge(JsonNode node) {
        return required(node.path("challenge"));
    }

    static AuthInit authInit(JsonNode node, Instant fallbackValidUntil) {
        return new AuthInit(required(node.path("referenceNumber")), token(node.path("authenticationToken"),
                fallbackValidUntil));
    }

    static AuthStatus authStatus(JsonNode node) {
        JsonNode status = node.path("status");
        if (!status.path("code").isNumber() && !status.path("code").isString()) {
            throw bad();
        }
        String description = text(status.path("description"));
        return new AuthStatus(code(status.path("code")), description == null ? null : KsefHttp.safeText(description),
                texts(status.path("details")));
    }

    static Tokens tokens(JsonNode node, Instant fallbackAccess, Instant fallbackRefresh) {
        return new Tokens(token(node.path("accessToken"), fallbackAccess), token(node.path("refreshToken"),
                fallbackRefresh));
    }

    static Token accessToken(JsonNode node, Instant fallback) {
        return token(node.path("accessToken"), fallback);
    }

    static String referenceNumber(JsonNode node) {
        return required(node.path("referenceNumber"));
    }

    /**
     * {@code GET /sessions/{ref}/invoices/{invoiceRef}}: code, description, details; {@code ksefNumber} for 200 (required:
     * a 200 without it is {@code KSEF_BAD_RESPONSE}); for
     * 440 the original's number and session from {@code status.extensions} (the session as a
     * {@code originalSessionReferenceNumber=<ref>} entry of {@code details}).
     */
    static InvoiceStatus invoiceStatus(JsonNode node) {
        JsonNode status = node.path("status");
        JsonNode code = status.path("code");
        if (!code.isNumber() && !(code.isString() && text(code).matches("\\d{1,4}"))) {
            throw bad();
        }
        int c = code(code);
        List<String> details = new ArrayList<>(texts(status.path("details")));
        String originalKsef = null;
        if (c == InvoiceStatus.DUPLICATE) {
            JsonNode ext = status.path("extensions");
            originalKsef = text(ext.path("originalKsefNumber"));
            String originalSession = text(ext.path("originalSessionReferenceNumber"));
            if (originalSession != null) {
                details.add(InvoiceStatus.ORIGINAL_SESSION_PREFIX + originalSession);
            }
        }
        String ksefNumber = null;
        if (c == InvoiceStatus.ACCEPTED) {
            ksefNumber = required(node.path("ksefNumber")); // accepted without a number is not an acceptance
        }
        String description = text(status.path("description"));
        return new InvoiceStatus(c, description == null ? null : KsefHttp.safeText(description), ksefNumber,
                originalKsef, details);
    }

    // ------------------------------------------------------------------------------------------------ requests

    static String openSessionBody(String encryptedSymmetricKey, String initializationVector, String publicKeyId) {
        ObjectNode body = KsefHttp.JSON.createObjectNode();
        body.putObject("formCode").put("systemCode", FORM_SYSTEM_CODE).put("schemaVersion", FORM_SCHEMA_VERSION)
                .put("value", FORM_VALUE);
        ObjectNode encryption = body.putObject("encryption").put("encryptedSymmetricKey", encryptedSymmetricKey)
                .put("initializationVector", initializationVector);
        if (publicKeyId != null) {
            encryption.put("publicKeyId", publicKeyId);
        }
        return body.toString();
    }

    static String sendInvoiceBody(String invoiceHash, long invoiceSize, String encryptedInvoiceHash,
                                  long encryptedInvoiceSize, String encryptedInvoiceContent) {
        return KsefHttp.JSON.createObjectNode()
                .put("invoiceHash", invoiceHash)
                .put("invoiceSize", invoiceSize)
                .put("encryptedInvoiceHash", encryptedInvoiceHash)
                .put("encryptedInvoiceSize", encryptedInvoiceSize)
                .put("encryptedInvoiceContent", encryptedInvoiceContent)
                .toString();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static Token token(JsonNode node, Instant fallback) {
        return new Token(required(node.path("token")), instant(node.path("validUntil"), fallback));
    }

    /** A text value; null for missing, null, blank or a container. */
    static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || node.isContainer()) {
            return null;
        }
        String s = node.asString();
        return s == null || s.isBlank() ? null : s;
    }

    private static String required(JsonNode node) {
        String s = text(node);
        if (s == null) {
            throw bad();
        }
        return s;
    }

    private static int code(JsonNode node) {
        try {
            return node.isNumber() ? node.asInt() : Integer.parseInt(text(node).trim());
        } catch (RuntimeException e) {
            throw bad();
        }
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode d : array) {
                String s = text(d);
                if (s != null) {
                    out.add(KsefHttp.safeText(s));
                }
            }
        }
        return out;
    }

    /** ISO-8601 with offset ({@code 2026-12-07T06:01:12.345+00:00} or {@code …Z}); the fallback when unreadable. */
    static Instant instant(JsonNode node, Instant fallback) {
        String s = text(node);
        if (s == null) {
            return fallback;
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(s);
            } catch (DateTimeParseException e2) {
                return fallback;
            }
        }
    }

    private static KsefTransientException bad() {
        return new KsefTransientException(KsefExceptions.BAD_RESPONSE, null);
    }
}
