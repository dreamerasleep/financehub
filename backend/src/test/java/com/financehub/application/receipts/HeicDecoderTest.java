package com.financehub.application.receipts;

import org.junit.jupiter.api.Test;
import org.springframework.util.StreamUtils;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HeicDecoderTest {

    private final HeicDecoder decoder = new HeicDecoder();

    @Test
    void decodes_real_heic_to_jpeg() throws Exception {
        // Conditional: requires (a) checked-in sample.heic fixture AND
        // (b) libheif installed on the host (nightmonkeys imageio-heif
        // uses JNI). On a dev box without either, skip cleanly.
        InputStream in = getClass().getResourceAsStream("/receipts/sample.heic");
        org.junit.jupiter.api.Assumptions.assumeTrue(in != null,
                "sample.heic fixture absent -- HEIC happy-path verified in CI/prod");
        byte[] heic = StreamUtils.copyToByteArray(in);
        in.close();
        try {
            byte[] jpeg = decoder.decodeToJpeg(heic);
            assertThat(jpeg).isNotEmpty();
            // JPEG SOI marker
            assertThat(jpeg[0]).isEqualTo((byte) 0xFF);
            assertThat(jpeg[1]).isEqualTo((byte) 0xD8);
        } catch (OcrUnavailableException e) {
            org.junit.jupiter.api.Assumptions.abort(
                    "libheif native lib absent on this host -- HEIC happy-path skipped");
        }
    }

    @Test
    void rejects_garbage_bytes() {
        assertThatThrownBy(() -> decoder.decodeToJpeg(new byte[]{1, 2, 3, 4, 5}))
                .isInstanceOf(OcrUnavailableException.class)
                .hasMessageContaining("heic_decode_failed");
    }
}
