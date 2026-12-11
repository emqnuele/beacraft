package com.example.beacraft.skills;

import com.example.beacraft.ActionManager;
import com.example.beacraft.utils.BlockSpec;
import com.example.beacraft.utils.Blueprint;
import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.Placer;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * build: a whole structure from one declarative description, done cell by
 * cell with the same {@link Placer} place_block uses.
 *
 * <p>The description (origin, rotation, palette, layers, ops) is expanded by
 * {@link Blueprint}, exactly as the brain expands it to cost it. Then: clear
 * what must be empty, top-down; place the rest bottom-up, starting from what
 * already holds something up, nearest first; retry what failed once; and say
 * cell by cell what is still wrong at the end.
 */
public class BuildSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-build");

    // a progress line every this many cells: the agent narrates from it
    private static final int PROGRESS_EVERY = 10;
    // a failed cell gets one more pass once everything else has been tried
    private static final int PASSES = 2;
    private static final int LISTED = 4;

    private enum State { CLEARING, LEAVING, PLACING, SCAFFOLDING, FINISHED }

    // cells no spot on the ground reaches: once the passes are done, a pillar beside them,
    // the cells placed from its top, and the pillar dug back down
    private static final int MAX_SCAFFOLDS = 8;
    private static final int MAX_SCAFFOLD_HEIGHT = 16;

    private enum Climb { WALK, UP, PLACE, DOWN }

    private State state = State.FINISHED;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private Map<BlockPos, String> cells = Map.of();
    // the cell a door's top or a bed's head is filled from: never placed on its own
    private final Map<BlockPos, BlockPos> companionOf = new HashMap<>();
    private final Map<BlockPos, BlockSpec> specs = new HashMap<>();
    private final List<BlockPos> clears = new ArrayList<>();
    private final Set<BlockPos> todo = new HashSet<>();
    private final List<BlockPos> retry = new ArrayList<>();
    private int pass = 1;

    private MineSkill miner;
    private MoveSkill leaving;
    private boolean left;
    // the build's box: while she works she stands outside it, or the walls close in on her
    private int minX, maxX, minY, maxY, minZ, maxZ;
    private BlockPos clearing;
    private Placer placer;
    private BlockPos last;
    private int done;
    private int attempted;

    private final Set<String> exhausted = new HashSet<>();
    private final Map<String, Integer> missing = new TreeMap<>();
    private final List<BlockPos> noSupport = new ArrayList<>();
    private final Map<BlockPos, String> failed = new LinkedHashMap<>();
    private final List<String> wrongState = new ArrayList<>();
    private final List<String> leftAlone = new ArrayList<>();
    private com.example.beacraft.utils.Footprints footprints;
    // the server took back the first block she set: stop, it is someone's land
    private BlockPos landRefused;

    private final Set<BlockPos> outOfReach = new java.util.LinkedHashSet<>();
    private final Set<BlockPos> scaffoldTried = new HashSet<>();
    private com.example.beacraft.utils.StandingSpots.Scaffold scaffold;
    private String scaffoldBlock;
    private Climb climb;
    private MoveSkill climbWalk;
    private PillarSkill pillar;
    private MineDownSkill descend;
    private final java.util.ArrayDeque<BlockPos> fromTop = new java.util.ArrayDeque<>();
    private int scaffolds;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.level == null) {
            fail("FAILURE_NO_WORLD", "there is no world to build in.");
            return;
        }
        Blueprint.Result bp;
        try {
            bp = Blueprint.expand(params);
        } catch (Blueprint.BlueprintException e) {
            fail("FAILURE_INVALID_ARGS", e.getMessage() + ".");
            return;
        }
        cells = bp.cells();
        for (Map.Entry<BlockPos, String> e : cells.entrySet()) {
            specs.put(e.getKey(), BlockSpec.parse(e.getValue()));
        }
        minX = minY = minZ = Integer.MAX_VALUE;
        maxX = maxY = maxZ = Integer.MIN_VALUE;
        for (BlockPos p : cells.keySet()) {
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        pairHalves();

        // absent: only cells that must be empty are cleared; true: every wrong block too;
        // "all": even doors, chests, beds and the rest of the protected set
        String clear = clearMode(params);
        if (clear == null) {
            fail("FAILURE_INVALID_ARGS", "clear is true, false or \"all\".");
            return;
        }
        boolean clearAir = !clear.equals("false");
        boolean clearWrong = clear.equals("true") || clear.equals("all");
        boolean clearProtected = clear.equals("all");
        java.util.Set<net.minecraft.world.level.block.Block> keep =
                com.example.beacraft.utils.MinecraftWorldOracle.protectedSet(client.level);
        boolean dryRun = params.has("dry_run") && params.get("dry_run").getAsBoolean();
        footprints = com.example.beacraft.utils.MinecraftWorldOracle.footprints(client);
        // the server already refused her on this land: say so before a single block goes down
        BlockPos refusedCell = footprints.firstRefused(cells.keySet());
        if (refusedCell != null && !dryRun) {
            fail("FAILURE_PROTECTED_LAND", "the build reaches " + Fmt.pos(refusedCell) + ", on land where the server "
                    + "already refused your blocks (someone's claim, or spawn protection): nothing was built. "
                    + "Build somewhere else.");
            return;
        }
        com.example.beacraft.utils.Builds.World builds = com.example.beacraft.utils.MinecraftWorldOracle.builds(client);

        Map<BlockPos, String> toPlace = new LinkedHashMap<>();
        int alreadyOk = 0;
        for (Map.Entry<BlockPos, String> e : cells.entrySet()) {
            BlockPos p = e.getKey();
            BlockState now = client.level.getBlockState(p);
            String target = specs.get(p).name();
            if (Blueprint.satisfied(target, Hands.id(now))) {
                alreadyOk++;
                continue;
            }
            // someone's door, chest or bed stays unless the build says "all"; so does their house around it
            boolean guarded = !clearProtected && (keep.contains(now.getBlock())
                    || !now.canBeReplaced() && com.example.beacraft.utils.Builds.someones(p, builds) != null);
            if (target.equals("air")) {
                if (now.getFluidState().isEmpty() || !now.canBeReplaced()) {
                    if (clearAir && !guarded) {
                        clears.add(p);
                    } else {
                        leftAlone.add(Hands.id(now) + " at " + Fmt.pos(p) + (guarded ? " (protected)" : ""));
                    }
                }
                continue;
            }
            toPlace.put(p, e.getValue());
            if (!now.canBeReplaced()) {
                if (clearWrong && !guarded) {
                    clears.add(p);
                } else {
                    leftAlone.add(Hands.id(now) + " at " + Fmt.pos(p) + " (wanted " + target
                            + (guarded ? "; protected: clear \"all\" breaks it" : "") + ")");
                    continue;
                }
            }
            if (!companionOf.containsKey(p)) {
                todo.add(p);
            }
        }
        BlockPos me = client.player.blockPosition();
        clears.sort(Comparator.comparingInt((BlockPos c) -> -c.getY()).thenComparingInt(c -> Blueprint.manhattan(c, me)));
        last = me;

        Map<String, Integer> needs = itemNames(Blueprint.itemsNeeded(toPlace));
        Map<String, Integer> short_ = Blueprint.shortfall(needs, Inventories.counts(client.player.getInventory()));
        if (dryRun) {
            dryRun(alreadyOk, needs, short_);
            return;
        }
        log.add(cells.size() + " cells: " + alreadyOk + " already right, " + clears.size() + " to clear, "
                + todo.size() + " to place");
        if (!short_.isEmpty()) {
            log.add("short of " + describe(short_) + " before starting");
        }
        state = clears.isEmpty() ? State.LEAVING : State.CLEARING;
    }

    // true, false or "all"; null when it is none of them
    private static String clearMode(JsonObject params) {
        if (!params.has("clear") || params.get("clear").isJsonNull()) {
            return "absent";
        }
        var v = params.get("clear");
        if (!v.isJsonPrimitive()) {
            return null;
        }
        var p = v.getAsJsonPrimitive();
        if (p.isBoolean()) {
            return p.getAsBoolean() ? "true" : "false";
        }
        String text = p.getAsString().strip().toLowerCase(java.util.Locale.ROOT);
        return text.equals("all") || text.equals("true") || text.equals("false") ? text : null;
    }

    /** A cell meant to hold a block: she never stands in one, done or not. */
    private boolean solidCell(BlockPos p) {
        BlockSpec spec = specs.get(p);
        return spec != null && !spec.name().equals("air");
    }

    /** Inside the build's box, or just under or over it. */
    private boolean inside(BlockPos p) {
        return p.getX() >= minX && p.getX() <= maxX && p.getZ() >= minZ && p.getZ() <= maxZ
                && p.getY() >= minY - 1 && p.getY() <= maxY + 1;
    }

    /**
     * A door is one item for two cells, a bed too: the lower door cell and the
     * bed's foot are placed, the other half comes with them. The bed's facing is
     * where its head is, so it is set from the pair.
     */
    private void pairHalves() {
        List<BlockPos> sorted = new ArrayList<>(cells.keySet());
        sorted.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).thenComparingInt(p -> p.getZ())
                .thenComparingInt(p -> p.getX()));
        for (BlockPos p : sorted) {
            if (companionOf.containsKey(p)) {
                continue;
            }
            String name = specs.get(p).name();
            if (Blueprint.is(name, "door") && name.equals(nameAt(p.above()))) {
                companionOf.put(p.above(), p);
            } else if (Blueprint.is(name, "bed")) {
                BlockPos head = Blueprint.bedPartner(cells, p, companionOf.keySet());
                if (head == null) {
                    continue;
                }
                BlockPos foot = p;
                String facing = specs.get(p).props().get("facing");
                if (facing != null && directionTo(head, foot).getName().equals(facing)) {
                    foot = head; // the asked facing points the other way: the head is here
                    head = p;
                }
                companionOf.put(head, foot);
                Map<String, String> props = new LinkedHashMap<>(specs.get(foot).props());
                props.put("facing", directionTo(foot, head).getName());
                specs.put(foot, new BlockSpec(name, props));
            }
        }
    }

    private String nameAt(BlockPos p) {
        BlockSpec s = specs.get(p);
        return s == null ? "" : s.name();
    }

    private static Direction directionTo(BlockPos from, BlockPos to) {
        return Direction.getNearest(to.getX() - from.getX(), 0, to.getZ() - from.getZ());
    }

    // block names to the items that place them: a wall torch is a torch in the hand
    private static Map<String, Integer> itemNames(Map<String, Integer> blocks) {
        Map<String, Integer> out = new TreeMap<>();
        for (Map.Entry<String, Integer> e : blocks.entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(e.getKey());
            String item = e.getKey();
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                var asItem = BuiltInRegistries.BLOCK.get(id).asItem();
                if (asItem != net.minecraft.world.item.Items.AIR) {
                    item = BuiltInRegistries.ITEM.getKey(asItem).getPath();
                }
            }
            out.merge(item, e.getValue(), Integer::sum);
        }
        return out;
    }

    private void dryRun(int alreadyOk, Map<String, Integer> needs, Map<String, Integer> short_) {
        List<String> parts = new ArrayList<>();
        parts.add(cells.size() + " cells, " + alreadyOk + " already right");
        if (!clears.isEmpty()) {
            parts.add(clears.size() + " to clear");
        }
        parts.add(needs.isEmpty() ? "nothing to place" : "to place: " + describe(needs));
        parts.add(short_.isEmpty() ? "you carry all of it" : "missing: " + describe(short_));
        if (!leftAlone.isEmpty()) {
            parts.add(leftAlone.size() + " cells hold something else and stay as they are: " + list(leftAlone));
        }
        BlockPos refusedCell = footprints.firstRefused(cells.keySet());
        if (refusedCell != null) {
            parts.add("the server already refused your blocks on the land of " + Fmt.pos(refusedCell)
                    + " (a claim, or spawn protection): build would stop at once");
        }
        message = String.join("; ", parts) + ".";
        state = State.FINISHED;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null) {
            return;
        }
        switch (state) {
            case CLEARING -> clear(client);
            case LEAVING -> leave(client);
            case PLACING -> place(client);
            case SCAFFOLDING -> climb(client);
            default -> { }
        }
    }

    // --- clearing, top-down -----------------------------------------------------

    private void clear(Minecraft client) {
        if (miner != null) {
            miner.tick(client);
            if (!miner.isFinished()) {
                return;
            }
            if (!"SUCCESS".equals(miner.getResult())) {
                failed.put(clearing, "could not clear it: " + miner.message());
            }
            miner = null;
        }
        while (!clears.isEmpty()) {
            clearing = clears.remove(0);
            if (Blueprint.satisfied("air", Hands.id(client.level.getBlockState(clearing)))) {
                continue;
            }
            miner = new MineSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", clearing.getX());
            p.addProperty("y", clearing.getY());
            p.addProperty("z", clearing.getZ());
            p.addProperty("vein", false);
            p.addProperty("pickup", false);
            miner.start(p, client);
            ActionManager.updatePhase("build: clearing");
            return;
        }
        state = State.LEAVING;
    }

    // --- out of the way, before the walls go up -----------------------------------

    private void leave(Minecraft client) {
        if (leaving != null) {
            leaving.tick(client);
            if (!leaving.isFinished()) {
                return;
            }
            log.add(inside(client.player.blockPosition()) ? "could not get out of the build's way"
                    : "stepped out of the build's way to " + Fmt.pos(client.player.blockPosition()));
            leaving = null;
            state = State.PLACING;
            return;
        }
        BlockPos me = client.player.blockPosition();
        if (left || !(inside(me) || inside(me.above()))) {
            state = State.PLACING;
            return;
        }
        left = true;
        BlockPos out = nearestOutside(client, me);
        if (out == null) {
            state = State.PLACING;
            return;
        }
        leaving = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", out.getX());
        p.addProperty("y", out.getY());
        p.addProperty("z", out.getZ());
        p.addProperty("allowPillaring", false);
        p.addProperty("allowBridging", false);
        p.addProperty("allowMining", false);
        leaving.start(p, client);
        ActionManager.updatePhase("build: stepping out");
    }

    // the nearest cell just outside the build's box she can stand in
    private BlockPos nearestOutside(Minecraft client, BlockPos me) {
        com.example.beacraft.utils.WorldOracle world = new com.example.beacraft.utils.MinecraftWorldOracle(client);
        BlockPos best = null;
        for (int x = minX - 3; x <= maxX + 3; x++) {
            for (int z = minZ - 3; z <= maxZ + 3; z++) {
                for (int y = me.getY() - 3; y <= me.getY() + 3; y++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (inside(p) || inside(p.above()) || !com.example.beacraft.utils.StandingSpots.standable(p, world)) {
                        continue;
                    }
                    if (best == null || p.distSqr(me) < best.distSqr(me)) {
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    // --- placing, bottom-up -----------------------------------------------------

    private void place(Minecraft client) {
        if (placer != null) {
            placer.tick(client);
            if (!placer.isFinished()) {
                return;
            }
            settle(placer);
            placer = null;
            if (landRefused != null) {
                fail("FAILURE_PROTECTED_LAND", "the server took back the first block at " + Fmt.pos(landRefused)
                        + ": this land is protected (someone's claim, or spawn protection) "
                        + "and nothing was built. Build somewhere else.");
                return;
            }
        }
        BlockPos next = next(client);
        if (next == null) {
            if (!retry.isEmpty() && pass < PASSES) {
                pass++;
                todo.addAll(retry);
                retry.clear();
                log.add("second pass over " + todo.size() + " cells that failed");
                return;
            }
            if (startScaffold(client)) {
                return;
            }
            conclude(client);
            return;
        }
        todo.remove(next);
        if (footprints.refused(next)) {
            failed.put(next, "on land where the server refuses your blocks");
            return;
        }
        BlockSpec spec = specs.get(next);
        if (exhausted.contains(spec.name())) {
            missing.merge(spec.name(), 1, Integer::sum);
            return;
        }
        Placer.Options options = new Placer.Options();
        // never in a cell meant to hold a block, and inside the build only when nowhere else reaches:
        // standing in the middle of a house, the walls and the roof went up around her
        options.keepOut = this::solidCell;
        options.avoid = this::inside;
        options.alsoFree = companionsOf(next);
        placer = new Placer(next, spec, options);
        placer.start(new JsonObject(), client);
        ActionManager.updatePhase("build: placing");
    }

    private List<BlockPos> companionsOf(BlockPos cell) {
        List<BlockPos> out = new ArrayList<>();
        companionOf.forEach((half, main) -> {
            if (main.equals(cell)) {
                out.add(half);
            }
        });
        return out;
    }

    /** The lowest level first; within it, a cell something already holds up, nearest to the last one. */
    private BlockPos next(Minecraft client) {
        while (true) {
            Blueprint.Next next = Blueprint.next(todo, c -> supported(client, c), last);
            if (next == null) {
                return null;
            }
            if (next.cell() != null) {
                return next.cell();
            }
            for (BlockPos c : next.stranded()) {
                // hanging off a cell there was no material for: short of blocks, not of support
                if (exhausted.contains(specs.get(c).name())) {
                    missing.merge(specs.get(c).name(), 1, Integer::sum);
                } else {
                    noSupport.add(c);
                }
                todo.remove(c);
            }
        }
    }

    private boolean supported(Minecraft client, BlockPos c) {
        for (Direction d : Direction.values()) {
            BlockPos n = c.relative(d);
            BlockState s = client.level.getBlockState(n);
            if (!s.canBeReplaced() && !s.getCollisionShape(client.level, n).isEmpty()) {
                return true;
            }
        }
        return com.example.beacraft.BeaCraftConfig.current().allowAirPlace();
    }

    private void settle(Placer p) {
        attempted++;
        BlockSpec spec = specs.get(p.pos());
        switch (p.getResult()) {
            case "SUCCESS" -> {
                done++;
                last = p.pos();
                if (!p.exact()) {
                    wrongState.add(p.message());
                }
            }
            case "FAILURE_NO_ITEM" -> {
                exhausted.add(spec.name());
                missing.merge(spec.name(), 1, Integer::sum);
            }
            case "FAILURE_NOT_PLACED" -> {
                failed.put(p.pos(), p.message());
                if (p.refusedByServer() && done == 0) {
                    // the very first block taken back: the land is not hers to build on, and every
                    // other block would go the same way. Better told now than after the whole build
                    landRefused = p.pos();
                } else if (pass < PASSES) {
                    retry.add(p.pos());
                }
            }
            case "FAILURE_OUT_OF_REACH", "FAILURE_NO_SUPPORT", "FAILURE_BODY_IN_THE_WAY" -> {
                failed.put(p.pos(), p.message());
                if (pass < PASSES) {
                    retry.add(p.pos());
                }
                if (p.getResult().equals("FAILURE_OUT_OF_REACH")) {
                    outOfReach.add(p.pos());
                }
            }
            default -> failed.put(p.pos(), p.getResult() + ": " + p.message());
        }
        if (p.getResult().equals("SUCCESS")) {
            outOfReach.remove(p.pos());
            noSupport.remove(p.pos());
            if (pass > 1) {
                failed.remove(p.pos());
            }
        }
        if (attempted % PROGRESS_EVERY == 0) {
            progress();
        }
    }

    private void progress() {
        JsonObject json = new JsonObject();
        json.addProperty("type", "progress");
        json.addProperty("id", ActionManager.getCurrentRequestId());
        json.addProperty("action", "build");
        json.addProperty("done", done);
        json.addProperty("total", done + todo.size() + retry.size());
        json.addProperty("message", "building: " + done + " placed, " + (todo.size() + retry.size()) + " to go"
                + (missing.isEmpty() ? "" : "; out of " + String.join(", ", missing.keySet())));
        ActionManager.broadcast(json);
    }

    // --- up a pillar, for what the ground does not reach ----------------------

    private boolean startScaffold(Minecraft client) {
        com.example.beacraft.utils.WorldOracle world = new com.example.beacraft.utils.MinecraftWorldOracle(client);
        BlockPos me = client.player.blockPosition();
        while (scaffolds < MAX_SCAFFOLDS) {
            BlockPos cell = outOfReach.stream()
                    .filter(c -> !scaffoldTried.contains(c)
                            && !Blueprint.satisfied(specs.get(c).name(), Hands.id(client.level.getBlockState(c))))
                    .min(Comparator.comparingInt((BlockPos c) -> c.getY()).thenComparingInt(c -> Blueprint.manhattan(c, me))
                            .thenComparingLong(BlockPos::asLong))
                    .orElse(null);
            if (cell == null) {
                return false;
            }
            scaffoldTried.add(cell);
            com.example.beacraft.utils.StandingSpots.Scaffold s = com.example.beacraft.utils.StandingSpots.scaffold(cell,
                    world, cells::containsKey, this::inside, me, MAX_SCAFFOLD_HEIGHT);
            if (s == null) {
                log.add("nowhere beside " + Fmt.pos(cell) + " to pillar up from");
                continue;
            }
            String block = scaffoldBlock(client, s.height());
            if (block == null) {
                log.add("not enough spare blocks to pillar " + s.height() + " up to " + Fmt.pos(cell));
                return false;
            }
            scaffolds++;
            scaffold = s;
            scaffoldBlock = block;
            log.add("pillaring " + s.height() + " up with " + block + " at " + Fmt.pos(s.base()) + " to reach "
                    + Fmt.pos(cell));
            climbWalk = new MoveSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", s.base().getX());
            p.addProperty("y", s.base().getY());
            p.addProperty("z", s.base().getZ());
            p.addProperty("allowPillaring", false);
            p.addProperty("allowBridging", false);
            p.addProperty("allowMining", false);
            climbWalk.start(p, client);
            climb = Climb.WALK;
            state = State.SCAFFOLDING;
            ActionManager.updatePhase("build: pillaring up");
            return true;
        }
        return false;
    }

    /**
     * A full block she carries more of than the cells left will take: the
     * pillar comes back to her as she digs it down, but not before those cells
     * are placed.
     */
    private String scaffoldBlock(Minecraft client, int height) {
        Map<String, Integer> needs = new TreeMap<>();
        for (BlockPos c : outOfReach) {
            needs.merge(specs.get(c).name(), 1, Integer::sum);
        }
        needs = itemNames(needs);
        String best = null;
        int spare = 0;
        for (Map.Entry<String, Integer> e : Inventories.counts(client.player.getInventory()).entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(e.getKey());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)
                    || !(BuiltInRegistries.ITEM.get(id) instanceof net.minecraft.world.item.BlockItem bi)
                    || !bi.getBlock().defaultBlockState().canOcclude()
                    || bi.getBlock() instanceof net.minecraft.world.level.block.FallingBlock) {
                continue;
            }
            int free = e.getValue() - needs.getOrDefault(id.getPath(), 0);
            if (free >= height && free > spare) {
                best = id.getPath();
                spare = free;
            }
        }
        return best;
    }

    private void climb(Minecraft client) {
        switch (climb) {
            case WALK -> {
                climbWalk.tick(client);
                if (!climbWalk.isFinished()) {
                    return;
                }
                climbWalk = null;
                if (!client.player.blockPosition().equals(scaffold.base())) {
                    log.add("could not get to " + Fmt.pos(scaffold.base()) + " to pillar up");
                    state = State.PLACING;
                    return;
                }
                pillar = new PillarSkill();
                JsonObject p = new JsonObject();
                p.addProperty("height", scaffold.height());
                p.addProperty("block", scaffoldBlock);
                pillar.start(p, client);
                climb = Climb.UP;
            }
            case UP -> {
                pillar.tick(client);
                if (!pillar.isFinished()) {
                    return;
                }
                if (!"SUCCESS".equals(pillar.getResult())) {
                    log.add("the pillar stopped short: " + pillar.message());
                }
                pillar = null;
                fromTop.clear();
                BlockPos feet = client.player.blockPosition();
                // every cell still to do that the top reaches: the rows above the one it was built for
                // had nothing to rest on until that one was placed
                specs.keySet().stream()
                        .filter(c -> solidCell(c) && !companionOf.containsKey(c)
                                && com.example.beacraft.utils.StandingSpots.reachesBox(feet, c,
                                        com.example.beacraft.utils.StandingSpots.BOX_REACH))
                        .sorted(Comparator.comparingInt((BlockPos c) -> c.getY()).thenComparingLong(BlockPos::asLong))
                        .forEach(fromTop::add);
                climb = Climb.PLACE;
                ActionManager.updatePhase("build: placing from a pillar");
            }
            case PLACE -> {
                if (placer != null) {
                    placer.tick(client);
                    if (!placer.isFinished()) {
                        return;
                    }
                    settle(placer);
                    placer = null;
                }
                BlockPos c = fromTop.poll();
                while (c != null && (Blueprint.satisfied(specs.get(c).name(), Hands.id(client.level.getBlockState(c)))
                        || !supported(client, c) || exhausted.contains(specs.get(c).name()))) {
                    c = fromTop.poll();
                }
                if (c != null) {
                    Placer.Options options = new Placer.Options();
                    options.keepOut = this::solidCell;
                    options.alsoFree = companionsOf(c);
                    options.stayPut = true;
                    placer = new Placer(c, specs.get(c), options);
                    placer.start(new JsonObject(), client);
                    return;
                }
                int depth = client.player.blockPosition().getY() - scaffold.base().getY();
                if (depth <= 0) {
                    state = State.PLACING;
                    return;
                }
                descend = new MineDownSkill();
                JsonObject p = new JsonObject();
                p.addProperty("depth", depth);
                descend.start(p, client);
                climb = Climb.DOWN;
                ActionManager.updatePhase("build: digging the pillar down");
            }
            case DOWN -> {
                descend.tick(client);
                if (!descend.isFinished()) {
                    return;
                }
                log.add("SUCCESS".equals(descend.getResult()) ? "dug the pillar at " + Fmt.pos(scaffold.base())
                        + " back down" : "could not dig the pillar back down (" + descend.getResult() + ")");
                descend = null;
                // what had nothing to rest on may have something now: one more try, from the ground or a pillar
                todo.addAll(noSupport);
                noSupport.clear();
                state = State.PLACING;
            }
        }
    }

    // --- the answer -------------------------------------------------------------

    private void conclude(Minecraft client) {
        int right = 0;
        List<BlockPos> wrong = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockSpec> e : specs.entrySet()) {
            if (Blueprint.satisfied(e.getValue().name(), Hands.id(client.level.getBlockState(e.getKey())))) {
                right++;
            } else {
                wrong.add(e.getKey());
            }
        }
        List<String> parts = new ArrayList<>();
        parts.add("built " + right + "/" + cells.size() + " cells of the build");
        if (!missing.isEmpty()) {
            parts.add("missing " + describe(missing));
        }
        if (!noSupport.isEmpty()) {
            parts.add(noSupport.size() + " cells had nothing to rest on: " + positions(noSupport));
        }
        List<String> reasons = new ArrayList<>();
        failed.forEach((p, why) -> reasons.add(Fmt.pos(p) + " " + why));
        if (!reasons.isEmpty()) {
            parts.add(reasons.size() + " failed: " + list(reasons));
        }
        if (!leftAlone.isEmpty()) {
            parts.add(leftAlone.size() + " left as they were: " + list(leftAlone));
        }
        if (!wrongState.isEmpty()) {
            parts.add(wrongState.size() + " placed but not as asked: " + list(wrongState));
        }
        message = String.join("; ", parts) + ".";
        result = right == cells.size() ? "SUCCESS" : done == 0 && right == 0 ? "FAILURE_NOTHING_BUILT"
                : "FAILURE_INCOMPLETE";
        for (BlockPos p : wrong.subList(0, Math.min(wrong.size(), 8))) {
            log.add("still wrong: " + Fmt.pos(p) + " holds " + Hands.id(client.level.getBlockState(p)) + ", wanted "
                    + specs.get(p));
        }
        state = State.FINISHED;
        LOGGER.info("build: " + message);
    }

    private static String describe(Map<String, Integer> items) {
        List<String> out = new ArrayList<>();
        items.forEach((k, v) -> out.add(v + " " + k));
        return String.join(", ", out);
    }

    private static String positions(List<BlockPos> list) {
        List<String> out = new ArrayList<>();
        for (BlockPos p : list) {
            out.add(Fmt.pos(p));
        }
        return list(out);
    }

    private static String list(List<String> items) {
        String head = String.join(", ", items.subList(0, Math.min(LISTED, items.size())));
        return items.size() > LISTED ? head + " and " + (items.size() - LISTED) + " more" : head;
    }

    private void fail(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("build: " + why);
    }

    @Override
    public void stop(Minecraft client) {
        if (miner != null) {
            miner.stop(client);
            miner = null;
        }
        if (leaving != null) {
            leaving.stop(client);
            leaving = null;
        }
        if (placer != null) {
            placer.stop(client);
            placer = null;
        }
        if (climbWalk != null) {
            climbWalk.stop(client);
            climbWalk = null;
        }
        if (pillar != null) {
            pillar.stop(client);
            pillar = null;
        }
        if (descend != null) {
            descend.stop(client);
            descend = null;
        }
        if (state != State.FINISHED) {
            message = "stopped after placing " + done + " cells"
                    + (state == State.SCAFFOLDING ? ", up a pillar at " + Fmt.pos(scaffold.base()) : "") + ".";
            state = State.FINISHED;
        }
    }

    @Override
    public boolean holdsHead() {
        return placer != null && placer.holdsHead() || miner != null && miner.holdsHead();
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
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
    public List<String> log() {
        return log;
    }

    @Override
    public String describeProgress() {
        String now = placer != null ? "; " + placer.describeProgress()
                : clearing != null && miner != null ? "; clearing " + Fmt.pos(clearing) : "";
        // what the watchdog says when the time runs out: the same build again carries on
        return "building, " + done + " placed and " + (todo.size() + retry.size()) + " to go" + now
                + "; send the same build again to carry on (what is already right is skipped)";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("cells", cells.size());
        json.addProperty("placed", done);
        JsonObject miss = new JsonObject();
        missing.forEach(miss::addProperty);
        json.add("missing", miss);
        JsonArray floating = new JsonArray();
        noSupport.forEach(p -> floating.add(Fmt.pos(p)));
        json.add("no_support", floating);
        JsonObject fails = new JsonObject();
        failed.forEach((p, why) -> fails.addProperty(Fmt.pos(p), why));
        json.add("failed", fails);
        return json;
    }
}
