package com.example.beacraft.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * A build, turned into the blocks it asks for.
 *
 * <p>The brain expands the same arguments in {@code blueprint.py} to tell her
 * what a build costs before she starts it; this is the copy that builds. The
 * two are held to one another by the vectors in
 * {@code tests/fixtures/minecraft_blueprints/}: every rule, every error text
 * and every count here matches the Python one.
 */
public final class Blueprint {

    public static final int MAX_CELLS = 2000;
    // blocks from one end of a build to the other, along any axis: more is coordinates
    // given as absolute where they were meant relative to the origin
    public static final int MAX_SPAN = 256;
    private static final java.util.regex.Pattern INTEGER = java.util.regex.Pattern.compile("[+-]?[0-9]+");

    private static final Set<String> KEYS = Set.of("origin", "rotation", "palette", "layers", "ops", "clear", "dry_run");
    private static final Set<String> OPS = new TreeSet<>(List.of("fill", "walls", "set", "roof"));
    // overworld woods; dark_oak and pale_oak first so "oak" never swallows them
    private static final List<String> WOODS = List.of("dark_oak", "pale_oak", "oak", "spruce", "birch", "jungle",
            "acacia", "mangrove", "cherry");
    // mindcraft's MATCHING_WOOD_BLOCKS: generic names a template uses for "any wood"
    public static final Set<String> WOODEN = Set.of("log", "planks", "sign", "boat", "fence_gate", "door", "fence",
            "slab", "stairs", "button", "pressure_plate", "trapdoor");
    // clockwise from above
    private static final List<String> FACINGS = List.of("north", "east", "south", "west");

    private Blueprint() {
    }

    /** A build the agent got wrong; the message is what it reads. */
    public static final class BlueprintException extends IllegalArgumentException {
        public BlueprintException(String message) {
            super(message);
        }
    }

    /** Absolute cell to block ("air" = clear it), plus the items placing it all takes. */
    public record Result(Map<BlockPos, String> cells, Map<String, Integer> items) {
    }

    /**
     * The cells a build asks for. Every malformed argument is a BlueprintException
     * whose text is the one the brain's blueprint.py gives for it.
     */
    public static Result expand(JsonObject args) {
        for (String key : new TreeSet<>(args.keySet())) {
            if (!KEYS.contains(key)) {
                throw new BlueprintException("unknown argument: " + key);
            }
        }
        int ox;
        int oy;
        int oz;
        try {
            JsonObject origin = args.get("origin").getAsJsonObject();
            ox = integer(origin.get("x"));
            oy = integer(origin.get("y"));
            oz = integer(origin.get("z"));
        } catch (RuntimeException e) {
            throw new BlueprintException("origin needs x, y and z");
        }
        int rotation;
        try {
            rotation = has(args, "rotation") ? integer(args.get("rotation")) : 0;
        } catch (RuntimeException e) {
            rotation = -1;
        }
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
            throw new BlueprintException("rotation must be 0, 90, 180 or 270");
        }

