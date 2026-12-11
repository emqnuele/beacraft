package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.SmartBlockMatcher;
import com.example.beacraft.utils.ThingQuery;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * scan: where the nearest things of a kind are, without moving.
 *
 * <p>Blocks, creatures, players and items lying on the ground. It runs beside
 * whatever the body is doing: the blocks shell by shell outwards, matched the
 * way find_block does, so what it names is what find_block would go and get;
 * what moves or lies about is looked up at once among what the game shows her.
 * It used to look at blocks only, and "sheep" came back as "there is none"
 * with a sheep next to her.
 */
public class ScanSkill implements Skill {

    public static final int DEFAULT_RADIUS = 32;
    public static final int MAX_RADIUS = 64;
    private static final int DEFAULT_COUNT = 5;
    private static final int MAX_COUNT = 20;
    // a 64-block cube is 2.1 million blocks: spread over a second, not one frame
    private static final int BLOCKS_PER_TICK = 100_000;

    private String query;
    private java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> wanted;
    private int radius;
    private int count;
    private BlockPos center;
    private int shell;
    private final List<BlockPos> found = new ArrayList<>();
    private final Map<BlockPos, String> blockNames = new HashMap<>();
    // creatures, players and items on the ground: seen once, when the scan starts
    private final List<Thing> things = new ArrayList<>();
    private boolean blocksToo;
    private boolean knownName;
    private boolean finished;
    private String result = "SUCCESS";
    private String message = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("block") || params.get("block").getAsString().isBlank()) {
            finish("FAILURE_MISSING_ARGS", "scan needs the name of a block, a creature or an item to look for.");
            return;
        }
        if (client.player == null) {
            finish("FAILURE_NO_WORLD", "there is no world to look at.");
            return;
        }
        query = params.get("block").getAsString().strip();
        radius = params.has("radius") ? Math.max(1, Math.min(MAX_RADIUS, params.get("radius").getAsInt()))
                : DEFAULT_RADIUS;
        count = params.has("count") ? Math.max(1, Math.min(MAX_COUNT, params.get("count").getAsInt()))
                : DEFAULT_COUNT;
        center = client.player.blockPosition();
        wanted = SmartBlockMatcher.compile(query);
        blocksToo = anyBlock(wanted);
        lookAround(client);
        knownName = blocksToo || !things.isEmpty() || namesSomething(query);
        if (!knownName) {
            finish("FAILURE_UNKNOWN_NAME", "\"" + query + "\" is not the name of a block, a creature or an item"
                    + " in this game. Use the English game name, like sheep, skeleton, bone, iron_ore.");
            return;
        }
        if (!blocksToo) {
            conclude(); // nothing to walk the shells for: no block goes by that name
        }
    }

    /** One creature, player or item on the ground that answers the query. */
    private record Thing(String label, BlockPos pos, double distance, String kind) {
    }

    private static boolean anyBlock(java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> test) {
        for (Block b : BuiltInRegistries.BLOCK) {
            if (test.test(b.defaultBlockState())) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> entityPaths() {
        return BuiltInRegistries.ENTITY_TYPE.keySet().stream().map(k -> k.getPath()).collect(Collectors.toSet());
    }

    private static Set<String> itemPaths() {
        return BuiltInRegistries.ITEM.keySet().stream().map(k -> k.getPath()).collect(Collectors.toSet());
    }

    /** Does the name mean anything at all, even with none of it around? */
    private static boolean namesSomething(String query) {
        if (ThingQuery.group(query) != ThingQuery.Group.NONE) {
            return true;
        }
        for (String path : entityPaths()) {
            if (ThingQuery.matches(path, query, false)) {
                return true;
            }
        }
        for (String path : itemPaths()) {
            if (ThingQuery.itemMatches(path, query, false)) {
                return true;
            }
        }
        return false;
    }

    /** What moves or lies about within the radius, as far as the game shows her. */
    private void lookAround(Minecraft client) {
        if (client.level == null || client.player == null) {
            return;
        }
        ThingQuery.Group group = ThingQuery.group(query);
        boolean exactCreature = ThingQuery.namesExactly(entityPaths(), query);
        boolean exactItem = ThingQuery.namesExactly(itemPaths(), query);
        Entity self = client.player;
        for (Entity e : client.level.getEntities(self, self.getBoundingBox().inflate(radius), Entity::isAlive)) {
            double distance = e.distanceTo(self);
            if (distance > radius) {
                continue;
            }
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
            if (e instanceof ItemEntity drop) {
                String item = Hands.id(drop.getItem());
                if (group == ThingQuery.Group.ITEMS || ThingQuery.itemMatches(item, query, exactItem)) {
                    int n = drop.getItem().getCount();
                    things.add(new Thing(item + (n > 1 ? " x" + n : "") + " on the ground", e.blockPosition(),
                            distance, "item"));
                }
                continue;
            }
            String name = e.getName().getString();
            boolean named = e instanceof Player || e.hasCustomName();
            boolean hit = switch (group) {
                case PLAYERS -> e instanceof Player;
                case MONSTERS -> e.getType().getCategory() == MobCategory.MONSTER;
                case ANIMALS -> e instanceof LivingEntity && !(e instanceof Player)
                        && e.getType().getCategory() != MobCategory.MONSTER
                        && e.getType().getCategory() != MobCategory.MISC;
                case CREATURES -> e instanceof LivingEntity;
                case ITEMS -> false;
                default -> ThingQuery.matches(type, query, exactCreature)
                        || named && ThingQuery.nameMatches(name, query);
            };
            if (hit) {
                String label = e instanceof Player ? "player " + name
                        : e.hasCustomName() ? type + " called " + name : type;
                things.add(new Thing(label, e.blockPosition(), distance, e instanceof Player ? "player" : "creature"));
            }
        }
        things.sort(Comparator.comparingDouble(Thing::distance));
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || client.level == null) {
            return;
        }
        int checked = 0;
        while (shell <= radius && checked < BLOCKS_PER_TICK) {
            scanShell(client, shell);
            checked += shell == 0 ? 1 : 24 * shell * shell + 2;
            shell++;
            if (found.size() >= count && shell > nthDistance()) {
                break; // every block of shell r is at least r away: nothing nearer is left
            }
        }
        if (shell > radius || (found.size() >= count && shell > nthDistance())) {
            conclude();
        }
    }

    private double nthDistance() {
        found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
        return Math.sqrt(found.get(count - 1).distSqr(center));
    }

    // only the surface of the cube of side 2r+1: its top and bottom, then the four sides
    private void scanShell(Minecraft client, int r) {
        if (r == 0) {
            check(client, center);
            return;
        }
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                check(client, center.offset(x, r, z));
                check(client, center.offset(x, -r, z));
            }
        }
        for (int x = -r; x <= r; x++) {
            for (int y = -r + 1; y <= r - 1; y++) {
                check(client, center.offset(x, y, r));
                check(client, center.offset(x, y, -r));
            }
        }
        for (int y = -r + 1; y <= r - 1; y++) {
            for (int z = -r + 1; z <= r - 1; z++) {
                check(client, center.offset(r, y, z));
                check(client, center.offset(-r, y, z));
            }
        }
    }

    private void check(Minecraft client, BlockPos p) {
        if (p.getY() < client.level.getMinBuildHeight() || p.getY() > (client.level.getMaxBuildHeight() - 1)) {
            return;
        }
        var state = client.level.getBlockState(p);
        if (wanted.test(state)) {
            found.add(p);
            blockNames.put(p, Hands.id(state));
        }
    }

    private void conclude() {
        found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
        List<Thing> all = new ArrayList<>(things);
        for (BlockPos p : found) {
            all.add(new Thing(blockNames.getOrDefault(p, query), p, Math.sqrt(p.distSqr(center)), "block"));
        }
        all.sort(Comparator.comparingDouble(Thing::distance));
        if (all.isEmpty()) {
            String what = blocksToo ? "no block, creature or item on the ground" : "no creature or item on the ground";
            finish("FAILURE_NONE_FOUND", "there is no " + query + " within " + radius + " blocks (" + what
                    + " by that name; creatures and items only as far as the game shows them).");
            return;
        }
        List<String> parts = new ArrayList<>();
        for (Thing t : all.subList(0, Math.min(count, all.size()))) {
            parts.add(t.label() + " " + Fmt.pos(t.pos()) + " " + Fmt.num(t.distance()) + "m");
        }
        finish("SUCCESS", "nearest " + query + ": " + String.join(", ", parts) + ".");
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        finished = true;
    }

    @Override
    public void stop(Minecraft client) {
        if (finished) {
            return;
        }
        if (found.isEmpty() && things.isEmpty()) {
            // cut short: "there is none" would be a claim about blocks it never looked at
            finish("INTERRUPTED", "stopped after looking within " + Math.max(0, shell - 1) + " blocks; no "
                    + query + " so far.");
            return;
        }
        conclude();
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public String message() {
        return message;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        JsonArray list = new JsonArray();
        for (BlockPos p : found.subList(0, Math.min(count, found.size()))) {
            JsonObject o = new JsonObject();
            o.addProperty("x", p.getX());
            o.addProperty("y", p.getY());
            o.addProperty("z", p.getZ());
            o.addProperty("distance", Math.round(Math.sqrt(p.distSqr(center)) * 10.0) / 10.0);
            list.add(o);
        }
        json.add("blocks", list);
        JsonArray seen = new JsonArray();
        for (Thing t : things.subList(0, Math.min(count, things.size()))) {
            JsonObject o = new JsonObject();
            o.addProperty("kind", t.kind());
            o.addProperty("name", t.label());
            o.addProperty("x", t.pos().getX());
            o.addProperty("y", t.pos().getY());
            o.addProperty("z", t.pos().getZ());
            o.addProperty("distance", Math.round(t.distance() * 10.0) / 10.0);
            seen.add(o);
        }
        json.add("things", seen);
        return json;
    }
}
