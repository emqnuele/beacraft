package com.example.beacraft.skills;

import com.example.beacraft.utils.BlockSpec;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Placer;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * place_block: one block at one cell, done by {@link Placer} the way a player
 * does it, and answered with what the world says happened.
 */
public class PlaceSkill implements Skill {

    private Placer placer;
    private String result = "SUCCESS";
    private String message = "";
    private boolean finished = false;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("x") || !params.has("y") || !params.has("z")) {
            fail("FAILURE_MISSING_ARGS", "place_block needs x, y and z.");
            return;
        }
        if (client.player == null) {
            fail("FAILURE_NO_WORLD", "there is no world to place in.");
            return;
        }
        BlockPos pos = new BlockPos((int) Math.floor(params.get("x").getAsDouble()),
                (int) Math.floor(params.get("y").getAsDouble()),
                (int) Math.floor(params.get("z").getAsDouble()));
        String name = params.has("block") && !params.get("block").isJsonNull()
                ? params.get("block").getAsString().strip().toLowerCase(Locale.ROOT).replace(' ', '_')
                : heldBlock(client);
        if (name == null || name.isEmpty()) {
            fail("FAILURE_NO_ITEM", "you have no blocks to place.");
            return;
        }
        BlockSpec spec;
        try {
            spec = BlockSpec.parse(name);
        } catch (IllegalArgumentException e) {
            fail("FAILURE_INVALID_ARGS", e.getMessage());
            return;
        }
        if (params.has("facing") && !spec.props().containsKey("facing")) {
            Map<String, String> props = new LinkedHashMap<>(spec.props());
            props.put("facing", params.get("facing").getAsString().strip().toLowerCase(Locale.ROOT));
            spec = new BlockSpec(spec.name(), props);
        }
        Placer.Options options = new Placer.Options();
        options.replace = params.has("replace") && params.get("replace").getAsBoolean();
        placer = new Placer(pos, spec, options);
        placer.start(params, client);
    }

    /** No block named: the one in her hand, else the first block she carries. */
    private static String heldBlock(Minecraft client) {
        ItemStack main = client.player.getMainHandItem();
        if (main.getItem() instanceof BlockItem) {
            return Hands.id(main);
        }
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack s = client.player.getInventory().getItem(i);
            if (s.getItem() instanceof BlockItem) {
                return Hands.id(s);
            }
        }
        return null;
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || placer == null) {
            return;
        }
        placer.tick(client);
        if (placer.isFinished()) {
            result = placer.getResult();
            message = placer.message();
            finished = true;
        }
    }

    private void fail(String code, String why) {
        result = code;
        message = why;
        finished = true;
    }

    @Override
    public void stop(Minecraft client) {
        if (placer != null && !placer.isFinished()) {
            placer.stop(client);
            result = placer.getResult();
            message = placer.message();
        }
        finished = true;
    }

    @Override
    public boolean holdsHead() {
        return placer != null && placer.holdsHead();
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
    public List<String> log() {
        return placer != null ? placer.log() : List.of();
    }

    @Override
    public String describeProgress() {
        return placer != null ? placer.describeProgress() : "";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = placer != null ? placer.getFeedback() : new JsonObject();
        json.addProperty("message", message);
        return json;
    }
}
