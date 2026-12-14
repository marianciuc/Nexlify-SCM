package com.marianciuc.nexifly.billing.ksef;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.springframework.stereotype.Component;

/**
 * The verification link of an invoice KSeF holds (KOD I) and its QR code:
 * {@code {qrBaseUrl}/invoice/{seller NIP}/{dd-MM-yyyy}/{Base64URL(SHA-256 of the FA(3) file), no padding}}.
 */
@Component
public class KsefQr {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private static final java.util.regex.Pattern HEX_SHA256 = java.util.regex.Pattern.compile("[0-9a-fA-F]{64}");

    private final String baseUrl;

    public KsefQr(KsefProperties properties) {
        String b = properties.qrBaseUrl();
        this.baseUrl = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /**
     * @param xmlSha256Hex the SHA-256 of the submitted FA(3) file as hex (the invoice's {@code xml_sha256})
     * @throws IllegalArgumentException when it is not 64 hexadecimal characters
     */
    public String url(String sellerNip, LocalDate issueDate, String xmlSha256Hex) {
        if (xmlSha256Hex == null || !HEX_SHA256.matcher(xmlSha256Hex).matches()) {
            throw new IllegalArgumentException("The SHA-256 of the invoice must be 64 hexadecimal characters");
        }
        byte[] digest = HexFormat.of().parseHex(xmlSha256Hex);
        return baseUrl + "/invoice/" + sellerNip + "/" + DATE.format(issueDate) + "/"
                + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    /** Quiet zone of the printed code in modules (the QR standard asks for four). */
    static final int QUIET_ZONE_MODULES = 4;

    /**
     * A square black-and-white PNG of {@code px} pixels at most: whole pixels per module, the quiet zone of
     * {@value #QUIET_ZONE_MODULES} modules on every side and nothing else around it, so the share of the code body in
     * the image is exactly {@code modules / (modules + 2 * 4)}.
     */
    public byte[] png(String url, int px) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, QUIET_ZONE_MODULES);
        try {
            // 0 x 0: the matrix itself, one pixel per module, quiet zone included; scaled by a whole factor below
            BitMatrix m = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, hints);
            int scale = Math.max(1, px / m.getWidth());
            BufferedImage image = new BufferedImage(m.getWidth() * scale, m.getHeight() * scale,
                    BufferedImage.TYPE_BYTE_BINARY);
            for (int x = 0; x < image.getWidth(); x++) {
                for (int y = 0; y < image.getHeight(); y++) {
                    image.setRGB(x, y, m.get(x / scale, y / scale) ? 0xFF000000 : 0xFFFFFFFF);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!javax.imageio.ImageIO.write(image, "png", out)) {
                throw new IllegalStateException("No PNG writer for the QR code");
            }
            return out.toByteArray();
        } catch (WriterException | IOException e) {
            throw new IllegalStateException("QR code not drawn", e);
        }
    }
}
