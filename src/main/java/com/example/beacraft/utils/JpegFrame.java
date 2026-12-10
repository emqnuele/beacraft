package com.example.beacraft.utils;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;

/** A frame made small enough to send: scaled down and compressed, a tenth of the png it was. */
public final class JpegFrame {

    private JpegFrame() {
    }

    /** {@code argb} pixels, row by row, as a base64 jpeg at most {@code maxWidth} wide. */
    public static String encode(int[] argb, int width, int height, int maxWidth) {
        if (width <= 0 || height <= 0 || argb.length < width * height) {
            return null;
        }
        BufferedImage full = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        full.setRGB(0, 0, width, height, argb, 0, width);
        BufferedImage image = full;
        // halved step by step: one big bilinear jump skips pixels and shimmers
        while (image.getWidth() > maxWidth) {
            int w = Math.max(maxWidth, image.getWidth() / 2);
            image = scaled(image, w, Math.max(1, Math.round(height * (w / (float) width))));
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "jpg", out)) {
                return null;
            }
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage scaled(BufferedImage from, int w, int h) {
        BufferedImage to = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = to.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(from, 0, 0, w, h, null);
        g.dispose();
        return to;
    }
}
