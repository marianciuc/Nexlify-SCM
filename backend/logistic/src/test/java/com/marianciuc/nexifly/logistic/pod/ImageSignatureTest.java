package com.marianciuc.nexifly.logistic.pod;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A05: the type comes from the magic bytes, never from the declared Content-Type. */
class ImageSignatureTest {

    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F'};
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Test
    void detectsJpegPngWebp() {
        assertThat(ImageSignature.detect(JPEG)).contains(ImageSignature.JPEG);
        assertThat(ImageSignature.detect(PNG)).contains(ImageSignature.PNG);
        assertThat(ImageSignature.detect(WEBP)).contains(ImageSignature.WEBP);
    }

    @Test
    void rejectsEverythingElse() {
        assertThat(ImageSignature.detect(null)).isEmpty();
        assertThat(ImageSignature.detect(new byte[0])).isEmpty();
        assertThat(ImageSignature.detect("%PDF-1.7".getBytes())).isEmpty();
        assertThat(ImageSignature.detect("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes())).isEmpty();
        assertThat(ImageSignature.detect(new byte[]{'G', 'I', 'F', '8', '9', 'a'})).isEmpty();
        // RIFF container that is not WebP (WAV)
        assertThat(ImageSignature.detect(new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'})).isEmpty();
        assertThat(ImageSignature.detect(new byte[]{(byte) 0x89, 'P', 'N'})).isEmpty();
    }
}
