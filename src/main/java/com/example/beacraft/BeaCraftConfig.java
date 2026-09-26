package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Where the bridge listens, and the few behaviours an owner may change, from
 * config/beacraft.json.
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

    public static final String DEFAULT_BARITONE_MODE = "full";
    public static final boolean DEFAULT_BARITONE_DEBUG_RENDER = false;
    // a player cannot click on thin air; servers with an anticheat kick for it
    public static final boolean DEFAULT_ALLOW_AIR_PLACE = false;
    // a table or furnace she sets down to work at goes back in her pocket afterwards
    public static final boolean DEFAULT_PICK_UP_PLACED_TABLE = true;
    // screens at the pace of a hand; off is the old instant clicking
    public static final boolean DEFAULT_HUMAN_PACE = true;
    // degrees the aim drifts, slowly, while nothing needs it exact; 0 holds it still
    public static final float DEFAULT_AIM_SWAY = 0.8f;

    // what the skills read; the defaults until load() has run
    private static volatile BeaCraftConfig current = new BeaCraftConfig(DEFAULT_HOST, DEFAULT_PORT,
            DEFAULT_BARITONE_MODE, DEFAULT_BARITONE_DEBUG_RENDER, DEFAULT_ALLOW_AIR_PLACE, DEFAULT_PICK_UP_PLACED_TABLE,
            com.example.beacraft.utils.ProtectedBlocks.DEFAULTS, DEFAULT_HUMAN_PACE, DEFAULT_AIM_SWAY);

    private final String host;
    private final int port;
    private final String baritoneMode;
    private final boolean baritoneDebugRender;
    private final boolean allowAirPlace;
    private final boolean pickUpPlacedTable;
    private final List<String> protectedBlocks;
    private final boolean humanPace;
    private final float aimSway;

    private BeaCraftConfig(String host, int port, String baritoneMode, boolean baritoneDebugRender,
            boolean allowAirPlace, boolean pickUpPlacedTable, List<String> protectedBlocks, boolean humanPace,
            float aimSway) {
        this.host = host;
        this.port = port;
        this.baritoneMode = baritoneMode;
        this.baritoneDebugRender = baritoneDebugRender;
        this.allowAirPlace = allowAirPlace;
        this.pickUpPlacedTable = pickUpPlacedTable;
        this.protectedBlocks = List.copyOf(protectedBlocks);
        this.humanPace = humanPace;
        this.aimSway = aimSway;
    }

    /** The configuration the mod started with. */
    public static BeaCraftConfig current() {
        return current;
    }

    /** May a block go where nothing holds it up, as if clicked on thin air. */
    public boolean allowAirPlace() {
        return allowAirPlace;
    }

    /** Does a crafting table or furnace she had to set down go back into her inventory when she is done. */
    public boolean pickUpPlacedTable() {
        return pickUpPlacedTable;
    }

    /** Blocks a path never breaks: ids, #tags and *suffixes (see ProtectedBlocks). */
    public List<String> protectedBlocks() {
        return protectedBlocks;
    }

    /** Chests, furnaces and crafting grids at the pace of a hand, instead of every click in one tick. */
    public boolean humanPace() {
        return humanPace;
    }

    /** Degrees her aim drifts, slowly, while nothing needs it exact (walking, looking, idling); 0 holds it still. */
    public float aimSway() {
        return aimSway;
    }

    /** off, plan or full: how much of the walking Baritone is allowed to do. */
    public String baritoneMode() {
        return baritoneMode;
    }

    /** Baritone's path and goal lines on screen. Off: this is a bot, not a demo. */
    public boolean baritoneDebugRender() {
        return baritoneDebugRender;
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
        String baritoneMode = DEFAULT_BARITONE_MODE;
        boolean baritoneDebugRender = DEFAULT_BARITONE_DEBUG_RENDER;
        boolean allowAirPlace = DEFAULT_ALLOW_AIR_PLACE;
        boolean pickUpPlacedTable = DEFAULT_PICK_UP_PLACED_TABLE;
        List<String> protectedBlocks = com.example.beacraft.utils.ProtectedBlocks.DEFAULTS;
        boolean humanPace = DEFAULT_HUMAN_PACE;
        float aimSway = DEFAULT_AIM_SWAY;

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
                    if (json.has("baritoneMode")) {
                        baritoneMode = json.get("baritoneMode").getAsString();
                    }
                    if (json.has("baritoneDebugRender")) {
                        baritoneDebugRender = json.get("baritoneDebugRender").getAsBoolean();
                    }
                    if (json.has("allowAirPlace")) {
                        allowAirPlace = json.get("allowAirPlace").getAsBoolean();
                    }
                    if (json.has("pickUpPlacedTable")) {
                        pickUpPlacedTable = json.get("pickUpPlacedTable").getAsBoolean();
                    }
                    if (json.has("humanPace")) {
                        humanPace = json.get("humanPace").getAsBoolean();
                    }
                    if (json.has("aimSway")) {
                        aimSway = Math.max(0.0f, Math.min(2.0f, json.get("aimSway").getAsFloat()));
                    }
                    if (json.has("protectedBlocks") && json.get("protectedBlocks").isJsonArray()) {
                        List<String> own = new ArrayList<>();
                        json.getAsJsonArray("protectedBlocks").forEach(e -> own.add(e.getAsString()));
                        protectedBlocks = own;
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Could not read " + path + ", falling back to defaults.", e);
            }
        } else {
            write(path, host, port, baritoneMode, baritoneDebugRender, allowAirPlace, pickUpPlacedTable, protectedBlocks,
                    humanPace, aimSway);
        }

        // the property still wins: it is how you run two clients on one machine
        host = System.getProperty("beacraft.host", host);
        port = Integer.getInteger("beacraft.port", port);

        current = new BeaCraftConfig(host, port, baritoneMode, baritoneDebugRender, allowAirPlace, pickUpPlacedTable,
                protectedBlocks, humanPace, aimSway);
        com.example.beacraft.utils.Pace.set(humanPace ? com.example.beacraft.utils.Pace.HUMAN
                : com.example.beacraft.utils.Pace.INSTANT);
        return current;
    }

    private static void write(Path path, String host, int port, String baritoneMode,
            boolean baritoneDebugRender, boolean allowAirPlace, boolean pickUpPlacedTable, List<String> protectedBlocks,
            boolean humanPace, float aimSway) {
        JsonObject json = new JsonObject();
        json.addProperty("host", host);
        json.addProperty("port", port);
        json.addProperty("baritoneMode", baritoneMode);
        json.addProperty("baritoneDebugRender", baritoneDebugRender);
        json.addProperty("allowAirPlace", allowAirPlace);
        json.addProperty("pickUpPlacedTable", pickUpPlacedTable);
        com.google.gson.JsonArray kept = new com.google.gson.JsonArray();
        protectedBlocks.forEach(kept::add);
        json.add("protectedBlocks", kept);
        json.addProperty("humanPace", humanPace);
        json.addProperty("aimSway", aimSway);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(json));
            LOGGER.info("Wrote default config to " + path);
        } catch (Exception e) {
            LOGGER.error("Could not write " + path, e);
        }
    }
}
