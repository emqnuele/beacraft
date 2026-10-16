package com.example.beacraft.skills;

import com.example.beacraft.utils.Clicks;
import com.example.beacraft.utils.FuelChoice;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.ItemQuery;
import com.example.beacraft.utils.Pace;
import com.example.beacraft.utils.Workstation;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * Smelts what she carries, start to finish.
 *
 * <p>The nearest furnace within 16 blocks, or the one she carries set down
 * beside her; she walks to it, opens it, puts in exactly what was asked and
 * just enough fuel, and waits, taking out what comes out, until it is all
 * done or the furnace stops. What she put in and did not use comes back out,
 * and a furnace she set down goes back in her pocket. The old skill needed the
 * furnace screen already open, never waited and never closed it, and every
 * later mine hung behind that screen.
 */
public class SmeltSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-smelt");

    // every furnace recipe in 26.2 takes the default 200 ticks and makes one item
    static final int SMELT_TICKS = 200;
    // ten smelts are 100 s: with walking and a furnace to set down and take back, inside the 150 s budget
    static final int MAX_PER_CALL = 10;
    // a smelt takes 200 ticks; this long with nothing coming out, the furnace has stopped
    private static final int STALL_TICKS = 220;
    private static final int TAKE_EVERY = 20;
    private static final int SETTLE_TICKS = 4;

    private static final int INPUT = 0;
    private static final int FUEL = 1;
    private static final int OUTPUT = 2;
    // the player's own slots in a furnace menu: main inventory, then the hotbar
    private static final int PLAYER_FIRST = 3;
    private static final int PLAYER_END = 39;

    private enum State { STATION, LOAD, LOADED, COOK, UNLOAD, CLOSE, LEAVE, FINISHED }

    private State state = State.FINISHED;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private String input = "";
    private String fuel = "";
    private int wanted;
    private int fuelWanted;
    private String capped = "";
    private Workstation station;

    private int putIn;
    private int fuelPutIn;
    private int produced;
    private String product = "";
    private int found;
    private String foundItem = "";
    private int sinceProgress;
    private int wait;
    // every click in the furnace goes through the hand, at its pace
    private final Clicks hand = new Clicks();

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world to smelt in.");
            return;
        }
        String query = params.has("item") ? params.get("item").getAsString()
                : params.has("input_item") ? params.get("input_item").getAsString() : "";
        String fuelQuery = params.has("fuel") ? params.get("fuel").getAsString()
                : params.has("fuel_item") ? params.get("fuel_item").getAsString() : "";
        int count = params.has("count") ? params.get("count").getAsInt() : 1;
        if (query.isBlank()) {
            finish("FAILURE_MISSING_ARGS", "smelt_item needs an item to smelt.");
            return;
        }
        if (count < 1) {
            finish("FAILURE_INVALID_ARGS", "count must be at least 1.");
            return;
        }

        Inventory inv = client.player.getInventory();
        Predicate<ItemStack> smeltable = s -> client.level.getRecipeManager()
                .getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(s), client.level).isPresent();
        ItemStack sample = ItemStack.EMPTY;
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && ItemQuery.matches(Hands.id(s), query) && (sample.isEmpty() || smeltable.test(s))) {
                sample = s;
            }
        }
        if (sample.isEmpty()) {
            finish("FAILURE_NO_ITEM", "you have no " + ItemQuery.normalize(query) + ".");
            return;
        }
        input = Hands.id(sample);
        if (!smeltable.test(sample)) {
            finish("FAILURE_NOT_SMELTABLE", input + " does not smelt in a furnace.");
            return;
        }
        Map<String, Integer> counts = Inventories.counts(inv);
        int have = counts.getOrDefault(input, 0);
        wanted = Math.min(count, have);
        if (wanted < count) {
            capped = "you carry only " + have + " " + input;
        }
        if (wanted > MAX_PER_CALL) {
            capped = "one smelt_item does at most " + MAX_PER_CALL + " (10 s each); call it again for the rest";
            wanted = MAX_PER_CALL;
        }

        if (!chooseFuel(client, counts, fuelQuery)) {
            return;
        }
        station = new Workstation(Workstation.Kind.FURNACE, null, true);
        state = State.STATION;
        LOGGER.info("smelt " + wanted + " " + input + " with " + fuelWanted + " " + fuel);
    }

    // the client only knows fuels from the data map once the server syncs it: vanilla's own table is always there
    private static int burnTime(ItemStack stack) {
        int ticks = stack.getBurnTime(RecipeType.SMELTING);
        return ticks > 0 ? ticks : AbstractFurnaceBlockEntity.getFuel().getOrDefault(stack.getItem(), 0);
    }

    /** The fuel for the job (see {@link FuelChoice}); the input itself burns only when nothing else does. */
    private boolean chooseFuel(Minecraft client, Map<String, Integer> counts, String fuelQuery) {
        List<FuelChoice.Option> options = new ArrayList<>();
        FuelChoice.Option itself = null;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String id = e.getKey();
            ItemStack stack = stackOf(client, id);
            FuelChoice.Option o = new FuelChoice.Option(id, e.getValue() - (id.equals(input) ? wanted : 0),
                    burnTime(stack));
            if (o.burnTicks() <= 0 || o.spare() <= 0 || !fuelQuery.isBlank() && !ItemQuery.matches(id, fuelQuery)) {
                continue;
            }
            // a lava bucket leaves its bucket in the fuel slot: only when asked for by name
            if (fuelQuery.isBlank() && stack.is(Items.LAVA_BUCKET)) {
                continue;
            }
            if (fuelQuery.isBlank() && id.equals(input)) {
                itself = o;
                continue;
            }
            options.add(o);
        }
        if (options.isEmpty() && itself != null) {
            options.add(itself);
        }
        FuelChoice.Pick pick = FuelChoice.choose(options, wanted, SMELT_TICKS);
        if (pick == null) {
            finish("FAILURE_NO_FUEL", !options.isEmpty()
                    ? "your " + options.get(0).id() + " does not burn long enough to smelt one " + input + "."
                    : fuelQuery.isBlank() ? "nothing you carry burns: coal, charcoal, logs, planks or sticks do."
                            : "you have no " + ItemQuery.normalize(fuelQuery) + " that burns.");
            return false;
        }
        if (pick.smelts() < wanted) {
            capped = "your " + pick.id() + " only burns long enough for " + pick.smelts();
            wanted = pick.smelts();
        }
        fuel = pick.id();
        fuelWanted = pick.items();
        return true;
    }

    private static ItemStack stackOf(Minecraft client, String id) {
        Inventory inv = client.player.getInventory();
        for (int i = 0; i < Hands.SLOTS; i++) {
            if (Hands.id(inv.getItem(i)).equals(id)) {
                return inv.getItem(i);
            }
        }
        return ItemStack.EMPTY;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.gameMode == null) {
            return;
        }
        if (!hand.idle()) {
            hand.tick();
            if (state == State.COOK) {
                sinceProgress++;
            }
            return;
        }
        if (wait > 0) {
            wait--;
            if (state == State.COOK) {
                sinceProgress++;
            }
            return;
        }
        switch (state) {
            case STATION -> atStation(client);
            case LOAD -> load(client);
            case LOADED -> loaded(client);
            case COOK -> cook(client);
            case UNLOAD -> unload(client);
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
                String why = station.code().equals("FAILURE_NO_FURNACE")
                        ? station.why() + " A furnace takes 8 cobblestone." : station.why();
                finish(station.code(), why);
            }
            return;
        }
        if (station.ready()) {
            log.addAll(station.drain());
            hand.opened();
            state = State.LOAD;
        }
    }

    // --- putting it in --------------------------------------------------------------------

    private void load(Minecraft client) {
        if (!(client.player.containerMenu instanceof FurnaceMenu menu)) {
            stopWith(client, "FAILURE_NOT_OPENED", "the furnace closed before anything went in.");
            return;
        }
        ItemStack out = menu.getSlot(OUTPUT).getItem();
        if (!out.isEmpty()) {
            // what an earlier smelt left behind blocks this one's output
            found += out.getCount();
            foundItem = Hands.id(out);
            hand.then(() -> quickMove(client, menu, OUTPUT));
            wait = SETTLE_TICKS;
            return;
        }
        ItemStack in = menu.getSlot(INPUT).getItem();
        if (!in.isEmpty() && !Hands.id(in).equals(input)) {
            stopWith(client, "FAILURE_FURNACE_BUSY", station.describe() + " is smelting " + in.getCount() + " "
                    + Hands.id(in) + "; wait for it, or use another furnace.");
            return;
        }
        ItemStack burning = menu.getSlot(FUEL).getItem();
        if (!burning.isEmpty() && !Hands.id(burning).equals(fuel)) {
            int covers = burnTime(burning) * burning.getCount() / SMELT_TICKS;
            if (covers < wanted) {
                stopWith(client, "FAILURE_FURNACE_BUSY", "the fuel slot of " + station.describe() + " holds "
                        + burning.getCount() + " " + Hands.id(burning) + ", which burns for only " + covers + ".");
                return;
            }
            fuelWanted = 0;
        }
        hand.then(new Insert(client, menu, input, wanted, INPUT, n -> putIn = n));
        if (fuelWanted > 0) {
            hand.then(new Insert(client, menu, fuel, fuelWanted, FUEL, n -> fuelPutIn = n));
        }
        state = State.LOADED;
    }

    private void loaded(Minecraft client) {
        if (putIn <= 0) {
            stopWith(client, "FAILURE_NOT_LOADED", input + " would not go into the furnace.");
            return;
        }
        log.add("put " + putIn + " " + input + (fuelPutIn > 0 ? " and " + fuelPutIn + " " + fuel : "") + " in "
                + station.describe());
        sinceProgress = 0;
        wait = TAKE_EVERY;
        state = State.COOK;
    }

    /**
     * Exactly {@code n} of {@code id} from her slots into {@code into}, a click
     * at a time: a stack picked up, dropped whole or one by one with the right
     * button, the rest put back where it came from.
     */
    private final class Insert implements Clicks.Step {
        private final Minecraft client;
        private final FurnaceMenu menu;
        private final String id;
        private final int n;
        private final int into;
        private final IntConsumer done;
        private int slot = PLAYER_FIRST;
        private int moved;

        Insert(Minecraft client, FurnaceMenu menu, String id, int n, int into, IntConsumer done) {
            this.client = client;
            this.menu = menu;
            this.id = id;
            this.n = n;
            this.into = into;
            this.done = done;
        }

        @Override
        public boolean run() {
            for (; slot < PLAYER_END && moved < n; slot++) {
                ItemStack s = menu.getSlot(slot).getItem();
                if (s.isEmpty() || !Hands.id(s).equals(id)) {
                    continue;
                }
                int from = slot++;
                int take = Math.min(s.getCount(), n - moved);
                int roomBefore = menu.getSlot(into).getItem().getCount();
                List<Clicks.Step> steps = new ArrayList<>();
                steps.add(() -> click(client, menu, from, 0));
                if (take == s.getCount()) {
                    steps.add(() -> click(client, menu, into, 0));
                } else {
                    for (int i = 0; i < take; i++) {
                        steps.add(() -> click(client, menu, into, 1));
                    }
                }
                steps.add(() -> !menu.getCarried().isEmpty() && click(client, menu, from, 0));
                steps.add(() -> {
                    moved += menu.getSlot(into).getItem().getCount() - roomBefore;
                    return false;
                });
                steps.add(this);
                hand.now(steps.toArray(Clicks.Step[]::new));
                return false;
            }
            done.accept(moved);
            return false;
        }
    }

    // --- waiting for it -------------------------------------------------------------------

    private void cook(Minecraft client) {
        if (!(client.player.containerMenu instanceof FurnaceMenu menu)) {
            stopWith(client, "FAILURE_NOT_OPENED", "the furnace closed while smelting.");
            return;
        }
        ItemStack out = menu.getSlot(OUTPUT).getItem();
        if (!out.isEmpty()) {
            product = Hands.id(out);
            int n = out.getCount();
            hand.then(() -> quickMove(client, menu, OUTPUT));
            produced += n;
            sinceProgress = 0;
        }
        if (produced >= putIn) {
            state = State.UNLOAD;
            return;
        }
        if (sinceProgress > STALL_TICKS) {
            result = "FAILURE_STALLED";
            message = "the furnace stopped with " + (putIn - produced) + " " + input + " still in it"
                    + (menu.isLit() ? "." : ": it ran out of fuel.");
            state = State.UNLOAD;
            return;
        }
        wait = TAKE_EVERY;
    }

    // --- taking back what is left ---------------------------------------------------------

    private void unload(Minecraft client) {
        if (client.player.containerMenu instanceof FurnaceMenu menu) {
            ItemStack in = menu.getSlot(INPUT).getItem();
            int back = Math.min(in.getCount(), Math.max(0, putIn - produced));
            if (back > 0 && Hands.id(in).equals(input)) {
                takeOut(client, menu, INPUT, back);
                log.add("took back " + back + " " + input);
            }
            ItemStack f = menu.getSlot(FUEL).getItem();
            int unused = Math.min(f.getCount(), fuelPutIn);
            if (unused > 0 && Hands.id(f).equals(fuel)) {
                takeOut(client, menu, FUEL, unused);
                fuelPutIn -= unused;
            }
            // a glance at what came out before the screen goes
            wait = Pace.linger();
        }
        state = State.CLOSE;
    }

    private void close(Minecraft client) {
        client.player.closeContainer();
        station.leave();
        state = State.LEAVE;
    }

    /** {@code n} items out of a furnace slot into her inventory, the rest left where it was. */
    private void takeOut(Minecraft client, AbstractContainerMenu menu, int from, int n) {
        if (n >= menu.getSlot(from).getItem().getCount()) {
            hand.then(() -> quickMove(client, menu, from));
            return;
        }
        hand.then(() -> click(client, menu, from, 0));
        hand.then(() -> {
            int keep = menu.getCarried().getCount() - n;
            Clicks.Step[] back = new Clicks.Step[Math.max(0, keep)];
            Arrays.fill(back, (Clicks.Step) () -> click(client, menu, from, 1));
            hand.now(back);
            return false;
        });
        hand.then(new Clicks.Step() {
            private int slot = PLAYER_FIRST;

            @Override
            public boolean run() {
                for (; slot < PLAYER_END && !menu.getCarried().isEmpty(); slot++) {
                    ItemStack s = menu.getSlot(slot).getItem();
                    if (s.isEmpty() || ItemStack.isSameItemSameComponents(s, menu.getCarried())
                            && s.getCount() < s.getMaxStackSize()) {
                        int to = slot++;
                        hand.now(() -> click(client, menu, to, 0), this);
                        return false;
                    }
                }
                return false;
            }
        });
    }

    private void leave(Minecraft client) {
        if (!station.done()) {
            station.tick(client);
            if (!station.done()) {
                return;
            }
        }
        log.addAll(station.drain());
        String extra = found > 0 ? " (and took out " + found + " " + foundItem + " that was already there)" : "";
        String text = "smelted " + produced + " " + input + (product.isEmpty() ? "" : " into " + produced + " "
                + product) + (fuelPutIn > 0 ? " using " + fuelPutIn + " " + fuel : "") + " at " + station.describe()
                + extra;
        if (!message.isEmpty()) {
            finish(result, message + (produced > 0 ? " So far: " + text + "." : ""));
            return;
        }
        if (produced <= 0) {
            finish("FAILURE_STALLED", "nothing came out of " + station.describe() + ".");
            return;
        }
        finish("SUCCESS", text + (capped.isEmpty() ? "." : "; " + capped + "."));
    }

    // --- clicks -------------------------------------------------------------------------------

    private static boolean click(Minecraft client, AbstractContainerMenu menu, int slot, int button) {
        client.gameMode.handleInventoryMouseClick(menu.containerId, slot, button, ClickType.PICKUP, client.player);
        return true;
    }

    private static boolean quickMove(Minecraft client, AbstractContainerMenu menu, int slot) {
        client.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.QUICK_MOVE, client.player);
        return true;
    }

    private void stopWith(Minecraft client, String code, String why) {
        result = code;
        message = why;
        state = State.UNLOAD;
        if (!(client.player.containerMenu instanceof FurnaceMenu)) {
            client.player.closeContainer();
            station.leave();
            state = State.LEAVE;
        }
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("smelt " + input + ": " + code + " " + why);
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
            message = "stopped while smelting " + input + (produced > 0 ? " after " + produced : "")
                    + (putIn > produced ? "; " + (putIn - produced) + " are still in the furnace" : "") + ".";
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
        String at = station != null && !station.done() && state == State.STATION ? " (" + station.progress() + ")"
                : "";
        return "smelting " + wanted + " " + input + ", " + produced + " done" + at;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("item", input);
        json.addProperty("smelted", produced);
        json.addProperty("product", product);
        json.addProperty("fuel", fuel);
        json.addProperty("fuel_used", fuelPutIn);
        return json;
    }
}
