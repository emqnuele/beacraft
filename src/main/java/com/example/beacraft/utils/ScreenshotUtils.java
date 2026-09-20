package com.example.beacraft.utils;

import com.example.beacraft.SimpleWebSocketServer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ScreenshotUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-screenshot");

    private static final int TARGET_WIDTH = 640;

    public static void captureAndBroadcast(Minecraft client, SimpleWebSocketServer server) {
        // in 26.2 this moved onto the game renderer; here it is still on the client
        RenderTarget target = client.getMainRenderTarget();
        if (target == null) {
            return;
        }

        // the game reads the framebuffer back for us and hands over a finished image,
        // which is why there is no texture binding or vertical flip here any more
        client.execute(() -> Screenshot.takeScreenshot(target, image -> {
            try (NativeImage captured = image) {
                String base64 = encodeScaled(captured, TARGET_WIDTH);
                if (base64 != null && server != null) {
                    server.broadcast(String.format("{\"type\": \"screenshot\", \"data\": \"%s\"}", base64));
                }
            } catch (Exception e) {
                LOGGER.error("Failed to capture screenshot", e);
            }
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
