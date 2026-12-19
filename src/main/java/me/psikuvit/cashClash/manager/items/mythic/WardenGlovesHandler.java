package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.game.TimerDisplayUtils;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Warden Gloves - hits like a diamond sword, with a right-click shockwave cone and a
 * shift+right-click Rising Fury ability. Melee damage/speed is diamond-sword-equivalent at all
 * times (see {@link MythicItemManager#createMythicItem}); Rising Fury adds stacking reach on
 * landed hits on top of that baseline. Holding the gloves
 * occupies both hands - the off-hand item is stashed and shown a cosmetic paired glove for as
 * long as the gloves stay in the main hand.
 */
public class WardenGlovesHandler extends MythicItemHandler {

    private static final NamespacedKey[] RISING_FURY_REACH_STACK_KEYS = {
            Keys.WARDEN_REACH_STACK_1,
            Keys.WARDEN_REACH_STACK_2,
            Keys.WARDEN_REACH_STACK_3,
    };
    private static final int PRIORITY_RISING_FURY_TIMER = 4;
    // The shockwave's cone: an enemy is in it when its direction's dot with the player's is at least this (about 72 degrees each side)
    private static final double CONE_DOT = 0.3;

    // Both-hands: off-hand item stashed while Warden Gloves is held in the main hand
    private final Map<UUID, ItemStack> wardenStashedOffhand;
    private final Set<UUID> wardenBothHandsActive;

    // Rising Fury
    private final Set<UUID> risingFuryActive;
    private final Map<UUID, Integer> risingFuryHitCount;
    private final Map<UUID, BukkitTask> risingFuryTimeoutTasks;

    private final Set<UUID> shockwaveDamageActive;
    private final RisingFuryIcons furyIcons;

    public WardenGlovesHandler(MythicItemManager manager) {
        super(manager);
        this.wardenStashedOffhand = new ConcurrentHashMap<>();
        this.wardenBothHandsActive = ConcurrentHashMap.newKeySet();
        this.risingFuryActive = ConcurrentHashMap.newKeySet();
        this.risingFuryHitCount = new ConcurrentHashMap<>();
        this.risingFuryTimeoutTasks = new ConcurrentHashMap<>();
        this.shockwaveDamageActive = ConcurrentHashMap.newKeySet();
        this.furyIcons = new RisingFuryIcons(cfg);
    }

    /**
     * Called on every landed melee hit with the gloves. The hit itself is left to vanilla - the
     * item carries diamond-sword damage and speed - so this only feeds Rising Fury's landed-hit
     * tracking (no-op if Rising Fury isn't active). The shockwave's own {@code target.damage}
     * calls come through here too and are skipped, so they don't count as landed hits.
     */
    public void onMeleeHit(Player player) {
        if (shockwaveDamageActive.contains(player.getUniqueId())) return;
        onRisingFuryHit(player);
    }

    /**
     * Warden Gloves shockwave attack (Right-click ability).
     * Unleashes shockwave dealing damage + big knockback in cone.
     */
    public void useWardenShockwave(Player player) {
        UUID uuid = player.getUniqueId();

        Messages.debug(player, DebugCategory.MYTHIC, "WARDEN_GLOVES: Shockwave ability triggered");

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.WARDEN_SHOCKWAVE)) {
            Messages.debug(player, DebugCategory.MYTHIC, "WARDEN_GLOVES: Shockwave on cooldown - " + cooldownManager.getRemainingCooldownSeconds(uuid, CooldownManager.Keys.WARDEN_SHOCKWAVE) + "s");
            manager.flashCooldown(player);
            return;
        }

        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.WARDEN_SHOCKWAVE, cfg.getWardenShockwaveCooldown());

        Location loc = player.getLocation();
        Vector direction = loc.getDirection().setY(0).normalize();

        int range = cfg.getWardenShockwaveRange();
        sonicBoomWave(loc.clone().add(0, 1, 0), direction, range);
        SoundUtils.playAt(loc, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.0f);

        int hitCount = 0;

        // Damage and knockback enemies in cone
        for (LivingEntity target : AbilityTargets.enemiesNear(player, loc, range, 4, range)) {
            // Check if target is in front of player (cone check)
            Vector toTarget = target.getLocation().toVector().subtract(player.getLocation().toVector()).normalize();
            if (direction.dot(toTarget) < CONE_DOT) continue;

            double healthBefore = target.getHealth();
            shockwaveDamageActive.add(uuid);
            try {
                target.damage(cfg.getWardenShockwaveDamage(), player);
            } finally {
                shockwaveDamageActive.remove(uuid);
            }
            Messages.debug(player, DebugCategory.MYTHIC, "WARDEN_GLOVES: Shockwave hit " + target.getName() + " at "
                    + String.format("%.1f", target.getLocation().distance(loc)) + " blocks, health lost: "
                    + String.format("%.2f", healthBefore - target.getHealth()));

            Vector knockback = toTarget.multiply(cfg.getWardenKnockbackPower()).setY(0.8);
            target.setVelocity(knockback);
            hitCount++;
        }

        Messages.debug(player, DebugCategory.MYTHIC, "WARDEN_GLOVES: Shockwave hit " + hitCount + " enemies, damage: " + cfg.getWardenShockwaveDamage() + ", cooldown: " + cfg.getWardenShockwaveCooldown() + "s");
        Messages.send(player, "mythic.shockwave-activated");
    }

    /**
     * Sonic booms over the whole area the shockwave hits - the arc of its cone at each distance,
     * out to its range - travelling outward from the player. Many booms rather than one, so a
     * client that drops some particles still shows the wave.
     */
    private void sonicBoomWave(Location origin, Vector direction, int range) {
        double spacing = cfg.getWardenShockwaveVisualSpacing();
        double speed = cfg.getWardenShockwaveVisualBlocksPerTick();
        double halfAngle = Math.acos(CONE_DOT);
        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private double drawn;

            @Override
            public void run() {
                double reach = Math.min(range, drawn + speed);
                for (double distance = drawn + spacing; distance <= reach + 1.0E-6; distance += spacing) {
                    int points = Math.max(1, (int) Math.round(2 * halfAngle * distance / spacing));
                    for (int i = 0; i <= points; i++) {
                        double angle = -halfAngle + 2 * halfAngle * i / points;
                        Vector ray = direction.clone().rotateAroundY(angle).multiply(distance);
                        ParticleUtils.sonicBoom(origin.clone().add(ray));
                    }
                    drawn = distance;
                }
                if (reach >= range || drawn + spacing > range) cancel();
            }
        }, 0L, 1L);
    }

    // ==================== BOTH-HANDS OFF-HAND STASH ====================

    /**
     * Called on a main-hand slot switch. Deferred a tick because {@code PlayerItemHeldEvent}
     * fires <em>before</em> the held slot actually moves - reconciling inline would read the old
     * main-hand item, conclude the gloves are still held, and immediately re-stash the off-hand
     * and put the cosmetic glove back, leaving a glove visibly stuck in the off-hand after
     * switching away.
     */
    public void onHandSwitch(Player player) {
        SchedulerUtils.runTask(() -> {
            if (player.isOnline()) reconcileBothHands(player);
        });
    }

    /**
     * Self-healing both-hands reconciliation, driven entirely by what's actually in the
     * player's hands right now rather than a one-shot transition diff off a mutable "was this
     * active" flag. That flag alone used to be the only source of truth, so anything that moved
     * the real gloves or the untagged cosmetic without going through {@link #onHandSwitch}
     * (inventory drag/shift-click/number-key hotbar-swap while a GUI is open, dropping the item,
     * etc.) desynced it - the real, PDC-tagged item and the cosmetic could then both end up
     * sitting in the inventory at once, looking like a duplicate. Tagging the cosmetic
     * ({@link Keys#WARDEN_GLOVES_COSMETIC}) and re-deriving state from it plus the current
     * main-hand item on every relevant event closes that gap: whatever triggered the call, this
     * converges the off-hand back to "stashed item" xor "cosmetic" to match the main hand.
     */
    public void reconcileBothHands(Player player) {
        UUID uuid = player.getUniqueId();
        boolean holdingWarden = PDCDetection.getMythic(player.getInventory().getItemInMainHand()) == MythicItem.WARDEN_GLOVES;
        ItemStack offhand = player.getInventory().getItemInOffHand();
        boolean offhandIsCosmetic = isCosmeticGlove(offhand);

        if (holdingWarden && !offhandIsCosmetic) {
            wardenStashedOffhand.put(uuid, offhand.getType() != Material.AIR ? offhand.clone() : new ItemStack(Material.AIR));
            player.getInventory().setItemInOffHand(createPairedGloveCosmetic());
            wardenBothHandsActive.add(uuid);
        } else if (!holdingWarden && offhandIsCosmetic) {
            ItemStack stashed = wardenStashedOffhand.remove(uuid);
            player.getInventory().setItemInOffHand(stashed != null ? stashed : new ItemStack(Material.AIR));
            wardenBothHandsActive.remove(uuid);
            endRisingFury(player);
        }
    }

    /**
     * Whether an item is the paired glove shown in the off-hand while the gloves are held.
     */
    public boolean isCosmeticGlove(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(Keys.WARDEN_GLOVES_COSMETIC, PersistentDataType.BYTE);
    }

    /**
     * Whether Warden Gloves' both-hands mode is currently active for a player (main hand holds
     * the real gloves, off-hand holds the cosmetic paired glove). Used to block the vanilla
     * F-key hand swap, which would otherwise silently move the real, PDC-tagged item into the
     * off-hand and leave the untagged cosmetic in the main hand - melee hits with the cosmetic
     * item don't carry the {@code WARDEN_GLOVES} tag, so they'd deal plain vanilla damage with
     * none of this class's Rising Fury logic running, and no debug output either.
     */
    public boolean isBothHandsActive(UUID uuid) {
        return wardenBothHandsActive.contains(uuid);
    }

    private ItemStack createPairedGloveCosmetic() {
        ItemStack item = new ItemStack(MythicItem.WARDEN_GLOVES.getMaterial());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Messages.parse("<light_purple><bold>Warden Gloves</bold></light_purple>"));
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(Keys.WARDEN_GLOVES_COSMETIC, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        CustomModelDataMapper.applyCustomModel(item, MythicItem.WARDEN_GLOVES);
        return item;
    }

    // ==================== RISING FURY ====================

    /**
     * Rising Fury (shift+right-click): Speed I plus stacking reach every 3rd landed hit (max 3
     * stacks/9 hits). It adds no damage - the gloves hit like a diamond sword with or without it.
     * Cancels on weapon swap or after {@code no-hit-timeout-seconds} without landing a hit.
     */
    public void useRisingFury(Player player) {
        UUID uuid = player.getUniqueId();

        if (risingFuryActive.contains(uuid)) return;

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.WARDEN_RISING_FURY)) {
            manager.flashCooldown(player);
            return;
        }

        if (PDCDetection.getMythic(player.getInventory().getItemInMainHand()) != MythicItem.WARDEN_GLOVES) return;

        risingFuryActive.add(uuid);
        risingFuryHitCount.put(uuid, 0);
        applyRisingFuryAttributes(player, 0);

        // Infinite rather than a fixed duration: Rising Fury ends on a no-hit timeout or a weapon
        // swap, not on a clock we could pre-compute here, so endRisingFury owns the removal.
        CashClashPlayer.applyEffect(player, PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0, false, true);

        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.WARDEN_RISING_FURY, cfg.getWardenRisingFuryCooldown());
        Messages.send(player, "mythic.warden-rising-fury-activated");
        ParticleUtils.spawn(Particle.TRIAL_OMEN, player.getLocation().add(0, 1, 0), cfg.getWardenRisingFuryActivationParticles(), 0.5, 0.5, 0.5, 0);
        SoundUtils.play(player, Sound.ENTITY_WARDEN_ROAR, 1.0f, 1.0f);

        resetRisingFuryTimeout(player);
        furyIcons.start(player);
        Messages.debug(player, DebugCategory.MYTHIC, "WARDEN_GLOVES: Rising Fury activated");
    }

    /**
     * Resets (or starts) the no-hit auto-cancel window, and refreshes the action-bar countdown
     * to match. The countdown text is purely visual - this scheduled task is what actually ends
     * the ability at 0.
     */
    private void resetRisingFuryTimeout(Player player) {
        UUID uuid = player.getUniqueId();

        BukkitTask existing = risingFuryTimeoutTasks.remove(uuid);
        if (existing != null && !existing.isCancelled()) existing.cancel();

        int timeoutTicks = cfg.getWardenRisingFuryNoHitTimeoutSeconds() * 20;
        BukkitTask task = SchedulerUtils.runTaskLater(() -> endRisingFury(player), timeoutTicks);
        risingFuryTimeoutTasks.put(uuid, task);
        manager.trackTask(uuid, task);

        TimerDisplayUtils.startCountdownTimer(player, timeoutTicks * 50L, PRIORITY_RISING_FURY_TIMER,
                seconds -> "<gold>⚔ Rising Fury: <yellow>" + seconds + "s</yellow> to land a hit</gold>", null);
    }

    /**
     * Called from {@link #onMeleeHit} on every landed hit - no-op if Rising Fury isn't
     * active. Resets the no-hit timeout and advances the reach-stacking counter.
     */
    private void onRisingFuryHit(Player player) {
        UUID uuid = player.getUniqueId();
        if (!risingFuryActive.contains(uuid)) return;

        resetRisingFuryTimeout(player);

        int maxStacks = cfg.getWardenRisingFuryMaxStacks();
        int hitsPerStack = cfg.getWardenRisingFuryHitsPerStack();
        int maxHits = maxStacks * hitsPerStack;
        int previousHits = risingFuryHitCount.getOrDefault(uuid, 0);
        int hitCount = Math.min(maxHits, previousHits + 1);
        risingFuryHitCount.put(uuid, hitCount);
        int stacks = hitCount / hitsPerStack;

        applyRisingFuryAttributes(player, stacks);

        // Announce only on the hit that actually crosses a stack boundary, not on every third
        // hit once the counter has already been clamped at max.
        if (stacks > previousHits / hitsPerStack) {
            announceReachGain(player, stacks, maxStacks);
        }
    }

    /**
     * Feedback for a reach stack landing - a distinct message and a higher cue at the cap, so the
     * player can tell "another stack" from "fully stacked" without counting hits.
     */
    private void announceReachGain(Player player, int stacks, int maxStacks) {
        String reach = String.format("%.2f", cfg.getWardenRisingFuryReachPerStack() * stacks);

        if (stacks >= maxStacks) {
            Messages.send(player, "mythic.warden-rising-fury-reach-maxed", "{reach}", reach);
            SoundUtils.play(player, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.4f);
        } else {
            Messages.send(player, "mythic.warden-rising-fury-reach-gained",
                    "{stacks}", String.valueOf(stacks),
                    "{max_stacks}", String.valueOf(maxStacks),
                    "{reach}", reach);
            SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.0f + (0.2f * stacks));
        }
    }

    /**
     * Ends Rising Fury, clearing the stacked reach bonus. Notifies the player either way -
     * whether it timed out naturally or was cancelled by swapping away from the gloves -
     * so deactivation is never silent.
     */
    private void endRisingFury(Player player) {
        UUID uuid = player.getUniqueId();
        if (!risingFuryActive.remove(uuid)) return;

        risingFuryHitCount.remove(uuid);
        BukkitTask task = risingFuryTimeoutTasks.remove(uuid);
        if (task != null && !task.isCancelled()) task.cancel();
        furyIcons.stop(player);
        TimerDisplayUtils.stopCountdownTimer(player);
        CashClashPlayer.removeEffect(player, PotionEffectType.SPEED);

        // No-ops safely if the player already swapped away from the gloves.
        applyRisingFuryAttributes(player, 0);

        if (player.isOnline()) {
            Messages.send(player, "mythic.warden-rising-fury-ended");
            SoundUtils.play(player, Sound.ENTITY_WARDEN_DEATH, 0.6f, 1.2f);
        }
    }

    /**
     * Whether Rising Fury is currently active for a player - used by {@code BunnyShoesHandler}
     * to block Bunny Shoes activation for the duration.
     */
    public boolean isRisingFuryActive(UUID uuid) {
        return risingFuryActive.contains(uuid);
    }

    /**
     * Whether some Rising Fury wielder sees a glove icon over this player.
     */
    public boolean hasFuryIconOver(UUID target) {
        return furyIcons.isShownOver(target);
    }

    /**
     * Applies (or clears, at {@code stacks == 0}) Rising Fury's reach-stack modifiers by
     * re-issuing the held ItemStack's meta - attribute modifiers live on the item itself, not a
     * runtime AttributeInstance. Damage/speed are untouched here; they're the item's permanent
     * diamond-sword-equivalent baseline set once at creation. No-ops if the player is no longer
     * actually holding Warden Gloves in their main hand.
     */
    private void applyRisingFuryAttributes(Player player, int stacks) {
        ItemStack item = player.getInventory().getItemInMainHand();
        if (PDCDetection.getMythic(item) != MythicItem.WARDEN_GLOVES) return;

        ItemMeta meta = item.getItemMeta();
        meta.removeAttributeModifier(Attribute.ENTITY_INTERACTION_RANGE);

        double reachPerStack = cfg.getWardenRisingFuryReachPerStack();
        for (int i = 0; i < stacks && i < RISING_FURY_REACH_STACK_KEYS.length; i++) {
            meta.addAttributeModifier(Attribute.ENTITY_INTERACTION_RANGE, new AttributeModifier(
                    RISING_FURY_REACH_STACK_KEYS[i], reachPerStack, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
        }

        item.setItemMeta(meta);
        player.getInventory().setItemInMainHand(item);
    }

    @Override
    protected Set<String> silencedAbilities() {
        return Set.of("rising-fury");
    }

    @Override
    public List<HudSegment> hudSegments(Player player) {
        List<HudSegment> segments = new ArrayList<>();
        UUID uuid = player.getUniqueId();
        addCooldownSegment(segments, uuid, CooldownManager.Keys.WARDEN_SHOCKWAVE, "shockwave");
        addCooldownSegment(segments, uuid, CooldownManager.Keys.WARDEN_RISING_FURY, "rising-fury");
        return segments;
    }

    @Override
    public void cleanup() {
        risingFuryActive.clear();
        risingFuryHitCount.clear();
        risingFuryTimeoutTasks.values().forEach(task -> {
            if (task != null && !task.isCancelled()) task.cancel();
        });
        risingFuryTimeoutTasks.clear();
        furyIcons.stopAll();

        wardenBothHandsActive.clear();
        wardenStashedOffhand.clear();
        shockwaveDamageActive.clear();
    }

    @Override
    public void cleanupPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        risingFuryActive.remove(uuid);
        risingFuryHitCount.remove(uuid);
        BukkitTask task = risingFuryTimeoutTasks.remove(uuid);
        if (task != null && !task.isCancelled()) task.cancel();
        furyIcons.stop(player);
        TimerDisplayUtils.stopCountdownTimer(player);

        // Restore whatever was stashed rather than just dropping the tracking - otherwise the
        // stashed item is silently lost and the cosmetic is left stuck in the off-hand.
        if (wardenBothHandsActive.remove(uuid) && player.isOnline()) {
            ItemStack stashed = wardenStashedOffhand.remove(uuid);
            if (isCosmeticGlove(player.getInventory().getItemInOffHand())) {
                player.getInventory().setItemInOffHand(stashed != null ? stashed : new ItemStack(Material.AIR));
            }
        } else {
            wardenStashedOffhand.remove(uuid);
        }
    }
}
