package com.example.beacraft.skills;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.example.beacraft.ActionManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.SwordItem;
import net.minecraft.item.AxeItem;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.screen.slot.SlotActionType;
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

    // Setup Phase Variables
    private boolean setupDone = false;
    private int setupTimer = 0;
    private int setupStep = 0;

    @Override
    public void start(JsonObject params, MinecraftClient client) {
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
            if (client.world != null) {
                targetEntity = client.world.getEntityById(targetId);
            }
            LOGGER.info("AttackSkill initialized with Target ID: " + targetId);
        } else if (targetParam.isJsonPrimitive() && targetParam.getAsJsonPrimitive().isString()) {
            // CASE 2: Name (IGN) - Only for Players OR Generic Entity Type (e.g. "cow",
            // "minecraft:cow")
            targetName = targetParam.getAsString();
            boolean foundPlayer = false;

            // 2a. Try to find Player first
            if (client.world != null) {
                for (PlayerEntity p : client.world.getPlayers()) {
                    if (p.getName().getString().equalsIgnoreCase(targetName)) {
                        targetEntity = p;
                        foundPlayer = true;
                        break;
                    }
                }
            }

            // 2b. If not a player, try to find nearest Entity by Type
            if (!foundPlayer && client.world != null) {
                String searchId = targetName.toLowerCase();
                if (!searchId.contains(":")) {
                    searchId = "minecraft:" + searchId;
                }
                final String finalSearchId = searchId;

                // Iterate all entities to find nearest matching type
                double closestDist = Double.MAX_VALUE;
                Entity closest = null;

                for (Entity e : client.world.getEntities()) {
                    // Check if entity type matches
                    String typeId = net.minecraft.registry.Registries.ENTITY_TYPE.getId(e.getType()).toString();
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
                            "Found nearest entity for '" + targetName + "': " + closest.getType().getName().getString()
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
    public void tick(MinecraftClient client) {
        if (finished)
            return;
        if (client.player == null || client.world == null)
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
                // If still not found, keep searching.
                // In a real scenario, we might want a timeout.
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

        // Death Check (Player)
        if (client.player.getHealth() <= 0.0f || !client.player.isAlive()) {
            LOGGER.info("Player is dead. Sending death event.");

            JsonObject deathEvent = new JsonObject();
            deathEvent.addProperty("type", "game_event");
            deathEvent.addProperty("event_name", "death");

            JsonObject details = new JsonObject();
            // Try to find killer? Hard client-side without mixin on damage packet.
            // Just say "unknown" or "Entity" for now if we don't have recent damage source.
            // We can assume it might be the target if we are fighting.
            if (targetEntity != null) {
                details.addProperty("killer", targetEntity.getType().getName().getString());
            } else {
                details.addProperty("killer", "unknown");
            }

            JsonObject coords = new JsonObject();
            coords.addProperty("x", client.player.getBlockX());
            coords.addProperty("y", client.player.getBlockY());
            coords.addProperty("z", client.player.getBlockZ());
            details.add("coordinates", coords);

            deathEvent.add("details", details);

            ActionManager.broadcast(deathEvent.toString());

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
        handleMovement(client, dist);

        // FASE C & D: Attack & Defense
        handleCombatAction(client, dist);
    }

    private boolean handleAutoHeal(MinecraftClient client) {
        // 0. If we are already consuming an item, keep doing it until full or healthy
        // enough
        if (client.player.isUsingItem()) {
            // Check if what we are using is actually food/healing
            ItemStack using = client.player.getActiveItem();
            if (using.getItem().getComponents().toString().contains("food") || using.getItem() == Items.GOLDEN_APPLE
                    || using.getItem() == Items.ENCHANTED_GOLDEN_APPLE) {
                // Optimization: If health is full and saturation good, maybe stop?
                // But user wants emergency heal. Let's finish eating.
                client.options.useKey.setPressed(true);
                client.options.forwardKey.setPressed(false);
                client.options.sprintKey.setPressed(false);
                client.options.jumpKey.setPressed(false);

                // STOP EATING IF HEALTHY (> 15.0)
                if (client.player.getHealth() > 15.0f) {
                    client.options.useKey.setPressed(false);
                    client.interactionManager.stopUsingItem(client.player);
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
                client.player.getInventory().selectedSlot = foodSlot;

                // Stop movement to focus on eating (and avoid cancelling by sprint)
                client.options.forwardKey.setPressed(false);
                client.options.sprintKey.setPressed(false);
                client.options.jumpKey.setPressed(false);

                // Press Use
                client.options.useKey.setPressed(true);
                return true;
            } else {
                // No food? formatting fallback
            }
        }
        return false;
    }

    private void handleAutoEquip(MinecraftClient client) {
        // Main Hand: Best DPS
        // User Request: "prediligere la spada... ascia quasi mai"
        // Let's stick to Sword always for now unless we implement the complex random
        // axe logic.
        // User said: "magari quando è contro un player e a random un attacco ogni
        // tanto"
        // For MVP refinement, let's just prioritize Sword heavily.

        int bestWeaponSlot = findBestWeapon(client.player);
        if (bestWeaponSlot != -1 && client.player.getInventory().selectedSlot != bestWeaponSlot) {
            client.player.getInventory().selectedSlot = bestWeaponSlot;
        }

        // Off Hand: Shield logic
        // If VS Player OR (Skeleton/Creeper) -> Equip Shield
        boolean needsShield = false;
        if (targetEntity instanceof PlayerEntity) {
            needsShield = true;
        } else {
            String id = net.minecraft.registry.Registries.ENTITY_TYPE.getId(targetEntity.getType()).toString();
            if (id.contains("skeleton") || id.contains("creeper")) {
                needsShield = true;
            }
        }

        if (needsShield) {
            ItemStack offHand = client.player.getOffHandStack();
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

                    if (client.player.playerScreenHandler != null) {
                        int syncId = client.player.playerScreenHandler.syncId;
                        client.interactionManager.clickSlot(syncId, handlerSlot, 0, SlotActionType.PICKUP,
                                client.player);
                        client.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, client.player); // 45
                                                                                                                  // is
                                                                                                                  // offhand
                        // If cursor has item (what was in offhand), put it back
                        if (!client.player.playerScreenHandler.getCursorStack().isEmpty()) {
                            client.interactionManager.clickSlot(syncId, handlerSlot, 0, SlotActionType.PICKUP,
                                    client.player);
                        }
                    }
                }
            }
        }
    }

    private void handleMovement(MinecraftClient client, double dist) {
        // 1. Aim-Lock
        lookAtEntity(client, targetEntity);

        // 2. Distance Manager
        if (dist > 3.5) {
            client.options.forwardKey.setPressed(true);
            client.options.sprintKey.setPressed(true);
            if (client.player.isOnGround()) {
                client.options.jumpKey.setPressed(true);
            } else {
                client.options.jumpKey.setPressed(false);
            }
            // Disable strafing?
            client.options.leftKey.setPressed(false);
            client.options.rightKey.setPressed(false);
        } else if (dist < 3.0) {
            // Strafing
            client.options.forwardKey.setPressed(false); // Can keep forward lightly? Doc says "Smette di correre"
            client.options.sprintKey.setPressed(false);

            // Random or circular strafing
            long time = System.currentTimeMillis() / 500;
            if (time % 2 == 0) {
                client.options.leftKey.setPressed(true);
                client.options.rightKey.setPressed(false);
            } else {
                client.options.leftKey.setPressed(false);
                client.options.rightKey.setPressed(true);
            }
        }
    }

    private void handleCombatAction(MinecraftClient client, double dist) {
        boolean shielding = false;

        // FASE D: Logic of Defense
        if (client.player.getOffHandStack().isOf(Items.SHIELD) || client.player.getMainHandStack().isOf(Items.SHIELD)) {
            boolean targetLookingAtUs = isLookingAt(targetEntity, client.player);
            // Block if looking at us AND close, OR if very low health (desperate guard)
            boolean lowHealthDefense = client.player.getHealth() <= 10.0f;

            if ((targetLookingAtUs && dist < 4.0) || lowHealthDefense) {
                client.options.useKey.setPressed(true);
                shielding = true;
            } else {
                client.options.useKey.setPressed(false);
            }
        }

        // FASE C: Logic of Attack
        // Attack only if cooldown is full
        if (client.player.getAttackCooldownProgress(0.0f) >= 1.0f) {
            // Release shield momentarily to attack (Block-Hit)
            if (shielding) {
                client.options.useKey.setPressed(false);
            }

            // Crit Logic: Random every 2-5 hits
            boolean shouldCrit = false;
            // Only attempt crit if we are stable (on ground) to start the jump
            if (hitsUntilCrit <= 0 && client.player.isOnGround()) {
                shouldCrit = true;
                hitsUntilCrit = 2 + (int) (Math.random() * 4);
                client.player.jump();
                // Note: Actual crit requires falling.
                // With direct attackEntity, if we attack immediately after jump, we are rising
                // (not crit).
                // But for responsiveness, we attack now.
                // Maybe delay attack to next tick? For now, instant attack is better than NO
                // attack.
            }

            // DIRECT ATTACK via InteractionManager (More reliable than key pres)
            client.interactionManager.attackEntity(client.player, targetEntity);
            client.player.swingHand(Hand.MAIN_HAND);

            // Decrement crit counter if we just hit (approximated by attempt)
            if (hitsUntilCrit > 0)
                hitsUntilCrit--;

        } else {
            // No need to release keys since we use direct interaction
        }
    }

    // --- SETUP HELPER ---
    private void performSetup(MinecraftClient client) {
        if (setupTimer > 0) {
            setupTimer--;
            return;
        }

        if (client.player.currentScreenHandler != client.player.playerScreenHandler) {
            client.player.closeHandledScreen();
            setupTimer = 5;
            return;
        }

        int syncId = client.player.playerScreenHandler.syncId;

        // Armor Slots in PlayerScreenHandler:
        // 5: Helmet, 6: Chestplate, 7: Leggings, 8: Boots

        switch (setupStep) {
            case 0: // Helmet (Slot 5)
                equipBestArmor(client, net.minecraft.item.ArmorItem.Type.HELMET, 5, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 1: // Chestplate (Slot 6)
                equipBestArmor(client, net.minecraft.item.ArmorItem.Type.CHESTPLATE, 6, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 2: // Leggings (Slot 7)
                equipBestArmor(client, net.minecraft.item.ArmorItem.Type.LEGGINGS, 7, syncId);
                setupStep++;
                setupTimer = 3;
                break;
            case 3: // Boots (Slot 8)
                equipBestArmor(client, net.minecraft.item.ArmorItem.Type.BOOTS, 8, syncId);
                setupStep++;
                setupTimer = 3;
                break;

            case 4: // Equip Shield to Offhand
                ItemStack off = client.player.getOffHandStack();
                if (off.getItem() != Items.SHIELD) {
                    int shieldSlot = findItemInInventory(client.player, Items.SHIELD);
                    if (shieldSlot != -1) {
                        // Swap logic
                        int handlerSlot = (shieldSlot < 9) ? 36 + shieldSlot : shieldSlot;
                        client.interactionManager.clickSlot(syncId, handlerSlot, 0, SlotActionType.PICKUP,
                                client.player);
                        client.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, client.player);
                        if (!client.player.playerScreenHandler.getCursorStack().isEmpty()) {
                            client.interactionManager.clickSlot(syncId, handlerSlot, 0, SlotActionType.PICKUP,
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

                // 0-35 in PlayerInventory (includes Hotbar 0-8 + Main 9-35)
                for (int i = 0; i < 36; i++) {
                    ItemStack stack = client.player.getInventory().getStack(i);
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
                    int currentHotbarInvIndex = client.player.getInventory().selectedSlot;

                    // Convert to ScreenHandler slots for clickSlot
                    // Inv 0-8 -> 36-44
                    // Inv 9-35 -> 9-35

                    int sourceHandlerSlot = bestSlotInv; // 9-35 maps 1:1
                    int targetHandlerSlot = 36 + currentHotbarInvIndex;

                    client.interactionManager.clickSlot(syncId, sourceHandlerSlot, 0, SlotActionType.PICKUP,
                            client.player);
                    client.interactionManager.clickSlot(syncId, targetHandlerSlot, 0, SlotActionType.PICKUP,
                            client.player);
                    if (!client.player.playerScreenHandler.getCursorStack().isEmpty()) {
                        client.interactionManager.clickSlot(syncId, sourceHandlerSlot, 0, SlotActionType.PICKUP,
                                client.player);
                    }
                }

                setupDone = true;
                LOGGER.info("Setup: Complete");
                break;
        }
    }

    private float getWeaponScore(ItemStack stack) {
        if (stack.isEmpty())
            return -1.0f;
        float damage = 0;
        // Prefer Sword heavily (+100 bias)
        if (stack.getItem() instanceof SwordItem) {
            damage = ((SwordItem) stack.getItem()).getMaterial().getAttackDamage() + 3 + 100;
        } else if (stack.getItem() instanceof AxeItem) {
            damage = ((AxeItem) stack.getItem()).getMaterial().getAttackDamage() + 6;
        }
        return damage;
    }

    private void equipBestArmor(MinecraftClient client, net.minecraft.item.ArmorItem.Type type, int armorSlotId,
            int syncId) {
        // 1. Check current item value
        ItemStack current = client.player.playerScreenHandler.getSlot(armorSlotId).getStack();
        int currentScore = getArmorScore(current);

        // 2. Find best in inventory
        int bestSlot = -1;
        int bestScore = currentScore;

        // Scan Main Inv (9-35) + Hotbar (36-44)
        for (int i = 9; i <= 44; i++) {
            ItemStack stack = client.player.playerScreenHandler.getSlot(i).getStack();
            if (stack.getItem() instanceof net.minecraft.item.ArmorItem) {
                net.minecraft.item.ArmorItem armor = (net.minecraft.item.ArmorItem) stack.getItem();
                if (armor.getType() == type) {
                    int score = getArmorScore(stack);
                    if (score > bestScore) {
                        bestScore = score;
                        bestSlot = i;
                    }
                }
            }
        }

        // 3. Swap if better found
        if (bestSlot != -1) {
            LOGGER.info("Equipping better armor for slot " + armorSlotId + " from " + bestSlot);
            client.interactionManager.clickSlot(syncId, bestSlot, 0, SlotActionType.PICKUP, client.player);
            client.interactionManager.clickSlot(syncId, armorSlotId, 0, SlotActionType.PICKUP, client.player);
            // Put back old armor (now on cursor) into the inventory slot source
            if (!client.player.playerScreenHandler.getCursorStack().isEmpty()) {
                client.interactionManager.clickSlot(syncId, bestSlot, 0, SlotActionType.PICKUP, client.player);
            }
        }
    }

    private int getArmorScore(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.item.ArmorItem))
            return 0;
        net.minecraft.item.ArmorItem armor = (net.minecraft.item.ArmorItem) stack.getItem();
        return armor.getProtection();
    }

    // --- Helpers ---

    private void locateTarget(MinecraftClient client) {
        if (targetId != -1) {
            targetEntity = client.world.getEntityById(targetId);
        } else if (targetName != null) {
            boolean foundPlayer = false;
            for (PlayerEntity p : client.world.getPlayers()) {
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

                for (Entity e : client.world.getEntities()) {
                    String typeId = net.minecraft.registry.Registries.ENTITY_TYPE.getId(e.getType()).toString();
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

    private int findBestHealingItem(PlayerEntity player) {
        // Priority: Enchanted Gapple > Gapple > Golden Carrot > Meat > Food
        int bestSlot = -1;
        int bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isEmpty())
                continue;

            int score = 0;
            Item item = stack.getItem();
            String id = net.minecraft.registry.Registries.ITEM.getId(item).toString();

            if (item == Items.ENCHANTED_GOLDEN_APPLE)
                score = 1000;
            else if (item == Items.GOLDEN_APPLE)
                score = 900;
            else if (item == Items.GOLDEN_CARROT)
                score = 800;
            else if (item.getComponents().toString().contains("food")) {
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

    private int findBestWeapon(PlayerEntity player) {
        int bestSlot = -1;
        float maxDamage = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            // Prefer Sword heavily (+100 bias)
            float damage = 0;
            if (stack.getItem() instanceof SwordItem) {
                damage = ((SwordItem) stack.getItem()).getMaterial().getAttackDamage() + 3 + 100;
            } else if (stack.getItem() instanceof AxeItem) {
                damage = ((AxeItem) stack.getItem()).getMaterial().getAttackDamage() + 6;
            }

            if (damage > maxDamage) {
                maxDamage = damage;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private void lookAtEntity(MinecraftClient client, Entity target) {
        if (target == null)
            return;
        Vec3d eyePos = target.getEyePos();
        double d = eyePos.x - client.player.getX();
        double e = eyePos.y - client.player.getEyeY();
        double f = eyePos.z - client.player.getZ();
        double g = Math.sqrt(d * d + f * f);
        float pitch = (float) (-(Math.atan2(e, g) * 57.2957763671875));
        float yaw = (float) (Math.atan2(f, d) * 57.2957763671875) - 90.0F;

        client.player.setYaw(yaw);
        client.player.setPitch(pitch);
    }

    private boolean isLookingAt(Entity observer, Entity target) {
        Vec3d vec3d = observer.getRotationVec(1.0F).normalize();
        Vec3d vec3d2 = new Vec3d(target.getX() - observer.getX(), target.getEyeY() - observer.getEyeY(),
                target.getZ() - observer.getZ());
        vec3d2 = vec3d2.normalize();
        double e = vec3d.dotProduct(vec3d2);
        return e > 0.5; // Threshold for "looking at"
    }

    private int findItemInInventory(PlayerEntity player, Item item) {
        for (int i = 0; i < player.getInventory().main.size(); ++i) {
            if (player.getInventory().main.get(i).isOf(item)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void stop(MinecraftClient client) {
        LOGGER.info("AttackSkill stopped.");
        // Release all keys
        if (client.options != null) {
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
            client.options.jumpKey.setPressed(false);
            client.options.useKey.setPressed(false);
            client.options.leftKey.setPressed(false);
            client.options.rightKey.setPressed(false);
            // Attack key is no longer used, but ensure released just in case
            client.options.attackKey.setPressed(false);
        }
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
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("target_id", targetId);
        if (targetEntity != null) {
            json.addProperty("target_name", targetEntity.getType().getName().getString());
            json.addProperty("target_alive", targetEntity.isAlive());
        }
        json.addProperty("message", "Attack routine finished");
        return json;
    }
}
