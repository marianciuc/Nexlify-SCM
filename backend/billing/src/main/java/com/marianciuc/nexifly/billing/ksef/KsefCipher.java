package com.marianciuc.nexifly.billing.ksef;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM for the stored KSeF credentials: {@code base64(iv | ciphertext+tag)} with associated data (the owner and column the value belongs to), a fresh random 96-bit IV per
 * value, the key exactly 32 bytes (base64). Neither the key nor any plaintext ever appears in a message or in
 * {@link #toString()}.
 */
public final class KsefCipher {

    static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public KsefCipher(String base64Key) {
        this.key = new SecretKeySpec(decodeKey(base64Key), "AES");
    }

    /** The key bytes of a base64 string that must decode to exactly 32 bytes; the string itself is never echoed. */
    static byte[] decodeKey(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalArgumentException("The KSeF master key is empty");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The KSeF master key is not valid base64");
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalArgumentException("The KSeF master key must decode to exactly " + KEY_BYTES + " bytes, not "
                    + raw.length);
        }
        return raw;
    }

    /** @param aad authenticated, not stored: the value only decrypts with the same aad (owner and column) */
    public String encrypt(byte[] plain, byte[] aad) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad);
            byte[] ct = cipher.doFinal(plain);
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("KSeF credential encryption failed");
        }
    }

    /** @throws IllegalStateException when the value is malformed, tampered with, sealed under another key or bound to another aad */
    public byte[] decrypt(String encoded, byte[] aad) {
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            cipher.updateAAD(aad);
            return cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException | NullPointerException e) {
            throw new IllegalStateException("KSeF credential decryption failed");
        }
    }

    @Override
    public String toString() {
        return "KsefCipher[AES-256-GCM]";
    }
}
