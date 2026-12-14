package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.ksef.KsefCipher;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.style.IETFUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Per-company KSeF settings with encrypted test credentials (WS-3 Task 10), mode {@code fake}, key generated here. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"billing.ksef.mode=fake", "billing.ksef.allow-fake=true",
        "logging.level.com.marianciuc=DEBUG"})
class KsefSettingsIT extends DirectInvoiceItBase {

    static final String MASTER_KEY = randomKey();

    @DynamicPropertySource
    static void masterKey(DynamicPropertyRegistry r) {
        r.add("billing.ksef.master-key", () -> MASTER_KEY);
    }

    static String randomKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    @Autowired KsefSettingsService service;

    // ------------------------------------------------------------------------------------------ helpers

    ResultActions getSettings(String roles) throws Exception {
        return getSettings(seller, roles);
    }

    ResultActions getSettings(UUID company, String roles) throws Exception {
        return mvc.perform(as(get(BASE + "/ksef/settings"), company, roles));
    }

    ResultActions putSettings(String roles, String json) throws Exception {
        return putSettings(seller, roles, json);
    }

    ResultActions putSettings(UUID company, String roles, String json) throws Exception {
        return mvc.perform(as(put(BASE + "/ksef/settings"), company, roles).contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    JsonNode enable(String contextNip) throws Exception {
        String ctx = contextNip == null ? "" : ",\"contextNip\":\"" + contextNip + "\"";
        return body(putSettings("COMPANY_ADMIN", "{\"enabled\":true,\"acknowledgeSharedEnvironment\":true" + ctx + "}")
                .andExpect(status().isOk()));
    }

    int rows() {
        return jdbc.queryForObject("SELECT count(*) FROM ksef_settings WHERE company_id = ?", Integer.class, seller);
    }

    Map<String, Object> stored() {
        return jdbc.queryForMap("SELECT * FROM ksef_settings WHERE company_id = ?", seller);
    }

    X509Certificate storedCertificate() throws Exception {
        byte[] der = new KsefCipher(MASTER_KEY).decrypt((String) stored().get("certificate_enc"), aad(seller, "certificate"));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    static byte[] aad(UUID company, String column) {
        return (company + "|" + column).getBytes(StandardCharsets.UTF_8);
    }

    static String subjectValue(X509Certificate cert, String oid) {
        X500Name name = X500Name.getInstance(cert.getSubjectX500Principal().getEncoded());
        return IETFUtils.valueToString(name.getRDNs(new ASN1ObjectIdentifier(oid))[0].getFirst().getValue());
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void disabledByDefaultAndContextNipDefaultsToCompanyNip() throws Exception {
        JsonNode v = body(getSettings("COMPANY_ADMIN").andExpect(status().isOk()));

        assertThat(v.get("enabled").asBoolean()).isFalse();
        assertThat(v.get("environment").asString()).isEqualTo("TEST");
        assertThat(v.get("mode").asString()).isEqualTo("fake");
        assertThat(v.get("companyNip").asString()).isEqualTo("7122903451");
        assertThat(v.get("contextNip").asString()).isEqualTo("7122903451");
        assertThat(v.get("sendWithoutNip").asBoolean()).isFalse();
        assertThat(v.get("certificateFingerprint").isNull()).isTrue();
        assertThat(v.get("certificateValidTo").isNull()).isTrue();
        assertThat(v.get("lastCheckAt").isNull()).isTrue();
        assertThat(v.get("lastCheckOk").isNull()).isTrue();
        assertThat(v.get("version").asLong()).isZero();
        assertThat(rows()).isZero(); // a GET never writes
        assertThat(service.enabled(seller)).isFalse();
        assertThat(service.sendWithoutNip(seller)).isFalse();
    }

    @Test
    void enableWithoutAcknowledgementIs422() throws Exception {
        putSettings("COMPANY_ADMIN", "{\"enabled\":true}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KSEF_SHARED_ENV_NOT_ACKNOWLEDGED"));
        putSettings("COMPANY_ADMIN", "{\"enabled\":true,\"acknowledgeSharedEnvironment\":false}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KSEF_SHARED_ENV_NOT_ACKNOWLEDGED"));
        assertThat(rows()).isZero();
    }

    @Test
    void enableGeneratesCertificateWithContextNip() throws Exception {
        String nip = TestNips.random();
        JsonNode v = enable(nip);

        assertThat(v.get("enabled").asBoolean()).isTrue();
        assertThat(v.get("contextNip").asString()).isEqualTo(nip);
        assertThat(v.get("companyNip").asString()).isEqualTo("7122903451");
        X509Certificate cert = storedCertificate();
        assertThat(subjectValue(cert, "2.5.4.97")).isEqualTo("VATPL-" + nip);
        assertThat(subjectValue(cert, "2.5.4.3")).isEqualTo("Agro-Pol sp. z o.o.");
        assertThat(subjectValue(cert, "2.5.4.10")).isEqualTo("Agro-Pol sp. z o.o.");
        assertThat(subjectValue(cert, "2.5.4.6")).isEqualTo("PL");
        assertThat(v.get("certificateFingerprint").asString())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded())))
                .hasSize(64);
        assertThat(v.get("certificateValidTo").asString()).isEqualTo(cert.getNotAfter().toInstant().toString());
        assertThat(stored().get("environment")).isEqualTo("TEST");
        assertThat(service.enabled(seller)).isTrue();
        assertThat(body(getSettings("COMPANY_FINANCE").andExpect(status().isOk())).get("certificateFingerprint")
                .asString()).isEqualTo(v.get("certificateFingerprint").asString());
    }

    @Test
    void contextNipDefaultsToCompanyNipWhenEnabling() throws Exception {
        enable(null);

        assertThat(subjectValue(storedCertificate(), "2.5.4.97")).isEqualTo("VATPL-7122903451");
        assertThat(stored().get("context_nip")).isNull(); // not set explicitly: it follows the company's NIP
    }

    @Test
    void credentialsDecryptToAMatchingPair() throws Exception {
        String nip = TestNips.random();
        enable(nip);

        KsefCredentials c = service.credentials(seller);

        assertThat(c.contextNip()).isEqualTo(nip);
        assertThat(subjectValue(c.certificate(), "2.5.4.97")).isEqualTo("VATPL-" + nip);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(c.privateKey());
        signer.update(new byte[] {1, 2, 3});
        byte[] signed = signer.sign();
        signer.initVerify(c.certificate().getPublicKey());
        signer.update(new byte[] {1, 2, 3});
        assertThat(signer.verify(signed)).isTrue();
        assertThat(c.toString()).doesNotContain("PRIVATE").doesNotContain("RSA");
    }

    @Test
    void credentialsGenerateAndStoreACertificateWhenNoneExists() throws Exception {
        assertThat(rows()).isZero();

        KsefCredentials first = service.credentials(seller);
        KsefCredentials second = service.credentials(seller);

        assertThat(rows()).isEqualTo(1);
        assertThat(stored().get("enabled")).isEqualTo(false);
        assertThat(first.contextNip()).isEqualTo("7122903451");
        assertThat(second.certificate()).isEqualTo(first.certificate()); // stored once, read back
    }

    @Test
    void changingContextNipRegeneratesCertificate() throws Exception {
        String first = TestNips.random();
        String second = TestNips.random();
        String fingerprint = enable(first).get("certificateFingerprint").asString();

        JsonNode same = body(putSettings("COMPANY_ADMIN", "{\"contextNip\":\"" + first + "\"}")
                .andExpect(status().isOk()));
        assertThat(same.get("certificateFingerprint").asString()).isEqualTo(fingerprint); // unchanged: kept

        JsonNode changed = body(putSettings("COMPANY_ADMIN", "{\"contextNip\":\"PL " + second + "\"}")
                .andExpect(status().isOk()));
        assertThat(changed.get("contextNip").asString()).isEqualTo(second);
        assertThat(changed.get("certificateFingerprint").asString()).isNotEqualTo(fingerprint);
        assertThat(subjectValue(storedCertificate(), "2.5.4.97")).isEqualTo("VATPL-" + second);

        // a blank context NIP goes back to the company's own: that is a change again
        JsonNode reset = body(putSettings("COMPANY_ADMIN", "{\"contextNip\":\"  \"}").andExpect(status().isOk()));
        assertThat(reset.get("contextNip").asString()).isEqualTo("7122903451");
        assertThat(subjectValue(storedCertificate(), "2.5.4.97")).isEqualTo("VATPL-7122903451");
    }

    /** WS-3 Task 12: the company's own NIP changed after the certificate was made → it is regenerated, never used. */
    @Test
    void certificateNamingAnotherNipThanTheContextIsRegenerated() throws Exception {
        String fingerprint = enable(null).get("certificateFingerprint").asString();
        String newNip = TestNips.random();
        jdbc.update("UPDATE company_profiles SET nip = ? WHERE company_id = ?", newNip, seller);

        KsefCredentials c = service.credentials(seller);

        assertThat(c.contextNip()).isEqualTo(newNip);
        assertThat(subjectValue(c.certificate(), "2.5.4.97")).isEqualTo("VATPL-" + newNip);
        assertThat(stored().get("certificate_fingerprint")).isNotEqualTo(fingerprint);
        assertThat(subjectValue(storedCertificate(), "2.5.4.97")).isEqualTo("VATPL-" + newNip);
        assertThat(service.credentials(seller).certificate()).isEqualTo(c.certificate()); // stored, not made again
    }

    @Test
    void disablingKeepsTheCertificateAndNeedsNoAcknowledgement() throws Exception {
        String fingerprint = enable(TestNips.random()).get("certificateFingerprint").asString();

        JsonNode off = body(putSettings("COMPANY_ADMIN", "{\"enabled\":false,\"sendWithoutNip\":true}")
                .andExpect(status().isOk()));

        assertThat(off.get("enabled").asBoolean()).isFalse();
        assertThat(off.get("sendWithoutNip").asBoolean()).isTrue();
        assertThat(off.get("certificateFingerprint").asString()).isEqualTo(fingerprint);
        assertThat(stored().get("certificate_enc")).isNotNull();
        assertThat(service.enabled(seller)).isFalse();
        assertThat(service.sendWithoutNip(seller)).isTrue();

        // enabling again is an enabling: it asks for the acknowledgement again, and keeps the certificate
        putSettings("COMPANY_ADMIN", "{\"enabled\":true}").andExpect(status().isUnprocessableContent());
        JsonNode on = enable(null);
        assertThat(on.get("certificateFingerprint").asString()).isEqualTo(fingerprint);
    }

    @Test
    void invalidContextNipIs422() throws Exception {
        for (String bad : new String[] {"1234567890", "abc", "123", "0000000000", "71229034510"}) {
            putSettings("COMPANY_ADMIN", "{\"contextNip\":\"" + bad + "\"}").andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("KSEF_CONTEXT_NIP_INVALID"));
        }
        assertThat(rows()).isZero();
        // a company whose own NIP is not valid cannot use it as the context
        UUID other = UUID.randomUUID();
        companies.save(new com.marianciuc.nexifly.billing.company.CompanyProfile(other, "Zla sp. z o.o.", "1234567890",
                "ul. A 1", "PL61109010140000071219812874"));
        putSettings(other, "COMPANY_ADMIN", "{\"enabled\":true,\"acknowledgeSharedEnvironment\":true}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KSEF_CONTEXT_NIP_INVALID"));
        assertThatThrownBy(() -> service.credentials(other)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("KSEF_CONTEXT_NIP_INVALID");
    }

    @Test
    void storedColumnsAreCiphertext() throws Exception {
        enable(TestNips.random());

        Map<String, Object> row = stored();
        for (String column : new String[] {"certificate_enc", "private_key_enc"}) {
            String value = (String) row.get(column);
            assertThat(value).isNotBlank().doesNotContain("BEGIN").doesNotStartWith("MII").doesNotContain("PRIVATE");
            byte[] raw = Base64.getDecoder().decode(value);
            assertThat(new String(raw, StandardCharsets.ISO_8859_1)).doesNotContain("MII");
            assertThat(raw[0] == 0x30 && raw[1] == (byte) 0x82).isFalse(); // not a DER SEQUENCE
        }
        assertThat(row.get("certificate_enc")).isNotEqualTo(row.get("private_key_enc"));
    }

    @Test
    void certificateAndKeyNeverInResponseOrLog(CapturedOutput output) throws Exception {
        JsonNode put = enable(TestNips.random());
        JsonNode read = body(getSettings("COMPANY_ADMIN").andExpect(status().isOk()));
        KsefCredentials credentials = service.credentials(seller);
        String certDer = Base64.getEncoder().encodeToString(credentials.certificate().getEncoded());
        String keyDer = Base64.getEncoder().encodeToString(credentials.privateKey().getEncoded());
        String certEnc = (String) stored().get("certificate_enc");
        String keyEnc = (String) stored().get("private_key_enc");

        for (JsonNode v : new JsonNode[] {put, read}) {
            assertThat(v.propertyNames()).containsExactlyInAnyOrder("enabled", "environment", "mode", "companyNip",
                    "contextNip", "sendWithoutNip", "certificateFingerprint", "certificateValidTo", "lastCheckAt",
                    "lastCheckOk", "lastCheckMessage", "version");
            String text = v.toString();
            assertThat(text).doesNotContain("BEGIN").doesNotContain("MII").doesNotContain(certEnc)
                    .doesNotContain(keyEnc).doesNotContain(MASTER_KEY).doesNotContain(certDer).doesNotContain(keyDer);
        }
        String log = output.getAll();
        assertThat(log).doesNotContain("PRIVATE KEY").doesNotContain("BEGIN CERTIFICATE").doesNotContain(MASTER_KEY)
                .doesNotContain(certEnc).doesNotContain(keyEnc).doesNotContain(certDer).doesNotContain(keyDer)
                .doesNotContain(certDer.substring(0, 60)).doesNotContain(keyDer.substring(0, 60));
    }

    @Test
    void onlyCompanyAdminMayChange403ForFinance() throws Exception {
        String body = "{\"enabled\":true,\"acknowledgeSharedEnvironment\":true}";
        putSettings("COMPANY_FINANCE", body).andExpect(status().isForbidden());
        putSettings("SALES_MANAGER", body).andExpect(status().isForbidden());
        assertThat(rows()).isZero();

        getSettings("COMPANY_FINANCE").andExpect(status().isOk());
        getSettings("COMPANY_ADMIN").andExpect(status().isOk());
        getSettings("SALES_MANAGER").andExpect(status().isForbidden());
        getSettings("WAREHOUSE_SUPERVISOR").andExpect(status().isForbidden());
        putSettings("COMPANY_ADMIN", body).andExpect(status().isOk());
        assertThat(rows()).isEqualTo(1);
        assertThat(stored().get("updated_by")).isEqualTo(USER.toString());
    }

    @Test
    void staleVersionIs409AndSettingsAreTenantScoped() throws Exception {
        enable(null); // version 0
        putSettings("COMPANY_ADMIN", "{\"sendWithoutNip\":true}").andExpect(status().isOk()); // version 1

        putSettings("COMPANY_ADMIN", "{\"sendWithoutNip\":false,\"version\":0}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_UPDATE"));
        putSettings("COMPANY_ADMIN", "{\"sendWithoutNip\":false,\"version\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        putSettings(UUID.randomUUID(), "COMPANY_ADMIN", "{\"version\":5}").andExpect(status().isConflict());

        UUID other = UUID.randomUUID();
        companies.save(new com.marianciuc.nexifly.billing.company.CompanyProfile(other, "Inna sp. z o.o.", "5833012343",
                "ul. B 2", "PL61109010140000071219812874"));
        JsonNode v = body(getSettings(other, "COMPANY_ADMIN").andExpect(status().isOk()));
        assertThat(v.get("enabled").asBoolean()).isFalse();
        assertThat(v.get("contextNip").asString()).isEqualTo("5833012343");
        assertThat(service.enabled(other)).isFalse();
    }

    @Test
    void nullBodyIsRejected() throws Exception {
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                .content("null")).andExpect(status().is4xxClientError());
        assertThat(rows()).isZero();
    }

    @Test
    void credentialsSealedUnderAnotherKeyAreUnreadableAndNotReplaced() throws Exception {
        enable(TestNips.random());
        String foreign = new KsefCipher(randomKey()).encrypt(new byte[] {1, 2, 3}, aad(seller, "key"));
        jdbc.update("UPDATE ksef_settings SET private_key_enc = ? WHERE company_id = ?", foreign, seller);

        assertThatThrownBy(() -> service.credentials(seller)).isInstanceOf(DomainException.class)
                .hasMessageContaining("master key").hasMessageNotContaining(MASTER_KEY)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("KSEF_CREDENTIALS_UNREADABLE");
        assertThat(stored().get("private_key_enc")).isEqualTo(foreign); // never regenerated silently
    }

    @Test
    void credentialsCopiedToAnotherCompanyAreUnreadable() throws Exception {
        enable(TestNips.random());
        UUID other = UUID.randomUUID();
        companies.save(new com.marianciuc.nexifly.billing.company.CompanyProfile(other, "Inna sp. z o.o.", "5833012343",
                "ul. B 2", "PL61109010140000071219812874"));
        jdbc.update("INSERT INTO ksef_settings (company_id, enabled, certificate_enc, private_key_enc)"
                + " SELECT ?, true, certificate_enc, private_key_enc FROM ksef_settings WHERE company_id = ?", other, seller);

        assertThatThrownBy(() -> service.credentials(other)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("KSEF_CREDENTIALS_UNREADABLE");
        service.credentials(seller); // the owner's still open
    }

    @Test
    void certificateAndKeyColumnsAreNotInterchangeable() throws Exception {
        enable(TestNips.random());
        jdbc.update("UPDATE ksef_settings SET private_key_enc = certificate_enc WHERE company_id = ?", seller);

        assertThatThrownBy(() -> service.credentials(seller)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("KSEF_CREDENTIALS_UNREADABLE");
    }

    @Test
    void unreadableCredentialsLogOneWarnWithoutTheCause(CapturedOutput output) throws Exception {
        enable(TestNips.random());
        jdbc.update("UPDATE ksef_settings SET private_key_enc = certificate_enc WHERE company_id = ?", seller);

        assertThatThrownBy(() -> service.credentials(seller)).isInstanceOf(DomainException.class);

        assertThat(output.getAll()).contains("KSEF_CREDENTIALS_UNREADABLE company=" + seller)
                .doesNotContain(MASTER_KEY).doesNotContain("decryption failed");
    }

    @Test
    void profileUnavailableIs503AndChangesNothing() throws Exception {
        UUID ghost = UUID.randomUUID(); // no snapshot and users is down: its NIP is unknown
        putSettings(ghost, "COMPANY_ADMIN", "{\"enabled\":true,\"acknowledgeSharedEnvironment\":true}")
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ksef_settings WHERE company_id = ?", Integer.class, ghost))
                .isZero();
        // an explicit context NIP does not need the profile
        String nip = TestNips.random();
        putSettings(ghost, "COMPANY_ADMIN", "{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\""
                + nip + "\"}").andExpect(status().isOk()).andExpect(jsonPath("$.contextNip").value(nip))
                .andExpect(jsonPath("$.companyNip").isEmpty());

        // an enabled row that follows the company's NIP, then the profile disappears
        String fingerprint = enable(null).get("certificateFingerprint").asString();
        companies.deleteById(seller);
        putSettings("COMPANY_ADMIN", "{\"sendWithoutNip\":true}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        putSettings("COMPANY_ADMIN", "{\"contextNip\":\"7122903451\"}").andExpect(status().isServiceUnavailable());
        assertThat(stored().get("certificate_fingerprint")).isEqualTo(fingerprint);
        assertThat(stored().get("send_without_nip")).isEqualTo(false);
        assertThat(stored().get("context_nip")).isNull();
        getSettings("COMPANY_ADMIN").andExpect(status().isOk()).andExpect(jsonPath("$.certificateFingerprint")
                .value(fingerprint));
    }
}
