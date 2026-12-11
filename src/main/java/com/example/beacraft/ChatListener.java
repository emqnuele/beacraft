package com.example.beacraft;

import com.example.beacraft.utils.GameNotices;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.ChatType;

import java.util.HashMap;
import java.util.Map;

/**
 * Bea's ears in game.
 *
 * Until this existed the mod registered only ClientTickEvents: other players'
 * messages never left the mod at all, so Bea could write in chat but not read
 * it. On a server with other people that cut her out of half the game.
 *
 * The UUID is the point. It comes from the sender's GameProfile and is the only
 * stable identity a player has — everything social on the Python side (the
 * roster, the person cards, the attention gate) is keyed on it. A display name
 * is not an identity: it changes, and two people can share one.
 */
public final class ChatListener {

    private ChatListener() {
    }

    /**
     * Players seen in the tab list on the last check, uuid to name, for
     * join/leave diffing. The name is kept because whoever left is no longer on
     * the tab list to ask: a leave used to go out nameless and read
     * "8dbe006b left the server".
     */
    private static final Map<String, String> knownPlayers = new HashMap<>();

    private static boolean rosterPrimed = false;

    public static void register() {
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, timestamp) -> {
            // a whisper reads "Marco whispers to you: ..." only in English: the chat
            // type says it in every language
            boolean whisper = params != null && params.chatType().is(ChatType.MSG_COMMAND_INCOMING);
            broadcastChat("player", sender, message.getString(), whisper);
        });

        // System lines: joins, leaves, deaths, /me. `overlay` is the action bar,
        // which is UI feedback and not something anybody said.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            // a skill that just acted reads it: "you can sleep only at night" is the action bar
            GameNotices.heard(message.getString());
            if (overlay)
                return;
            broadcastChat("system", null, message.getString(), false);
        });

        BeaCraftMod.LOGGER.info("ChatListener registered: Bea can hear in-game chat.");
    }

    private static void broadcastChat(String kind, GameProfile sender, String text, boolean whisper) {
        if (text == null || text.isBlank())
            return;

        JsonObject json = new JsonObject();
        json.addProperty("type", "chat");
        json.addProperty("kind", kind);
        json.addProperty("text", text);
        json.addProperty("ts", System.currentTimeMillis() / 1000L);

        if (sender != null) {
            JsonObject author = new JsonObject();
            author.addProperty("uuid", sender.id().toString());
            author.addProperty("name", sender.name());
            json.add("author", author);
            json.addProperty("distance", distanceTo(sender.id().toString()));
            if (whisper)
                json.addProperty("whisper", true);
        }

        ActionManager.broadcast(json.toString());
    }

    /**
     * How far away the speaker is, or -1 when they are not in render distance.
     *
     * Someone talking right next to her is talking TO her; someone shouting from
     * across the map is not. The attention gate reads this to tell them apart.
     */
    private static double distanceTo(String uuid) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null)
            return -1;
        for (var entity : client.level.players()) {
            if (entity.getUUID().toString().equals(uuid)) {
                return Math.round(entity.distanceTo(client.player) * 10.0) / 10.0;
            }
        }
        return -1;
    }

    /**
     * Diffs the tab list to emit join/leave events with UUIDs.
     *
     * The system chat line ("Marco joined the game") carries no UUID and can be
     * suppressed or reworded by the server, so it cannot be the source of truth
     * for who is around.
     */
    public static void tickPlayerList(Minecraft client) {
        if (client.getConnection() == null)
            return;

        Map<String, String> current = new HashMap<>();
        for (PlayerInfo entry : client.getConnection().getOnlinePlayers()) {
            GameProfile profile = entry.getProfile();
            if (profile == null || profile.id() == null)
                continue;
            String uuid = profile.id().toString();
            String name = profile.name() == null ? "" : profile.name();
            // a profile not filled in yet keeps the name already known
            current.put(uuid, name.isEmpty() ? knownPlayers.getOrDefault(uuid, "") : name);
            // the first pass only learns who is already here: announcing every
            // one of them as a join would be a lie
            if (rosterPrimed && !knownPlayers.containsKey(uuid)) {
                broadcastPlayerEvent("join", uuid, profile.name());
            }
        }

        if (rosterPrimed) {
            for (Map.Entry<String, String> known : knownPlayers.entrySet()) {
                if (!current.containsKey(known.getKey())) {
                    broadcastPlayerEvent("leave", known.getKey(), known.getValue());
                }
            }
        }

        knownPlayers.clear();
        knownPlayers.putAll(current);
        rosterPrimed = true;
    }

    private static void broadcastPlayerEvent(String event, String uuid, String name) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "player_event");
        json.addProperty("event", event);
        json.addProperty("ts", System.currentTimeMillis() / 1000L);

        JsonObject player = new JsonObject();
        player.addProperty("uuid", uuid);
        player.addProperty("name", name == null ? "" : name);
        json.add("player", player);

        ActionManager.broadcast(json.toString());
    }

    public static void reset() {
        knownPlayers.clear();
        rosterPrimed = false;
    }
}
