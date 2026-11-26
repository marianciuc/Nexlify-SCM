package com.marianciuc.nexifly.integration.support;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** AES-256-GCM for webhook secrets at rest (spec 24 §8, key {@code NEXLIFY_SECRET_KEK}). Format: base64(iv|ct). */
@Component
public class SecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;

    @Autowired
    public SecretCipher(IntegrationProperties props) {
        this(props.secretKek());
    }

    public SecretCipher(String base64Kek) {
        byte[] raw = base64Kek == null || base64Kek.isBlank() ? new byte[0] : Base64.getDecoder().decode(base64Kek);
        // Any KEK length is normalised to 256 bits so a short dev value still works.
        this.key = new SecretKeySpec(Hashing.sha256Hex(raw).substring(0, 32).getBytes(StandardCharsets.US_ASCII), "AES");
    }

    public String encrypt(String plain) {
        try {
            byte[] iv = Hashing.randomBytes(IV_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Secret encryption failed", e);
        }
    }

    public String decrypt(String encoded) {
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Secret decryption failed", e);
        }
    }
}
