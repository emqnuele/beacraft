package com.example.beacraft;

import com.example.beacraft.skills.Skill;
import com.example.beacraft.utils.Budgets;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Who has the body, and every answer that follows from that.
 *
 * <p>One skill has the body at a time: a request from the agent, or a reflex.
 * Next to it run the side tasks, which only read, speak or turn the head. Every
 * request is answered exactly once, with its id: when it finishes, when
 * something takes the body away, when the watchdog gives up on it, and when it
 * throws. A skill that throws used to take the whole game down with it, and
 * the stream with the game.
 *
 * <p>Nothing here needs a running game: the client comes from a supplier and
 * the skills are handed in, so the rules are tested with fake skills.
 */
public final class ActionRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-action");

    // a glance while the body is busy: long enough to be seen, short enough not to steer the walk
    static final int GLANCE_TICKS = 20;
    // a glance waits this long for a placing or aiming skill to let go of the head
    static final int HEAD_WAIT_TICKS = 100;

    private static final class SideTask {
        final String action;
        final String id;
        final Skill skill;
        int ticks = 0;
        int waited = 0;

        SideTask(String action, String id, Skill skill) {
            this.action = action;
            this.id = id;
            this.skill = skill;
        }
    }

    private final Consumer<JsonObject> wire;
    private final Supplier<Minecraft> client;
    // why the body takes no request right now (she is dead), or null
    private final Supplier<String> refusal;

    private Skill skill;
    private String action = "idle";
    // the agent's request id, echoed on every answer; null while a reflex has the body
    private String requestId;
    // a request already answered that goes on by itself (following someone)
    private String ongoingId;
    private String reflex;
    // a reflex no request may cut short: landing a fall
    private boolean critical;
    // what a compound skill is doing right now; the stuck watchdog reads it
    private String phase;
    private int ticksRunning;
    private final List<SideTask> sideTasks = new ArrayList<>();

    public ActionRunner(Consumer<JsonObject> wire, Supplier<Minecraft> client, Supplier<String> refusal) {
        this.wire = wire;
        this.client = client;
        this.refusal = refusal;
    }

    // --- what the body is doing ---------------------------------------------------

    public Skill skill() {
        return skill;
    }

    public String action() {
        return action;
    }

    public String phase() {
        return phase != null ? phase : action;
    }

    public void updatePhase(String phase) {
        this.phase = phase;
    }

    /** The request being worked on, or null while a reflex has the body or nothing does. */
    public String requestId() {
        return requestId;
    }

    public String reflex() {
        return reflex;
    }

    public boolean busy() {
        return skill != null;
    }

    /** Is the body doing something the agent asked for (not a reflex, not idle)? */
    public boolean onRequest() {
        return skill != null && reflex == null;
    }

    /** A reflex that nothing but death takes the body from. */
    public boolean holdsCritically() {
        return skill != null && critical;
    }

    public boolean idle() {
        return skill == null && sideTasks.isEmpty();
    }

    // --- taking requests ------------------------------------------------------------

    /** A request for the body: whatever had it is told it was replaced, unless it may not be. */
    public void request(String name, String id, Skill next, JsonObject params) {
        String refused = refusal.get();
        if (refused != null) {
            answer(name, id, "FAILURE_DEAD", refused, null);
            return;
        }
        if (holdsCritically()) {
            answer(name, id, "FAILURE_BUSY", "the body is busy with " + reflex + " and cannot take "
                    + name + " for a moment; ask again once it is done", null);
            return;
        }
        interrupt("replaced by " + name);
        take(next, name, id, null, false);
        if (!start(next, params)) {
            return;
        }
        if (skill == next && !next.isFinished() && next.answersAtStart()) {
            // it goes on for as long as it is wanted: the answer is that it started
            answer(name, id, safely(next::getResult), safely(next::message), feedbackOf(next));
            requestId = null;
            ongoingId = id;
        }
    }

    /** A side task: runs next to the body's current skill and never stops it. */
    public void side(String name, String id, Skill task, JsonObject params) {
        try {
            task.start(params, client.get());
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            LOGGER.error("Side task " + name + " failed to start", e);
            stopQuietly(task, name);
            answer(name, id, "FAILURE_EXCEPTION", "the mod failed to run " + name + ": " + e, null);
            return;
        }
        SideTask t = new SideTask(name, id, task);
        if (task.isFinished()) {
            finishSide(t);
            return;
        }
        sideTasks.add(t);
    }

    public void answer(String name, String id, String result, String message, JsonObject details) {
        wire.accept(Protocol.finished(name, id, result, message, List.of(), details, null));
    }

    // --- reflexes -------------------------------------------------------------------

    /**
     * The body acting on its own: eating, defending itself, landing a fall.
     *
     * <p>Whatever request had the body is interrupted and told why; the side
     * tasks go on (a scan or a chat line does not stop because she eats). The
     * reflex itself is announced as an event, never as an answer to anything.
     *
     * @param critical no request may take the body until it is over
     * @return false when a critical reflex already has the body
     */
    public boolean startReflex(String name, Skill next, JsonObject params, String why, String what,
            boolean critical) {
        if (holdsCritically()) {
            return false;
        }
        String interrupted = requestId;
        interrupt(why);
        LOGGER.info("Reflex " + name + ": " + what);
        take(next, "reflex_" + name, null, name, critical);
        wire.accept(Protocol.reflex(name, "started", what, interrupted));
        start(next, params);
        return true;
    }

    /** A reflex that acts in one go (no skill of its own): one event, already over. */
    public void reportReflex(String name, String what, String interruptedId) {
        wire.accept(Protocol.reflex(name, "finished", what, interruptedId));
    }

    // --- taking the body away ---------------------------------------------------------

    /**
     * Take the body off whatever it is doing, and tell whoever asked for it why.
     *
     * @return the request id that was interrupted, or null when none was
     */
    public String interrupt(String reason) {
        if (skill == null) {
            return null;
        }
        Skill was = skill;
        String name = action;
        String id = requestId;
        String ongoing = ongoingId;
        String ref = reflex;
        release();
        stopQuietly(was, name);
        if (id != null) {
            // silence here is a caller that waits out its whole timeout, or gets someone else's answer
            wire.accept(Protocol.finished(name, id, "INTERRUPTED", "interrupted (" + reason + ")", logOf(was),
                    feedbackOf(was), reason));
        } else if (ongoing != null) {
            wire.accept(Protocol.activity(name, ongoing, "INTERRUPTED", "stopped " + name.replace('_', ' ')
                    + " (" + reason + ")"));
        } else if (ref != null) {
            wire.accept(Protocol.reflex(ref, "finished", ref + " cut short: " + reason, null));
        }
        return id;
    }

    /**
     * {@link #interrupt} plus every glance and word still in flight: for the
     * moments that need the whole body (death, a stop, a lost connection).
     *
     * @return the name of the main action that was stopped, or null
     */
    public String interruptAll(String reason) {
        String stopped = skill != null ? action : null;
        interrupt(reason);
        List<SideTask> tasks = new ArrayList<>(sideTasks);
        sideTasks.clear();
        for (SideTask task : tasks) {
            stopQuietly(task.skill, task.action);
            wire.accept(Protocol.finished(task.action, task.id, "INTERRUPTED", "interrupted (" + reason + ")",
                    logOf(task.skill), feedbackOf(task.skill), reason));
        }
        return stopped;
    }

    /**
     * The agent asked the body to stop: everything stops, except a fall being
     * landed, which would kill her.
     *
     * @return what the answer says was stopped
     */
    public String stopByRequest() {
        if (holdsCritically()) {
            List<SideTask> tasks = new ArrayList<>(sideTasks);
            sideTasks.clear();
            for (SideTask task : tasks) {
                stopQuietly(task.skill, task.action);
                wire.accept(Protocol.finished(task.action, task.id, "INTERRUPTED", "interrupted (stopped by request)",
                        logOf(task.skill), feedbackOf(task.skill), "stopped by request"));
            }
            return "everything but " + reflex + ", which finishes first";
        }
        return interruptAll("stopped by request");
    }

    // --- every tick -------------------------------------------------------------------

    public void tick() {
        if (skill != null) {
            Skill running = skill;
            try {
                running.tick(client.get());
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                crashed(running, e);
            }
            if (running == skill && !running.isFinished() && overBudget()) {
                expire();
            }
            // the tick itself may have handed the body to someone else
            if (running == skill && running.isFinished()) {
                finishMain();
            }
        }
        tickSide();
    }

    private void finishMain() {
        Skill done = skill;
        String name = action;
        String id = requestId;
        String ongoing = ongoingId;
        String ref = reflex;
        release();
        stopQuietly(done, name);
        String result = safely(done::getResult);
        LOGGER.info("Skill " + done.getClass().getSimpleName() + " finished. Result: " + result);
        if (id != null) {
            wire.accept(Protocol.finished(name, id, result, safely(done::message), logOf(done), feedbackOf(done), null));
        } else if (ongoing != null) {
            wire.accept(Protocol.activity(name, ongoing, result, safely(done::message)));
        } else if (ref != null) {
            String how = safely(done::message);
            wire.accept(Protocol.reflex(ref, "finished", (how.isBlank() ? ref : how) + " (" + result + ")", null));
        }
    }

    // the skill threw: it answers for it, and the body is free again
    private void crashed(Skill running, Throwable e) {
        String name = action;
        String id = requestId;
        String ongoing = ongoingId;
        String ref = reflex;
        LOGGER.error("Skill " + running.getClass().getSimpleName() + " (" + name + ") threw", e);
        release();
        stopQuietly(running, name);
        String why = "the mod failed while doing " + name + ": " + e;
        if (id != null) {
            wire.accept(Protocol.finished(name, id, "FAILURE_EXCEPTION", why, logOf(running), null, null));
        } else if (ongoing != null) {
            wire.accept(Protocol.activity(name, ongoing, "FAILURE_EXCEPTION", why));
        } else if (ref != null) {
            wire.accept(Protocol.reflex(ref, "finished", ref + " failed: " + e, null));
        }
    }

    private boolean overBudget() {
        int budget = Budgets.ticks(action);
        return budget > 0 && ++ticksRunning > budget;
    }

    /**
     * The action ran past its budget: stop it and say what it was doing. The
     * agent's own wait is longer, so this answer always reaches it.
     */
    private void expire() {
        Skill running = skill;
        String name = action;
        String id = requestId;
        String ongoing = ongoingId;
        String ref = reflex;
        int seconds = Budgets.seconds(name);
        release();
        stopQuietly(running, name);
        String progress = safely(running::describeProgress);
        String doing = progress.isBlank() ? safely(running::message) : progress;
        String why = "gave up after " + seconds + " s" + (doing.isBlank() ? "" : ": " + doing);
        LOGGER.warn(name + " " + why);
        if (id != null) {
            wire.accept(Protocol.finished(name, id, "FAILURE_TIMEOUT", why, logOf(running), feedbackOf(running), null));
        } else if (ongoing != null) {
            wire.accept(Protocol.activity(name, ongoing, "FAILURE_TIMEOUT", why));
        } else if (ref != null) {
            wire.accept(Protocol.reflex(ref, "finished", ref + " " + why, null));
        }
    }

    private void tickSide() {
        // a copy: a side task may stop the others (a death) or add one while it ticks
        for (SideTask task : new ArrayList<>(sideTasks)) {
            if (!sideTasks.contains(task)) {
                continue;
            }
            boolean glance = task.action.equals("look_at");
            if (glance && skill != null && holdsHead(skill)) {
                // a placing or mining skill is aiming: turning the head now puts the block the wrong way
                if (++task.waited > HEAD_WAIT_TICKS) {
                    sideTasks.remove(task);
                    stopQuietly(task.skill, task.action);
                    wire.accept(Protocol.finished(task.action, task.id, "FAILURE_BUSY",
                            "the head stayed busy (" + phase() + "); look again when the body is done", List.of(),
                            null, null));
                }
                continue;
            }
            try {
                task.skill.tick(client.get());
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                LOGGER.error("Side task " + task.action + " threw", e);
                sideTasks.remove(task);
                stopQuietly(task.skill, task.action);
                wire.accept(Protocol.finished(task.action, task.id, "FAILURE_EXCEPTION",
                        "the mod failed while doing " + task.action + ": " + e, List.of(), null, null));
                continue;
            }
            if (!sideTasks.contains(task)) {
                continue; // it stopped everything itself, and was answered for it
            }
            task.ticks++;
            // only a glance is cut short: it turns the head, and the head steers the walk
            if (task.skill.isFinished() || (glance && skill != null && task.ticks >= GLANCE_TICKS)) {
                sideTasks.remove(task);
                finishSide(task);
            }
        }
    }

    private boolean holdsHead(Skill s) {
        try {
            return s.holdsHead();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void finishSide(SideTask task) {
        Skill s = task.skill;
        stopQuietly(s, task.action);
        wire.accept(Protocol.finished(task.action, task.id, safely(s::getResult), safely(s::message), logOf(s),
                feedbackOf(s), null));
    }

    // --- bookkeeping --------------------------------------------------------------------

    private void take(Skill next, String name, String id, String ref, boolean crit) {
        skill = next;
        action = name;
        requestId = id;
        ongoingId = null;
        reflex = ref;
        critical = crit;
        phase = null;
        ticksRunning = 0;
    }

    private void release() {
        skill = null;
        action = "idle";
        requestId = null;
        ongoingId = null;
        reflex = null;
        critical = false;
        phase = null;
        ticksRunning = 0;
    }

    // a skill that throws in start is answered like one that throws later
    private boolean start(Skill next, JsonObject params) {
        try {
            next.start(params, client.get());
            return true;
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            if (skill == next) {
                crashed(next, e);
            }
            return false;
        }
    }

    // a stop that throws must not keep the body, nor skip the answer
    private void stopQuietly(Skill s, String name) {
        try {
            s.stop(client.get());
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            LOGGER.error("Stopping " + name + " threw", e);
        }
    }

    private static List<String> logOf(Skill s) {
        try {
            List<String> log = s.log();
            return log == null ? List.of() : List.copyOf(log);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static JsonObject feedbackOf(Skill s) {
        try {
            return s.getFeedback();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String safely(Supplier<String> text) {
        try {
            String s = text.get();
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return "";
        }
    }
}
