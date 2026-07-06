package com.financehub.application.receipts;

import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Component
public class HeicDecoder {

    public byte[] decodeToJpeg(byte[] heicBytes) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(heicBytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BufferedImage image = ImageIO.read(in);
            if (image == null) {
                throw new OcrUnavailableException("heic_decode_failed");
            }
            ImageIO.write(image, "jpeg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new OcrUnavailableException("heic_decode_failed", e);
        }
    }
}
