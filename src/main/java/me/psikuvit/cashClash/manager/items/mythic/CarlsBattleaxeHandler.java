package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import me.psikuvit.cashClash.util.items.ItemUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Carl's Battleaxe - a right-click throw (Demolition) that catches and drags enemies, a
 * shift+right-click spinning melee attack (Orbit Cleaver), and a visual Item Display axe used
 * for both.
 */
public class CarlsBattleaxeHandler extends MythicItemHandler {

    private final Set<UUID> spinningPlayers;
    private final Set<UUID> carlsThrowing;
    private final Map<UUID, ItemStack> carlsStashedAxe;
    private final Map<UUID, Integer> carlsStashedSlot;
    private final Map<UUID, Entity> carlsThrowCarriers;
    private final Map<UUID, ItemDisplay> carlsThrowDisplays;

    public CarlsBattleaxeHandler(MythicItemManager manager) {
        super(manager);
        this.spinningPlayers = ConcurrentHashMap.newKeySet();
        this.carlsThrowing = ConcurrentHashMap.newKeySet();
        this.carlsStashedAxe = new ConcurrentHashMap<>();
        this.carlsStashedSlot = new ConcurrentHashMap<>();
        this.carlsThrowCarriers = new ConcurrentHashMap<>();
        this.carlsThrowDisplays = new ConcurrentHashMap<>();
    }

    /**
     * Activate Carl's Battleaxe spinning attack, Orbit Cleaver (shift+right-click).
     * Player spins the axe around their body, slowed down, dealing high damage to nearby enemies.
     * Includes a spinning Item Display visual effect.
     */
    public void activateCarlsSpinAttack(Player attacker) {
        UUID uuid = attacker.getUniqueId();

        Messages.debug(attacker, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Spin attack activated");

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.CARLS_BATTLEAXE_SLASH)) {
            Messages.debug(attacker, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Spin attack on cooldown - " + cooldownManager.getRemainingCooldownSeconds(uuid, CooldownManager.Keys.CARLS_BATTLEAXE_SLASH) + "s");
            manager.flashCooldown(attacker);
            return;
        }

        if (spinningPlayers.contains(uuid)) {
            Messages.send(attacker, "mythic.carls-battleaxe-already-spinning");
            return;
        }

        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.CARLS_BATTLEAXE_SLASH, cfg.getCarlsSpinCooldown());
        spinningPlayers.add(uuid);

        int slownessLevel = cfg.getCarlsSpinSlownessLevel();
        if (slownessLevel > 0) {
            CashClashPlayer.applyEffect(attacker, PotionEffectType.SLOWNESS, cfg.getCarlsSpinDuration(), slownessLevel - 1);
        }

        Messages.send(attacker, "mythic.carls-battleaxe-activated");
        SoundUtils.play(attacker, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.5f, 1.5f);

        // Spawn the spinning axe display
        ItemDisplay axeDisplay = spawnSpinningAxeDisplay(attacker);

        // Start the spin attack runnable
        final int duration = cfg.getCarlsSpinDuration();
        final double damage = cfg.getCarlsSpinDamage();
        final double radius = cfg.getCarlsSpinRadius();
        final int hitInterval = cfg.getCarlsSpinHitInterval();
        final Set<UUID> recentlyHit = new HashSet<>();

