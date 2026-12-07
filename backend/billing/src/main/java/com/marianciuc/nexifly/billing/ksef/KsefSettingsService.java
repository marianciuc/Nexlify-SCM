package com.marianciuc.nexifly.billing.ksef;

import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileUnavailableException;
import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefConnectionResult;
import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefSettingsInput;
import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefSettingsView;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.http.SelfSignedCertificates;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A company's KSeF settings and credentials. A company without a row has KSeF off; reading never writes one.
 * Writing is guarded by {@code version} (stale or lost first-write race → 409 {@code CONCURRENT_UPDATE}).
 *
 * <p>Enabling needs {@code billing.ksef.mode != off} and the explicit acknowledgement that the TEST environment is
 * shared. The company's self-signed TEST certificate is generated on enabling (and again when the context NIP
 * changes) and stored only as AES-256-GCM ciphertext under the master key; it is never returned, logged or put into
 * an exception message. When the credentials change (context NIP, KSeF switched off) the company's cached KSeF token
 * is evicted after the commit (never inside the transaction, where it would hold a connection), and a sign-in that
 * overlaps the eviction does not keep its token.
 *
 * <p>{@link #test()} signs in to KSeF (no session, no invoice) and stores the result in {@code last_check_*} with a
 * targeted update, outside the settings' optimistic lock, and only while the certificate it used is still the stored
 * one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KsefSettingsService {

    /** What the KSeF client needs to sign in: the context NIP, the certificate and its private key. Never serialised. */
    public record KsefCredentials(String contextNip, X509Certificate certificate, PrivateKey privateKey) {

        @Override
        public String toString() {
            return "KsefCredentials[contextNip=" + contextNip + "]";
        }
    }

    private static final String CERTIFICATE_COLUMN = "certificate";
    private static final String KEY_COLUMN = "key";
    /** Length of {@code ksef_settings.last_check_message}. */
    static final int CHECK_MESSAGE_MAX = 512;
    static final String CHECK_OK = "OK";
    static final String CHECK_FAILED = "KSEF_CHECK_FAILED";

    private final KsefSettingsRepository repository;
    private final CompanyDirectory companies;
    private final KsefProperties properties;
    private final Clock clock;
    private final KsefTokenCache tokens;
    private final ObjectProvider<KsefGateway> gateways;

    private volatile KsefCipher cipher;

    @Transactional(readOnly = true)
    public KsefSettingsView get() {
        UUID company = TenantContext.requireCompanyId();
        KsefSettings row = repository.findById(company).orElse(null);
        return view(company, row == null ? new KsefSettings(company) : row);
    }

    @Transactional
    public KsefSettingsView update(KsefSettingsInput in) {
        CurrentUser user = TenantContext.require();
        UUID company = TenantContext.requireCompanyId();
        if (in == null) {
            throw KsefErrors.contextNipInvalid("The settings are missing");
        }
        KsefSettings row = repository.findById(company).orElse(null);
        long current = row == null ? 0 : row.getVersion();
        if (in.version() != null && in.version() != current) {
            throw new ObjectOptimisticLockingFailureException(KsefSettings.class, company);
        }
        boolean created = row == null;
        if (created) {
            row = new KsefSettings(company);
        }
        CompanyProfile profile = profile(company);
        String companyNip = profile == null ? null : KsefNips.digits(profile.getNip());

        String before = effectiveContextNip(row, companyNip);
        String explicit = row.getContextNip();
        if (in.contextNip() != null) {
            explicit = KsefNips.digits(in.contextNip().trim());
            if (explicit != null && !KsefNips.valid(explicit)) {
                throw KsefErrors.contextNipInvalid("The context NIP is not a valid Polish NIP"
                        + " (10 digits with a valid check digit)");
            }
        }
        // while the profile is unavailable the company's NIP is unknown: what depends on it must not be decided
        // (no misleading 422, no certificate dropped for a NIP that did not change)
        boolean enabledAfter = in.enabled() == null ? row.isEnabled() : in.enabled();
        if (profile == null && ((explicit == null && (enabledAfter || row.hasCertificate()))
                || (row.getContextNip() == null && row.hasCertificate()))) {
            throw KsefErrors.dependencyUnavailable();
        }
        String effective = explicit != null ? explicit : companyNip;

        boolean wasEnabled = row.isEnabled();
        boolean enable = in.enabled() == null ? wasEnabled : in.enabled();
        if (enable && !wasEnabled) {
            if (properties.off()) {
                throw KsefErrors.disabled();
            }
            if (!Boolean.TRUE.equals(in.acknowledgeSharedEnvironment())) {
                throw KsefErrors.sharedEnvNotAcknowledged();
            }
        }
        if (enable && !KsefNips.valid(effective)) {
            throw KsefErrors.contextNipInvalid(explicit == null
                    ? "The company has no valid NIP to use as the KSeF context; set the context NIP"
                    : "The context NIP is not a valid Polish NIP");
        }

        row.setContextNip(explicit);
        row.setEnabled(enable);
        if (in.sendWithoutNip() != null) {
            row.setSendWithoutNip(in.sendWithoutNip());
        }
        if (!Objects.equals(before, effective)) {
            row.clearCertificate(); // it names the old NIP; regenerated below when KSeF is on, else on first use
            evictToken(company);
        } else if (wasEnabled && !enable) {
            evictToken(company);
        }
        if (enable && !row.hasCertificate()) {
            if (properties.off()) {
                throw KsefErrors.disabled();
            }
            generate(row, effective, profile);
        }
        row.setUpdatedAt(clock.instant());
        row.setUpdatedBy(user.userId() == null ? null : user.userId().toString());
        return view(company, save(row, created));
    }

    @Transactional(readOnly = true)
    public boolean enabled(UUID companyId) {
        return repository.findById(companyId).map(KsefSettings::isEnabled).orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean sendWithoutNip(UUID companyId) {
        return repository.findById(companyId).map(KsefSettings::isSendWithoutNip).orElse(false);
    }

    /**
     * Signs in to KSeF with the company's credentials — authentication only, no session and no invoice — and stores
     * the outcome. 409 {@code KSEF_DISABLED} with {@code mode=off}, 409 {@code KSEF_NOT_ENABLED} when the company has
     * KSeF off; every failure of the sign-in itself (refused, unreachable, credentials unusable) is a 200 result with
     * {@code ok=false}, a stable code and a message without tokens or key material.
     */
    public KsefConnectionResult test() {
        UUID company = TenantContext.requireCompanyId();
        if (properties.off()) {
            throw KsefErrors.disabled();
        }
        KsefSettings row = repository.findById(company).orElse(null);
        if (row == null || !row.isEnabled()) {
            throw KsefErrors.notEnabled();
        }
        String fingerprint = row.getCertificateFingerprint(); // the credentials this check runs with
        KsefGateway gateway = gateways.getIfAvailable();
        if (gateway == null) {
            throw KsefErrors.disabled();
        }
        boolean ok = false;
        String code;
        String message;
        try {
            KsefCredentials credentials = credentials(company);
            fingerprint = fingerprint(credentials.certificate());
            gateway.authenticate(credentials);
            ok = true;
            code = CHECK_OK;
            message = "Signed in to KSeF " + properties.mode().toUpperCase(java.util.Locale.ROOT)
                    + " with context NIP " + credentials.contextNip();
        } catch (KsefRejectedException e) {
            code = e.code();
            message = "KSeF refused the sign-in" + (e.text().isBlank() ? "" : ": " + e.text());
        } catch (KsefTransientException e) {
            code = e.code();
            message = "KSeF could not be reached or did not answer in time (" + e.code() + "); try again later";
        } catch (DomainException e) {
            code = e.getCode();
            message = e.getMessage();
        } catch (RuntimeException e) {
            // the cause stays out of the result and the log: it could describe key material
            log.warn("KSeF connection check failed company={} error={}", company, e.getClass().getSimpleName());
            code = CHECK_FAILED;
            message = "The KSeF connection check failed unexpectedly";
        }
        Instant at = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        message = truncate(message);
        if (repository.recordCheck(company, fingerprint, at, ok, message) == 0) {
            log.info("KSeF connection check company={} not stored: the credentials changed meanwhile", company);
        }
        log.info("KSeF connection check company={} ok={} code={}", company, ok, code);
        return new KsefConnectionResult(ok, code, message, at.toString());
    }

    /**
     * The company's sign-in material; generates and stores a certificate when there is none. Fails with
     * {@code KSEF_MASTER_KEY_MISSING} (no key to encrypt with) or {@code KSEF_CREDENTIALS_UNREADABLE} (wrong key) —
     * it never stores plaintext and never replaces credentials it cannot read.
     */
    @Transactional
    public KsefCredentials credentials(UUID companyId) {
        KsefSettings row = repository.findById(companyId).orElse(null);
        boolean created = row == null;
        if (created) {
            row = new KsefSettings(companyId);
        }
        CompanyProfile profile = profile(companyId);
        if (profile == null && row.getContextNip() == null) {
            throw KsefErrors.dependencyUnavailable(); // the company's NIP is unknown right now, not invalid
        }
        String contextNip = effectiveContextNip(row, profile == null ? null : KsefNips.digits(profile.getNip()));
        if (!KsefNips.valid(contextNip)) {
            throw KsefErrors.contextNipInvalid("The company has no valid NIP to use as the KSeF context");
        }
        if (!row.hasCertificate()) {
            generate(row, contextNip, profile);
            row.setUpdatedAt(clock.instant());
            save(row, created);
        }
        byte[] certDer = null;
        byte[] keyDer = null;
        try {
            KsefCipher c = cipher();
            certDer = c.decrypt(row.getCertificateEnc(), aad(companyId, CERTIFICATE_COLUMN));
            keyDer = c.decrypt(row.getPrivateKeyEnc(), aad(companyId, KEY_COLUMN));
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(certDer));
            if (!contextNip.equals(SelfSignedCertificates.nipOf(certificate))) {
                // the company's own NIP changed since the certificate was made (no explicit context NIP): the
                // certificate would sign in to another context; regenerate it under the settings' version lock
                return regenerated(row, contextNip, profile, companyId);
            }
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyDer));
            return new KsefCredentials(contextNip, certificate, key);
        } catch (IllegalStateException | GeneralSecurityException e) {
            // the cause is kept out of the response and the log: it could only describe key material
            log.warn("KSEF_CREDENTIALS_UNREADABLE company={}", companyId);
            throw KsefErrors.credentialsUnreadable();
        } finally {
            wipe(certDer);
            wipe(keyDer);
        }
    }

    /**
     * A new certificate for {@code contextNip}, stored with the row's optimistic lock (a concurrent settings change →
     * {@code CONCURRENT_UPDATE}, the caller tries again later); the company's cached token is evicted after the commit.
     */
    private KsefCredentials regenerated(KsefSettings row, String contextNip, CompanyProfile profile, UUID companyId) {
        log.info("KSeF certificate of company {} names another NIP than the context: regenerating it", companyId);
        row.clearCertificate();
        generate(row, contextNip, profile);
        row.setUpdatedAt(clock.instant());
        save(row, false);
        evictToken(companyId);
        return credentials(companyId);
    }

    // ---------------------------------------------------------------------------------------------- internals

    private void generate(KsefSettings row, String contextNip, CompanyProfile profile) {
        KsefCipher c = cipher();
        String name = profile == null || profile.getName() == null || profile.getName().isBlank()
                ? "NIP " + contextNip : profile.getName().trim();
        SelfSignedCertificates.Generated generated = SelfSignedCertificates.generate(contextNip, name);
        byte[] certDer = null;
        byte[] keyDer = null;
        try {
            certDer = generated.certificate().getEncoded();
            keyDer = generated.privateKey().getEncoded();
            row.setCertificateEnc(c.encrypt(certDer, aad(row.getCompanyId(), CERTIFICATE_COLUMN)));
            row.setPrivateKeyEnc(c.encrypt(keyDer, aad(row.getCompanyId(), KEY_COLUMN)));
            row.setCertificateFingerprint(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certDer)));
            row.setCertificateValidTo(generated.certificate().getNotAfter().toInstant());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("KSeF certificate encoding failed");
        } finally {
            wipe(certDer);
            wipe(keyDer);
        }
    }

    /** After the commit (never inside the transaction): the new credentials are visible to the next sign-in. */
    private void evictToken(UUID company) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            tokens.evict(company);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                tokens.evict(company);
            }
        });
    }

    private static String fingerprint(java.security.cert.X509Certificate certificate) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("KSeF certificate fingerprint failed");
        }
    }

    private static String truncate(String message) {
        String m = message == null ? "" : message;
        return m.length() <= CHECK_MESSAGE_MAX ? m : m.substring(0, CHECK_MESSAGE_MAX - 1) + "…";
    }

    /** Associated data binding a ciphertext to its company and column: copied into another row it no longer opens. */
    static byte[] aad(UUID company, String column) {
        return (company + "|" + column).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private KsefCipher cipher() {
        KsefCipher c = cipher;
        if (c == null) {
            if (properties.masterKey().isEmpty()) {
                throw KsefErrors.masterKeyMissing();
            }
            c = new KsefCipher(properties.masterKey());
            cipher = c;
        }
        return c;
    }

    private KsefSettings save(KsefSettings row, boolean created) {
        try {
            return repository.saveAndFlush(row);
        } catch (DataIntegrityViolationException e) {
            if (!created) {
                throw e;
            }
            // another first write won the race for the primary key: the same answer as a stale version
            throw new ObjectOptimisticLockingFailureException(KsefSettings.class, row.getCompanyId());
        }
    }

    private static String effectiveContextNip(KsefSettings row, String companyNip) {
        return row.getContextNip() != null ? row.getContextNip() : companyNip;
    }

    private KsefSettingsView view(UUID company, KsefSettings s) {
        CompanyProfile profile = profile(company);
        String companyNip = profile == null ? null : KsefNips.digits(profile.getNip());
        return new KsefSettingsView(s.isEnabled(), s.getEnvironment(), properties.mode(), companyNip,
                effectiveContextNip(s, companyNip), s.isSendWithoutNip(), s.getCertificateFingerprint(),
                iso(s.getCertificateValidTo()), iso(s.getLastCheckAt()), s.getLastCheckOk(), s.getLastCheckMessage(),
                s.getVersion());
    }

    private static String iso(java.time.Instant t) {
        return t == null ? null : t.toString();
    }

    /** The company's requisites; null when users is down and there is no snapshot. */
    private CompanyProfile profile(UUID company) {
        try {
            return companies.resolve(new CompanyData(company, null, null, null, null));
        } catch (CompanyProfileUnavailableException e) {
            return null;
        }
    }

    private static void wipe(byte[] bytes) {
        if (bytes != null) {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
