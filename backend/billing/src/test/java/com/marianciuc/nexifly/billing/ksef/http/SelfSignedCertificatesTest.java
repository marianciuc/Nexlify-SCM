package com.marianciuc.nexifly.billing.ksef.http;

import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;

import com.marianciuc.nexifly.billing.ksef.TestNips;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.x500.RDN;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.style.IETFUtils;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SelfSignedCertificatesTest {

    private static final String NIP = TestNips.random();
    private static final SelfSignedCertificates.Generated GENERATED =
            SelfSignedCertificates.generate(NIP, "Test Seller Sp. z o.o.");

    @Test
    void subjectCarriesNipInOrganizationIdentifier() {
        X500Name subject = X500Name.getInstance(GENERATED.certificate().getSubjectX500Principal().getEncoded());

        assertThat(value(subject, "2.5.4.97")).isEqualTo("VATPL-" + NIP);
        assertThat(value(subject, "2.5.4.3")).isEqualTo("Test Seller Sp. z o.o.");
        assertThat(value(subject, "2.5.4.6")).isEqualTo("PL");
        // a company seal must not carry givenName / surname (KSeF docs, auth/podpis-xades.md)
        assertThat(subject.getRDNs(new ASN1ObjectIdentifier("2.5.4.42"))).isEmpty();
        assertThat(subject.getRDNs(new ASN1ObjectIdentifier("2.5.4.4"))).isEmpty();
        assertThat(GENERATED.certificate().getSubjectX500Principal())
                .isEqualTo(GENERATED.certificate().getIssuerX500Principal());
    }

    @Test
    void certificateVerifiesWithItsOwnKey() throws Exception {
        X509Certificate certificate = GENERATED.certificate();
        certificate.verify(certificate.getPublicKey());
        assertThat(certificate.getSigAlgName()).isEqualToIgnoringCase("SHA256withRSA");

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(GENERATED.privateKey());
        signature.update(new byte[] {1, 2, 3});
        byte[] signed = signature.sign();
        signature.initVerify(certificate.getPublicKey());
        signature.update(new byte[] {1, 2, 3});
        assertThat(signature.verify(signed)).isTrue();
        assertThat(signed).hasSize(256); // RSA 2048
    }

    @Test
    void validForTwoYears() {
        Instant from = GENERATED.certificate().getNotBefore().toInstant();
        Instant to = GENERATED.certificate().getNotAfter().toInstant();
        assertThat(from).isBefore(Instant.now().plusSeconds(1));
        assertThat(Duration.between(from, to).toDays()).isBetween(729L, 732L);
    }

    @Test
    void refusesANipThatIsNotExactlyTenDigits() {
        for (String bad : new String[] {null, "", "123", "12345678901", "123456789a", "PL1234567890", " 1234567890"}) {
            assertThatThrownBy(() -> SelfSignedCertificates.generate(bad, "Seller"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static String value(X500Name name, String oid) {
        RDN[] rdns = name.getRDNs(new ASN1ObjectIdentifier(oid));
        assertThat(rdns).hasSize(1);
        return IETFUtils.valueToString(rdns[0].getFirst().getValue());
    }
}
