package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where the bridge listens, from config/beacraft.json.
 *
 * The port was hardcoded to 8080, which is the busiest port on any developer's
 * machine: when something else already held it the server failed silently and
 * the game looked fine. Now it is yours to move.
 */
public final class BeaCraftConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 8080;

    private final String host;
    private final int port;

    private BeaCraftConfig(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public static BeaCraftConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("beacraft.json");
        String host = DEFAULT_HOST;
        int port = DEFAULT_PORT;

        if (Files.exists(path)) {
            try {
                JsonObject json = GSON.fromJson(Files.readString(path), JsonObject.class);
                if (json != null) {
                    if (json.has("host")) {
                        host = json.get("host").getAsString();
                    }
                    if (json.has("port")) {
                        port = json.get("port").getAsInt();
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Could not read " + path + ", falling back to defaults.", e);
            }
        } else {
            write(path, host, port);
        }

        // the property still wins: it is how you run two clients on one machine
        host = System.getProperty("beacraft.host", host);
        port = Integer.getInteger("beacraft.port", port);

        return new BeaCraftConfig(host, port);
    }

    private static void write(Path path, String host, int port) {
        JsonObject json = new JsonObject();
        json.addProperty("host", host);
        json.addProperty("port", port);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(json));
            LOGGER.info("Wrote default config to " + path);
        } catch (Exception e) {
            LOGGER.error("Could not write " + path, e);
        }
    }
}
