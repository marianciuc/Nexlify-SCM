package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class KsefCipherTest {

    private static final byte[] AAD = "company-a|certificate".getBytes(StandardCharsets.UTF_8);

    private static String newKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    @Test
    void roundTrip() {
        KsefCipher cipher = new KsefCipher(newKey());
        byte[] plain = "plain ąż bytes".getBytes(StandardCharsets.UTF_8);

        String a = cipher.encrypt(plain, AAD);
        String b = cipher.encrypt(plain, AAD);

        assertThat(cipher.decrypt(a, AAD)).isEqualTo(plain);
        assertThat(cipher.decrypt(b, AAD)).isEqualTo(plain);
        assertThat(a).isNotEqualTo(b); // fresh IV every time
        assertThat(a).doesNotContain("plain");
        assertThat(cipher.decrypt(cipher.encrypt(new byte[0], AAD), AAD)).isEmpty();
        assertThat(cipher.toString()).doesNotContain(a);
    }

    @Test
    void tamperedCiphertextFails() {
        KsefCipher cipher = new KsefCipher(newKey());
        byte[] sealed = Base64.getDecoder().decode(cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8), AAD));
        // the last byte (tag), one inside the IV, one inside the ciphertext body
        for (int index : new int[] {sealed.length - 1, 0, 11, 12}) {
            byte[] all = sealed.clone();
            all[index] ^= 1;
            assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(all), AAD))
                    .as("flipped byte " + index).isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining("secret");
        }
        assertThat(cipher.decrypt(Base64.getEncoder().encodeToString(sealed), AAD))
                .isEqualTo("secret".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> cipher.decrypt("not base64 !!", AAD)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("AAAA", AAD)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt(null, AAD)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void otherKeyCannotDecrypt() {
        String sealed = new KsefCipher(newKey()).encrypt("secret".getBytes(StandardCharsets.UTF_8), AAD);

        assertThatThrownBy(() -> new KsefCipher(newKey()).decrypt(sealed, AAD)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void valueIsBoundToItsOwnerAndColumn() {
        KsefCipher cipher = new KsefCipher(newKey());
        String sealed = cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8), "company-a|certificate".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> cipher.decrypt(sealed, "company-b|certificate".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalStateException.class); // another company
        assertThatThrownBy(() -> cipher.decrypt(sealed, "company-a|key".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalStateException.class); // the other column
        assertThat(cipher.decrypt(sealed, "company-a|certificate".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("secret".getBytes(StandardCharsets.UTF_8));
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
