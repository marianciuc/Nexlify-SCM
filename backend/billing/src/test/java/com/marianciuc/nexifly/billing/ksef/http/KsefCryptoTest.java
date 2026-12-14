package com.marianciuc.nexifly.billing.ksef.http;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KsefCryptoTest {

    private final KsefCrypto crypto = new KsefCrypto();

    @Test
    void sha256Base64UrlOfAbc() {
        assertThat(KsefCrypto.sha256Base64Url("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0");
    }

    @Test
    void sha256Base64OfAbc() {
        assertThat(crypto.sha256Base64("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=");
    }

    @Test
    void newAesKeyIs256BitAndIvIs16Bytes() {
        SecretKey key = crypto.newAesKey();
        assertThat(key.getAlgorithm()).isEqualTo("AES");
        assertThat(key.getEncoded()).hasSize(32);
        assertThat(crypto.iv()).hasSize(16);
        assertThat(crypto.iv()).isNotEqualTo(crypto.iv());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 15, 16, 17})
    void aesCbcRoundTripWithPkcs7(int length) throws Exception {
        byte[] plain = new byte[length];
        Arrays.fill(plain, (byte) 'x');
        SecretKey key = crypto.newAesKey();
        byte[] iv = crypto.iv();

        byte[] encrypted = crypto.encryptAesCbc(plain, key, iv);

        // PKCS#7 always pads: 0 → 16, 15 → 16, 16 → 32, 17 → 32
        assertThat(encrypted).hasSize((length / 16 + 1) * 16);
        Cipher decrypt = Cipher.getInstance("AES/CBC/PKCS5Padding");
        decrypt.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
        assertThat(decrypt.doFinal(encrypted)).isEqualTo(plain);
    }

    @Test
    void aesCbcKnownVector() throws Exception {
        SecretKey key = new SecretKeySpec(new byte[32], "AES");
        byte[] iv = new byte[16];
        byte[] plain = "abc".getBytes(StandardCharsets.UTF_8);
        Cipher reference = Cipher.getInstance("AES/CBC/PKCS5Padding");
        reference.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(iv));

        assertThat(crypto.encryptAesCbc(plain, key, iv)).isEqualTo(reference.doFinal(plain));
    }

    /**
     * Fixed known-answer vector, computed independently of the JDK with
     * {@code openssl enc -aes-256-cbc -K 000102…1f -iv 0f0e…00}: catches an accidental change of algorithm, mode or
     * padding.
     */
    @Test
    void aesCbcFixedKnownAnswer() {
        byte[] key = new byte[32];
        byte[] iv = new byte[16];
        for (int i = 0; i < 32; i++) {
            key[i] = (byte) i;
        }
        for (int i = 0; i < 16; i++) {
            iv[i] = (byte) (15 - i);
        }
        byte[] plain = "KSeF FA(3) known-answer vector".getBytes(StandardCharsets.US_ASCII);

        byte[] encrypted = crypto.encryptAesCbc(plain, new SecretKeySpec(key, "AES"), iv);

        assertThat(java.util.HexFormat.of().formatHex(encrypted))
                .isEqualTo("d12179308c4d003596ad0159f2bd7d6a999bce0c44fe100aad0b05a663e0f0b5");
    }

    @Test
    void rsaOaepWrapUnwrapsWithPrivateKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        SecretKey key = crypto.newAesKey();

        byte[] wrapped = crypto.wrapKeyRsaOaep(key, pair.getPublic());

        assertThat(wrapped).hasSize(256);
        Cipher unwrap = Cipher.getInstance("RSA/ECB/OAEPPadding");
        unwrap.init(Cipher.DECRYPT_MODE, pair.getPrivate(), new OAEPParameterSpec("SHA-256", "MGF1",
                MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        assertThat(unwrap.doFinal(wrapped)).isEqualTo(key.getEncoded());
    }

    @Test
    void cryptoFailuresSurfaceAsIllegalStateException() {
        SecretKey wrongSize = new SecretKeySpec(new byte[7], "AES");
        assertThatThrownBy(() -> crypto.encryptAesCbc(new byte[1], wrongSize, new byte[16]))
                .isInstanceOf(IllegalStateException.class);
    }
}
