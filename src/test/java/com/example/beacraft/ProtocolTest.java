package com.example.beacraft;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolTest {

    @Test
    void anAnswerCarriesTheIdAndATopLevelMessage() {
        JsonObject details = new JsonObject();
        details.addProperty("message", "Mined: 1");
        JsonObject json = Protocol.finished("mine_block", "r41", "SUCCESS", "broke 1 stone",
                List.of("walked 3 blocks", "broke stone"), details, null);

        assertEquals("FINISHED", json.get("status").getAsString());
        assertEquals("r41", json.get("id").getAsString());
        assertEquals("mine_block", json.get("action").getAsString());
        assertEquals("SUCCESS", json.get("result").getAsString());
        assertEquals("broke 1 stone", json.get("message").getAsString());
        assertEquals(2, json.getAsJsonArray("log").size());
        assertEquals("Mined: 1", json.getAsJsonObject("details").get("message").getAsString());
        assertFalse(json.has("reason"));
    }

    @Test
    void anInterruptionSaysWhy() {
        JsonObject json = Protocol.finished("move_to", "r7", "INTERRUPTED", "interrupted (self_defence: Zombie)",
                List.of(), null, "self_defence: Zombie");
        assertEquals("self_defence: Zombie", json.get("reason").getAsString());
        assertFalse(json.has("log"));
        assertFalse(json.has("details"));
    }

    @Test
    void aBlankMessageStillSaysSomething() {
        JsonObject json = Protocol.finished("look_at", "r1", "SUCCESS", "", List.of(), null, null);
        assertEquals("look_at ended with SUCCESS", json.get("message").getAsString());
    }

    @Test
    void aReflexIsAnEventNotAnAnswer() {
        JsonObject json = Protocol.reflex("eat", "started", "eating: food was 12/20", null);
        assertEquals("reflex", json.get("type").getAsString());
        assertFalse(json.has("status"));
        assertFalse(json.has("id"));
        assertTrue(json.get("interrupted_id").isJsonNull());
        assertEquals("r3", Protocol.reflex("defend", "started", "x", "r3").get("interrupted_id").getAsString());
    }

    @Test
    void nothingInterruptedIsSaidOnTheWireToo() {
        String wire = Protocol.wire(Protocol.reflex("eat", "started", "eating", null));
        assertTrue(wire.contains("\"interrupted_id\":null"), wire);
    }

    @Test
    void theMessageIsFoundUnderEitherKey() {
        JsonObject error = new JsonObject();
        error.addProperty("error", "Crafting failed");
        assertEquals("Crafting failed", Protocol.messageOf(error));
        assertEquals("", Protocol.messageOf(null));
        assertEquals("", Protocol.messageOf(new JsonObject()));
    }

    @Test
    void aLongLogKeepsItsBeginningAndItsEnd() {
        List<String> log = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            log.add("line " + i);
        }
        List<String> capped = Protocol.cap(log);
        assertEquals(Protocol.MAX_LOG, capped.size());
        assertEquals("line 1", capped.get(0));
        assertEquals("line 4", capped.get(3));
        assertEquals("… 19 more lines …", capped.get(4));
        assertEquals("line 30", capped.get(capped.size() - 1));
        assertEquals(List.of("a", "b"), Protocol.cap(List.of("a", "b")));
    }
}
