package com.marianciuc.nexifly.logistic.pod;

import java.util.Optional;

/**
 * Content type from the file signature (magic bytes), not from the declared {@code Content-Type} or the extension
 * (OWASP A05, vault 10 §8): JPEG {@code FF D8 FF}, PNG {@code 89 50 4E 47 0D 0A 1A 0A}, WebP {@code RIFF....WEBP}.
 */
public final class ImageSignature {

    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";
    public static final String WEBP = "image/webp";

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private ImageSignature() {
    }

    public static Optional<String> detect(byte[] b) {
        if (b == null) {
            return Optional.empty();
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return Optional.of(JPEG);
        }
        if (startsWith(b, PNG_MAGIC, 0)) {
            return Optional.of(PNG);
        }
        if (b.length >= 12 && startsWith(b, new byte[]{'R', 'I', 'F', 'F'}, 0)
                && startsWith(b, new byte[]{'W', 'E', 'B', 'P'}, 8)) {
            return Optional.of(WEBP);
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] b, byte[] prefix, int offset) {
        if (b.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (b[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
