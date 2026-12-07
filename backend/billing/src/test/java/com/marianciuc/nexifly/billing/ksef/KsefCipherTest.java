package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class KsefCipherTest {

    private static String newKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    @Test
    void roundTrip() {
        KsefCipher cipher = new KsefCipher(newKey());
        byte[] plain = "plain ąż bytes".getBytes(StandardCharsets.UTF_8);

        String a = cipher.encrypt(plain);
        String b = cipher.encrypt(plain);

        assertThat(cipher.decrypt(a)).isEqualTo(plain);
        assertThat(cipher.decrypt(b)).isEqualTo(plain);
        assertThat(a).isNotEqualTo(b); // fresh IV every time
        assertThat(a).doesNotContain("plain");
        assertThat(cipher.decrypt(cipher.encrypt(new byte[0]))).isEmpty();
        assertThat(cipher.toString()).doesNotContain(a);
    }

    @Test
    void tamperedCiphertextFails() {
        KsefCipher cipher = new KsefCipher(newKey());
        byte[] all = Base64.getDecoder().decode(cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8)));
        all[all.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(all)))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("secret");
        assertThatThrownBy(() -> cipher.decrypt("not base64 !!")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("AAAA")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void otherKeyCannotDecrypt() {
        String sealed = new KsefCipher(newKey()).encrypt("secret".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> new KsefCipher(newKey()).decrypt(sealed)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keyMustDecodeTo32Bytes() {
        String sixteen = Base64.getEncoder().encodeToString(new byte[16]);
        String fortyEight = Base64.getEncoder().encodeToString(new byte[48]);

        assertThatThrownBy(() -> new KsefCipher(sixteen)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(sixteen);
        assertThatThrownBy(() -> new KsefCipher(fortyEight)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KsefCipher("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KsefCipher(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KsefCipher("%%% not base64 %%%")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("%%%");
        new KsefCipher(newKey()); // 32 bytes is fine
    }
}
