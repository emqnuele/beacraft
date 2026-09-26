package com.example.beacraft.skills;

import com.example.beacraft.utils.Clicks;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.ItemQuery;
import com.example.beacraft.utils.Pace;
import com.example.beacraft.utils.Workstation;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Puts things in a chest, takes them out, or looks inside.
 *
 * <p>The chest (or barrel) at the coordinates given, else the nearest one
 * within 32 blocks: she walks there, opens it, moves exactly as many of exactly
 * the item asked for, and closes it again. The answer says what moved and what
 * the chest holds now. The old skill needed the chest already open, moved every
 * stack whose name merely contained the word, and never closed the screen.
 */
public class ContainerSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-container");

    private static final int MAX_KINDS = 10;

    private enum Mode { STORE, RETRIEVE, VIEW }

    private enum State { STATION, MOVE, CLOSE, LEAVE, FINISHED }

    private Mode mode = Mode.VIEW;
    private State state = State.FINISHED;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private String query = "";
    private int wanted = -1;
    private int moved;
    private int stalls;
    private int wait;
    private String item = "";
    private Workstation station;
    private Map<String, Integer> before = Map.of();
    private final Map<String, Integer> contents = new TreeMap<>();
    private int freeSlots;
    private int slots;
    private String problem = "";
    // every click in the chest goes through the hand, at its pace
    private final Clicks hand = new Clicks();

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world.");
            return;
        }
        String m = params.has("mode") ? params.get("mode").getAsString() : "view";
        mode = m.equals("store") ? Mode.STORE : m.equals("retrieve") ? Mode.RETRIEVE : Mode.VIEW;
        if (mode != Mode.VIEW) {
            if (!params.has("item") || params.get("item").getAsString().isBlank()) {
                finish("FAILURE_MISSING_ARGS", (mode == Mode.STORE ? "store_item" : "retrieve_item")
                        + " needs an item.");
                return;
            }
            query = params.get("item").getAsString();
            if (params.has("count")) {
                wanted = params.get("count").getAsInt();
                if (wanted < 1) {
                    finish("FAILURE_INVALID_ARGS", "count must be at least 1.");
                    return;
                }
            }
        }
        before = Inventories.counts(client.player.getInventory());
        if (mode == Mode.STORE) {
            int have = matching(before);
            if (have == 0) {
                finish("FAILURE_NO_ITEM", "you have no " + ItemQuery.normalize(query) + ".");
                return;
            }
            if (wanted < 0 || wanted > have) {
                if (wanted > have) {
                    problem = "you carried only " + have;
                }
                wanted = have;
            }
        }
        BlockPos at = null;
        if (params.has("x") && params.has("y") && params.has("z")) {
            at = new BlockPos((int) Math.floor(params.get("x").getAsDouble()),
                    (int) Math.floor(params.get("y").getAsDouble()), (int) Math.floor(params.get("z").getAsDouble()));
        }
        station = new Workstation(Workstation.Kind.STORAGE, at, false);
        state = State.STATION;
    }

    private int matching(Map<String, Integer> counts) {
        int n = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (ItemQuery.matches(e.getKey(), query)) {
                n += e.getValue();
            }
        }
        return n;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.gameMode == null) {
            return;
        }
        if (!hand.idle()) {
            hand.tick();
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        switch (state) {
            case STATION -> atStation(client);
            case MOVE -> move(client);
            case CLOSE -> close(client);
            case LEAVE -> leave(client);
            default -> { }
        }
    }

    private void atStation(Minecraft client) {
        station.tick(client);
        if (station.done()) {
            if (station.failed()) {
                log.addAll(station.drain());
                finish(station.code(), station.why());
            }
            return;
        }
        if (station.ready()) {
            log.addAll(station.drain());
            hand.opened();
            state = mode == Mode.VIEW ? State.CLOSE : State.MOVE;
        }
    }

    // --- moving -----------------------------------------------------------------------

    private void move(Minecraft client) {
        if (!(client.player.containerMenu instanceof ChestMenu menu)) {
            problem = "the chest closed";
            done(client);
            return;
        }
        int chest = menu.getRowCount() * 9;
        int now = matching(Inventories.counts(client.player.getInventory()));
        moved = mode == Mode.STORE ? matching(before) - now : now - matching(before);
        if (wanted > 0 && moved >= wanted) {
            done(client);
            return;
        }
        int from0 = mode == Mode.STORE ? chest : 0;
        int from1 = mode == Mode.STORE ? chest + 36 : chest;
        int to0 = mode == Mode.STORE ? 0 : chest;
        int to1 = mode == Mode.STORE ? chest : chest + 36;
        int source = -1;
        for (int i = from0; i < from1; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (!s.isEmpty() && ItemQuery.matches(Hands.id(s), query)) {
                source = i;
                break;
            }
        }
        if (source < 0) {
            if (mode == Mode.RETRIEVE && (wanted < 0 ? moved == 0 : moved < wanted)) {
                problem = moved == 0 ? "there is no " + ItemQuery.normalize(query) + " in it"
                        : "it held only " + moved;
            }
            done(client);
            return;
        }
        ItemStack s = menu.getSlot(source).getItem();
        item = Hands.id(s);
        int left = wanted < 0 ? s.getCount() : wanted - moved;
        int got = now;
        int from = source;
        if (left >= s.getCount()) {
            hand.then(() -> {
                client.gameMode.handleContainerInput(menu.containerId, from, 0, ContainerInput.QUICK_MOVE,
                        client.player);
                return true;
            });
        } else {
            placeSome(client, menu, source, left, to0, to1);
        }
        hand.then(() -> {
            int after = matching(Inventories.counts(client.player.getInventory()));
            if (after == got) {
                // nothing moved: the other side is full
                if (++stalls >= 2) {
                    problem = mode == Mode.STORE ? "the chest is full" : "your inventory is full";
                    done(client);
                }
            } else {
                stalls = 0;
            }
            return false;
        });
    }

    /** {@code n} of the stack in {@code source} into the range [to0, to1), the rest put back, a click at a time. */
    private void placeSome(Minecraft client, ChestMenu menu, int source, int n, int to0, int to1) {
        hand.then(() -> click(client, menu, source, 0));
        hand.then(new Clicks.Step() {
            private int placed;
            private int pass;
            private int i = to0;

            // stacks of the same item first, then empty slots; one right click each time it runs
            @Override
            public boolean run() {
                for (; pass < 2 && placed < n && !menu.getCarried().isEmpty(); pass++, i = to0) {
                    for (; i < to1; i++) {
                        ItemStack t = menu.getSlot(i).getItem();
                        boolean usable = pass == 0
                                ? !t.isEmpty() && ItemStack.isSameItemSameComponents(t, menu.getCarried())
                                : t.isEmpty() || ItemStack.isSameItemSameComponents(t, menu.getCarried());
                        if (usable && t.getCount() < t.getMaxStackSize()) {
                            int to = i;
                            placed++;
                            hand.now(() -> click(client, menu, to, 1), this);
                            return false;
                        }
                    }
                    if (placed >= n || menu.getCarried().isEmpty()) {
                        break;
                    }
                }
                if (!menu.getCarried().isEmpty()) {
                    hand.now(() -> click(client, menu, source, 0));
                }
                return false;
            }
        });
    }

    private static boolean click(Minecraft client, ChestMenu menu, int slot, int button) {
        client.gameMode.handleContainerInput(menu.containerId, slot, button, ContainerInput.PICKUP, client.player);
        return true;
    }

    private void done(Minecraft client) {
        // a glance at the chest before it closes
        wait = client.player.containerMenu instanceof ChestMenu ? Pace.linger() : 0;
        state = State.CLOSE;
    }

    private void close(Minecraft client) {
        if (client.player.containerMenu instanceof ChestMenu) {
            look(client);
        }
        client.player.closeContainer();
        station.leave();
        state = State.LEAVE;
    }

    /** What the open chest holds, by item. */
    private void look(Minecraft client) {
        if (!(client.player.containerMenu instanceof ChestMenu menu)) {
            return;
        }
        contents.clear();
        slots = menu.getRowCount() * 9;
        freeSlots = 0;
        for (int i = 0; i < slots; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (s.isEmpty()) {
                freeSlots++;
            } else {
                contents.merge(Hands.id(s), s.getCount(), Integer::sum);
            }
        }
    }

    // --- the answer ---------------------------------------------------------------------

    private void leave(Minecraft client) {
        if (!station.done()) {
            station.tick(client);
            if (!station.done()) {
                return;
            }
        }
        log.addAll(station.drain());
        String where = station.describe();
        String holds = holds();
        if (mode == Mode.VIEW) {
            finish("SUCCESS", where + " " + holds + ".");
            return;
        }
        String name = item.isEmpty() ? ItemQuery.normalize(query) : item;
        String verb = mode == Mode.STORE ? "stored " : "took ";
        String text = verb + moved + " " + name + (mode == Mode.STORE ? " in " : " from ") + where;
        if (moved == 0) {
            finish(mode == Mode.STORE ? "FAILURE_CONTAINER_FULL" : "FAILURE_NOT_IN_CONTAINER",
                    "moved nothing: " + (problem.isEmpty() ? "nothing matched" : problem) + "; " + where + " "
                            + holds + ".");
            return;
        }
        if (wanted > 0 && moved < wanted || !problem.isEmpty()) {
            String code = problem.startsWith("the chest is full") ? "FAILURE_CONTAINER_FULL"
                    : problem.startsWith("your inventory is full") ? "FAILURE_INVENTORY_FULL" : "FAILURE_NOT_ENOUGH";
            if (problem.startsWith("you carried only")) {
                finish("SUCCESS", text + " (" + problem + "); it now " + holds + ".");
                return;
            }
            finish(code, text + ", not " + wanted + ": " + (problem.isEmpty() ? "it stopped" : problem)
                    + "; it now " + holds + ".");
            return;
        }
        finish("SUCCESS", text + "; it now " + holds + ".");
    }

    private String holds() {
        if (contents.isEmpty()) {
            return slots > 0 ? "holds nothing (" + slots + " slots free)" : "holds nothing";
        }
        List<String> parts = new ArrayList<>();
        int n = 0;
        for (Map.Entry<String, Integer> e : contents.entrySet()) {
            if (n++ == MAX_KINDS) {
                parts.add((contents.size() - MAX_KINDS) + " more kinds");
                break;
            }
            parts.add(e.getValue() + " " + e.getKey());
        }
        return "holds " + String.join(", ", parts) + " (" + freeSlots + " of " + slots + " slots free)";
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info(mode.name().toLowerCase(java.util.Locale.ROOT) + " " + query + ": " + code + " " + why);
    }

    @Override
    public void stop(Minecraft client) {
        hand.clear();
        if (station != null && !station.done()) {
            station.stop(client);
            log.addAll(station.drain());
        }
        if (state != State.FINISHED) {
            if (client.player != null) {
                client.player.closeContainer();
            }
            result = "INTERRUPTED";
            message = "stopped " + (mode == Mode.VIEW ? "before looking in the chest"
                    : "after moving " + moved + " " + (item.isEmpty() ? query : item)) + ".";
            state = State.FINISHED;
        }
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
        return (mode == Mode.VIEW ? "looking in " : mode == Mode.STORE ? "storing in " : "taking from ")
                + (station != null ? station.progress() : "a chest") + ", " + moved + " moved";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("mode", mode.name().toLowerCase(java.util.Locale.ROOT));
        if (!query.isEmpty()) {
            json.addProperty("item", item.isEmpty() ? query : item);
            json.addProperty("moved", moved);
        }
        if (station != null && station.pos() != null) {
            json.addProperty("x", station.pos().getX());
            json.addProperty("y", station.pos().getY());
            json.addProperty("z", station.pos().getZ());
        }
        JsonObject inside = new JsonObject();
        contents.forEach(inside::addProperty);
        json.add("contents", inside);
        json.addProperty("free_slots", freeSlots);
        return json;
    }
}
