package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class GameStateGatherer {
    private static final Gson gson = new Gson();

    public static String captureGamePacket(MinecraftClient client) {
        if (client.player == null || client.world == null)
            return "{}";

        JsonObject json = new JsonObject();
        json.addProperty("type", "game_state");
        json.addProperty("timestamp", System.currentTimeMillis() / 1000L);

        // Agent State from Mod
        json.addProperty("is_busy", ActionManager.isBusy());
        json.addProperty("current_action", ActionManager.getCurrentActionName());

        // Player
        JsonObject playerJson = new JsonObject();
        PlayerEntity p = client.player;
        playerJson.addProperty("name", p.getName().getString());
        // her own uuid: without it she cannot tell her own chat messages from
        // everyone else's, and would end up answering herself
        playerJson.addProperty("uuid", p.getUuid().toString());
        playerJson.addProperty("health", p.getHealth());
        playerJson.addProperty("food", p.getHungerManager().getFoodLevel());
        playerJson.addProperty("saturation", p.getHungerManager().getSaturationLevel());

        JsonObject pos = new JsonObject();
        pos.addProperty("x", p.getX());
        pos.addProperty("y", p.getY());
        pos.addProperty("z", p.getZ());
        playerJson.add("position", pos);

        JsonObject rot = new JsonObject();
        rot.addProperty("yaw", p.getYaw());
        rot.addProperty("pitch", p.getPitch());
        playerJson.add("rotation", rot);

        playerJson.addProperty("is_alive", p.isAlive());
        // Simple heuristic for moving: velocity is not zero (approx)
        playerJson.addProperty("is_moving", p.getVelocity().lengthSquared() > 0.001);

        json.add("player", playerJson);

        // Inventory
        JsonObject inv = new JsonObject();
        inv.addProperty("selected_slot", p.getInventory().selectedSlot);
        inv.add("hand_main", itemStackToJson(p.getMainHandStack()));
        inv.add("hand_off", itemStackToJson(p.getOffHandStack()));

        // Hotbar array (0-8)
        JsonArray hotbar = new JsonArray();
        for (int i = 0; i < 9; i++) {
            JsonObject slotObj = itemStackToJson(p.getInventory().getStack(i));
            slotObj.addProperty("slot", i);
            hotbar.add(slotObj);
        }
        inv.add("hotbar", hotbar);

        // Main Inventory (9-35)
        JsonArray mainInv = new JsonArray();
        for (int i = 9; i < 36; i++) {
            JsonObject slotObj = itemStackToJson(p.getInventory().getStack(i));
            slotObj.addProperty("slot", i);
            mainInv.add(slotObj);
        }
        inv.add("main", mainInv);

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

        // 3x3 Crafting (Only if Crafting Table is open)
        if (client.player.currentScreenHandler instanceof net.minecraft.screen.CraftingScreenHandler) {
            List<RecipeCalculator.CraftableResult> craftable3x3 = RecipeCalculator.getCraftableItems(client, 3, 3);
            JsonArray c3x3 = new JsonArray();
            for (var r : craftable3x3) {
                JsonObject o = new JsonObject();
                o.addProperty("item", r.itemId);
                o.addProperty("max_craftable", r.count);
                c3x3.add(o);
            }
            craftingContext.add("craftable_3x3", c3x3);
            craftingContext.addProperty("screen_open", "crafting_table");
        } else {
            craftingContext.addProperty("screen_open", "none");
        }

        inv.add("context", craftingContext);

        json.add("inventory", inv);

        json.add("lidar", captureLidar(client, p));

        // Entities
        JsonArray entitiesJson = new JsonArray();
        Vec3d pPos = p.getPos();
        // 20 block radius for entities
        List<Entity> entities = client.world.getOtherEntities(p,
                new Box(pPos.subtract(20, 20, 20), pPos.add(20, 20, 20)));
        for (Entity e : entities) {
            JsonObject ent = new JsonObject();
            ent.addProperty("id", e.getId());
            ent.addProperty("type", Registries.ENTITY_TYPE.getId(e.getType()).toString());
            ent.addProperty("name", e.getName().getString());

            // A player is not a mob with a nicer name. Without the UUID there is
            // no stable identity, and with no identity the whole social layer on
            // the Python side (roster, person cards, attention) stays switched
            // off exactly where it would matter most.
            if (e instanceof PlayerEntity) {
                ent.addProperty("is_player", true);
                ent.addProperty("uuid", e.getUuid().toString());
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

        // Who is on the server at all — not just who is within render distance.
        // Somebody talking in chat from across the map still exists.
        json.add("players_online", capturePlayerList(client));

        // GUI State
        JsonObject guiState = new JsonObject();
        if (client.player.currentScreenHandler != null
                && client.player.currentScreenHandler != client.player.playerScreenHandler) {
            guiState.addProperty("is_open", true);
            var handler = client.player.currentScreenHandler;

            String type = "unknown";
            JsonObject content = new JsonObject();

            if (handler instanceof net.minecraft.screen.FurnaceScreenHandler) {
                type = "furnace";
                // Slot 0: Input, 1: Fuel, 2: Output
                content.add("input_slot", itemStackToJson(handler.getSlot(0).getStack()));
                content.add("fuel_slot", itemStackToJson(handler.getSlot(1).getStack()));
                content.add("output_slot", itemStackToJson(handler.getSlot(2).getStack()));

                // Progress relies on property delegates which might be harder to access
                // directly without mapping
                // But typically properties are synced.
                // For now, let's omit progress or try to read it if possible (often protected).

            } else if (handler instanceof net.minecraft.screen.GenericContainerScreenHandler) {
                type = "chest"; // or barrel, shulker
                net.minecraft.screen.GenericContainerScreenHandler chest = (net.minecraft.screen.GenericContainerScreenHandler) handler;
                // Rows * 9
                JsonArray items = new JsonArray();
                int rows = chest.getRows();
                for (int i = 0; i < rows * 9; i++) {
                    ItemStack s = chest.getSlot(i).getStack();
                    if (!s.isEmpty()) {
                        JsonObject io = itemStackToJson(s);
                        io.addProperty("slot", i);
                        items.add(io);
                    }
                }
                content.add("items", items);

            } else if (handler instanceof net.minecraft.screen.CraftingScreenHandler) {
                type = "crafting_table";
                // 3x3 Grid
                JsonArray grid = new JsonArray();
                // Slot 0 is result. 1-9 are grid.
                content.add("result_slot", itemStackToJson(handler.getSlot(0).getStack()));
                for (int i = 1; i <= 9; i++) {
                    ItemStack s = handler.getSlot(i).getStack();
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
    private static JsonObject captureLidar(MinecraftClient client, PlayerEntity p) {
        JsonObject lidar = new JsonObject();
        lidar.addProperty("radius", LIDAR_RADIUS);

        JsonArray notable = new JsonArray();
        Map<String, Integer> bulk = new TreeMap<>();
        BlockPos origin = p.getBlockPos();

        for (int x = -LIDAR_RADIUS; x <= LIDAR_RADIUS; x++) {
            for (int y = -LIDAR_RADIUS; y <= LIDAR_RADIUS; y++) {
                for (int z = -LIDAR_RADIUS; z <= LIDAR_RADIUS; z++) {
                    BlockPos target = origin.add(x, y, z);
                    BlockState state = client.world.getBlockState(target);
                    if (state.isAir())
                        continue;

                    String id = Registries.BLOCK.getId(state.getBlock()).toString();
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
                shortName(Registries.BLOCK.getId(client.world.getBlockState(origin.down()).getBlock()).toString()));
        lidar.addProperty("above_head",
                shortName(Registries.BLOCK.getId(client.world.getBlockState(origin.up(2)).getBlock()).toString()));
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
    private static JsonArray capturePlayerList(MinecraftClient client) {
        JsonArray players = new JsonArray();
        if (client.getNetworkHandler() == null)
            return players;
        for (PlayerListEntry entry : client.getNetworkHandler().getPlayerList()) {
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
            obj.addProperty("item", Registries.ITEM.getId(stack.getItem()).toString());
            obj.addProperty("count", stack.getCount());
            if (stack.isDamageable()) {
                obj.addProperty("durability", stack.getMaxDamage() - stack.getDamage());
            }
        }
        return obj;
    }
}
