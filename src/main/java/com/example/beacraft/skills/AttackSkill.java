package com.example.beacraft.skills;

import net.minecraft.core.registries.BuiltInRegistries;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.example.beacraft.ActionManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.inventory.ContainerInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AttackSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-attack");
    private boolean finished = false;
    private String result = "SUCCESS";
    private Entity targetEntity = null;
    private int targetId = -1;
    private String targetName = null;
    private int hitsUntilCrit = 0;
    // an absent target used to be searched for forever
    private static final int LOOKUP_TICKS = 100;
    private int lookupTicks = 0;
    // beyond this the target is chased with the path mover, not in a straight line
    private static final double CHASE_DISTANCE = 4.0;
    private MoveSkill chase;
    private net.minecraft.core.BlockPos chaseGoal;
    // walks that ended short of it: a mob on a pillar or across lava is not worth a third
    private static final int MAX_FAILED_CHASES = 2;
    private int failedChases = 0;
    // no blow has landed in this long: it is out of reach, whatever the distance says
    private static final int NO_HIT_TICKS = 200;
    private int ticksSinceHit = 0;
    private float lastTargetHealth = -1;
    private String message = "";

    // Setup Phase Variables
    private boolean setupDone = false;
    private int setupTimer = 0;
    private int setupStep = 0;

    @Override
    public void start(JsonObject params, Minecraft client) {
        finished = false;
        result = "SUCCESS";
        targetEntity = null;
        targetId = -1;
        targetName = null;

        // Reset Setup
        setupDone = false;
        setupTimer = 0;
        setupStep = 0;

        if (!params.has("target")) {
            LOGGER.error("AttackSkill started without 'target' parameter");
            result = "FAILURE_MISSING_TARGET";
            finished = true;
            return;
        }

        JsonElement targetParam = params.get("target");

        // Logic from attack_module.md: Hybrid Solution (IGN vs ID)
        if (targetParam.isJsonPrimitive() && targetParam.getAsJsonPrimitive().isNumber()) {
            // CASE 1: Numeric ID (Mobs or anonymous Players)
            targetId = targetParam.getAsInt();
            if (client.level != null) {
                targetEntity = client.level.getEntity(targetId);
            }
            LOGGER.info("AttackSkill initialized with Target ID: " + targetId);
        } else if (targetParam.isJsonPrimitive() && targetParam.getAsJsonPrimitive().isString()) {
            // CASE 2: Name (IGN) - Only for Players OR Generic Entity Type (e.g. "cow",
            // "minecraft:cow")
            targetName = targetParam.getAsString();
            boolean foundPlayer = false;

            // 2a. Try to find Player first
            if (client.level != null) {
                for (Player p : client.level.players()) {
                    if (p.getName().getString().equalsIgnoreCase(targetName)) {
                        targetEntity = p;
                        foundPlayer = true;
                        break;
                    }
                }
            }

            // 2b. If not a player, try to find nearest Entity by Type
            if (!foundPlayer && client.level != null) {
                String searchId = targetName.toLowerCase();
                if (!searchId.contains(":")) {
                    searchId = "minecraft:" + searchId;
                }
                final String finalSearchId = searchId;

                // Iterate all entities to find nearest matching type
                double closestDist = Double.MAX_VALUE;
                Entity closest = null;

                for (Entity e : client.level.entitiesForRendering()) {
                    // Check if entity type matches
                    String typeId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                    if (typeId.equals(finalSearchId) && e.isAlive() && e != client.player) {
                        double d = client.player.distanceTo(e);
                        if (d < closestDist) {
                            closestDist = d;
                            closest = e;
                        }
                    }
                }

                if (closest != null) {
                    targetEntity = closest;
                    LOGGER.info(
                            "Found nearest entity for '" + targetName + "': " + closest.getType().getDescription().getString()
                                    + " (ID: " + closest.getId() + ") at dist " + closestDist);
                } else {
                    LOGGER.warn("No entity found matching type: " + targetName);
                }
            }

            if (targetEntity != null) {
                LOGGER.info("AttackSkill initialized with Target: " + targetEntity.getName().getString());
            } else {
                LOGGER.info("AttackSkill initialized with Target Name (Pending Lookup): " + targetName);
            }
        } else {
            LOGGER.error("Invalid 'target' parameter type. Must be Number (ID) or String (Name).");
            result = "FAILURE_INVALID_ARGS";
            finished = true;
        }

        if (targetEntity == null) {
            LOGGER.warn("Target entity not found immediately. Will try to locate in tick().");
        } else {
            LOGGER.info("Target found: " + targetEntity.getName().getString() + " (ID: " + targetEntity.getId() + ")");
        }

        // Init Crit Random
        hitsUntilCrit = 2 + (int) (Math.random() * 4); // 2 to 5
    }

    @Override
    public void tick(Minecraft client) {
        if (finished)
            return;
        if (client.player == null || client.level == null)
            return;

        // --- SETUP PHASE ---
        if (!setupDone) {
            performSetup(client);
            return;
        }

        // 1. Locate Target if missing
        if (targetEntity == null) {
            locateTarget(client);
            if (targetEntity == null) {
                if (++lookupTicks > LOOKUP_TICKS) {
                    result = "FAILURE_NOT_FOUND";
                    message = "no " + (targetName != null ? targetName : "target #" + targetId) + " anywhere in sight";
                    stop(client);
                    finished = true;
                }
                return;
            }
        }

        // 2. Validate Target
        if (!targetEntity.isAlive()) {
            LOGGER.info("Target is dead. Attack finished.");
            stop(client);
            finished = true;
            return;
        }

        // her own death is the death manager's to report; the fight just ends
        if (client.player.getHealth() <= 0.0f || !client.player.isAlive()) {
            stop(client);
            finished = true;
            return;
        }

        // Distance check (Exit Strategy 2)
        double dist = client.player.distanceTo(targetEntity);
        if (dist > 20) {
            LOGGER.info("Target too far (> 20 blocks). Attack aborted.");
            result = "FAILURE_TARGET_TOO_FAR";
            stop(client);
            finished = true;
            return;
        }

        // --- CORE COMBAT LOOP ---

        // FASE E: Auto-Healing (Emergency Override)
        if (handleAutoHeal(client)) {
            return; // If healing, skip other actions (maybe movement too? Doc says "Interrompe
                    // avanzamento")
        }

        // FASE A: Auto-Equip (Smart Loadout)
        handleAutoEquip(client);

        // FASE B: Movimento e Tracking
        if (dist > CHASE_DISTANCE) {
            chaseWithPath(client);
            return;
        }
        stopChase(client);
        // close enough to hit: a target that takes no damage for long is out of reach, whatever the distance says
        if (noProgress()) {
            result = "FAILURE_UNREACHABLE";
            message = "could not hurt " + targetEntity.getType().getDescription().getString() + " in "
                    + (NO_HIT_TICKS / 20) + " s: it is out of reach, or nothing she has hurts it";
            stop(client);
            finished = true;
            return;
        }
        handleMovement(client, dist);

        // FASE C & D: Attack & Defense
        handleCombatAction(client, dist);
    }

    /** Far off: walk a real path to it, repathing when it moves more than a few blocks. */
    private void chaseWithPath(Minecraft client) {
        net.minecraft.core.BlockPos goal = targetEntity.blockPosition();
        if (chase != null && chase.isFinished() && !"SUCCESS".equals(chase.getResult())
                && chaseGoal != null && chaseGoal.distSqr(goal) <= 9 && ++failedChases >= MAX_FAILED_CHASES) {
            // the same spot, walked at and missed twice: there is no way to it from here
            result = "FAILURE_UNREACHABLE";
            message = "could not get to " + targetEntity.getType().getDescription().getString() + ": no way there";
            stop(client);
            finished = true;
            return;
        }
        if (chase == null || chaseGoal == null || chaseGoal.distSqr(goal) > 9 || chase.isFinished()) {
            stopChase(client);
            chase = new MoveSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", goal.getX());
            p.addProperty("y", goal.getY());
            p.addProperty("z", goal.getZ());
            p.addProperty("allowPillaring", false);
            p.addProperty("allowBridging", false);
            // digging after a mob only makes pits under it: one that cannot be walked to is given up on
            p.addProperty("allowMining", false);
            chase.start(p, client);
            chaseGoal = goal;
        }
        chase.tick(client);
    }

    /** True once no blow has landed on the target for too long. */
    private boolean noProgress() {
        if (!(targetEntity instanceof net.minecraft.world.entity.LivingEntity living)) {
            return false;
        }
        float health = living.getHealth();
        if (lastTargetHealth < 0 || health < lastTargetHealth || living.hurtTime > 0) {
            ticksSinceHit = 0;
        } else {
            ticksSinceHit++;
        }
        lastTargetHealth = health;
        return ticksSinceHit > NO_HIT_TICKS;
    }

    private void stopChase(Minecraft client) {
        if (chase != null) {
            chase.stop(client);
            chase = null;
            chaseGoal = null;
        }
    }

    private boolean handleAutoHeal(Minecraft client) {
        // 0. If we are already consuming an item, keep doing it until full or healthy
        // enough
        if (client.player.isUsingItem()) {
            // Check if what we are using is actually food/healing
            ItemStack using = client.player.getActiveItem();
            if (using.getItem().components().toString().contains("food") || using.getItem() == Items.GOLDEN_APPLE
                    || using.getItem() == Items.ENCHANTED_GOLDEN_APPLE) {
                // Optimization: If health is full and saturation good, maybe stop?
                // But user wants emergency heal. Let's finish eating.
                client.options.keyUse.setDown(true);
                client.options.keyUp.setDown(false);
                client.options.keySprint.setDown(false);
                client.options.keyJump.setDown(false);

                // STOP EATING IF HEALTHY (> 15.0)
                if (client.player.getHealth() > 15.0f) {
                    client.options.keyUse.setDown(false);
                    client.gameMode.releaseUsingItem(client.player);
                    return false; // Resume fight
                }

                return true;
            }
        }

        // 1. Trigger condition: Health <= 8 (4 hearts) OR (Health < 20 and hunger
        // allows eating)
        // User specific: "funzione di emergenza". So probably low health.
        // Let's stick to Health <= 10.0f (5 hearts) for safety.
        if (client.player.getHealth() <= 10.0f) {
            int foodSlot = findBestHealingItem(client.player);
            if (foodSlot != -1) {
                // Select and Start Eating
                client.player.getInventory().setSelectedSlot(foodSlot);

                // Stop movement to focus on eating (and avoid cancelling by sprint)
                client.options.keyUp.setDown(false);
                client.options.keySprint.setDown(false);
                client.options.keyJump.setDown(false);

                // Press Use
                client.options.keyUse.setDown(true);
                return true;
            } else {
                // No food? formatting fallback
            }
        }
        return false;
    }

    private void handleAutoEquip(Minecraft client) {
        // Main InteractionHand: Best DPS
        // User Request: "prediligere la spada... ascia quasi mai"
        // Let's stick to Sword always for now unless we implement the complex random
        // axe logic.
        // User said: "magari quando è contro un player e a random un attacco ogni
        // tanto"
        // For MVP refinement, let's just prioritize Sword heavily.

        int bestWeaponSlot = findBestWeapon(client.player);
        if (bestWeaponSlot != -1 && client.player.getInventory().getSelectedSlot() != bestWeaponSlot) {
            client.player.getInventory().setSelectedSlot(bestWeaponSlot);
        }

        // Off InteractionHand: Shield logic
        // If VS Player OR (Skeleton/Creeper) -> Equip Shield
        boolean needsShield = false;
        if (targetEntity instanceof Player) {
            needsShield = true;
        } else {
            String id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(targetEntity.getType()).toString();
            if (id.contains("skeleton") || id.contains("creeper")) {
                needsShield = true;
            }
        }

        if (needsShield) {
            ItemStack offHand = client.player.getOffhandItem();
            if (offHand.getItem() != Items.SHIELD) {
                int shieldSlot = findItemInInventory(client.player, Items.SHIELD);
                if (shieldSlot != -1) {
                    // Swap to offhand using ClickSlot
                    // We need to be careful not to spam this.
                    // Doing it once per tick is fine.
                    // Logic: Pickup Shield -> Pickup Offhand (swap) -> Pickup Shield Slot (put old
                    // offhand item)
                    // Simplified: just swap slot with 45.

                    // Note: findItemInInventory returns 0-35 (main inv).
                    // Handler slots: 9-44 (Main+Hotbar). 45=Offhand.
                    // We need to map 0-8 (hotbar) to 36-44, 9-35 (main) to 9-35.

                    int handlerSlot = -1;
                    if (shieldSlot < 9)
                        handlerSlot = 36 + shieldSlot;
                    else
                        handlerSlot = shieldSlot;

                    if (client.player.inventoryMenu != null) {
                        int syncId = client.player.inventoryMenu.containerId;
                        client.gameMode.handleContainerInput(syncId, handlerSlot, 0, ContainerInput.PICKUP,
                                client.player);
                        client.gameMode.handleContainerInput(syncId, 45, 0, ContainerInput.PICKUP, client.player); // 45
                                                                                                                  // is
                                                                                                                  // offhand
                        // If cursor has item (what was in offhand), put it back
                        if (!client.player.inventoryMenu.getCarried().isEmpty()) {
                            client.gameMode.handleContainerInput(syncId, handlerSlot, 0, ContainerInput.PICKUP,
                                    client.player);
                        }
                    }
                }
            }
        }
    }

    private void handleMovement(Minecraft client, double dist) {
        // 1. Aim-Lock
        lookAtEntity(client, targetEntity);

        // 2. Distance Manager
        if (dist > 3.5) {
            client.options.keyUp.setDown(true);
            client.options.keySprint.setDown(true);
            if (client.player.onGround()) {
                client.options.keyJump.setDown(true);
            } else {
                client.options.keyJump.setDown(false);
            }
            // Disable strafing?
            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);
        } else if (dist < 3.0) {
            // Strafing
            client.options.keyUp.setDown(false); // Can keep forward lightly? Doc says "Smette di correre"
            client.options.keySprint.setDown(false);

            // Random or circular strafing
            long time = System.currentTimeMillis() / 500;
            if (time % 2 == 0) {
                client.options.keyLeft.setDown(true);
                client.options.keyRight.setDown(false);
            } else {
                client.options.keyLeft.setDown(false);
                client.options.keyRight.setDown(true);
            }
        }
    }

    private void handleCombatAction(Minecraft client, double dist) {
        boolean shielding = false;

        // FASE D: Logic of Defense
        if (client.player.getOffhandItem().is(Items.SHIELD) || client.player.getMainHandItem().is(Items.SHIELD)) {
            boolean targetLookingAtUs = isLookingAt(targetEntity, client.player);
            // Block if looking at us AND close, OR if very low health (desperate guard)
            boolean lowHealthDefense = client.player.getHealth() <= 10.0f;

            if ((targetLookingAtUs && dist < 4.0) || lowHealthDefense) {
                client.options.keyUse.setDown(true);
                shielding = true;
            } else {
                client.options.keyUse.setDown(false);
            }
        }

        // FASE C: Logic of Attack
        // Attack only if cooldown is full
        if (client.player.getAttackStrengthScale(0.0f) >= 1.0f) {
            // Release shield momentarily to attack (Block-Hit)
            if (shielding) {
                client.options.keyUse.setDown(false);
            }

            // Crit Logic: Random every 2-5 hits
            boolean shouldCrit = false;
            // Only attempt crit if we are stable (on ground) to start the jump
            if (hitsUntilCrit <= 0 && client.player.onGround()) {
                shouldCrit = true;
                hitsUntilCrit = 2 + (int) (Math.random() * 4);
                client.player.jumpFromGround();
                // Note: Actual crit requires falling.
                // With direct attackEntity, if we attack immediately after jump, we are rising
                // (not crit).
                // But for responsiveness, we attack now.
                // Maybe delay attack to next tick? For now, instant attack is better than NO
                // attack.
            }

            // DIRECT ATTACK via InteractionManager (More reliable than key pres)
            client.gameMode.attack(client.player, targetEntity);
            client.player.swing(InteractionHand.MAIN_HAND);

            // Decrement crit counter if we just hit (approximated by attempt)
            if (hitsUntilCrit > 0)
                hitsUntilCrit--;

        } else {
            // No need to release keys since we use direct interaction
        }
    }

    // --- SETUP HELPER ---
    private void performSetup(Minecraft client) {
        if (setupTimer > 0) {
            setupTimer--;
            return;
        }

        if (client.player.containerMenu != client.player.inventoryMenu) {
            client.player.closeContainer();
            setupTimer = 5;
            return;
        }

        int syncId = client.player.inventoryMenu.containerId;

        // Armor Slots in InventoryMenu:
        // 5: Helmet, 6: Chestplate, 7: Leggings, 8: Boots

        switch (setupStep) {
            case 0: // Helmet (Slot 5)
                equipBestArmor(client, EquipmentSlot.HEAD, 5, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 1: // Chestplate (Slot 6)
                equipBestArmor(client, EquipmentSlot.CHEST, 6, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 2: // Leggings (Slot 7)
                equipBestArmor(client, EquipmentSlot.LEGS, 7, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 3: // Boots (Slot 8)
                equipBestArmor(client, EquipmentSlot.FEET, 8, syncId);
                setupStep++;
                setupTimer = 3;
                break;

            case 4: // Equip Shield to Offhand
                ItemStack off = client.player.getOffhandItem();
                if (off.getItem() != Items.SHIELD) {
                    int shieldSlot = findItemInInventory(client.player, Items.SHIELD);
                    if (shieldSlot != -1) {
                        // Swap logic
                        int handlerSlot = (shieldSlot < 9) ? 36 + shieldSlot : shieldSlot;
                        client.gameMode.handleContainerInput(syncId, handlerSlot, 0, ContainerInput.PICKUP,
                                client.player);
                        client.gameMode.handleContainerInput(syncId, 45, 0, ContainerInput.PICKUP, client.player);
                        if (!client.player.inventoryMenu.getCarried().isEmpty()) {
                            client.gameMode.handleContainerInput(syncId, handlerSlot, 0, ContainerInput.PICKUP,
                                    client.player);
                        }
                        LOGGER.info("Setup: Equipped Shield");
                    }
                }
                setupStep++;
                setupTimer = 5;
                break;

            case 5: // Ensure Sword/Best Weapon in Hotbar
                // Scan entire inventory (0-35) for best weapon
                int bestSlotInv = -1;
                float bestScore = -1.0f;

                // 0-35 in Inventory (includes Hotbar 0-8 + Main 9-35)
                for (int i = 0; i < 36; i++) {
                    ItemStack stack = client.player.getInventory().getItem(i);
                    float score = getWeaponScore(stack);
                    if (score > bestScore) {
                        bestScore = score;
                        bestSlotInv = i;
                    }
                }

                // If found and not in hotbar (0-8 in Inventory), move to hotbar.
                // Actually, even if it is in hotbar (e.g. slot 7), we might want to move it to
                // selected slot?
                // Or just ensuring it is in 0-8 is enough because handleAutoEquip will switch
                // to it.
                // But handleAutoEquip scans 0-8.
                // So if bestSlotInv is >= 9, we MUST move it to 0-8.

                if (bestSlotInv != -1 && bestSlotInv >= 9) {
                    LOGGER.info("Found best weapon in main inventory (Slot " + bestSlotInv + "). Moving to Hotbar.");
                    // Swap with current selected slot (0-8)
                    int currentHotbarInvIndex = client.player.getInventory().getSelectedSlot();

                    // Convert to AbstractContainerMenu slots for clickSlot
                    // Inv 0-8 -> 36-44
                    // Inv 9-35 -> 9-35

                    int sourceHandlerSlot = bestSlotInv; // 9-35 maps 1:1
                    int targetHandlerSlot = 36 + currentHotbarInvIndex;

                    client.gameMode.handleContainerInput(syncId, sourceHandlerSlot, 0, ContainerInput.PICKUP,
                            client.player);
                    client.gameMode.handleContainerInput(syncId, targetHandlerSlot, 0, ContainerInput.PICKUP,
                            client.player);
                    if (!client.player.inventoryMenu.getCarried().isEmpty()) {
                        client.gameMode.handleContainerInput(syncId, sourceHandlerSlot, 0, ContainerInput.PICKUP,
                                client.player);
                    }
                }

                setupDone = true;
                LOGGER.info("Setup: Complete");
                break;
        }
    }

    /**
     * How good this is to hit things with, read off the item's own attributes
     * rather than its class: swords stopped being a class of their own.
     */
    private float getWeaponScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return -1.0f;
        }
        float damage = sumAttribute(stack, Attributes.ATTACK_DAMAGE, EquipmentSlotGroup.MAINHAND);
        if (stack.is(ItemTags.SWORDS)) {
            damage += 100; // a sword is still the thing you want in your hand
        } else if (stack.is(ItemTags.AXES)) {
            damage += 6;
        }
        return damage;
    }

    private static float sumAttribute(ItemStack stack, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> wanted,
            EquipmentSlotGroup group) {
        ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS,
                ItemAttributeModifiers.EMPTY);
        float[] total = {0.0f};
        modifiers.forEach(group, (attribute, modifier) -> {
            if (attribute.equals(wanted)) {
                total[0] += (float) modifier.amount();
            }
        });
        return total[0];
    }

    /** Which armour slot this piece belongs in, or null if it is not armour. */
    private static EquipmentSlot armourSlotOf(ItemStack stack) {
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable == null ? null : equippable.slot();
    }

    private void equipBestArmor(Minecraft client, EquipmentSlot slot, int armorSlotId, int syncId) {
        // 1. Check current item value
        ItemStack current = client.player.inventoryMenu.getSlot(armorSlotId).getItem();
        int currentScore = getArmorScore(current);

        // 2. Find best in inventory
        int bestSlot = -1;
        int bestScore = currentScore;

        // Scan Main Inv (9-35) + Hotbar (36-44)
        for (int i = 9; i <= 44; i++) {
            ItemStack stack = client.player.inventoryMenu.getSlot(i).getItem();
            if (armourSlotOf(stack) == slot) {
                int score = getArmorScore(stack);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
        }

        // 3. Swap if better found
        if (bestSlot != -1) {
            LOGGER.info("Equipping better armor for slot " + armorSlotId + " from " + bestSlot);
            client.gameMode.handleContainerInput(syncId, bestSlot, 0, ContainerInput.PICKUP, client.player);
            client.gameMode.handleContainerInput(syncId, armorSlotId, 0, ContainerInput.PICKUP, client.player);
            // Put back old armor (now on cursor) into the inventory slot source
            if (!client.player.inventoryMenu.getCarried().isEmpty()) {
                client.gameMode.handleContainerInput(syncId, bestSlot, 0, ContainerInput.PICKUP, client.player);
            }
        }
    }

    private int getArmorScore(ItemStack stack) {
        EquipmentSlot slot = armourSlotOf(stack);
        if (stack.isEmpty() || slot == null) {
            return 0;
        }
        return Math.round(sumAttribute(stack, Attributes.ARMOR, EquipmentSlotGroup.bySlot(slot)));
    }

    // --- Helpers ---

    private void locateTarget(Minecraft client) {
        if (targetId != -1) {
            targetEntity = client.level.getEntity(targetId);
        } else if (targetName != null) {
            boolean foundPlayer = false;
            for (Player p : client.level.players()) {
                if (p.getName().getString().equalsIgnoreCase(targetName)) {
                    targetEntity = p;
                    foundPlayer = true;
                    break;
                }
            }
            if (!foundPlayer) {
                // Try Type Search again (in case it spawned/loaded)
                String searchId = targetName.toLowerCase();
                if (!searchId.contains(":")) {
                    searchId = "minecraft:" + searchId;
                }
                final String finalSearchId = searchId;

                double closestDist = Double.MAX_VALUE;
                Entity closest = null;

                for (Entity e : client.level.entitiesForRendering()) {
                    String typeId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                    if (typeId.equals(finalSearchId) && e.isAlive() && e != client.player) {
                        double d = client.player.distanceTo(e);
                        if (d < closestDist) {
                            closestDist = d;
                            closest = e;
                        }
                    }
                }
                if (closest != null) {
                    targetEntity = closest;
                }
            }
        }
    }

    private int findBestHealingItem(Player player) {
        // Priority: Enchanted Gapple > Gapple > Golden Carrot > Meat > Food
        int bestSlot = -1;
        int bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty())
                continue;

            int score = 0;
            Item item = stack.getItem();
            String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();

            if (item == Items.ENCHANTED_GOLDEN_APPLE)
                score = 1000;
            else if (item == Items.GOLDEN_APPLE)
                score = 900;
            else if (item == Items.GOLDEN_CARROT)
                score = 800;
            else if (item.components().toString().contains("food")) {
                // Meat logic: cooked beef/pork/mutton/chicken
                if (id.contains("cooked") && (id.contains("beef") || id.contains("pork") || id.contains("mutton"))) {
                    score = 500;
                } else if (id.contains("beef") || id.contains("pork")) {
                    score = 400; // Raw meat
                } else if (item == Items.BREAD) {
                    score = 300;
                } else {
                    score = 100; // Generic food
                }
            }

            if (score > bestScore && score > 0) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private int findBestWeapon(Player player) {
        int bestSlot = -1;
        float maxDamage = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            float damage = Math.max(0.0f, getWeaponScore(stack));

            if (damage > maxDamage) {
                maxDamage = damage;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private void lookAtEntity(Minecraft client, Entity target) {
        if (target == null)
            return;
        Vec3 eyePos = target.getEyePosition();
        double d = eyePos.x - client.player.getX();
        double e = eyePos.y - client.player.getEyeY();
        double f = eyePos.z - client.player.getZ();
        double g = Math.sqrt(d * d + f * f);
        float pitch = (float) (-(Math.atan2(e, g) * 57.2957763671875));
        float yaw = (float) (Math.atan2(f, d) * 57.2957763671875) - 90.0F;

        client.player.setYRot(yaw);
        client.player.setXRot(pitch);
    }

    private boolean isLookingAt(Entity observer, Entity target) {
        Vec3 vec3d = observer.getViewVector(1.0F).normalize();
        Vec3 vec3d2 = new Vec3(target.getX() - observer.getX(), target.getEyeY() - observer.getEyeY(),
                target.getZ() - observer.getZ());
        vec3d2 = vec3d2.normalize();
        double e = vec3d.dot(vec3d2);
        return e > 0.5; // Threshold for "looking at"
    }

    private int findItemInInventory(Player player, Item item) {
        for (int i = 0; i < player.getInventory().getContainerSize(); ++i) {
            if (player.getInventory().getItem(i).is(item)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void stop(Minecraft client) {
        LOGGER.info("AttackSkill stopped.");
        stopChase(client);
        // Release all keys
        if (client.options != null) {
            client.options.keyUp.setDown(false);
            client.options.keySprint.setDown(false);
            client.options.keyJump.setDown(false);
            client.options.keyUse.setDown(false);
            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);
            // Attack key is no longer used, but ensure released just in case
            client.options.keyAttack.setDown(false);
        }
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public boolean holdsHead() {
        return !finished && setupDone && targetEntity != null;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("target_id", targetId);
        if (targetEntity != null) {
            json.addProperty("target_name", targetEntity.getType().getDescription().getString());
            json.addProperty("target_alive", targetEntity.isAlive());
        }
        String who = targetEntity != null ? targetEntity.getType().getDescription().getString()
                : targetName != null ? targetName : "the target";
        if (message.isEmpty()) {
            if ("FAILURE_TARGET_TOO_FAR".equals(result)) {
                message = who + " got more than 20 blocks away";
            } else if ("FAILURE_NOT_FOUND".equals(result)) {
                message = "no " + who + " anywhere in sight";
            } else if (targetEntity != null && !targetEntity.isAlive()) {
                message = "killed " + who;
            } else {
                message = "stopped fighting " + who;
            }
        }
        json.addProperty("message", message);
        return json;
    }
}
