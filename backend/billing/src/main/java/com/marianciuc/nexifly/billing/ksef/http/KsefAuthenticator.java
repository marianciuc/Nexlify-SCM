package com.marianciuc.nexifly.billing.ksef.http;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import lombok.extern.slf4j.Slf4j;

/**
 * The own XAdES sign-in ({@code auth: own} in the findings — no SDK): {@code POST /auth/challenge} →
 * {@code AuthTokenRequest} (challenge, context NIP, {@code certificateSubject}) signed by {@link XadesSigner} →
 * {@code POST /auth/xades-signature} (application/xml, no {@code verifyCertificateChain}) → poll
 * {@code GET /auth/rev2/{ref}} while the status is 100 → {@code POST /auth/token/redeem}. Refresh:
 * {@code POST /auth/token/refresh} with the refresh token returns a new access token only.
 */
@Slf4j
final class KsefAuthenticator {

    static final String TOKEN_NS = "http://ksef.mf.gov.pl/auth/token/2.0";
    private static final Pattern NIP = Pattern.compile("\\d{10}");
    private static final int AUTH_IN_PROGRESS = 100;
    private static final int AUTH_OK = 200;
    /** Used when KSeF sends no readable {@code validUntil}: shorter than every lifetime seen, so never too long. */
    private static final Duration FALLBACK_ACCESS = Duration.ofMinutes(5);
    private static final Duration FALLBACK_AUTH = Duration.ofMinutes(10);
    private static final Duration FALLBACK_REFRESH = Duration.ofDays(1);

    private final KsefHttp http;
    private final XadesSigner signer;
    private final Duration pollInterval;
    private final int maxPolls;
    private final Clock clock;

    KsefAuthenticator(KsefHttp http, XadesSigner signer, Duration pollInterval, int maxPolls, Clock clock) {
        this.http = http;
        this.signer = signer;
        this.pollInterval = pollInterval;
        this.maxPolls = maxPolls;
        this.clock = clock;
    }

    AccessToken authenticate(KsefCredentials credentials) {
        String nip = credentials == null ? null : credentials.contextNip();
        if (nip == null || !NIP.matcher(nip).matches() || credentials.certificate() == null
                || credentials.privateKey() == null) {
            throw new KsefRejectedException(KsefExceptions.BAD_CONTEXT_NIP,
                    "The KSeF credentials need a 10-digit context NIP, a certificate and its key");
        }
        String challenge = KsefApi.challenge(KsefApi.read(http.expect(
                http.post("auth-challenge", http.uri("/auth/challenge"), null, "application/json", new byte[0]), 200)));

        byte[] signed = signer.sign(authTokenRequest(challenge, nip), credentials.certificate(),
                credentials.privateKey());
        KsefApi.AuthInit init = KsefApi.authInit(KsefApi.read(http.expect(http.post("auth-xades-signature",
                http.uri("/auth/xades-signature"), null, "application/xml", signed), 202, 200)),
                clock.instant().plus(FALLBACK_AUTH));
        String reference = init.referenceNumber();
        String authToken = init.authenticationToken().token();

        KsefApi.AuthStatus status = null;
        for (int poll = 1; poll <= maxPolls; poll++) {
            status = KsefApi.authStatus(KsefApi.read(http.expect(
                    http.get("auth-status", http.uri("/auth/rev2/{}", reference), authToken), 200)));
            if (status.code() != AUTH_IN_PROGRESS) {
                break;
            }
            if (poll < maxPolls) {
                sleep();
            }
        }
        if (status.code() == AUTH_IN_PROGRESS) {
            log.info("KSeF sign-in {} still in progress after {} polls", reference, maxPolls);
            throw new KsefTransientException(KsefExceptions.AUTH_PENDING, null);
        }
        if (status.code() != AUTH_OK) {
            log.info("KSeF sign-in {} refused with status {}", reference, status.code());
            String text = status.description() == null ? "" : status.description();
            if (!status.details().isEmpty()) {
                text = text + (text.isEmpty() ? "" : ": ") + String.join("; ", status.details());
            }
            throw new KsefRejectedException("KSEF_AUTH_" + status.code(), KsefHttp.safeText(text));
        }

        Instant now = clock.instant();
        KsefApi.Tokens tokens = KsefApi.tokens(KsefApi.read(http.expect(http.post("auth-token-redeem",
                http.uri("/auth/token/redeem"), authToken, "application/json", new byte[0]), 200)),
                now.plus(FALLBACK_ACCESS), now.plus(FALLBACK_REFRESH));
        log.debug("KSeF sign-in {} complete, access token valid until {}", reference, tokens.accessToken().validUntil());
        return new AccessToken(tokens.accessToken().token(), tokens.accessToken().validUntil(),
                tokens.refreshToken().token());
    }

    AccessToken refresh(AccessToken token) {
        if (token == null || token.refreshToken() == null) {
            throw new KsefRejectedException(KsefExceptions.UNAUTHORIZED, "No refresh token");
        }
        KsefApi.Token access = KsefApi.accessToken(KsefApi.read(http.expect(http.post("auth-token-refresh",
                http.uri("/auth/token/refresh"), token.refreshToken(), "application/json", new byte[0]), 200)),
                clock.instant().plus(FALLBACK_ACCESS));
        return new AccessToken(access.token(), access.validUntil(), token.refreshToken());
    }

    /** The unsigned {@code AuthTokenRequest}; challenge and NIP escaped (the NIP is digits, the challenge KSeF's). */
    static byte[] authTokenRequest(String challenge, String nip) {
        return ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                + "<AuthTokenRequest xmlns=\"" + TOKEN_NS + "\">\n"
                + "  <Challenge>" + escape(challenge) + "</Challenge>\n"
                + "  <ContextIdentifier>\n"
                + "    <Nip>" + escape(nip) + "</Nip>\n"
                + "  </ContextIdentifier>\n"
                + "  <SubjectIdentifierType>certificateSubject</SubjectIdentifierType>\n"
                + "</AuthTokenRequest>\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private void sleep() {
        try {
            Thread.sleep(pollInterval);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KsefTransientException(KsefExceptions.NETWORK, null);
        }
    }
}
