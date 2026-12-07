package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HexFormat;

import javax.imageio.ImageIO;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.junit.jupiter.api.Test;

/** The KSeF verification link (KOD I) and its QR code. */
class KsefQrTest {

    static KsefProperties props(String qrBaseUrl) {
        return new KsefProperties("off", false, URI.create("https://api-test.ksef.mf.gov.pl/v2"), qrBaseUrl, "",
                Duration.ofSeconds(30), 20);
    }

    final KsefQr qr = new KsefQr(props("https://qr-test.ksef.mf.gov.pl"));

    static String sha256Hex(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void urlUsesNipDdMmYyyyAndBase64UrlSha() throws Exception {
        assertThat(qr.url("7122903451", LocalDate.of(2026, 12, 7), sha256Hex("abc")))
                .isEqualTo("https://qr-test.ksef.mf.gov.pl/invoice/7122903451/07-12-2026/"
                        + "ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0");
    }

    @Test
    void trailingSlashOfTheBaseUrlIsDropped() throws Exception {
        assertThat(new KsefQr(props("https://qr-test.ksef.mf.gov.pl/")).url("7122903451", LocalDate.of(2026, 1, 2),
                sha256Hex("abc"))).startsWith("https://qr-test.ksef.mf.gov.pl/invoice/7122903451/02-01-2026/");
    }

    @Test
    void pngDecodesBackToTheUrl() throws Exception {
        String url = qr.url("7122903451", LocalDate.of(2026, 12, 7), sha256Hex("abc"));

        byte[] png = qr.png(url, 300);

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(image.getWidth()).isEqualTo(image.getHeight()).isLessThanOrEqualTo(300).isGreaterThan(100);
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        var bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(image.getWidth(), image.getHeight(),
                pixels)));
        assertThat(new QRCodeReader().decode(bitmap).getText()).isEqualTo(url);
    }

    @Test
    void theHashMustBeSixtyFourHexCharacters() throws Exception {
        String ok = sha256Hex("abc");
        for (String bad : new String[] {ok.substring(1), ok + "0", "z".repeat(64), "", null}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> qr.url("7122903451", LocalDate.of(2026, 12, 7), bad))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64 hexadecimal");
        }
        assertThat(qr.url("7122903451", LocalDate.of(2026, 12, 7), ok.toUpperCase())).endsWith(
                "ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0");
    }
}
