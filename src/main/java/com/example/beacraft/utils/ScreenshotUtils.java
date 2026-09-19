package com.example.beacraft.utils;

import com.example.beacraft.SimpleWebSocketServer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;

public class ScreenshotUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-screenshot");

    public static void captureAndBroadcast(Minecraft client, SimpleWebSocketServer server) {
        if (client.getMainRenderTarget() == null)
            return;

        // Execute on Render Thread to be safe with OpenGL context
        client.execute(() -> {
            RenderSystem.recordRenderCall(() -> {
                try {
                    String base64 = captureBase64(client, 640); // Target width 640
                    if (base64 != null) {
                        String json = String.format("{\"type\": \"screenshot\", \"data\": \"%s\"}", base64);
                        if (server != null) {
                            server.broadcast(json);
                        }
                    }
                } catch (Exception e) {
                    LOGGER.error("Failed to capture screenshot", e);
                }
            });
        });
    }

    private static String captureBase64(Minecraft client, int targetWidth) throws IOException {
        RenderTarget framebuffer = client.getMainRenderTarget();
        int width = client.getWindow().getFramebufferWidth();
        int height = client.getWindow().getFramebufferHeight();

        // 1. Read RenderTarget
        NativeImage img = new NativeImage(width, height, false);
        RenderSystem.bindTexture(framebuffer.getColorAttachment());
        img.loadFromTextureImage(0, false);
        img.mirrorVertically();

        // 2. Resize
        int targetHeight = (int) ((double) height * ((double) targetWidth / (double) width));
        NativeImage resized = new NativeImage(targetWidth, targetHeight, false);

        // Simple Nearest Neighbor scaling
        for (int y = 0; y < targetHeight; y++) {
            for (int x = 0; x < targetWidth; x++) {
                int srcX = (int) ((double) x / targetWidth * width);
                int srcY = (int) ((double) y / targetHeight * height);
                // Clamp just in case
                if (srcX >= width)
                    srcX = width - 1;
                if (srcY >= height)
                    srcY = height - 1;

                resized.setColor(x, y, img.getColor(srcX, srcY));
            }
        }

        img.close(); // Free original

        // 3. Encode via Temp File (Robustness)
        File tempFile = File.createTempFile("beacraft_shot", ".png");
        resized.writeToFile(tempFile);
        resized.close(); // Free resized

        // 4. Read and Base64
        byte[] bytes = Files.readAllBytes(tempFile.toPath());
        String base64 = Base64.getEncoder().encodeToString(bytes);

        // Cleanup
        tempFile.delete();

        return base64;
    }
}