        Map<BlockPos, String> relative = new LinkedHashMap<>();
        Map<String, String> palette = new LinkedHashMap<>();
        if (has(args, "palette")) {
            if (!args.get("palette").isJsonObject()) {
                throw new BlueprintException("palette must map one character to a block, like {\"#\": \"cobblestone\"}");
            }
            for (Map.Entry<String, JsonElement> e : args.getAsJsonObject("palette").entrySet()) {
                if (e.getKey().codePointCount(0, e.getKey().length()) != 1) {
                    throw new BlueprintException("palette key '" + e.getKey() + "' must be one character");
                }
                palette.put(e.getKey(), block(e.getValue(), "palette['" + e.getKey() + "']"));
            }
        }
        if (has(args, "layers")) {
            if (!args.get("layers").isJsonArray()) {
                throw new BlueprintException("layers must be a list of layers, each a list of rows (strings)");
            }
            JsonArray layers = args.getAsJsonArray("layers");
            for (int y = 0; y < layers.size(); y++) {
                if (!layers.get(y).isJsonArray()) {
                    throw new BlueprintException("layers[" + y + "] must be a list of rows (strings)");
                }
                JsonArray layer = layers.get(y).getAsJsonArray();
                for (int z = 0; z < layer.size(); z++) {
                    JsonElement row = layer.get(z);
                    if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) {
                        throw new BlueprintException("layers[" + y + "][" + z + "] must be a string");
                    }
                    int[] chars = row.getAsString().codePoints().toArray();
                    for (int x = 0; x < chars.length; x++) {
                        String ch = new String(Character.toChars(chars[x]));
                        if (ch.equals(" ")) {
                            continue;
                        }
                        String block = palette.get(ch);
                        if (block == null) {
                            throw new BlueprintException("layer " + y + " row " + z + ": '" + ch + "' is not in the palette");
                        }
                        relative.put(new BlockPos(x, y, z), block);
                    }
                }
            }
        }
        if (has(args, "ops")) {
            if (!args.get("ops").isJsonArray()) {
                throw new BlueprintException("ops must be a list of objects");
            }
            JsonArray ops = args.getAsJsonArray("ops");
            for (int i = 0; i < ops.size(); i++) {
                if (!ops.get(i).isJsonObject()) {
                    throw new BlueprintException("ops[" + i + "] must be an object");
                }
                op(ops.get(i).getAsJsonObject(), i, relative);
            }
        }
        if (relative.size() > MAX_CELLS) {
            throw new BlueprintException(relative.size() + " cells; the most a build takes is " + MAX_CELLS);
        }
        if (relative.isEmpty()) {
            throw new BlueprintException("nothing to build: give layers or ops");
        }
        checkSpan(relative.keySet());

        Map<BlockPos, String> cells = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, String> e : relative.entrySet()) {
            BlockPos r = rotate(e.getKey(), rotation);
            cells.put(new BlockPos(ox + r.getX(), oy + r.getY(), oz + r.getZ()), rotateState(e.getValue(), rotation));
        }
        return new Result(cells, itemsNeeded(cells));
    }

    /** At most MAX_SPAN blocks along each axis: past that, some coordinate was absolute instead of relative. */
    static void checkSpan(java.util.Collection<BlockPos> cells) {
        String[] names = { "x", "y", "z" };
        for (int axis = 0; axis < 3; axis++) {
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            for (BlockPos p : cells) {
                int v = axis == 0 ? p.getX() : axis == 1 ? p.getY() : p.getZ();
                low = Math.min(low, v);
                high = Math.max(high, v);
            }
            long span = (long) high - low + 1;
            if (span > MAX_SPAN) {
                throw new BlueprintException("the build spans " + span + " blocks along " + names[axis] + " (from " + low
                        + " to " + high + "); the most is " + MAX_SPAN
                        + ": are some coordinates absolute where they should be relative to the origin?");
            }
        }
    }

    private static boolean has(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull();
    }

    private static void op(JsonObject op, int i, Map<BlockPos, String> out) {
        JsonElement raw = op.get("op");
        String kind = raw != null && raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString() ? raw.getAsString() : "";
        if (!OPS.contains(kind)) {
            throw new BlueprintException("ops[" + i + "]: op must be one of ['fill', 'roof', 'set', 'walls']");
        }
        String block = block(op.get("block"), "ops[" + i + "]");
        if (kind.equals("set")) {
            out.put(vec(op, "at", i), block);
            return;
        }
        BlockPos a = vec(op, "from", i);
        BlockPos b = vec(op, "to", i);
        boolean hollow = flag(op.get("hollow"), "ops[" + i + "]: hollow");
        int x0 = Math.min(a.getX(), b.getX());
        int x1 = Math.max(a.getX(), b.getX());
        int y0 = Math.min(a.getY(), b.getY());
        int y1 = Math.max(a.getY(), b.getY());
        int z0 = Math.min(a.getZ(), b.getZ());
        int z1 = Math.max(a.getZ(), b.getZ());
        long volume = ((long) x1 - x0 + 1) * ((long) y1 - y0 + 1) * ((long) z1 - z0 + 1);
        if (volume > MAX_CELLS) {
            throw new BlueprintException("ops[" + i + "] covers more than " + MAX_CELLS + " cells");
        }
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
                    boolean shell = edge || y == y0 || y == y1;
                    if (kind.equals("walls") && !edge) {
                        continue;
                    }
                    if (kind.equals("fill") && hollow && !shell) {
                        out.put(new BlockPos(x, y, z), "air");
                        continue;
                    }
                    out.put(new BlockPos(x, y, z), block); // "roof" is a fill kept for readability
                }
            }
        }
    }

    /** true/false, 0/1 or "true"/"false"; anything else is a mistake worth saying. */
    private static boolean flag(JsonElement e, String where) {
        if (e == null || e.isJsonNull()) {
            return false;
        }
        if (e.isJsonPrimitive()) {
            var p = e.getAsJsonPrimitive();
            if (p.isBoolean()) {
                return p.getAsBoolean();
            }
            if (p.isNumber()) {
                return new java.math.BigDecimal(p.getAsString()).signum() != 0;
            }
            String text = p.getAsString().strip().toLowerCase(java.util.Locale.ROOT);
            if (text.equals("true") || text.equals("false")) {
                return text.equals("true");
            }
        }
        throw new BlueprintException(where + " must be true or false");
    }

    /** A whole number as JSON gives it: 5, 5.0 (cut to 5) or "5"; never true, never out of an int. */
    static int integer(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || e.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("not a number: " + e);
        }
        var p = e.getAsJsonPrimitive();
        String text = p.getAsString();
        if (!p.isNumber() && !INTEGER.matcher(text).matches()) {
            throw new IllegalArgumentException("not a number: " + text);
        }
        java.math.BigInteger n = new java.math.BigDecimal(text).toBigInteger();
        if (n.bitLength() > 31) {
            throw new IllegalArgumentException("out of range: " + text);
        }
        return n.intValue();
    }

    private static BlockPos vec(JsonObject op, String key, int i) {
        try {
            JsonArray v = op.get(key).getAsJsonArray();
            if (v.size() != 3) {
                throw new IllegalStateException();
            }
            return new BlockPos(integer(v.get(0)), integer(v.get(1)), integer(v.get(2)));
        } catch (RuntimeException e) {
            throw new BlueprintException("ops[" + i + "]: " + key + " must be [x, y, z]");
        }
    }

    private static String block(JsonElement e, String where) {
        if (e == null || e.isJsonNull() || e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()
                && e.getAsString().isEmpty()) {
            throw new BlueprintException(where + ": missing block");
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new BlueprintException(where + ": a block is a name like 'cobblestone'");
        }
        String name = name(e);
        if (name.isEmpty()) {
            throw new BlueprintException(where + ": missing block");
        }
        return name;
    }

    private static String name(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "";
        }
        String s = e.getAsString();
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }

    /** Clockwise seen from above (+x east, +z south): east turns south at 90. */
    public static BlockPos rotate(BlockPos p, int rotation) {
        return switch (rotation) {
            case 90 -> new BlockPos(-p.getZ(), p.getY(), p.getX());
            case 180 -> new BlockPos(-p.getX(), p.getY(), -p.getZ());
            case 270 -> new BlockPos(p.getZ(), p.getY(), -p.getX());
            default -> p;
        };
    }

    /** Turn {@code facing} and {@code axis} with the build, so a rotated house keeps its door on the front. */
    public static String rotateState(String block, int rotation) {
        BlockSpec spec = spec(block);
        if (spec.props().isEmpty() || rotation == 0) {
            return block;
        }
        int steps = rotation / 90;
        Map<String, String> props = new LinkedHashMap<>(spec.props());
        String facing = props.get("facing");
        if (facing != null && FACINGS.contains(facing)) {
            props.put("facing", FACINGS.get((FACINGS.indexOf(facing) + steps) % 4));
        }
        String axis = props.get("axis");
        if (("x".equals(axis) || "z".equals(axis)) && steps % 2 == 1) {
            props.put("axis", "x".equals(axis) ? "z" : "x");
        }
        return new BlockSpec(spec.name(), props).toString();
    }

    private static BlockSpec spec(String block) {
        try {
            return BlockSpec.parse(block);
        } catch (IllegalArgumentException e) {
            throw new BlueprintException(e.getMessage());
        }
    }

    // --- what it costs ---------------------------------------------------------

    /** One item per cell, except the halves a single item fills: a door's top, a bed's foot. */
    public static Map<String, Integer> itemsNeeded(Map<BlockPos, String> cells) {
        Map<String, Integer> out = new TreeMap<>();
        Set<BlockPos> paired = new HashSet<>();
        List<BlockPos> sorted = new ArrayList<>(cells.keySet());
        sorted.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).thenComparingInt(p -> p.getZ())
                .thenComparingInt(p -> p.getX()));
        for (BlockPos p : sorted) {
            String block = spec(cells.get(p)).name();
            if (block.equals("air") || paired.contains(p)) {
                continue;
            }
            if (is(block, "door") && block.equals(nameAt(cells, p.above()))) {
                paired.add(p.above());
            } else if (is(block, "bed")) {
                BlockPos partner = bedPartner(cells, p, paired);
                if (partner != null) {
                    paired.add(partner);
                }
            }
            out.merge(block, 1, Integer::sum);
        }
        return out;
    }

    /** The other half of the bed at {@code p}, looked for in the order the brain looks. */
    public static BlockPos bedPartner(Map<BlockPos, String> cells, BlockPos p, Set<BlockPos> taken) {
        String block = spec(cells.get(p)).name();
        for (int[] d : new int[][] { { 1, 0 }, { 0, 1 }, { -1, 0 }, { 0, -1 } }) {
            BlockPos other = p.offset(d[0], 0, d[1]);
            if (block.equals(nameAt(cells, other)) && !taken.contains(other)) {
                return other;
            }
        }
        return null;
    }

    private static String nameAt(Map<BlockPos, String> cells, BlockPos p) {
        String b = cells.get(p);
        return b == null ? "" : spec(b).name();
    }

    public static boolean is(String block, String kind) {
        return block.equals(kind) || block.endsWith("_" + kind);
    }

    /** Can this item be spent on this block? Generic names ("planks") take any wood. */
    public static boolean itemMatches(String block, String item) {
        if (WOODEN.contains(block)) {
            return item.endsWith("_" + block) && WOODS.stream().anyMatch(w -> item.startsWith(w + "_"));
        }
        if (block.equals("bed")) {
            return item.endsWith("_bed");
        }
        return item.equals(block);
    }

    /** What is still missing, with generic names ("planks") met by any wood. The brain's shortfall(). */
    public static Map<String, Integer> shortfall(Map<String, Integer> items, Map<String, Integer> inventory) {
        Map<String, Integer> missing = new TreeMap<>();
        Map<String, Integer> left = new TreeMap<>(inventory);
        for (Map.Entry<String, Integer> e : new TreeMap<>(items).entrySet()) {
            int n = e.getValue();
            for (Map.Entry<String, Integer> have : left.entrySet()) {
                if (n > 0 && itemMatches(e.getKey(), have.getKey())) {
                    int take = Math.min(have.getValue(), n);
                    have.setValue(have.getValue() - take);
                    n -= take;
                }
            }
            if (n > 0) {
                missing.put(e.getKey(), n);
            }
        }
        return missing;
    }

    // --- the world side ---------------------------------------------------------

    /** Is the block already there good enough? mindcraft npc/utils.js#L73-L84, plus walls. */
    public static boolean satisfied(String target, String current) {
        String now = BlockSpec.parse(current).name();
        String want = spec(target).name();
        return switch (want) {
            case "air" -> now.equals("air") || now.equals("cave_air") || now.equals("void_air");
            case "dirt" -> now.equals("dirt") || now.equals("grass_block");
            case "bed" -> now.endsWith("_bed");
            case "torch" -> now.equals("torch") || now.equals("wall_torch");
            default -> WOODEN.contains(want) ? now.endsWith("_" + want) : now.equals(want);
        };
    }

    /**
     * What to place next: a cell to place, or the cells of the lowest level that
     * nothing holds up and never will (the caller gives up on those and asks again).
     */
    public record Next(BlockPos cell, List<BlockPos> stranded) {
    }

    /**
     * The order the body builds in: the lowest level first; within it a cell
     * something already holds up, nearest to the last one placed (ties by
     * position). A level where nothing is held up is handed back whole as
     * stranded, since nothing below it is left to hold it.
     *
     * @return null when nothing is left to place
     */
    public static Next next(java.util.Collection<BlockPos> todo, Predicate<BlockPos> supported, BlockPos last) {
        if (todo.isEmpty()) {
            return null;
        }
        int low = todo.stream().mapToInt(BlockPos::getY).min().getAsInt();
        List<BlockPos> level = todo.stream().filter(c -> c.getY() == low).toList();
        BlockPos best = level.stream().filter(supported)
                .min(Comparator.comparingInt((BlockPos c) -> manhattan(c, last)).thenComparingLong(BlockPos::asLong))
                .orElse(null);
        if (best != null) {
            return new Next(best, List.of());
        }
        List<BlockPos> stranded = new ArrayList<>(level);
        stranded.sort(Comparator.comparingLong(BlockPos::asLong));
        return new Next(null, stranded);
    }

    public static int manhattan(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }
}
