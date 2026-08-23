package com.example.beacraft.skills;

import com.google.gson.JsonObject;

import net.minecraft.client.MinecraftClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hand something to a person.
 *
 * Vanilla has no "give" between players: you walk over and drop the items at
 * their feet. So this is two skills in sequence — go to them, then discard —
 * which is exactly what a person does.
 */
public class GiveSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-give");

    private enum State {
        APPROACHING,
        DROPPING,
        DONE
    }

    private State state = State.APPROACHING;
    private FollowSkill approach;
    private DiscardSkill drop;
    private JsonObject dropParams;
    private String targetName;
    private boolean finished = false;
    private String result = "SUCCESS";
    private String message = "";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.finished = false;
        this.result = "SUCCESS";
        this.message = "";
        this.state = State.APPROACHING;

        this.targetName = params.has("name") ? params.get("name").getAsString() : null;
        String item = params.has("item") ? params.get("item").getAsString() : null;
        if (targetName == null || item == null) {
            result = "FAILURE_INVALID_ARGS";
            message = "Need both a player name and an item.";
            finished = true;
            return;
        }

        dropParams = new JsonObject();
        dropParams.addProperty("item", item);
        if (params.has("count"))
            dropParams.addProperty("count", params.get("count").getAsInt());

        JsonObject approachParams = new JsonObject();
        approachParams.addProperty("name", targetName);
        approachParams.addProperty("once", true);

        approach = new FollowSkill();
        approach.start(approachParams, client);
        LOGGER.info("GiveSkill: taking " + item + " to " + targetName);
    }

    @Override
    public void tick(MinecraftClient client) {
        if (finished || client.player == null)
            return;

        switch (state) {
            case APPROACHING:
                approach.tick(client);
                if (!approach.isFinished())
                    return;
                if (!"SUCCESS".equals(approach.getResult())) {
                    // never reached them: keep the items rather than dropping
                    // them in the middle of nowhere
                    result = approach.getResult();
                    message = "Couldn't reach " + targetName + ", so you kept the stuff.";
                    finished = true;
                    return;
                }
                drop = new DiscardSkill();
                drop.start(dropParams, client);
                state = State.DROPPING;
                return;

            case DROPPING:
                drop.tick(client);
                if (drop.isFinished()) {
                    result = drop.getResult();
                    message = "SUCCESS".equals(result)
                            ? "Dropped it at " + targetName + "'s feet."
                            : "Couldn't drop it.";
                    state = State.DONE;
                    finished = true;
                }
                return;

            case DONE:
            default:
                finished = true;
        }
    }

    @Override
    public void stop(MinecraftClient client) {
        if (approach != null)
            approach.stop(client);
        if (drop != null)
            drop.stop(client);
        finished = true;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
