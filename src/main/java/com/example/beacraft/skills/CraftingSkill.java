package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

public class CraftingSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-crafting");

    private enum State {
        START,
        OPEN_GUI,
        FIND_RECIPE,
        FIND_TABLE, // Improved State: Search for nearby table
        WAIT_FOR_TABLE, // Improved State: Wait for GUI to open
        MOVE_ITEMS,
        COLLECT_RESULT,
        CLOSE_GUI,
        FINISHED,
        FAILED
    }

    private State state = State.START;
    private String targetItemName;
    private int quantity = 1;
    private int remainingCrafts = 0;

    // Verification Logic (ADDED)
    private int initialCount = 0;
    private int finalCount = 0;

    private RecipeDisplayEntry targetRecipe;
    private int ticksWait = 0;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("item")) {
            LOGGER.error("CraftingSkill: missing 'item' parameter");
            state = State.FAILED;
            return;
        }
        targetItemName = params.get("item").getAsString();
        if (params.has("quantity")) {
            quantity = params.get("quantity").getAsInt();
        }
        remainingCrafts = quantity;

        LOGGER.info("Starting CraftingSkill for: " + targetItemName + " x" + quantity);

        // SNAPSHOT INITIAL COUNT (ADDED)
        this.initialCount = countItem(client, targetItemName);
        LOGGER.info("Initial count for " + targetItemName + ": " + initialCount);

        state = State.START;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || state == State.FAILED)
            return;
        if (client.player == null)
            return;

        if (ticksWait > 0) {
            ticksWait--;
            return;
        }

        switch (state) {
            case START:
                state = State.FIND_RECIPE;
                break;

            case FIND_RECIPE:
                java.util.Map<String, Integer> invSnap = com.example.beacraft.RecipeCalculator
                        .getAvailableItems(client.player.getInventory());

                // 1. Try Exact Match
                Optional<RecipeDisplayEntry> recipeOpt = findRecipe(client, targetItemName, invSnap);

                // 2. If Exact Match not found OR not craftable, look for Variant
                boolean exactCraftable = false;
                if (recipeOpt.isPresent()) {
                    exactCraftable = craftable(recipeOpt.get(), invSnap);
                }

                if (!exactCraftable) {
                    LOGGER.info(
                            "Exact match for " + targetItemName + " not craftable or found. Searching for variants...");

                    Optional<RecipeDisplayEntry> variantOpt = findVariantRecipe(client, targetItemName,
                            invSnap);
                    if (variantOpt.isPresent()) {
                        RecipeDisplayEntry varRecipe = variantOpt.get();
                        ItemStack res = resultOf(client, varRecipe);
                        String newItemName = BuiltInRegistries.ITEM.getKey(res.getItem()).toString();

                        LOGGER.info("Found craftable variant! Switching target from " + targetItemName + " to "
                                + newItemName);

                        targetItemName = newItemName;
                        targetRecipe = varRecipe;

                        // RE-SNAPSHOT for verification since target changed
                        this.initialCount = countItem(client, targetItemName);
                        LOGGER.info("New Initial count for " + targetItemName + ": " + initialCount);
                    } else {
                        // If we had an exact match (uncraftable) and no variant, use exact match to
                        // fail normally
                        if (recipeOpt.isPresent()) {
                            targetRecipe = recipeOpt.get();
                        } else {
                            LOGGER.error(
                                    "No recipe found for: " + targetItemName + " and no craftable variants found.");
                            state = State.FAILED;
                            return;
                        }
                    }
                } else {
                    targetRecipe = recipeOpt.get();
                }

                // Logic:
                // 1. If currently in CraftingScreen, great -> OPEN_GUI (to reset)
                // 2. If Table nearby -> ALWAYS prefer it (FIND_TABLE)
                // 3. If Table NOT nearby AND fits 2x2 -> OPEN_GUI (Inventory)
                // 4. If Table NOT nearby AND needs 3x3 -> FAIL

                if (client.player.containerMenu instanceof CraftingMenu) {
                    state = State.OPEN_GUI;
                    return;
                }

                BlockPos tablePos = findNearbyTable(client, 5);
                boolean fits2x2 = requirementsOf(targetRecipe).size() <= 4;

                if (tablePos != null) {
                    // Always use table if found
                    LOGGER.info("Crafting Table found at " + tablePos + ". Transitioning to FIND_TABLE.");
                    state = State.FIND_TABLE;
                } else {
                    if (fits2x2) {
                        LOGGER.info("No table nearby, but fits 2x2. Using Inventory.");
                        state = State.OPEN_GUI;
                    } else {
                        LOGGER.error("Recipe requires 3x3 and NO Crafting Table found nearby.");
                        state = State.FAILED; // Explicit Fail
                    }
                }
                break;

            case FIND_TABLE:
                BlockPos p = findNearbyTable(client, 5);
                if (p != null) {
                    client.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                            Vec3.atCenterOf(p));
                    if (client.gameMode != null) {
                        client.gameMode.useItemOn(client.player,
                                InteractionHand.MAIN_HAND,
                                new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false));
                    }
                    state = State.WAIT_FOR_TABLE;
                    ticksWait = 25;
                } else {
                    state = State.FAILED;
                }
                break;

            case WAIT_FOR_TABLE:
                if (client.player.containerMenu instanceof CraftingMenu) {
                    LOGGER.info("Crafting Table opened successfully.");
                    state = State.OPEN_GUI;
                } else {
                    // Timeout?
                    LOGGER.error("Failed to open Crafting Table.");
                    state = State.FAILED;
                }
                break;

            case OPEN_GUI:
                // Only open inventory if we aren't already in a screen (like the table we just
                // opened)
                if (client.player.containerMenu == client.player.inventoryMenu) {
                    client.setScreenAndShow(new InventoryScreen(client.player));
                    ticksWait = 10;
                }
                state = State.MOVE_ITEMS;
                break;

            case MOVE_ITEMS:
                if (client.gameMode != null && client.player.containerMenu != null) {

                    // Calculate how many we can craft right now
                    java.util.Map<String, Integer> invSnapBatch = com.example.beacraft.RecipeCalculator
                            .getAvailableItems(client.player.getInventory());
                    int maxPossible = com.example.beacraft.RecipeCalculator.maxCraftable(requirementsOf(targetRecipe), invSnapBatch);

                    // Determine batch size:
                    // 1. Not more than we need (remainingCrafts)
                    // 2. Not more than we have materials for (maxPossible)
                    // 3. Not more than stack limit (64)
                    int batchSize = Math.min(remainingCrafts, maxPossible);
                    batchSize = Math.min(batchSize, 64);

                    if (batchSize > 0) {
                        LOGGER.info("Crafting Batch: " + batchSize + " (Remaining total: " + remainingCrafts + ")");

                        // Click recipes 'batchSize' times to fill the grid
                        for (int i = 0; i < batchSize; i++) {
                            client.gameMode.handlePlaceRecipe(
                                    client.player.containerMenu.containerId,
                                    targetRecipe.id(),
                                    false);
                        }

                        remainingCrafts -= batchSize;
                        ticksWait = 25; // Slightly longer wait for batch
                        state = State.COLLECT_RESULT;
                    } else {
                        // Cannot craft anymore (materials exhausted or done)
                        LOGGER.info("Batch size is 0 (MaxPossible=" + maxPossible + ", Remaining=" + remainingCrafts
                                + "). Finishing.");
                        state = State.CLOSE_GUI;
                    }
                } else {
                    state = State.FAILED;
                }
                break;

            case COLLECT_RESULT:
                if (client.player.containerMenu != null) {
                    client.gameMode.handleContainerInput(
                            client.player.containerMenu.containerId,
                            0,
                            0,
                            ContainerInput.QUICK_MOVE,
                            client.player);
                }
                ticksWait = 20; // Wait for collection

                // If we still have crafts to do, go back to MOVE_ITEMS
                // Note: MOVE_ITEMS will check if we have materials.
                if (remainingCrafts > 0) {
                    state = State.MOVE_ITEMS;
                } else {
                    state = State.CLOSE_GUI;
                }
                break;

            case CLOSE_GUI:
                client.player.closeContainer();

                // VERIFICATION STEP (ADDED)
                this.finalCount = countItem(client, targetItemName);
                LOGGER.info("Final count for " + targetItemName + ": " + finalCount);

                if (finalCount > initialCount) {
                    LOGGER.info("Crafting verification PASSED.");
                    state = State.FINISHED;
                } else {
                    LOGGER.error("Crafting verification FAILED (Item count did not increase).");
                    state = State.FAILED;
                }
                break;

            case FINISHED:
            case FAILED:
                break;
        }
    }

    private int countItem(Minecraft client, String targetName) {
        int count = 0;
        if (client.player == null)
            return 0;

        for (int i = 0; i < client.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                if (id.equals(targetName) || id.endsWith(":" + targetName)) {
                    count += stack.getCount();
                }
            }
        }
        return count;
    }

    private BlockPos findNearbyTable(Minecraft client, int radius) {
        BlockPos center = client.player.blockPosition();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    BlockPos p = center.offset(x, y, z);
                    if (client.level.getBlockState(p).getBlock() == Blocks.CRAFTING_TABLE) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    // --- the recipe book, which is all the client has now --------------------

    private static List<RecipeDisplayEntry> craftingEntries(Minecraft client) {
        List<RecipeDisplayEntry> all = new java.util.ArrayList<>();
        for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
            all.addAll(collection.getRecipes());
        }
        return all;
    }

    private static ItemStack resultOf(Minecraft client, RecipeDisplayEntry entry) {
        for (ItemStack stack : entry.resultItems(SlotDisplayContext.fromLevel(client.level))) {
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    private static List<Ingredient> requirementsOf(RecipeDisplayEntry entry) {
        return entry.craftingRequirements().orElse(List.of());
    }

    private static boolean craftable(RecipeDisplayEntry entry, java.util.Map<String, Integer> inventory) {
        List<Ingredient> requirements = requirementsOf(entry);
        return !requirements.isEmpty()
                && com.example.beacraft.RecipeCalculator.maxCraftable(requirements, inventory) > 0;
    }

    private Optional<RecipeDisplayEntry> findVariantRecipe(Minecraft client, String originalItem,
            java.util.Map<String, Integer> inv) {
        if (!originalItem.contains("_"))
            return Optional.empty();

        // simple suffix heuristic: "oak_planks" -> "_planks"
        String suffix = originalItem.substring(originalItem.indexOf("_")); // e.g. "_planks"

        List<RecipeDisplayEntry> recipes = craftingEntries(client);

        for (RecipeDisplayEntry entry : recipes) {
            ItemStack output = resultOf(client, entry);
            String outId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString(); // e.g. "minecraft:birch_planks"

            // Check if it's a different item but has same suffix
            // outId might contain namespace "minecraft:", handle that
            String minimalId = outId.contains(":") ? outId.split(":")[1] : outId;

            if (minimalId.endsWith(suffix) && !minimalId.equals(originalItem)) {
                // Check if craftable
                if (craftable(entry, inv)) {
                    LOGGER.info("Variant candidate found: " + minimalId);
                    return Optional.of(entry);
                }
            }
        }
        return Optional.empty();
    }

    private Optional<RecipeDisplayEntry> findRecipe(Minecraft client, String itemId,
            java.util.Map<String, Integer> inv) {
        List<RecipeDisplayEntry> recipes = craftingEntries(client);
        List<RecipeDisplayEntry> candidates = new java.util.ArrayList<>();

        // 1. Gather all candidates
        for (RecipeDisplayEntry entry : recipes) {
            ItemStack result = resultOf(client, entry);
            String rId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            if (rId.equals(itemId) || rId.endsWith(":" + itemId)) {
                candidates.add(entry);
            }
        }

        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        // 2. Select Best Match (Unlocked > Can Craft > Any)
        Optional<RecipeDisplayEntry> best = Optional.empty();

        for (RecipeDisplayEntry entry : candidates) {
            boolean canCraft = craftable(entry, inv);

            if (canCraft) {
                boolean unlocked = true; // everything in the book is already unlocked
                if (unlocked) {
                    return Optional.of(entry); // Best possible: Unlocked & Craftable
                }
                // If not unlocked but craftable, keep as candidate
                if (best.isEmpty())
                    best = Optional.of(entry);
            }
        }

        // If we found a craftable one (even if locked), use it.
        if (best.isPresent())
            return best;

        // Fallback: If NONE are craftable, return the first unlocked one (so we fail
        // later with "missing ingredients")
        // Or just fail now.
        // Let's return the first candidate to let logs show what was found.
        return Optional.of(candidates.get(0));
    }

    @Override
    public void stop(Minecraft client) {
        if (state != State.FAILED) {
            state = State.FINISHED;
        }
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED || state == State.FAILED;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        if (state == State.FAILED) {
            json.addProperty("status", "failed");
            json.addProperty("error", "Crafting failed (Verified: " + initialCount + " -> " + finalCount + ")");
        } else {
            json.addProperty("crafted_item", targetItemName);
            json.addProperty("quantity", quantity);
        }
        return json;
    }

    @Override
    public String getResult() {
        return state == State.FAILED ? "FAILURE" : "SUCCESS";
    }
}
