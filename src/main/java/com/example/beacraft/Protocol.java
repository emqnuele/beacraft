package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The shape of every packet that answers the agent, or tells it what the body
 * did on its own.
 *
 * <p>Two rules make the protocol trustworthy. An answer always carries the id of
 * the request it answers, so nothing is ever matched by order: eating, self
 * defence and the agent's own chat used to resolve whatever the agent happened
 * to be waiting for. And behaviour nobody asked for is never an answer: it is a
 * {@code reflex} event, which has a {@code type} and no {@code status}.
 */
public final class Protocol {

    /** Bumped whenever the shape of the json on the wire changes. */
    public static final int VERSION = 2;

    /** Lines of an action's log that travel with its answer. */
    public static final int MAX_LOG = 12;

    // nulls are part of the protocol: `interrupted_id: null` says "nothing was interrupted"
    private static final Gson WIRE = new GsonBuilder().serializeNulls().create();

    private Protocol() {
    }

    /**
     * The answer to one request.
     *
     * @param reason only for {@code INTERRUPTED}: what took the body away
     */
    public static JsonObject finished(String action, String id, String result, String message,
            List<String> log, JsonObject details, String reason) {
        JsonObject json = new JsonObject();
        json.addProperty("status", "FINISHED");
        if (id != null) {
            json.addProperty("id", id);
        }
        json.addProperty("action", action);
        json.addProperty("result", result);
        json.addProperty("message", message == null || message.isBlank()
                ? action + " ended with " + result : message);
        List<String> lines = cap(log);
        if (!lines.isEmpty()) {
            JsonArray array = new JsonArray();
            lines.forEach(array::add);
            json.add("log", array);
        }
        if (details != null) {
            json.add("details", details);
        }
        if (reason != null) {
            json.addProperty("reason", reason);
        }
        return json;
    }

    /**
     * Something the body did without being asked: eat, defend, clutch, get
     * unstuck, respawn.
     *
     * @param interruptedId the request it took the body away from, if any
     */
    public static JsonObject reflex(String reflex, String event, String message, String interruptedId) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "reflex");
        json.addProperty("reflex", reflex);
        json.addProperty("event", event);
        json.addProperty("message", message);
        if (interruptedId != null) {
            json.addProperty("interrupted_id", interruptedId);
        } else {
            json.add("interrupted_id", com.google.gson.JsonNull.INSTANCE);
        }
        return json;
    }

    /**
     * A request that was answered when it started and went on by itself
     * (following someone) has ended: lost them, replaced, stopped.
     *
     * @param id the request that started it, long since answered
     */
    public static JsonObject activity(String action, String id, String result, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "activity");
        json.addProperty("action", action);
        json.addProperty("id", id);
        json.addProperty("event", "ended");
        json.addProperty("result", result);
        json.addProperty("message", message == null || message.isBlank() ? action + " ended with " + result : message);
        return json;
    }

    /** A packet as it goes on the wire. */
    public static String wire(JsonObject json) {
        return WIRE.toJson(json);
    }

    /** The explanation a skill put in its feedback, under whichever key it used. */
    public static String messageOf(JsonObject details) {
        if (details == null) {
            return "";
        }
        for (String key : new String[] { "message", "error" }) {
            JsonElement value = details.get(key);
            if (value != null && value.isJsonPrimitive() && !value.getAsString().isBlank()) {
                return value.getAsString();
            }
        }
        return "";
    }

    /**
     * At most {@link #MAX_LOG} lines: the first few say what was attempted, the
     * last ones how it ended, and the middle is what gets dropped.
     */
    public static List<String> cap(List<String> log) {
        if (log == null || log.isEmpty()) {
            return List.of();
        }
        if (log.size() <= MAX_LOG) {
            return List.copyOf(log);
        }
        int head = 4;
        int tail = MAX_LOG - head - 1;
        List<String> out = new ArrayList<>(log.subList(0, head));
        out.add("… " + (log.size() - head - tail) + " more lines …");
        out.addAll(log.subList(log.size() - tail, log.size()));
        return out;
    }
}
