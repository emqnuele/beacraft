package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class GameStateGatherer {

    // four chunks: somebody two or three away is still somebody she is with
    private static final int PEOPLE_RADIUS = 64;
    private static final Gson gson = new Gson();

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    public static String captureGamePacket(Minecraft client) {
        if (client.player == null || client.level == null)
            return "{}";

        JsonObject json = new JsonObject();
        json.addProperty("type", "game_state");
        json.addProperty("timestamp", System.currentTimeMillis() / 1000L);

        // Agent State from Mod
        json.addProperty("is_busy", ActionManager.isBusy());
        json.addProperty("current_action", ActionManager.getCurrentActionName());

        // Player
        JsonObject playerJson = new JsonObject();
        Player p = client.player;
        playerJson.addProperty("name", p.getName().getString());
        // her own uuid: without it she cannot tell her own chat messages from
        // everyone else's, and would end up answering herself
        playerJson.addProperty("uuid", p.getUUID().toString());
        playerJson.addProperty("health", p.getHealth());
        playerJson.addProperty("food", p.getFoodData().getFoodLevel());
        playerJson.addProperty("saturation", p.getFoodData().getSaturationLevel());

        JsonObject pos = new JsonObject();
        pos.addProperty("x", p.getX());
        pos.addProperty("y", p.getY());
        pos.addProperty("z", p.getZ());
        playerJson.add("position", pos);

        JsonObject rot = new JsonObject();
        rot.addProperty("yaw", p.getYRot());
        rot.addProperty("pitch", p.getXRot());
        playerJson.add("rotation", rot);

        playerJson.addProperty("is_alive", p.isAlive());
        // Simple heuristic for moving: velocity is not zero (approx)
        playerJson.addProperty("is_moving", p.getDeltaMovement().lengthSqr() > 0.001);

        json.add("player", playerJson);

        // Inventory
        JsonObject inv = new JsonObject();
        inv.addProperty("selected_slot", p.getInventory().selected);
        inv.add("hand_main", itemStackToJson(p.getMainHandItem()));
        inv.add("hand_off", itemStackToJson(p.getOffhandItem()));

        // Hotbar array (0-8)
        JsonArray hotbar = new JsonArray();
        for (int i = 0; i < 9; i++) {
            JsonObject slotObj = itemStackToJson(p.getInventory().getItem(i));
            slotObj.addProperty("slot", i);
            hotbar.add(slotObj);
        }
        inv.add("hotbar", hotbar);

        // Main Inventory (9-35)
        JsonArray mainInv = new JsonArray();
        for (int i = 9; i < 36; i++) {
            JsonObject slotObj = itemStackToJson(p.getInventory().getItem(i));
            slotObj.addProperty("slot", i);
            mainInv.add(slotObj);
        }
        inv.add("main", mainInv);

        // What she is wearing. The bag stops at slot 35, so armour used to fall
        // off the packet entirely the moment she put it on: she would equip a
        // chestplate, look at her own state, not find it, and equip it again.
        JsonArray armor = new JsonArray();
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            armor.add(itemStackToJson(p.getItemBySlot(slot)));
        }
        inv.add("armor", armor);

        // Crafting Context
        JsonObject craftingContext = new JsonObject();

        // 2x2 Crafting (Always available via inventory)
        List<RecipeCalculator.CraftableResult> craftable2x2 = RecipeCalculator.getCraftableItems(client, 2, 2);
        JsonArray c2x2 = new JsonArray();
        for (var r : craftable2x2) {
            JsonObject o = new JsonObject();
            o.addProperty("item", r.itemId);
            o.addProperty("max_craftable", r.count);
            c2x2.add(o);
        }
        craftingContext.add("craftable_2x2", c2x2);

        boolean tableOpen = client.player.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu;
        // craft_item walks to a table within 16 or sets down the one she carries, so those count too
        if (tableOpen || carriesTable(p) || tableWithin(lastResources, 16)) {
            List<RecipeCalculator.CraftableResult> craftable3x3 = RecipeCalculator.getCraftableItems(client, 3, 3);
            JsonArray c3x3 = new JsonArray();
            for (var r : craftable3x3) {
                JsonObject o = new JsonObject();
                o.addProperty("item", r.itemId);
                o.addProperty("max_craftable", r.count);
                c3x3.add(o);
            }
            craftingContext.add("craftable_3x3", c3x3);
        }
        craftingContext.addProperty("screen_open", tableOpen ? "crafting_table" : "none");

        inv.add("context", craftingContext);

        json.add("inventory", inv);

        json.add("lidar", captureLidar(client, p));
        json.add("resources", resources(client, p));
        json.add("resources_scan", lastScan);
        json.add("world", captureWorld(client, p));

        // Entities
        JsonArray entitiesJson = new JsonArray();
        Vec3 pPos = p.position();
        // 20 block radius for entities
        List<Entity> entities = client.level.getEntities(p,
                new AABB(pPos.subtract(20, 20, 20), pPos.add(20, 20, 20)));
        for (Entity e : entities) {
            JsonObject ent = new JsonObject();
            ent.addProperty("id", e.getId());
            ent.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
            ent.addProperty("name", e.getName().getString());

            // A player is not a mob with a nicer name. Without the UUID there is
            // no stable identity, and with no identity the whole social layer on
            // the Python side (roster, person cards, attention) stays switched
            // off exactly where it would matter most.
            if (e instanceof Player) {
                ent.addProperty("is_player", true);
                ent.addProperty("uuid", e.getUUID().toString());
            }

            JsonObject ePos = new JsonObject();
            ePos.addProperty("x", e.getX());
            ePos.addProperty("y", e.getY());
            ePos.addProperty("z", e.getZ());
            ent.add("pos", ePos);

            ent.addProperty("distance", e.distanceTo(p));
            if (e instanceof LivingEntity) {
                ent.addProperty("health", ((LivingEntity) e).getHealth());
            }
            entitiesJson.add(ent);
        }
        json.add("entities", entitiesJson);

        // people are followed and looked for from further than a mob matters
        json.add("people", capturePeople(client, p));
        json.addProperty("people_radius", PEOPLE_RADIUS);

        // Who is on the server at all — not just who is within render distance.
        // Somebody talking in chat from across the map still exists.
        json.add("players_online", capturePlayerList(client));

        // GUI State
        JsonObject guiState = new JsonObject();
        if (client.player.containerMenu != null
                && client.player.containerMenu != client.player.inventoryMenu) {
            guiState.addProperty("is_open", true);
            var handler = client.player.containerMenu;

            String type = "unknown";
            JsonObject content = new JsonObject();

            if (handler instanceof net.minecraft.world.inventory.FurnaceMenu) {
                type = "furnace";
                // Slot 0: Input, 1: Fuel, 2: Output
                content.add("input_slot", itemStackToJson(handler.getSlot(0).getItem()));
                content.add("fuel_slot", itemStackToJson(handler.getSlot(1).getItem()));
                content.add("output_slot", itemStackToJson(handler.getSlot(2).getItem()));

                // Progress relies on property delegates which might be harder to access
                // directly without mapping
                // But typically properties are synced.
                // For now, let's omit progress or try to read it if possible (often protected).

            } else if (handler instanceof net.minecraft.world.inventory.ChestMenu) {
                type = "chest"; // or barrel, shulker
                net.minecraft.world.inventory.ChestMenu chest = (net.minecraft.world.inventory.ChestMenu) handler;
                // Rows * 9
                JsonArray items = new JsonArray();
                int rows = chest.getRowCount();
                for (int i = 0; i < rows * 9; i++) {
                    ItemStack s = chest.getSlot(i).getItem();
                    if (!s.isEmpty()) {
                        JsonObject io = itemStackToJson(s);
                        io.addProperty("slot", i);
                        items.add(io);
                    }
                }
                content.add("items", items);

            } else if (handler instanceof net.minecraft.world.inventory.CraftingMenu) {
                type = "crafting_table";
                // 3x3 Grid
                JsonArray grid = new JsonArray();
                // Slot 0 is result. 1-9 are grid.
                content.add("result_slot", itemStackToJson(handler.getSlot(0).getItem()));
                for (int i = 1; i <= 9; i++) {
                    ItemStack s = handler.getSlot(i).getItem();
                    contextSlot(grid, i, s);
                }
                content.add("grid", grid);
            }

            guiState.addProperty("type", type);
            guiState.add("container_content", content);
        } else {
            guiState.addProperty("is_open", false);
        }
        json.add("gui_state", guiState);

        return gson.toJson(json);
    }

    // --- what there is to use around her --------------------------------------

    /** Cube radius of the resource scan: 41^3 = 68,921 blocks, under the 70k a packet may cost. */
    public static final int RESOURCE_RADIUS = 20;
    // the scan runs on every other packet (every 2 s); the one in between repeats it
    private static int packets = 0;
    private static JsonObject lastResources = new JsonObject();
    private static JsonObject lastScan = new JsonObject();

    private static final java.util.Set<String> PLAIN_KINDS = java.util.Set.of(
            "stone", "cobblestone", "deepslate", "sand", "red_sand", "gravel", "clay",
            "crafting_table", "furnace", "chest", "barrel", "ancient_debris");

    /** The name a block is reported under, or null when it is not worth reporting. */
    static String kindOf(BlockState state) {
        if (state.isAir()) {
            return null;
        }
        if (!state.getFluidState().isEmpty()) {
            if (!state.getFluidState().isSource()) {
                return null; // a river is its sources, not every flowing cell
            }
            if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                return "water";
            }
            if (state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) {
                return "lava";
            }
        }
        if (state.is(net.minecraft.tags.BlockTags.LOGS)) {
            return shortName(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        }
        if (state.is(net.minecraft.tags.BlockTags.LEAVES)) {
            return "leaves";
        }
        if (state.is(net.minecraft.tags.BlockTags.BEDS)) {
            return "bed";
        }
        if (state.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop) {
            // only what is ready: a field of sprouts is not food yet
            return crop.isMaxAge(state) ? shortName(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()) : null;
        }
        var original = com.example.beacraft.utils.StandIns.original(state.getBlock());
        String id = shortName(BuiltInRegistries.BLOCK.getKey(original != null ? original : state.getBlock()).toString());
        if (id.endsWith("_ore") || PLAIN_KINDS.contains(id)) {
            return id;
        }
        return null;
    }

    private static boolean carriesTable(Player p) {
        return com.example.beacraft.utils.Inventories.counts(p.getInventory()).containsKey("crafting_table");
    }

    private static boolean tableWithin(JsonObject resources, double blocks) {
        if (!resources.has("crafting_table")) {
            return false;
        }
        JsonObject nearest = resources.getAsJsonObject("crafting_table").getAsJsonObject("nearest");
        return nearest != null && nearest.has("distance") && nearest.get("distance").getAsDouble() <= blocks;
    }

    private static JsonObject resources(Minecraft client, Player p) {
        if (packets++ % 2 != 0) {
            return lastResources;
        }
        var level = client.level;
        var oracle = new com.example.beacraft.utils.MinecraftWorldOracle(client);
        long t0 = System.nanoTime();
        Map<String, com.example.beacraft.utils.ResourceScan.Seen> seen = com.example.beacraft.utils.ResourceScan.scan(
                p.blockPosition(), RESOURCE_RADIUS, new com.example.beacraft.utils.ResourceScan.Blocks() {
                    @Override
                    public String kindAt(BlockPos pos) {
                        return kindOf(level.getBlockState(pos));
                    }

                    @Override
                    public boolean open(BlockPos pos) {
                        return oracle.isPassable(pos) || oracle.isWater(pos);
                    }
                });
        double ms = (System.nanoTime() - t0) / 1e6;
        JsonObject out = new JsonObject();
        for (Map.Entry<String, com.example.beacraft.utils.ResourceScan.Seen> e : seen.entrySet()) {
            var s = e.getValue();
            JsonObject kind = new JsonObject();
            kind.addProperty("count", s.count());
            kind.add("nearest", at(s.nearest(), s.distance()));
            if (s.exposed() != null) {
                kind.add("nearest_exposed", at(s.exposed(), s.exposedDistance()));
            }
            out.add(e.getKey(), kind);
        }
        lastResources = out;
        JsonObject scan = new JsonObject();
        scan.addProperty("radius", RESOURCE_RADIUS);
        scan.addProperty("ms", Math.round(ms * 10.0) / 10.0);
        lastScan = scan;
        return out;
    }

    private static JsonObject at(BlockPos pos, double distance) {
        JsonObject o = new JsonObject();
        o.addProperty("x", pos.getX());
        o.addProperty("y", pos.getY());
        o.addProperty("z", pos.getZ());
        o.addProperty("distance", Math.round(distance * 10.0) / 10.0);
        return o;
    }

    // read off the clock: the client's sky darkening lags a second behind a change of time
    private static boolean isNight(net.minecraft.world.level.Level level) {
        long t = Math.floorMod(level.getDayTime(), 24000L);
        return !level.dimensionType().hasFixedTime() && t >= 13000L && t <= 23000L;
    }

    /** Every player within {@link #PEOPLE_RADIUS}, nearest first. */
    private static JsonArray capturePeople(Minecraft client, Player p) {
        List<Player> near = new ArrayList<>();
        for (Player other : client.level.players()) {
            if (other != p && other.distanceTo(p) <= PEOPLE_RADIUS) {
                near.add(other);
            }
        }
        near.sort(java.util.Comparator.comparingDouble(other -> other.distanceTo(p)));
        JsonArray out = new JsonArray();
        for (Player other : near) {
            JsonObject o = new JsonObject();
            o.addProperty("name", other.getName().getString());
            o.addProperty("uuid", other.getUUID().toString());
            o.addProperty("distance", Math.round(other.distanceTo(p) * 10.0) / 10.0);
            JsonObject pos = new JsonObject();
            pos.addProperty("x", other.getX());
            pos.addProperty("y", other.getY());
            pos.addProperty("z", other.getZ());
            o.add("pos", pos);
            out.add(o);
        }
        return out;
    }

    /** Time, weather, light: what decides whether hostiles are about. */
    private static JsonObject captureWorld(Minecraft client, Player p) {
        var level = client.level;
        BlockPos feet = p.blockPosition();
        JsonObject w = new JsonObject();
        w.addProperty("time_of_day", Math.floorMod(level.getDayTime(), 24000L));
        w.addProperty("is_night", isNight(level));
        w.addProperty("dimension", level.dimension().location().toString());
        w.addProperty("biome", level.getBiome(feet).unwrapKey().map(k -> k.location().toString()).orElse("unknown"));
        w.addProperty("raining", level.isRaining());
        w.addProperty("thundering", level.isThundering());
        // hostiles spawn where the block light is 0; the sky light is the rest of the brightness
        w.addProperty("light", level.getMaxLocalRawBrightness(feet));
        w.addProperty("block_light", level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, feet));
        w.addProperty("game_mode", client.gameMode != null ? client.gameMode.getPlayerMode().getName() : "unknown");
        w.addProperty("server", serverName(client));
        return w;
    }

    /** Which world this is, so what she remembers of one is never looked for in another. */
    /** The server and the dimension she is in: what she learned of one world's ground holds there only. */
    public static String worldKey(Minecraft client) {
        return serverName(client) + "|" + (client.level != null ? client.level.dimension().location().toString() : "");
    }

    private static String serverName(Minecraft client) {
        if (client.getCurrentServer() != null) {
            return client.getCurrentServer().ip;
        }
        if (client.getSingleplayerServer() != null) {
            return "singleplayer:" + client.getSingleplayerServer().getWorldData().getLevelName();
        }
        return "unknown";
    }

    /** Blocks worth naming one by one; everything else becomes a tally. */
    private static final String[] INTERESTING = {
            "_ore", "chest", "barrel", "furnace", "crafting", "water", "lava", "bed",
            "door", "torch", "spawner", "portal", "anvil", "shulker", "hopper",
            "sign", "ancient_debris", "beacon", "enchanting"
    };

    private static final int LIDAR_RADIUS = 4;

    /**
     * The world around her, at a price she can afford.
     *
     * The old version sent every non-air block in a 9x9x9 cube — underground
     * that is ~700 JSON entries, once a second, straight into the prompt. Almost
     * all of it is "stone", repeated hundreds of times, which tells her nothing
     * she does not already know.
     *
     * So: name the blocks that would change a decision (ores, containers,
     * liquids, workstations) and the ground and ceiling she actually stands
     * between; count the rest.
     */
    private static JsonObject captureLidar(Minecraft client, Player p) {
        JsonObject lidar = new JsonObject();
        lidar.addProperty("radius", LIDAR_RADIUS);

        JsonArray notable = new JsonArray();
        Map<String, Integer> bulk = new TreeMap<>();
        BlockPos origin = p.blockPosition();

        for (int x = -LIDAR_RADIUS; x <= LIDAR_RADIUS; x++) {
            for (int y = -LIDAR_RADIUS; y <= LIDAR_RADIUS; y++) {
                for (int z = -LIDAR_RADIUS; z <= LIDAR_RADIUS; z++) {
                    BlockPos target = origin.offset(x, y, z);
                    BlockState state = client.level.getBlockState(target);
                    if (state.isAir())
                        continue;

                    String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (isInteresting(id)) {
                        JsonObject b = new JsonObject();
                        b.addProperty("x", target.getX());
                        b.addProperty("y", target.getY());
                        b.addProperty("z", target.getZ());
                        b.addProperty("name", id);
                        b.addProperty("distance", Math.round(Math.sqrt(x * x + y * y + z * z) * 10.0) / 10.0);
                        notable.add(b);
                    } else {
                        bulk.merge(shortName(id), 1, Integer::sum);
                    }
                }
            }
        }

        lidar.add("blocks", notable);

        JsonObject surroundings = new JsonObject();
        for (Map.Entry<String, Integer> entry : bulk.entrySet()) {
            surroundings.addProperty(entry.getKey(), entry.getValue());
        }
        lidar.add("surrounded_by", surroundings);

        // what she is standing on and what is over her head: the two blocks that
        // decide whether she can walk and whether she can jump
        lidar.addProperty("standing_on",
                shortName(BuiltInRegistries.BLOCK.getKey(client.level.getBlockState(origin.below()).getBlock()).toString()));
        lidar.addProperty("above_head",
                shortName(BuiltInRegistries.BLOCK.getKey(client.level.getBlockState(origin.above(2)).getBlock()).toString()));
        return lidar;
    }

    private static boolean isInteresting(String blockId) {
        for (String needle : INTERESTING) {
            if (blockId.contains(needle))
                return true;
        }
        return false;
    }

    private static String shortName(String blockId) {
        int colon = blockId.indexOf(':');
        return colon >= 0 ? blockId.substring(colon + 1) : blockId;
    }

    /** Everyone on the server, from the tab list — render distance or not. */
    private static JsonArray capturePlayerList(Minecraft client) {
        JsonArray players = new JsonArray();
        if (client.getConnection() == null)
            return players;
        for (PlayerInfo entry : client.getConnection().getOnlinePlayers()) {
            GameProfile profile = entry.getProfile();
            if (profile == null || profile.getId() == null)
                continue;
            JsonObject player = new JsonObject();
            player.addProperty("uuid", profile.getId().toString());
            player.addProperty("name", profile.getName());
            players.add(player);
        }
        return players;
    }

    private static void contextSlot(JsonArray arr, int i, ItemStack s) {
        if (!s.isEmpty()) {
            JsonObject o = itemStackToJson(s);
            o.addProperty("slot", i);
            arr.add(o);
        }
    }

    private static JsonObject itemStackToJson(ItemStack stack) {
        JsonObject obj = new JsonObject();
        if (stack.isEmpty()) {
            obj.addProperty("item", "minecraft:air");
            obj.addProperty("count", 0);
        } else {
            obj.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            obj.addProperty("count", stack.getCount());
            if (stack.isDamageableItem()) {
                obj.addProperty("durability", stack.getMaxDamage() - stack.getDamageValue());
            }
        }
        return obj;
    }
}
