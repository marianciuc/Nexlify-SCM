package com.marianciuc.nexifly.users.kyb;

import java.util.Optional;

/**
 * Content type of a KYB document from its file signature (magic bytes), never from the declared
 * {@code Content-Type} or the extension (vault 37 §3.1, §10 A05; Apache Tika is not a dependency, the three accepted
 * formats have fixed signatures): PDF {@code %PDF-}, JPEG {@code FF D8 FF}, PNG {@code 89 50 4E 47 0D 0A 1A 0A}.
 */
public final class DocumentSignature {

    public static final String PDF = "application/pdf";
    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private DocumentSignature() {
    }

    public static Optional<String> detect(byte[] content) {
        if (content == null) {
            return Optional.empty();
        }
        if (startsWith(content, PDF_MAGIC)) {
            return Optional.of(PDF);
        }
        if (startsWith(content, JPEG_MAGIC)) {
            return Optional.of(JPEG);
        }
        if (startsWith(content, PNG_MAGIC)) {
            return Optional.of(PNG);
        }
        return Optional.empty();
    }

    /** File extension that matches a detected type (used for the download file name). */
    public static String extension(String mime) {
        return switch (mime == null ? "" : mime) {
            case PDF -> "pdf";
            case JPEG -> "jpg";
            case PNG -> "png";
            default -> "bin";
        };
    }

    private static boolean startsWith(byte[] b, byte[] prefix) {
        if (b.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (b[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
