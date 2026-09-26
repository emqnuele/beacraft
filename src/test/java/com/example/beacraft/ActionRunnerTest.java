package com.example.beacraft;

import com.example.beacraft.skills.Skill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionRunnerTest {

    /** A skill that does what the test tells it to, and remembers being stopped. */
    static final class FakeSkill implements Skill {
        int ticks;
        int finishAfter = -1;
        String result = "SUCCESS";
        String message = "done";
        boolean head;
        boolean ongoing;
        boolean stopped;
        RuntimeException throwOnStart;
        RuntimeException throwOnTick;
        RuntimeException throwOnStop;
        Consumer<FakeSkill> onTick = s -> { };
        boolean finished;

        @Override
        public void start(JsonObject params, Minecraft client) {
            if (throwOnStart != null) {
                throw throwOnStart;
            }
            if (finishAfter == 0) {
                finished = true;
            }
        }

        @Override
        public void tick(Minecraft client) {
            ticks++;
            onTick.accept(this);
            if (throwOnTick != null) {
                throw throwOnTick;
            }
            if (finishAfter > 0 && ticks >= finishAfter) {
                finished = true;
            }
        }

        @Override
        public void stop(Minecraft client) {
            stopped = true;
            if (throwOnStop != null) {
                throw throwOnStop;
            }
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
        public boolean holdsHead() {
            return head;
        }

        @Override
        public boolean answersAtStart() {
            return ongoing;
        }
    }

    private final List<JsonObject> wire = new ArrayList<>();
    private String refusal;
    private ActionRunner runner;

    @BeforeEach
    void setUp() {
        wire.clear();
        refusal = null;
        runner = new ActionRunner(wire::add, () -> null, () -> refusal);
    }

    private static FakeSkill finishingAfter(int ticks) {
        FakeSkill s = new FakeSkill();
        s.finishAfter = ticks;
        return s;
    }

    private List<JsonObject> answersFor(String id) {
        return wire.stream().filter(j -> j.has("status") && j.has("id") && id.equals(j.get("id").getAsString()))
                .toList();
    }

    private List<JsonObject> ofType(String type) {
        return wire.stream().filter(j -> j.has("type") && type.equals(j.get("type").getAsString())).toList();
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) {
            runner.tick();
        }
    }

    @Test
    @DisplayName("a request is answered once, with its id, when it finishes")
    void answeredOnce() {
        runner.request("move_to", "r1", finishingAfter(3), new JsonObject());
        tick(10);
        List<JsonObject> answers = answersFor("r1");
        assertEquals(1, answers.size());
        assertEquals("SUCCESS", answers.get(0).get("result").getAsString());
        assertEquals("done", answers.get(0).get("message").getAsString());
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a request replaced by another gets exactly one INTERRUPTED with its id")
    void replaced() {
        FakeSkill first = finishingAfter(100);
        runner.request("move_to", "r1", first, new JsonObject());
        tick(2);
        runner.request("mine_block", "r2", finishingAfter(100), new JsonObject());
        tick(200);
        List<JsonObject> answers = answersFor("r1");
        assertEquals(1, answers.size());
        assertEquals("INTERRUPTED", answers.get(0).get("result").getAsString());
        assertEquals("replaced by mine_block", answers.get(0).get("reason").getAsString());
        assertTrue(first.stopped);
        assertEquals(1, answersFor("r2").size());
    }

    @Test
    @DisplayName("side tasks go on when the body's request is replaced")
    void sideTasksSurviveReplacement() {
        runner.request("move_to", "r1", finishingAfter(100), new JsonObject());
        FakeSkill chat = finishingAfter(5);
        runner.side("chat", "c1", chat, new JsonObject());
        runner.request("mine_block", "r2", finishingAfter(100), new JsonObject());
        tick(10);
        List<JsonObject> answers = answersFor("c1");
        assertEquals(1, answers.size());
        assertEquals("SUCCESS", answers.get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("the watchdog answers FAILURE_TIMEOUT with the request's id")
    void watchdog() {
        FakeSkill stuck = new FakeSkill();
        runner.request("craft_item", "r1", stuck, new JsonObject());
        tick(30 * 20 + 1);
        List<JsonObject> answers = answersFor("r1");
        assertEquals(1, answers.size());
        assertEquals("FAILURE_TIMEOUT", answers.get(0).get("result").getAsString());
        assertTrue(answers.get(0).get("message").getAsString().startsWith("gave up after 30 s"));
        assertTrue(stuck.stopped);
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a reflex is announced as events and never answers as a request")
    void reflexIsNeverAnAnswer() {
        runner.request("move_to", "r1", finishingAfter(100), new JsonObject());
        assertTrue(runner.startReflex("eat", finishingAfter(3), new JsonObject(), "eat", "eating", false));
        tick(10);
        assertEquals(1, answersFor("r1").size());
        assertEquals("INTERRUPTED", answersFor("r1").get(0).get("result").getAsString());
        List<JsonObject> reflexes = ofType("reflex");
        assertEquals(2, reflexes.size());
        assertEquals("started", reflexes.get(0).get("event").getAsString());
        assertEquals("r1", reflexes.get(0).get("interrupted_id").getAsString());
        assertEquals("finished", reflexes.get(1).get("event").getAsString());
        assertEquals(1, wire.stream().filter(j -> j.has("status")).count());
    }

    @Test
    @DisplayName("a reflex leaves the side tasks alone")
    void reflexKeepsSideTasks() {
        FakeSkill scan = finishingAfter(5);
        runner.side("scan", "s1", scan, new JsonObject());
        runner.startReflex("eat", finishingAfter(100), new JsonObject(), "eat", "eating", false);
        tick(6);
        assertEquals("SUCCESS", answersFor("s1").get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("a death stops the side tasks too, each told with its own id")
    void deathDuringSideTask() {
        runner.request("move_to", "r1", finishingAfter(100), new JsonObject());
        runner.side("look_at", "l1", finishingAfter(100), new JsonObject());
        tick(2);
        assertEquals("move_to", runner.interruptAll("death"));
        assertEquals("INTERRUPTED", answersFor("r1").get(0).get("result").getAsString());
        assertEquals("INTERRUPTED", answersFor("l1").get(0).get("result").getAsString());
        assertEquals("death", answersFor("l1").get(0).get("reason").getAsString());
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a side task that stops everything while it ticks does not break the loop")
    void sideTaskStopsEverything() {
        FakeSkill other = finishingAfter(100);
        FakeSkill killer = new FakeSkill();
        killer.onTick = s -> runner.interruptAll("death");
        runner.side("chat", "c1", killer, new JsonObject());
        runner.side("look_at", "l1", other, new JsonObject());
        tick(3);
        assertEquals(1, answersFor("c1").size());
        assertEquals(1, answersFor("l1").size());
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a skill that throws is answered FAILURE_EXCEPTION and gives the body back")
    void throwingTick() {
        FakeSkill bad = new FakeSkill();
        bad.throwOnTick = new IllegalStateException("boom");
        runner.request("build", "r1", bad, new JsonObject());
        tick(3);
        List<JsonObject> answers = answersFor("r1");
        assertEquals(1, answers.size());
        assertEquals("FAILURE_EXCEPTION", answers.get(0).get("result").getAsString());
        assertTrue(answers.get(0).get("message").getAsString().contains("boom"));
        assertTrue(bad.stopped);
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a skill that throws when it starts, or when it is stopped, is still answered once")
    void throwingStartAndStop() {
        FakeSkill badStart = new FakeSkill();
        badStart.throwOnStart = new IllegalArgumentException("no");
        runner.request("mine_block", "r1", badStart, new JsonObject());
        assertEquals("FAILURE_EXCEPTION", answersFor("r1").get(0).get("result").getAsString());

        FakeSkill badStop = finishingAfter(100);
        badStop.throwOnStop = new IllegalStateException("stuck key");
        runner.request("move_to", "r2", badStop, new JsonObject());
        runner.request("move_to", "r3", finishingAfter(1), new JsonObject());
        tick(2);
        assertEquals(1, answersFor("r2").size());
        assertEquals("INTERRUPTED", answersFor("r2").get(0).get("result").getAsString());
        assertEquals("SUCCESS", answersFor("r3").get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("a side task that throws is answered, and the body's request goes on")
    void throwingSideTask() {
        FakeSkill walk = finishingAfter(5);
        runner.request("move_to", "r1", walk, new JsonObject());
        FakeSkill bad = new FakeSkill();
        bad.throwOnTick = new IllegalStateException("bad scan");
        runner.side("scan", "s1", bad, new JsonObject());
        tick(6);
        assertEquals("FAILURE_EXCEPTION", answersFor("s1").get(0).get("result").getAsString());
        assertEquals("SUCCESS", answersFor("r1").get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("while a fall is being landed, requests are refused, other reflexes wait, and a stop leaves it be")
    void criticalReflex() {
        FakeSkill clutch = finishingAfter(20);
        assertTrue(runner.startReflex("clutch", clutch, new JsonObject(), "clutch", "falling", true));
        runner.request("move_to", "r1", finishingAfter(1), new JsonObject());
        assertEquals("FAILURE_BUSY", answersFor("r1").get(0).get("result").getAsString());
        assertFalse(runner.startReflex("eat", finishingAfter(1), new JsonObject(), "eat", "eating", false));
        runner.stopByRequest();
        assertTrue(runner.holdsCritically());
        runner.interruptAll("death");
        assertTrue(clutch.stopped);
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("a dead body refuses requests and says why")
    void dead() {
        refusal = "you are dead and respawning";
        runner.request("move_to", "r1", finishingAfter(1), new JsonObject());
        List<JsonObject> answers = answersFor("r1");
        assertEquals("FAILURE_DEAD", answers.get(0).get("result").getAsString());
        assertTrue(runner.idle());
    }

    @Test
    @DisplayName("following is answered when it starts, and its end is an event with the same id")
    void ongoing() {
        FakeSkill follow = finishingAfter(50);
        follow.ongoing = true;
        follow.message = "following marco";
        runner.request("follow_player", "r1", follow, new JsonObject());
        assertEquals(1, answersFor("r1").size());
        assertEquals("following marco", answersFor("r1").get(0).get("message").getAsString());
        assertNull(runner.requestId());
        follow.result = "FAILURE_LOST";
        follow.message = "lost marco";
        tick(60);
        assertEquals(1, answersFor("r1").size());
        List<JsonObject> ended = ofType("activity");
        assertEquals(1, ended.size());
        assertEquals("r1", ended.get(0).get("id").getAsString());
        assertEquals("FAILURE_LOST", ended.get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("following replaced by a request ends as an event, not as a second answer")
    void ongoingReplaced() {
        FakeSkill follow = finishingAfter(500);
        follow.ongoing = true;
        runner.request("follow_player", "r1", follow, new JsonObject());
        runner.request("move_to", "r2", finishingAfter(1), new JsonObject());
        tick(2);
        assertEquals(1, answersFor("r1").size());
        assertEquals("INTERRUPTED", ofType("activity").get(0).get("result").getAsString());
        assertEquals("SUCCESS", answersFor("r2").get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("a glance waits while a placing skill aims, and gives up if the head never comes free")
    void headLock() {
        FakeSkill placer = finishingAfter(1000);
        placer.head = true;
        runner.request("build", "r1", placer, new JsonObject());
        FakeSkill look = finishingAfter(3);
        runner.side("look_at", "l1", look, new JsonObject());
        tick(10);
        assertEquals(0, look.ticks);
        placer.head = false;
        tick(5);
        assertEquals("SUCCESS", answersFor("l1").get(0).get("result").getAsString());

        placer.head = true;
        FakeSkill late = finishingAfter(3);
        runner.side("look_at", "l2", late, new JsonObject());
        tick(ActionRunner.HEAD_WAIT_TICKS + 1);
        assertEquals(0, late.ticks);
        assertEquals("FAILURE_BUSY", answersFor("l2").get(0).get("result").getAsString());
    }

    @Test
    @DisplayName("a glance while the body walks is cut short, so the head does not steer the walk")
    void glanceIsShort() {
        runner.request("move_to", "r1", finishingAfter(1000), new JsonObject());
        runner.side("look_at", "l1", new FakeSkill(), new JsonObject());
        tick(ActionRunner.GLANCE_TICKS);
        assertEquals(1, answersFor("l1").size());
    }

    @Test
    @DisplayName("stop_moving stops everything and says what")
    void stop() {
        runner.request("move_to", "r1", finishingAfter(100), new JsonObject());
        assertEquals("move_to", runner.stopByRequest());
        assertEquals("stopped by request", answersFor("r1").get(0).get("reason").getAsString());
        assertNull(runner.stopByRequest());
    }
}
