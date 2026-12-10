package com.example.beacraft.skills;

import com.example.beacraft.RecipeCalculator;
import com.example.beacraft.utils.Clicks;
import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.HandGrid;
import com.example.beacraft.utils.HandRecipe;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.ItemQuery;
import com.example.beacraft.utils.Pace;
import com.example.beacraft.utils.Workstation;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Makes an item from what she carries, the way a player does.
 *
 * <p>{@code count} is how many items she wants, not how many times the recipe
 * runs: four sticks are one craft. A recipe that fits the 2x2 grid is made in
 * her inventory. Anything bigger goes to the nearest crafting table within 16
 * blocks, walking there; with none around she sets down the table she carries
 * and takes it back afterwards. Whether a recipe fits 2x2 is its shape, not
 * its number of ingredients: a slab is three planks in a row. When something
 * is short the answer says what, and how much.
 */
public class CraftingSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-crafting");

    // a recipe book click fills one craft; more than a stack's worth is never one batch
    private static final int MAX_BATCH = 64;
    // ticks for the server to fill the grid, or to hand over the result
    private static final int SETTLE_TICKS = 20;
    private static final int MAX_EMPTY_BATCHES = 2;
    // crafts laid in the grid by hand at once: every one of them is a click a cell
    private static final int MAX_HAND_BATCH = 16;

    private enum State { STATION, OPEN_GRID, FILL, WAIT_FILLED, WAIT_TAKEN, CLOSE, LEAVE, FINISHED }

    private State state = State.FINISHED;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private String query = "";
    private String item = "";
    private RecipeDisplayEntry recipe;
    // set when the recipe book has nothing: she puts the ingredients in the grid herself
    private HandRecipe byHand;
    private final HandGrid grid = new HandGrid();
    private int perCraft = 1;
    private int crafts;
    private int wanted;
    private boolean table;
    private Workstation station;
    private Map<String, Integer> before = Map.of();
    private int made;
    private int emptyBatches;
    private int wait;
    // every click in the grid goes through the hand, at its pace
    private final Clicks hand = new Clicks();
    private String shortBy = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("item")) {
            finish("FAILURE_MISSING_ARGS", "craft_item needs an item.");
            return;
        }
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world to craft in.");
            return;
        }
        query = params.get("item").getAsString();
        int count = params.has("count") ? params.get("count").getAsInt() : 0;
        int quantity = params.has("quantity") ? params.get("quantity").getAsInt() : 0;
        if (count < 0 || quantity < 0) {
            finish("FAILURE_INVALID_ARGS", "count must be at least 1.");
            return;
        }

        Map<String, Integer> have = RecipeCalculator.getAvailableItems(client.player.getInventory());
        List<RecipeDisplayEntry> candidates = recipesFor(client, query);
        if (candidates.isEmpty()) {
            byHand = HandRecipe.find(client, query, have);
            if (byHand == null) {
                finish(isItem(query) ? "FAILURE_NO_RECIPE" : "FAILURE_INVALID_ARGS", noRecipe(query));
                return;
            }
            item = byHand.item;
            perCraft = byHand.count;
        } else {
            recipe = pick(candidates, have);
            ItemStack out = resultOf(client, recipe);
            item = Hands.id(out);
            perCraft = Math.max(1, out.getCount());
        }
        // count is items wanted; quantity is the old meaning, times the recipe runs
        crafts = count > 0 ? ceilDiv(count, perCraft) : Math.max(1, quantity);
        wanted = count > 0 ? count : crafts * perCraft;
        table = byHand != null ? !byHand.fits(2, 2) : !RecipeCalculator.fits(recipe, 2, 2);

        int possible = RecipeCalculator.maxCraftable(needed(), have);
        if (possible == 0) {
            finish("FAILURE_MISSING_INGREDIENTS", wanted + " " + item + " " + shortfall(crafts, have) + ".");
            return;
        }
        if (possible < crafts) {
            shortBy = shortfall(crafts, have);
            crafts = possible;
        }
        before = Inventories.counts(client.player.getInventory());
        if (table) {
            station = new Workstation(Workstation.Kind.CRAFTING_TABLE, null, true);
            state = State.STATION;
        } else {
            state = State.OPEN_GRID;
        }
        LOGGER.info("craft " + crafts + "x " + item + (table ? " at a table" : " in the inventory")
                + (byHand != null ? ", by hand" : ""));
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
        if (wait > 0 && state != State.WAIT_FILLED && state != State.WAIT_TAKEN) {
            wait--;
            return;
        }
        switch (state) {
            case STATION -> atStation(client);
            case OPEN_GRID -> openGrid(client);
            case FILL -> fill(client);
            case WAIT_FILLED -> waitFilled(client);
            case WAIT_TAKEN -> waitTaken(client);
            case CLOSE -> close(client);
            case LEAVE -> leave(client);
            default -> { }
        }
    }

    // --- getting a grid -----------------------------------------------------------------

    private void atStation(Minecraft client) {
        station.tick(client);
        if (station.done()) {
            if (station.failed()) {
                log.addAll(station.drain());
                String why = station.code().equals("FAILURE_NO_CRAFTING_TABLE")
                        ? item + " needs a crafting table (it does not fit the 2x2 grid): " + station.why()
                                + " A crafting table takes 4 planks."
                        : station.why();
                finish(station.code().equals("FAILURE_NO_CRAFTING_TABLE") ? "FAILURE_NO_TABLE" : station.code(), why);
            }
            return;
        }
        if (station.ready()) {
            log.addAll(station.drain());
            hand.opened();
            state = State.FILL;
        }
    }

    private void openGrid(Minecraft client) {
        Hands.closeContainer(client);
        // her own inventory is always open to the server; the screen is for whoever watches
        client.setScreenAndShow(new InventoryScreen(client.player));
        hand.opened();
        state = State.FILL;
    }

    // --- crafting -----------------------------------------------------------------------

    private void fill(Minecraft client) {
        AbstractContainerMenu menu = client.player.containerMenu;
        if (table && !(menu instanceof CraftingMenu)) {
            conclude(client, "FAILURE_NOT_OPENED", "the crafting table closed before " + item + " was made.");
            return;
        }
        int done = made / perCraft;
        int left = crafts - done;
        int possible = RecipeCalculator.maxCraftable(needed(),
                RecipeCalculator.getAvailableItems(client.player.getInventory()));
        int batch = Math.min(Math.min(left, possible), MAX_BATCH);
        if (batch <= 0) {
            conclude(client, null, null);
            return;
        }
        int id = menu.containerId;
        if (byHand != null) {
            grid.lay(client, hand, byHand, table ? 3 : 2, Math.min(batch, MAX_HAND_BATCH));
            wait = SETTLE_TICKS;
            state = State.WAIT_FILLED;
            return;
        }
        if (batch == possible) {
            // everything she can make: one click with "as many as fit" does it
            hand.then(() -> {
                client.gameMode.handlePlaceRecipe(id, recipe.id(), true);
                return true;
            });
        } else {
            for (int i = 0; i < batch; i++) {
                hand.then(() -> {
                    client.gameMode.handlePlaceRecipe(id, recipe.id(), false);
                    return true;
                });
            }
        }
        wait = SETTLE_TICKS;
        state = State.WAIT_FILLED;
    }

    private void waitFilled(Minecraft client) {
        AbstractContainerMenu menu = client.player.containerMenu;
        ItemStack out = menu.getSlot(0).getItem();
        if (out.isEmpty() && --wait > 0) {
            return;
        }
        if (out.isEmpty()) {
            // laid by hand a second time it would be added to what is already in the grid
            if (byHand != null || ++emptyBatches >= MAX_EMPTY_BATCHES) {
                conclude(client, "FAILURE_NOT_CRAFTED", "the grid never showed " + item
                        + ": the server did not take the recipe.");
                return;
            }
            state = State.FILL;
            return;
        }
        if (byHand != null && !Hands.id(out).equals(item)) {
            conclude(client, "FAILURE_NOT_CRAFTED", "those ingredients make " + Hands.id(out) + " here, not " + item
                    + ".");
            return;
        }
        hand.then(() -> {
            client.gameMode.handleContainerInput(menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, client.player);
            return true;
        });
        wait = SETTLE_TICKS;
        state = State.WAIT_TAKEN;
    }

    private void waitTaken(Minecraft client) {
        int now = Inventories.counts(client.player.getInventory()).getOrDefault(item, 0)
                - before.getOrDefault(item, 0);
        boolean cleared = client.player.containerMenu.getSlot(0).getItem().isEmpty();
        if ((now <= made || !cleared) && --wait > 0) {
            return;
        }
        if (now <= made) {
            if (++emptyBatches >= MAX_EMPTY_BATCHES) {
                conclude(client, "FAILURE_NOT_CRAFTED", item + " showed in the grid but never reached your inventory"
                        + (client.player.getInventory().getFreeSlot() < 0 ? ": it is full." : "."));
                return;
            }
        }
        made = Math.max(made, now);
        state = made >= wanted ? State.LEAVE : State.FILL;
        if (state == State.LEAVE) {
            conclude(client, null, null);
        }
    }

    // --- finishing ------------------------------------------------------------------------

    /** Close up (and take back a table she set down), then answer; a null code means judge by what was made. */
    private void conclude(Minecraft client, String code, String why) {
        if (code != null) {
            result = code;
            message = why;
        }
        hand.clear();
        // a glance at what came out before the screen goes
        wait = client.gui.screen() != null ? Pace.linger() : 0;
        state = State.CLOSE;
    }

    private void close(Minecraft client) {
        if (byHand != null) {
            grid.putBack(client);
        }
        client.player.closeContainer();
        if (station != null) {
            station.leave();
        }
        state = State.LEAVE;
    }

    private void leave(Minecraft client) {
        if (station != null && !station.done()) {
            station.tick(client);
            if (!station.done()) {
                return;
            }
        }
        if (station != null) {
            log.addAll(station.drain());
        }
        Map<String, Integer> after = Inventories.counts(client.player.getInventory());
        int got = after.getOrDefault(item, 0) - before.getOrDefault(item, 0);
        String where = station != null ? " at " + station.describe() : "";
        Map<String, Integer> usedUp = Inventories.gained(after, before);
        if (station != null && station.placedAt() != null) {
            // the table she set down is not an ingredient, even when it stayed where it was
            usedUp.remove("crafting_table");
        }
        String used = Inventories.describe(usedUp);
        if (!message.isEmpty()) {
            finish(result, message + (got > 0 ? " Made " + got + " " + item + " first." : ""));
            return;
        }
        if (got <= 0) {
            finish("FAILURE_NOT_CRAFTED", "no " + item + " came out" + where + ".");
            return;
        }
        String text = "crafted " + got + " " + item + (used.isEmpty() ? "" : " from " + used) + where;
        if (got < wanted) {
            finish("FAILURE_MISSING_INGREDIENTS", text + "; all " + wanted + " " + item + " "
                    + (shortBy.isEmpty() ? "take more than you carry" : shortBy) + ".");
            return;
        }
        finish("SUCCESS", text + ".");
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("craft " + query + ": " + code + " " + why);
    }

    // --- the recipe book ------------------------------------------------------------------

    /** Every recipe she has unlocked whose result answers to the name she used. */
    private static List<RecipeDisplayEntry> recipesFor(Minecraft client, String query) {
        List<RecipeDisplayEntry> out = new ArrayList<>();
        for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
            for (RecipeDisplayEntry entry : collection.getRecipes()) {
                ItemStack res = resultOf(client, entry);
                if (!res.isEmpty() && entry.craftingRequirements().isPresent()
                        && ItemQuery.matches(Hands.id(res), query)) {
                    out.add(entry);
                }
            }
        }
        return out;
    }

    // one she can make now first, then one that needs no table, then the book's order
    private static RecipeDisplayEntry pick(List<RecipeDisplayEntry> candidates, Map<String, Integer> have) {
        RecipeDisplayEntry best = null;
        int bestRank = Integer.MAX_VALUE;
        for (RecipeDisplayEntry e : candidates) {
            int rank = (RecipeCalculator.maxCraftable(requirementsOf(e), have) > 0 ? 0 : 2)
                    + (RecipeCalculator.fits(e, 2, 2) ? 0 : 1);
            if (rank < bestRank) {
                best = e;
                bestRank = rank;
            }
        }
        return best;
    }

    private static ItemStack resultOf(Minecraft client, RecipeDisplayEntry entry) {
        for (ItemStack stack : entry.resultItems(SlotDisplayContext.fromLevel(client.level))) {
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    private List<Ingredient> needed() {
        return byHand != null ? byHand.requirements() : requirementsOf(recipe);
    }

    private static List<Ingredient> requirementsOf(RecipeDisplayEntry entry) {
        return entry.craftingRequirements().orElse(List.of());
    }

    private static boolean isItem(String query) {
        Identifier id = Identifier.tryParse("minecraft:" + ItemQuery.normalize(query));
        return id != null && BuiltInRegistries.ITEM.containsKey(id);
    }

    private static String noRecipe(String query) {
        String name = ItemQuery.normalize(query);
        if (!isItem(query)) {
            return "'" + name + "' is not an item.";
        }
        return "nothing you know how to craft makes " + name + ": some things are only found or mined.";
    }

    /** "takes 3 planks and 2 stick; you are short of 2 planks (you have 1)" for {@code times} crafts. */
    private String shortfall(int times, Map<String, Integer> have) {
        Map<String, Integer> need = new LinkedHashMap<>();
        Map<String, Integer> held = new LinkedHashMap<>();
        for (Ingredient ing : needed()) {
            if (ing.isEmpty()) {
                continue;
            }
            List<String> ids = new ArrayList<>();
            for (Holder<Item> h : ing.items().toList()) {
                ids.add(BuiltInRegistries.ITEM.getKey(h.value()).getPath());
            }
            String name = nameOf(ids);
            need.merge(name, times, Integer::sum);
            if (!held.containsKey(name)) {
                int n = 0;
                for (String id : ids) {
                    n += have.getOrDefault("minecraft:" + id, 0);
                }
                held.put(name, n);
            }
        }
        List<String> takes = new ArrayList<>();
        List<String> shorts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            takes.add(e.getValue() + " " + e.getKey());
            int missing = e.getValue() - held.get(e.getKey());
            if (missing > 0) {
                shorts.add(missing + " " + e.getKey() + " (you have " + held.get(e.getKey()) + ")");
            }
        }
        return "takes " + String.join(" and ", takes) + (shorts.isEmpty() ? ""
                : "; you are short of " + String.join(" and ", shorts));
    }

    /** One slot's options in a word: "oak_planks", "planks", "coal or charcoal". */
    static String nameOf(List<String> ids) {
        if (ids.size() == 1) {
            return ids.get(0);
        }
        if (ids.stream().allMatch(i -> ItemQuery.matches(i, "log"))) {
            // one tree's logs, stripped or not, are that tree's log; several trees are any log
            List<String> plain = ids.stream().filter(i -> !i.startsWith("stripped_")
                    && (i.endsWith("_log") || i.endsWith("_stem"))).toList();
            return plain.size() == 1 ? plain.get(0) : "logs";
        }
        for (String family : new String[] { "_planks", "_wool", "_slab" }) {
            if (ids.stream().allMatch(i -> i.endsWith(family))) {
                return family.equals("_planks") ? "planks" : family.substring(1) + "s";
            }
        }
        List<String> sorted = new ArrayList<>(new TreeSet<>(ids));
        return sorted.size() <= 3 ? String.join(" or ", sorted)
                : String.join(" or ", sorted.subList(0, 3)) + " or similar";
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    @Override
    public void stop(Minecraft client) {
        hand.clear();
        if (byHand != null && client.player != null && client.gameMode != null) {
            grid.putBack(client);
        }
        if (station != null && !station.done()) {
            station.stop(client);
            log.addAll(station.drain());
        }
        if (state != State.FINISHED) {
            if (client.player != null) {
                client.player.closeContainer();
            }
            result = "INTERRUPTED";
            message = "stopped while crafting " + (item.isEmpty() ? query : item) + (made > 0 ? " after " + made : "")
                    + ".";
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
        String at = station != null && !station.done() ? " (" + station.progress() + ")" : "";
        return "crafting " + wanted + " " + item + ", " + made + " made" + at;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("item", item.isEmpty() ? query : item);
        json.addProperty("wanted", wanted);
        json.addProperty("crafted", made);
        if (station != null && station.pos() != null) {
            json.addProperty("table", Fmt.pos(station.pos()));
        }
        return json;
    }
}
