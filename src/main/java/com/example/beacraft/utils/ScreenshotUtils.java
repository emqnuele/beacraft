package com.example.beacraft.utils;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ScreenshotUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-screenshot");

    private static final int TARGET_WIDTH = 640;

    /**
     * Grabs the frame and hands it over as a base64 jpeg, or null when there is
     * no frame to grab. The callback runs on the client thread.
     */
    public static void capture(Minecraft client, Consumer<String> onDone) {
        RenderTarget target = client.getMainRenderTarget();
        if (target == null) {
            onDone.accept(null);
            return;
        }

        // the game reads the framebuffer back and flips it, so the image comes out the right way up
        client.execute(() -> {
            int width;
            int height;
            int[] pixels;
            try (NativeImage captured = Screenshot.takeScreenshot(target)) {
                width = captured.getWidth();
                height = captured.getHeight();
                pixels = argb(captured.getPixelsRGBA());
            } catch (Exception e) {
                LOGGER.error("Failed to capture screenshot", e);
                onDone.accept(null);
                return;
            }
            // scaling and compressing on the render thread is a hitch every time she looks
            CompletableFuture.supplyAsync(() -> JpegFrame.encode(pixels, width, height, TARGET_WIDTH))
                    .exceptionally(e -> {
                        LOGGER.error("Failed to encode screenshot", e);
                        return null;
                    })
                    .thenAccept(data -> client.execute(() -> onDone.accept(data)));
        });
    }

    // the game hands the pixels over as abgr
    private static int[] argb(int[] abgr) {
        for (int i = 0; i < abgr.length; i++) {
            int p = abgr[i];
            abgr[i] = p & 0xFF00FF00 | (p & 0xFF) << 16 | p >> 16 & 0xFF;
        }
        return abgr;
    }
}
