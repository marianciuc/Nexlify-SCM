package com.marianciuc.nexifly.billing.ksef.http;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.bouncycastle.asn1.x500.RDN;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.asn1.x500.style.IETFUtils;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/**
 * Self-signed "company seal" certificate accepted by KSeF 2.0 <b>TEST only</b>: the NIP travels in
 * organizationIdentifier (OID 2.5.4.97) as {@code VATPL-<nip>}, which KSeF reads for
 * {@code SubjectIdentifierType = certificateSubject}. RSA 2048, SHA256withRSA, valid two years.
 * Subject layout as accepted live, see docs/contracts/ksef-test-findings.md.
 *
 * <p>For the TEST environment only: nothing outside {@code billing.ksef} may call it (ArchitectureTest).
 */
public final class SelfSignedCertificates {

    private static final Duration VALIDITY = Duration.ofDays(730);
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Generated(X509Certificate certificate, PrivateKey privateKey) {
    }

    private SelfSignedCertificates() {
    }

    /**
     * The NIP a certificate names in organizationIdentifier ({@code VATPL-<nip>}); null when it names none (a
     * certificate this class did not make).
     */
    public static String nipOf(X509Certificate certificate) {
        X500Name subject = X500Name.getInstance(certificate.getSubjectX500Principal().getEncoded());
        for (RDN rdn : subject.getRDNs(BCStyle.ORGANIZATION_IDENTIFIER)) {
            String value = IETFUtils.valueToString(rdn.getFirst().getValue());
            if (value.startsWith("VATPL-")) {
                return value.substring("VATPL-".length());
            }
        }
        return null;
    }

    /** @throws IllegalArgumentException unless {@code nip} is exactly 10 digits */
    public static Generated generate(String nip, String commonName) {
        if (nip == null || !nip.matches("\\d{10}")) {
            throw new IllegalArgumentException("The NIP of a KSeF test certificate must be exactly 10 digits");
        }
        X500Name subject = new X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.CN, commonName)
                .addRDN(BCStyle.ORGANIZATION_IDENTIFIER, "VATPL-" + nip)
                .addRDN(BCStyle.O, commonName)
                .addRDN(BCStyle.C, "PL")
                .build();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048, RANDOM);
            KeyPair keys = generator.generateKeyPair();
            Instant now = Instant.now();
            JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject,
                    new BigInteger(64, RANDOM).setBit(63), Date.from(now.minusSeconds(60)),
                    Date.from(now.minusSeconds(60).plus(VALIDITY)), subject, keys.getPublic());
            X509Certificate certificate = new JcaX509CertificateConverter()
                    .getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate())));
            return new Generated(certificate, keys.getPrivate());
        } catch (GeneralSecurityException | OperatorCreationException e) {
            throw new IllegalStateException("self-signed certificate generation failed", e);
        }
    }
}