        BukkitRunnable spinRunnable = new BukkitRunnable() {
            int ticks = 0;
            double angle = 0;
            double heightOffset = 0;
            boolean goingUp = true;

            @Override
            public void run() {
                if (ticks >= duration || !attacker.isOnline() || attacker.isDead() || !spinningPlayers.contains(uuid)) {
                    cleanup();
                    return;
                }
                // No event fires for a player's own inventory - it can only be closed back
                attacker.closeInventory();

                // Update axe display position - spin around player and bob up/down
                if (axeDisplay.isValid()) {
                    angle += Math.PI / 8; // Spin speed

                    // Bob up and down
                    if (goingUp) {
                        heightOffset += 0.05;
                        if (heightOffset >= 0.5) goingUp = false;
                    } else {
                        heightOffset -= 0.05;
                        if (heightOffset <= -0.3) goingUp = true;
                    }

                    double x = Math.cos(angle) * 1.2;
                    double z = Math.sin(angle) * 1.2;
                    Location newLoc = attacker.getLocation().add(x, 1.5 + heightOffset, z);
                    axeDisplay.teleport(newLoc);

                    // Display entities are oriented entirely through the Transformation - the
                    // entity's own yaw/pitch (setRotation) isn't part of how they're rendered, so
                    // this never actually turned to face the player or spin. Rebuild the facing
                    // quaternion (orbit-facing yaw + continuous spin) every tick instead.
                    float yaw = (float) Math.toDegrees(Math.atan2(-x, -z));
                    float spinYaw = yaw + (ticks * 15);
                    Quaternionf rotation = new Quaternionf()
                            .rotationYXZ((float) Math.toRadians(spinYaw), 0f, 0f)
                            .rotateX((float) Math.toRadians(-90)); // vertical, tip up
                    Transformation t = axeDisplay.getTransformation();
                    axeDisplay.setTransformation(new Transformation(t.getTranslation(), rotation, t.getScale(), t.getRightRotation()));
                }

                // Deal damage every hitInterval ticks
                if (ticks % hitInterval == 0) {
                    recentlyHit.clear();

                    for (Entity entity : attacker.getNearbyEntities(radius, radius, radius)) {
                        if (!AbilityTargets.isEnemy(attacker, entity)) continue;
                        LivingEntity victim = (LivingEntity) entity;
                        if (recentlyHit.contains(victim.getUniqueId())) continue;

                        // Deal damage
                        victim.damage(damage, attacker);
                        recentlyHit.add(victim.getUniqueId());

                        // Visual feedback
                        SoundUtils.playAt(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 1.0f, 1.0f);
                        ParticleUtils.hitFeedback(victim.getLocation(), 15, 0.3);
                        Messages.debug(attacker, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Spin hit " + victim.getName() + " for " + damage + " damage");
                    }
                }

                // Spinning particles around player
                if (ticks % 2 == 0) {
                    ParticleUtils.spinSweep(attacker.getLocation(), angle, radius);
                }

                // Sound every 10 ticks
                if (ticks % 10 == 0) {
                    SoundUtils.playAt(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.2f);
                }

                ticks++;
            }

            private void cleanup() {
                spinningPlayers.remove(uuid);
                if (axeDisplay.isValid()) {
                    axeDisplay.remove();
                }
                CashClashPlayer.removeEffect(attacker, PotionEffectType.SLOWNESS);
                Messages.send(attacker, "mythic.carls-battleaxe-ended");
                cancel();
            }
        };
        SchedulerUtils.runTaskTimer(spinRunnable, 0L, 1L);

        Messages.debug(attacker, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Spin attack started! Duration: " + (duration / 20) + "s, Damage: " + damage + ", Radius: " + radius);
    }

    /**
     * Spawn an ItemDisplay entity showing Carl's Battleaxe spinning around the player.
     */
    private ItemDisplay spawnSpinningAxeDisplay(Player player) {
        // Y offset raised from 1.0: the vertical (handle-down) 1.5x-scaled item was rendering
        // with roughly half its height below this anchor point, sinking it into the ground.
        Location spawnLoc = player.getLocation().add(1.2, 1.5, 0);

        return player.getWorld().spawn(spawnLoc, ItemDisplay.class, display -> {
            // Create the axe item
            ItemStack axe = new ItemStack(Material.NETHERITE_AXE);
            CustomModelDataMapper.applyCustomModel(axe, MythicItem.CARLS_BATTLEAXE);
            display.setItemStack(axe);

            // Set the transformation for vertical orientation (handle facing player)
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);

            // Make it larger and rotate to vertical (handle down)
            Transformation transform = display.getTransformation();
            Quaternionf leftRotation = new Quaternionf();
            leftRotation.rotateX((float) Math.toRadians(90)); // Rotate to vertical

            display.setTransformation(new Transformation(
                    transform.getTranslation(),
                    leftRotation,
                    new Vector3f(1.5f, 1.5f, 1.5f), // Scale up
                    transform.getRightRotation()
            ));

            display.setBillboard(Display.Billboard.FIXED);
            display.setBrightness(new Display.Brightness(15, 15));
        });
    }

