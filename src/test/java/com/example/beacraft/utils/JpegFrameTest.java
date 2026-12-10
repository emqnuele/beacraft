package com.example.beacraft.utils;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JpegFrameTest {

    private static BufferedImage decode(String base64) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
    }

    @Test
    void aBigFrameIsScaledDownKeepingItsShape() throws Exception {
        int[] red = new int[2560 * 1440];
        Arrays.fill(red, 0xFFFF0000);
        BufferedImage image = decode(JpegFrame.encode(red, 2560, 1440, 640));
        assertEquals(640, image.getWidth());
        assertEquals(360, image.getHeight());
        int rgb = image.getRGB(320, 180);
        assertTrue((rgb >> 16 & 0xFF) > 200 && (rgb & 0xFF) < 60, "red must stay red");
    }

    @Test
    void aSmallFrameIsLeftItsSize() throws Exception {
        assertEquals(320, decode(JpegFrame.encode(new int[320 * 200], 320, 200, 640)).getWidth());
    }

    @Test
    void thereIsNothingToEncodeInNoFrame() {
        assertNull(JpegFrame.encode(new int[0], 0, 0, 640));
        assertNull(JpegFrame.encode(new int[10], 100, 100, 640));
    }
}
