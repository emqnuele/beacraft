package com.example.beacraft.utils;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ScreenshotUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-screenshot");

    private static final int TARGET_WIDTH = 640;

    /**
     * Grabs the frame and hands it over as a base64 png, or null when there is
     * no frame to grab. The callback runs on the client thread.
     */
    public static void capture(Minecraft client, Consumer<String> onDone) {
        RenderTarget target = client.gameRenderer.mainRenderTarget();
        if (target == null) {
            onDone.accept(null);
            return;
        }

        // the game reads the framebuffer back for us and hands over a finished image,
        // which is why there is no texture binding or vertical flip here any more
        client.execute(() -> Screenshot.takeScreenshot(target, image -> {
            String base64 = null;
            try (NativeImage captured = image) {
                base64 = encodeScaled(captured, TARGET_WIDTH);
            } catch (Exception e) {
                LOGGER.error("Failed to capture screenshot", e);
            }
            onDone.accept(base64);
        }));
    }

    private static String encodeScaled(NativeImage source, int targetWidth) throws IOException {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }

        int targetHeight = Math.max(1, (int) (height * ((double) targetWidth / width)));
        NativeImage resized = new NativeImage(targetWidth, targetHeight, false);
        try {
            for (int y = 0; y < targetHeight; y++) {
                int sourceY = Math.min(height - 1, (int) ((double) y / targetHeight * height));
                for (int x = 0; x < targetWidth; x++) {
                    int sourceX = Math.min(width - 1, (int) ((double) x / targetWidth * width));
                    resized.setPixel(x, y, source.getPixel(sourceX, sourceY));
                }
            }

            File temp = File.createTempFile("beacraft_shot", ".png");
            try {
                resized.writeToFile(temp);
                return Base64.getEncoder().encodeToString(Files.readAllBytes(temp.toPath()));
            } finally {
                if (!temp.delete()) {
                    temp.deleteOnExit();
                }
            }
        } finally {
            resized.close();
        }
    }
}
