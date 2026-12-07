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

    /** A square black-and-white PNG of {@code px} pixels at most (whole modules, a one-module quiet zone included). */
    public byte[] png(String url, int px) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 1); // quiet zone of one module: the printed code body stays large
        try {
            BitMatrix m = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, px, px, hints);
            BufferedImage image = new BufferedImage(m.getWidth(), m.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int x = 0; x < m.getWidth(); x++) {
                for (int y = 0; y < m.getHeight(); y++) {
                    image.setRGB(x, y, m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF);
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
