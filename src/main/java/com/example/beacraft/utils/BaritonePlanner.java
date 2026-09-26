package com.example.beacraft.utils;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.BetterBlockPos;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Baritone as a planner and nothing else.
 *
 * <p>It is asked for a route with {@code SET_GOAL_AND_PAUSE}, which makes it
 * work out a path and then stop rather than start walking. The path is read
 * back and handed to BeaCraft's own skills, so the movement, the rotations and
 * the way Bea looks around stay ours — Baritone never touches the controls, and
 * its on-screen lines are off unless the debug flag asks for them.
 *
 * <p>This class is only ever loaded when the Baritone mod is actually present.
 */
public final class BaritonePlanner implements PathPlanner {

    /** Who moves the player once a route exists. */
    public enum Mode {
        /**
         * Baritone works the route out and stops; BeaCraft's own skills walk it.
         * Everything Bea does on the way is ours, but only the moves those skills
         * know how to make are allowed — no parkour.
         */
        PLAN,
        /**
         * Baritone works it out and walks it, parkour and all. Its own look-noise
         * is off and {@code freeLook} is on, so it never forces the rotations:
         * Bea's head still moves the way Bea's head moves.
         */
        FULL
    }


    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-baritone");

    /** Above Baritone's own processes, so ours decides while we are planning. */
    private static final double PRIORITY = 100.0;

    /** A plan that has not arrived in this many ticks is not coming. */
    private static final int PATIENCE_TICKS = 200;

    private final IBaritone baritone;
    private final Mode mode;
    private final boolean debugRendering;
    // Baritone's settings are global and a person may use it by hand on this client: ours only
    // hold while one of our routes is being planned or walked, then each goes back to what it was
    private final java.util.Map<Settings.Setting<?>, Object> saved = new java.util.LinkedHashMap<>();

    private Goal goal;
    private PathResult finished;
    private boolean calculationFailed;
    private int waited;

    public BaritonePlanner(Mode mode, boolean debugRendering) {
        this.mode = mode;
        this.debugRendering = debugRendering;
        this.baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        baritone.getPathingControlManager().registerProcess(new PlanOnlyProcess());
    }