    /**
     * Check if a player is currently in a spin attack.
     */
    public boolean isSpinning(UUID playerId) {
        return spinningPlayers.contains(playerId);
    }

    /**
     * Ends a running spin early (the axe moved to the off hand); the spin's own task cleans up
     * on its next tick.
     */
    public void stopSpin(Player player) {
        if (spinningPlayers.remove(player.getUniqueId())) {
            Messages.debug(player, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Spin cancelled - axe moved to the off hand");
        }
    }

    /**
     * Carl's Battleaxe Throw, Demolition (right-click). The axe leaves the player's hand and flies
     * out up to {@code distance} blocks (or until it hits a wall), catching enemies along the
     * way; it then reverses and drags any caught players back, releasing + damaging them once
     * within {@code release-distance} of the thrower, and the axe reappears in their hand.
     */
    public void useCarlsThrow(Player player) {
        UUID uuid = player.getUniqueId();

        if (carlsThrowing.contains(uuid)) return;

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.CARLS_BATTLEAXE_THROW)) {
            manager.flashCooldown(player);
            return;
        }

        ItemStack axe = player.getInventory().getItemInMainHand();
        if (PDCDetection.getMythic(axe) != MythicItem.CARLS_BATTLEAXE) return;

        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.CARLS_BATTLEAXE_THROW, cfg.getCarlsThrowCooldown());
        carlsThrowing.add(uuid);
        carlsStashedAxe.put(uuid, axe.clone());
        carlsStashedSlot.put(uuid, player.getInventory().getHeldItemSlot());
        player.getInventory().setItemInMainHand(null);

        Messages.send(player, "mythic.carls-battleaxe-throw-activated");
        SoundUtils.play(player, Sound.ENTITY_WITHER_SHOOT, 1.0f, 0.6f);

        Location startLoc = player.getEyeLocation();
        Snowball carrier = player.getWorld().spawn(startLoc, Snowball.class, s -> {
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setPersistent(false);
            s.setSilent(true);
            s.setVisibleByDefault(false);
            s.setShooter(player);
        });
        ItemDisplay display = spawnThrownAxeDisplay(startLoc);
        carlsThrowCarriers.put(uuid, carrier);
        carlsThrowDisplays.put(uuid, display);

        double maxDistance = cfg.getCarlsThrowDistance();
        double stepSize = cfg.getCarlsThrowSpeedPerTick();
        double catchRadius = cfg.getCarlsThrowCatchRadius();
        double releaseDistance = cfg.getCarlsThrowReleaseDistance();
        double damage = cfg.getCarlsThrowDamage();

        BukkitRunnable throwRunnable = new BukkitRunnable() {
            final Vector direction = startLoc.getDirection().normalize();
            double traveled = 0;
            boolean returning = false;
            final List<LivingEntity> caught = new ArrayList<>();

            @Override
            public void run() {
                if (!player.isOnline() || !carrier.isValid()) {
                    finish(false);
                    return;
                }

                Location carrierLoc = carrier.getLocation();

                if (!returning) {
                    Location nextLoc = carrierLoc.clone().add(direction.clone().multiply(stepSize));
                    traveled += stepSize;
                    boolean hitWall = nextLoc.getBlock().getType().isSolid() || PayloadObstacles.isInside(nextLoc);
                    moveTo(nextLoc, direction);

                    for (Entity entity : carrier.getNearbyEntities(catchRadius, catchRadius, catchRadius)) {
                        if (!AbilityTargets.isEnemy(player, entity)) continue;
                        LivingEntity target = (LivingEntity) entity;
                        if (caught.contains(target)) continue;
                        caught.add(target);
                        manager.getHandler(GoblinSpearHandler.class).stopChargeEarly(target);
                        AbilityTargets.playSound(target, Sound.ENTITY_PLAYER_HURT, 1.0f, 1.0f);
                        Messages.debug(player, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Throw caught " + target.getName());
                    }

                    if (hitWall || traveled >= maxDistance) {
                        returning = true;
                    }
                } else {
                    Vector toAnchor = startLoc.toVector().subtract(carrierLoc.toVector());
                    double distanceToAnchor = toAnchor.length();
                    if (distanceToAnchor <= releaseDistance) {
                        finish(true);
                        return;
                    }
                    Vector returnDir = toAnchor.normalize();
                    Location nextLoc = carrierLoc.clone().add(returnDir.clone().multiply(stepSize));
                    moveTo(nextLoc, returnDir);
                }

                // Drag caught players along every tick once caught, centered on the axe rather
                // than standing on top of it
                Location dragLoc = carrier.getLocation();
                for (LivingEntity c : caught) {
                    if (!AbilityTargets.isPresent(c)) continue;
                    manager.getHandler(GoblinSpearHandler.class).interruptCaught(c);
                    c.teleport(dragLoc);
                }

                ParticleUtils.spawnDust(carrier.getLocation(), Color.fromRGB(150, 150, 160), 1.0f, 4, 0.15);
            }

            private void moveTo(Location nextLoc, Vector facing) {
                carrier.teleport(nextLoc);
                if (display.isValid()) {
                    display.teleport(nextLoc);
                    float yaw = (float) Math.toDegrees(Math.atan2(-facing.getX(), -facing.getZ()));
                    Quaternionf rotation = new Quaternionf()
                            .rotationYXZ((float) Math.toRadians(yaw), 0f, 0f)
                            .rotateX((float) Math.toRadians(-90)); // vertical, tip up
                    Transformation t = display.getTransformation();
                    display.setTransformation(new Transformation(t.getTranslation(), rotation, t.getScale(), t.getRightRotation()));
                }
            }

            private void finish(boolean natural) {
                cancel();
                carlsThrowing.remove(uuid);
                carlsThrowCarriers.remove(uuid);
                carlsThrowDisplays.remove(uuid);
                if (carrier.isValid()) carrier.remove();
                if (display.isValid()) display.remove();

                if (natural && !caught.isEmpty()) {
                    for (LivingEntity c : caught) {
                        if (!AbilityTargets.isPresent(c)) continue;
                        c.setNoDamageTicks(0);
                        c.setMaximumNoDamageTicks(0);
                        Vector preDamageVelocity = c.getVelocity();
                        c.damage(damage, player);
                        c.setVelocity(preDamageVelocity);
                        SchedulerUtils.runTaskLater(() -> {
                            if (AbilityTargets.isPresent(c)) c.setMaximumNoDamageTicks(20);
                        }, 1L);
                        ParticleUtils.damageIndicator(c.getLocation().add(0, 1, 0), 20, 0.5);
                        AbilityTargets.playSound(c, Sound.ENTITY_PLAYER_HURT, 1.0f, 0.8f);
                    }
                    Messages.send(player, "mythic.carls-battleaxe-throw-hit", "{enemy_count}", String.valueOf(caught.size()));
                }

                restoreStashedAxe(player, uuid);
                Messages.debug(player, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Throw ended, caught " + caught.size() + " players");
            }
        };

        BukkitTask task = SchedulerUtils.runTaskTimer(throwRunnable, 0L, 1L);
        manager.trackTask(uuid, task);
    }

    /**
     * Returns the stashed axe to the exact hotbar slot it was thrown from, rather than whatever
     * slot the player currently has selected. If a different item has since ended up in that
     * slot, it's moved to the general inventory (dropped if full) instead of being overwritten.
     */
    private void restoreStashedAxe(Player player, UUID uuid) {
        ItemStack stashed = carlsStashedAxe.remove(uuid);
        Integer slot = carlsStashedSlot.remove(uuid);
        if (stashed == null || !player.isOnline()) return;

        if (slot == null) {
            player.getInventory().setItemInMainHand(stashed);
            return;
        }

        ItemStack occupying = player.getInventory().getItem(slot);
        if (occupying != null && !occupying.getType().isAir()) {
            ItemUtils.returnItemToInventoryOrDrop(player, occupying.clone());
        }
        player.getInventory().setItem(slot, stashed);
    }

    /**
     * Spawn a (non-spinning) ItemDisplay axe for the Throw ability, oriented per-tick towards
     * the direction of travel by the caller.
     */
    private ItemDisplay spawnThrownAxeDisplay(Location loc) {
        return loc.getWorld().spawn(loc, ItemDisplay.class, display -> {
            ItemStack axe = new ItemStack(Material.NETHERITE_AXE);
            CustomModelDataMapper.applyCustomModel(axe, MythicItem.CARLS_BATTLEAXE);
            display.setItemStack(axe);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);

            Transformation transform = display.getTransformation();
            Quaternionf leftRotation = new Quaternionf();
            leftRotation.rotateX((float) Math.toRadians(90));
            display.setTransformation(new Transformation(
                    transform.getTranslation(),
                    leftRotation,
                    new Vector3f(1.3f, 1.3f, 1.3f),
                    transform.getRightRotation()
            ));
            display.setBillboard(Display.Billboard.FIXED);
            display.setBrightness(new Display.Brightness(15, 15));
        });
    }

    /**
     * Handle Carl's Battleaxe critical hit launch.
     * Critical hits (while falling) launch enemies into the air.
     * 10 second cooldown.
     */
    public void handleCarlsCriticalHit(Player attacker, LivingEntity victim) {
        // Launch ability removed - now just deals normal critical damage
        Messages.debug(attacker, Messages.DebugCategory.MYTHIC, "CARLS_BATTLEAXE: Critical hit detected (launch disabled)");

        SoundUtils.play(attacker, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 0.8f);
        ParticleUtils.crit(victim.getLocation().add(0, 1, 0), 20, 0.5);
    }

    @Override
    public List<HudSegment> hudSegments(Player player) {
        List<HudSegment> segments = new ArrayList<>();
        UUID uuid = player.getUniqueId();
        addCooldownSegment(segments, uuid, CooldownManager.Keys.CARLS_BATTLEAXE_SLASH, "spin");
        addCooldownSegment(segments, uuid, CooldownManager.Keys.CARLS_BATTLEAXE_THROW, "throw");
        return segments;
    }

    @Override
    public void cleanup() {
        spinningPlayers.clear();

        carlsThrowCarriers.values().forEach(carrier -> {
            if (carrier != null && carrier.isValid()) carrier.remove();
        });
        carlsThrowCarriers.clear();
        carlsThrowDisplays.values().forEach(display -> {
            if (display != null && display.isValid()) display.remove();
        });
        carlsThrowDisplays.clear();
        carlsThrowing.clear();
        carlsStashedAxe.clear();
        carlsStashedSlot.clear();
    }

    @Override
    public void cleanupPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        spinningPlayers.remove(uuid);

        if (carlsThrowing.remove(uuid)) {
            Entity carrier = carlsThrowCarriers.remove(uuid);
            if (carrier != null && carrier.isValid()) carrier.remove();

            ItemDisplay display = carlsThrowDisplays.remove(uuid);
            if (display != null && display.isValid()) display.remove();

            restoreStashedAxe(player, uuid);
        }
    }
}