    /**
     * Two groups. The renderers are off because this is a bot, not a tutorial;
     * the movement types are off because BeaCraft's skills cannot perform them,
     * and a path that assumes a parkour jump is a path that walks Bea off a ledge.
     */
    private void configure(Settings settings, PathOptions options) {
        set(settings.renderPath, debugRendering);
        set(settings.renderPathAsLine, debugRendering);
        set(settings.renderGoal, debugRendering);
        set(settings.renderGoalAnimated, debugRendering);
        set(settings.renderSelectionBoxes, debugRendering);
        set(settings.renderSelection, debugRendering);
        set(settings.chatDebug, false);

        // the clever moves are only safe when Baritone is the one performing them
        boolean itWalks = mode == Mode.FULL;
        set(settings.allowParkour, itWalks);
        set(settings.allowParkourAscend, itWalks);
        set(settings.allowParkourPlace, itWalks);
        set(settings.allowDiagonalAscend, itWalks);
        set(settings.allowDiagonalDescend, itWalks);

        // its own look-noise would fight the one that makes Bea look human
        set(settings.randomLooking, 0.0d);
        set(settings.randomLooking113, 0.0d);
        set(settings.freeLook, true);

        set(settings.allowBreak, options.allowMining());
        set(settings.allowPlace, options.allowBridging() || options.allowPillaring());
        // the same blocks her own paths never break: doors, chests, beds, glass...
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            set(settings.blocksToDisallowBreaking, new ArrayList<>(MinecraftWorldOracle.protectedSet(client.level)));
        }
    }

    private <T> void set(Settings.Setting<T> setting, T value) {
        saved.putIfAbsent(setting, setting.value);
        setting.value = value;
    }

    @SuppressWarnings("unchecked")
    private void restore() {
        saved.forEach((setting, value) -> ((Settings.Setting<Object>) setting).value = value);
        saved.clear();
    }

    @Override
    public String name() {
        return "baritone";
    }

    @Override
    public void request(BlockPos from, BlockPos to, PathOptions options) {
        request(from, to, 0.0, options);
    }

    @Override
    public void request(BlockPos from, BlockPos to, double range, PathOptions options) {
        configure(BaritoneAPI.getSettings(), options);

        this.finished = null;
        this.calculationFailed = false;
        this.waited = 0;
        // GoalNear keeps range * range, read from its bytecode
        this.goal = range >= 1.0 ? new GoalNear(to, (int) Math.floor(range)) : new GoalBlock(to);
    }

    @Override
    public boolean walksByItself() {
        return mode == Mode.FULL;
    }

    @Override
    public boolean stillWalking() {
        return baritone.getPathingBehavior().isPathing();
    }

    @Override
    public PathResult poll() {
        if (finished != null) {
            PathResult result = finished;
            finished = null;
            goal = null;
            return result;
        }
        if (goal == null) {
            return null;
        }

        if (calculationFailed) {
            cancel();
            return new PathResult(PathResult.Status.FAILED, List.of(), 0);
        }

        IPath path = baritone.getPathingBehavior().getPath().orElse(null);
        if (path != null && !path.positions().isEmpty()) {
            PathResult translated = translate(path, goal);
            if (mode == Mode.PLAN) {
                // we have what we came for; Baritone goes back to standing still
                goal = null;
                baritone.getPathingBehavior().cancelEverything();
            }
            return translated;
        }

        if (++waited > PATIENCE_TICKS) {
            LOGGER.warn("Baritone did not produce a path in {} ticks, giving up", PATIENCE_TICKS);
            cancel();
            return new PathResult(PathResult.Status.FAILED, List.of(), 0);
        }
        return null;
    }

    @Override
    public void cancel() {
        goal = null;
        finished = null;
        baritone.getPathingBehavior().cancelEverything();
        restore();
    }

    /**
     * Baritone hands back the squares to stand on; the skills need to know what
     * to do between them, which is read off the shape of each step.
     */
    private static PathResult translate(IPath path, Goal goal) {
        List<BetterBlockPos> positions = path.positions();
        List<PathNode> nodes = new ArrayList<>(positions.size());
        PathNode previous = null;
        WorldOracle world = new MinecraftWorldOracle(Minecraft.getInstance());

        for (int i = 1; i < positions.size(); i++) {
            BlockPos from = positions.get(i - 1);
            BlockPos to = positions.get(i);
            PathNode node = new PathNode(to, actionBetween(from, to, world), previous,
                    previous == null ? 1 : previous.gCost + 1, 0);
            nodes.add(node);
            previous = node;
        }

        // Baritone plans in segments: only a path that ends in the goal is the whole way
        boolean whole = goal != null && goal.isInGoal(path.getDest());
        return new PathResult(whole ? PathResult.Status.COMPLETE : PathResult.Status.PARTIAL, nodes,
                path.getNumNodesConsidered());
    }

    /** What BeaCraft's walker has to do to get from one square to the next, read off the world. */
    private static PathNode.ActionType actionBetween(BlockPos from, BlockPos to, WorldOracle world) {
        int dy = to.getY() - from.getY();
        boolean sameColumn = from.getX() == to.getX() && from.getZ() == to.getZ();

        if (dy > 0) {
            return sameColumn ? PathNode.ActionType.PILLAR : PathNode.ActionType.JUMP;
        }
        if (dy < 0) {
            return sameColumn ? PathNode.ActionType.MINE_DOWN : PathNode.ActionType.FALL;
        }
        if (world.isOpenable(to) || world.isOpenable(to.above())) {
            return PathNode.ActionType.OPEN;
        }
        // Baritone breaks what is in the way of a step; the walker has to be told
        if (!world.isPassable(to) || !world.isPassable(to.above())) {
            return PathNode.ActionType.MINE;
        }
        return PathNode.ActionType.WALK;
    }

    /**
     * The whole trick: this process claims control while a plan is wanted and
     * tells Baritone to work the route out and then stand still.
     */
    private final class PlanOnlyProcess implements IBaritoneProcess {

        @Override
        public boolean isActive() {
            return goal != null;
        }

        @Override
        public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
            if (calcFailed) {
                calculationFailed = true;
                return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
            }
            return new PathingCommand(goal, mode == Mode.FULL
                    ? PathingCommandType.SET_GOAL_AND_PATH
                    : PathingCommandType.SET_GOAL_AND_PAUSE);
        }

        @Override
        public boolean isTemporary() {
            return false;
        }

        @Override
        public void onLostControl() {
            // nothing of ours is running: we never took the controls in the first place
        }

        @Override
        public String displayName0() {
            return "BeaCraft (planning only)";
        }

        @Override
        public double priority() {
            return PRIORITY;
        }
    }
}
