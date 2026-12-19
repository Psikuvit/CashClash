package me.psikuvit.cashClash.player;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.kit.Kit;
import me.psikuvit.cashClash.manager.lobby.PracticeRangeManager;
import me.psikuvit.cashClash.manager.player.PlayerDataManager;
import me.psikuvit.cashClash.shop.ShopCategory;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.BonusType;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Wrapper for player data within a Cash Clash game
 */
public class CashClashPlayer {

    private final UUID uuid;
    private final Player player;

    // Economy
    private long coins;
    private long investedCoins;
    private Investment currentInvestment;
    private int deathsThisRound;

    // Combat stats
    private Kit currentKit;
    private int killStreak;
    private int totalKills;
    private boolean hasFirstBlood;
    private final Map<BonusType, Integer> bonusesEarned;

    // Round tracking
    private int lives;
    private UUID firstDeathRound;

    // Special items
    private int revivalStarsUsed;
    private final Deque<PurchaseRecord> purchaseHistory;
    private long respawnProtectionUntil;

    // Health management
    private double healthModifier = 0.0; // Tracks additional health from buffs (e.g. +2 for +1 heart)

    // Potion effect tracking
    private final Map<PotionEffectType, PotionEffect> trackedEffects = new HashMap<>();

    private ItemStack[] hiddenArmorContents;
    private ItemStack hiddenMainHand;
    private ItemStack hiddenOffHand;
    private boolean inventoryHidden;

    private ItemStack[] stashedFullInventory;

    public CashClashPlayer(Player player) {
        this.uuid = player.getUniqueId();
        this.player = player;
        this.coins = 0;
        this.investedCoins = 0;
        this.lives = 3;
        this.bonusesEarned = new HashMap<>();
        this.purchaseHistory = new ArrayDeque<>();
        this.respawnProtectionUntil = 0L;
    }

    public void initializeRound1() {
        this.coins = 0;
        this.lives = 99999; // Infinite lives
        this.deathsThisRound = 0;
    }

    public void initializeRound(int roundNumber) {
        // Reset round-specific stats
        this.lives = 99999; // Infinite lives
        this.deathsThisRound = 0;
        this.killStreak = 0;
        this.hasFirstBlood = false;

        // Reset health modifier
        resetHealthModifier();
    }

    public boolean canAfford(long amount) {
        return coins >= amount;
    }

    public void deductCoins(long amount) {
        this.coins -= amount;
        Messages.debug(player, Messages.DebugCategory.ECONOMY,"Deducted $" + amount + " (Total: $" + this.coins + ")");
    }

    public void addCoins(long amount) {
        coins += amount;
        // Track lifetime coins earned for the leaderboard (excludes refunds/admin grants)
        PlayerDataManager manager = CashClashPlugin.getInstance().getPlayerDataManager();
        if (manager != null) manager.addEarnedCoins(uuid, amount);
        Messages.debug(player, Messages.DebugCategory.ECONOMY,"Added $" + amount + " (Total: $" + this.coins + ")");
    }

    /**
     * Adds coins without counting them as "earned" for the leaderboard.
     * Used for refunds and admin coin grants.
     */
    public void addCoinsSilently(long amount) {
        coins += amount;
        Messages.debug(player, Messages.DebugCategory.ECONOMY,"Added $" + amount + " silently (Total: $" + this.coins + ")");
    }

    public void handleDeath() {
        lives--;
        deathsThisRound++;
        killStreak = 0;

        // Handle investment penalties
        if (currentInvestment != null) {
            currentInvestment.recordDeath();
        }
        Messages.debug(player, Messages.DebugCategory.PLAYER, "Death " + deathsThisRound + " this round, lives left " + lives
                + (currentInvestment != null ? ", counted against their investment" : ""));
    }

    public void handleKill() {
        totalKills++;
        killStreak++;
        Messages.debug(player, Messages.DebugCategory.PLAYER, "Kill " + totalKills + " this game, streak " + killStreak);
    }

    public void addPurchase(PurchaseRecord record) {
        if (record == null) return;
        purchaseHistory.addLast(record);
    }

    /**
     * The given round's most recent purchase from one shop category that {@code filter} accepts,
     * or null if there's none.
     */
    public PurchaseRecord findLastPurchase(ShopCategory category, int round, Predicate<PurchaseRecord> filter) {
        Iterator<PurchaseRecord> newestFirst = purchaseHistory.descendingIterator();
        while (newestFirst.hasNext()) {
            PurchaseRecord record = newestFirst.next();
            if (record.round() != round) return null;
            if (record.item().getCategory() == category && filter.test(record)) return record;
        }
        return null;
    }

    public void removePurchase(PurchaseRecord record) {
        purchaseHistory.removeLastOccurrence(record);
    }

    public Queue<PurchaseRecord> getPurchaseHistory() {
        return purchaseHistory;
    }

    public void earnBonus(BonusType type) {
        bonusesEarned.put(type, bonusesEarned.getOrDefault(type, 0) + 1);
        addCoins(type.getReward());
    }

    public void setRespawnProtection(long millisFromNow) {
        this.respawnProtectionUntil = System.currentTimeMillis() + millisFromNow;
    }

    public boolean isRespawnProtected() {
        return System.currentTimeMillis() < this.respawnProtectionUntil;
    }

    public long getRespawnProtectionUntil() {
        return respawnProtectionUntil;
    }

    /**
     * Whether this player currently counts as "dead" for ability/action-gating purposes: the
     * session is mid-combat and they're out of lives, i.e. out for the rest of the round. Only
     * meaningful during {@link GameState#COMBAT} - a player is never treated as dead while
     * waiting, shopping, or between rounds.
     */
    public boolean isDead() {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session == null || session.getState() != GameState.COMBAT) return false;
        return lives <= 0;
    }

    /**
     * The single, canonical "is this player dead right now" check - route every dead-player
     * gate (abilities, items, throws, consumables, cooldowns) through this instead of
     * hand-rolling a session/state/RoundData lookup at the call site. False when the player
     * isn't in a session at all (nothing to be dead relative to).
     */
    public static boolean isPlayerDead(Player player) {
        CashClashPlayer ccp = from(player);
        return ccp != null && ccp.isDead();
    }

    // Health Management System
    /**
     * Get the maximum health for this player (base 20 + modifiers)
     */
    public double getMaxHealth() {
        return 20.0 + healthModifier;
    }

    /**
     * Add to the current health modifier
     * @param amount health to add
     */
    public void addHealthModifier(double amount) {
        this.healthModifier += amount;
        applyHealth();
    }

    /**
     * Remove from the current health modifier
     * @param amount health to remove
     */
    public void removeHealthModifier(double amount) {
        this.healthModifier = Math.max(0.0, healthModifier - amount);
        applyHealth();
    }

    /**
     * Apply the current health configuration to the player
     * Sets max health and heals player to max
     */
    public void applyHealth() {
        if (player == null || !player.isOnline()) return;

        var maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealthAttr != null) {
            double maxHealth = getMaxHealth();
            maxHealthAttr.setBaseValue(maxHealth);
            // This prevents infinite recursion from death events
            if (player.getHealth() > 0) {
                player.setHealth(Math.min(player.getHealth(), maxHealth));
            }
            Messages.debug(player, Messages.DebugCategory.PLAYER,"Set max health to " + maxHealth);
        }
    }

    /**
     * Reset health modifier to 0 and heal to the resulting base 20 max. Unlike
     * {@link #addHealthModifier}/{@link #removeHealthModifier} (which only ever clamp current
     * health down to a shrinking max, never top it up), this is a full state reset - used at
     * round/buy-phase start, so a player who took damage last round doesn't carry it forward.
     */
    public void resetHealthModifier() {
        this.healthModifier = 0.0;
        applyHealth();
        healToFull();
        Messages.debug(player, Messages.DebugCategory.PLAYER,"Reset health modifier and healed to full (" + getMaxHealth() + " max health)");
    }

    /**
     * Zeroes the health modifier value only - no {@link #applyHealth()}, no {@link #healToFull()}.
     * Safe to call while the player is currently dying (mid {@code PlayerDeathEvent}): unlike
     * {@link #resetHealthModifier()}, this can't revive them server-side out from under their own
     * death screen. The actual max-health attribute and HP catch up to the cleared modifier on
     * their own at the next respawn, which already calls both.
     */
    public void clearHealthModifierValue() {
        this.healthModifier = 0.0;
    }

    /**
     * {@link #clearHealthModifierValue()} for part of the modifier only, e.g. a PTP buffie's
     * extra hearts as its holder dies.
     */
    public void removeHealthModifierValue(double amount) {
        this.healthModifier = Math.max(0.0, healthModifier - amount);
    }

    /**
     * Reset a player's max health back to the vanilla default (20) and heal them to full.
     * Used outside a game session (e.g. the lobby), where no CashClashPlayer exists, so all
     * max-health resets still go through this class instead of touching the attribute directly.
     */
    public static void resetToDefaultHealth(Player player) {
        var maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealthAttr != null) {
            maxHealthAttr.setBaseValue(20.0);
        }
        player.setHealth(20.0);
    }

    /**
     * Get current health modifier amount
     */
    public double getHealthModifier() {
        return healthModifier;
    }

    /**
     * Set a specific health modifier (overwrites current)
     * Base health is always 20, this adds to it
     * @param amount health to add (e.g., 2.0 for +1 heart)
     */
    public void setHealthModifier(double amount) {
        this.healthModifier = Math.max(0.0, amount); // Don't allow negative modifiers
        applyHealth();
    }

    // ================= Healing =================

    /*
     * Every heal a player receives is resolved here, from both directions:
     *
     *   - plugin heals (Medic Pouch, Blooming Rose, Deathmauler, ...) call heal(double)
     *   - vanilla heals (natural regen, golden apples, Regeneration) reach resolveVanillaHeal
     *     from the EntityRegainHealthEvent listener in DamageListener
     *
     * Both paths apply the same healing-reduction debuff, so a reduction can't be bypassed by
     * whichever route the health happened to come from. The debuff lives on the player rather
     * than in a manager-side UUID map so it dies with the session wrapper automatically.
     */

    /** 1.0 = unmodified. 0.0 fully negates healing. */
    private double healingMultiplier = 1.0;
    /** Epoch millis at which {@link #healingMultiplier} lapses; 0 when no debuff is active. */
    private long healingMultiplierExpiresAt = 0L;

    /**
     * Applies a temporary healing-reduction debuff (Soul Katana's Phantom Slice, Bloodwrench's
     * blood-sphere/vortex zones). Re-applying refreshes the expiry, which is what lets a zone
     * refresh the debuff every tick a player stands in it and have it decay on its own once
     * they leave.
     *
     * @param multiplier      scale applied to incoming healing; 0.0 negates it entirely
     * @param durationSeconds how long the debuff lasts from now
     */
    public void reduceHealing(double multiplier, long durationSeconds) {
        // Zones refresh it every tick, so only a change is logged
        if (getHealingMultiplier() != multiplier) {
            Messages.debug(player, Messages.DebugCategory.PLAYER, "Healing x" + multiplier + " for " + durationSeconds + "s");
        }
        this.healingMultiplier = multiplier;
        this.healingMultiplierExpiresAt = System.currentTimeMillis() + durationSeconds * 1000L;
    }

    /**
     * @return the active healing multiplier, or 1.0 when no debuff is active or it has lapsed
     */
    public double getHealingMultiplier() {
        if (healingMultiplierExpiresAt == 0L) return 1.0;
        if (System.currentTimeMillis() >= healingMultiplierExpiresAt) {
            clearHealingReduction();
            return 1.0;
        }
        return healingMultiplier;
    }

    /** Whether healing is currently fully negated. */
    public boolean isHealingBlocked() {
        return getHealingMultiplier() <= 0.0;
    }

    public void clearHealingReduction() {
        this.healingMultiplier = 1.0;
        this.healingMultiplierExpiresAt = 0L;
    }

    /**
     * Scales a heal by the active reduction and clamps it to the headroom below max health,
     * without applying it. Shared by both heal paths so they can't drift apart.
     *
     * @return the health that may actually be restored, 0.0 if none
     */
    public double resolveHealAmount(double amount) {
        if (player == null || !player.isOnline() || amount <= 0) return 0.0;
        double scaled = amount * getHealingMultiplier();
        if (scaled <= 0) return 0.0;
        return Math.clamp(getMaxHealth() - player.getHealth(), 0.0, scaled);
    }

    /**
     * Resolves a vanilla heal that is about to be applied by the server itself. The caller
     * applies (or cancels) the result - this only decides the permitted amount.
     *
     * @return the amount vanilla should be allowed to restore, 0.0 to cancel outright
     */
    public double resolveVanillaHeal(double amount) {
        return resolveHealAmount(amount);
    }

    /**
     * Heals the player by the given amount, scaled by any active healing-reduction debuff and
     * clamped to their max health.
     *
     * @return the amount of health actually restored (less than {@code amount} when reduced, or
     *         when the player was already within {@code amount} of full health)
     */
    public double heal(double amount) {
        double healed = resolveHealAmount(amount);
        if (healed > 0) {
            player.setHealth(player.getHealth() + healed);
        }
        return healed;
    }

    /**
     * Sets the player's health directly, clamped to [0, max health]. Deliberately bypasses the
     * healing-reduction debuff - this is a state assignment (respawn, round reset), not a heal.
     */
    public void setHealth(double health) {
        if (player == null || !player.isOnline()) return;
        double clamped = Math.clamp(health, 0.0, getMaxHealth());
        player.setHealth(clamped);
        Messages.debug(player, Messages.DebugCategory.PLAYER,"setHealth(" + health + ") -> " + clamped + "/" + getMaxHealth());
    }

    /**
     * Restores the player to full max health, ignoring any healing-reduction debuff - round and
     * respawn resets are state assignments rather than heals.
     */
    public void healToFull() {
        setHealth(getMaxHealth());
    }

    // ================= Potion Effect Management =================

    /**
     * Apply a potion effect and track it as plugin-applied so it can be
     * selectively cleared later via {@link #clearPluginEffects()}.
     */
    public void applyEffect(PotionEffect effect) {
        if (effect == null || player == null) return;
        player.addPotionEffect(effect);
        trackedEffects.put(effect.getType(), effect);
        Messages.debug(player, Messages.DebugCategory.PLAYER,"Applied " + effect.getType().getKey().getKey()
                + " (amplifier=" + effect.getAmplifier() + ", duration=" + effect.getDuration() + "t)"
                + " to " + player.getName() + " [" + player.getUniqueId() + "] - now tracking " + trackedEffects.size() + " effect(s)");
    }

    /**
     * Apply a potion effect with default flags (no ambient, shows particles).
     */
    public void applyEffect(PotionEffectType type, int durationTicks, int amplifier) {
        applyEffect(new PotionEffect(type, durationTicks, amplifier, false, false));
    }

    /**
     * Apply a potion effect with explicit ambient/particle flags.
     */
    public void applyEffect(PotionEffectType type, int durationTicks, int amplifier, boolean ambient, boolean particles) {
        applyEffect(new PotionEffect(type, durationTicks, amplifier, ambient, particles));
    }

    /**
     * Apply a potion effect with explicit ambient/particle/icon flags.
     */
    public void applyEffect(PotionEffectType type, int durationTicks, int amplifier, boolean ambient, boolean particles, boolean icon) {
        applyEffect(new PotionEffect(type, durationTicks, amplifier, ambient, particles, icon));
    }

    /**
     * Remove a potion effect (tracked or not) and stop tracking it.
     */
    public void removeEffect(PotionEffectType type) {
        if (type == null || player == null) return;
        player.removePotionEffect(type);
        trackedEffects.remove(type);
        Messages.debug(player, Messages.DebugCategory.PLAYER,"Removed " + type.getKey().getKey() + " from "
                + player.getName() + " [" + player.getUniqueId() + "]");
    }

    /**
     * Lengthens the effect of this type already on the player by {@code extraTicks}, as long as
     * it is still the one at {@code amplifier} and not infinite. Tracking is left as it was: a
     * plugin-applied effect stays tracked, a vanilla one stays untracked.
     */
    public void extendEffect(PotionEffectType type, int amplifier, int extraTicks) {
        if (type == null || player == null || extraTicks <= 0) return;
        PotionEffect current = player.getPotionEffect(type);
        if (current == null || current.isInfinite() || current.getAmplifier() != amplifier) return;

        PotionEffect extended = current.withDuration(current.getDuration() + extraTicks);
        player.addPotionEffect(extended);
        trackedEffects.computeIfPresent(type, (t, old) -> extended);
    }

    /**
     * Whether the player currently has an active potion effect of this type.
     */
    public boolean hasEffect(PotionEffectType type) {
        return player != null && player.hasPotionEffect(type);
    }

    /**
     * Get the active potion effect of this type, or null.
     */
    public PotionEffect getEffect(PotionEffectType type) {
        return player == null ? null : player.getPotionEffect(type);
    }

    /**
     * Clear only the effects the plugin has applied (tracked), leaving
     * vanilla/other effects untouched. Used on death/round reset.
     */
    public void clearPluginEffects() {
        if (player == null) return;
        for (PotionEffectType type : trackedEffects.keySet()) {
            player.removePotionEffect(type);
        }
        trackedEffects.clear();
    }

    /**
     * Clear every active potion effect on the player (full wipe) and stop tracking.
     */
    public void clearAllEffects() {
        if (player == null) return;
        player.getActivePotionEffects().stream()
                .map(PotionEffect::getType)
                .forEach(player::removePotionEffect);
        trackedEffects.clear();
    }

    /**
     * Hides the player's visible equipment (armor + both hands) for an invisibility-style
     * ability - stashes it here and clears the live slots so nothing gives their position
     * away. No-op if already hidden, so a repeat call can't clobber a saved snapshot with
     * empty slots.
     */
    public void hideInventory() {
        hideInventory(true);
    }

    /**
     * Same as {@link #hideInventory()}, but lets the caller leave the main-hand item alone -
     * needed by an ability whose own toggle-off interaction depends on the player still
     * holding it (e.g. Invis Cloak), where clearing the main hand would make it un-toggleable.
     */
    public void hideInventory(boolean hideMainHand) {
        if (inventoryHidden || player == null) return;

        PlayerInventory inv = player.getInventory();
        hiddenArmorContents = cloneItems(inv.getArmorContents());
        hiddenOffHand = inv.getItemInOffHand().clone();
        inv.setArmorContents(new ItemStack[4]);
        inv.setItemInOffHand(null);

        if (hideMainHand) {
            hiddenMainHand = inv.getItemInMainHand().clone();
            inv.setItemInMainHand(null);
        }
        inventoryHidden = true;
    }

    /**
     * Restores whatever {@link #hideInventory()} stashed. No-op if nothing is hidden.
     */
    public void restoreInventory() {
        if (!inventoryHidden || player == null) return;

        PlayerInventory inv = player.getInventory();
        if (hiddenArmorContents != null) inv.setArmorContents(hiddenArmorContents);
        if (hiddenMainHand != null) inv.setItemInMainHand(hiddenMainHand);
        if (hiddenOffHand != null) inv.setItemInOffHand(hiddenOffHand);

        hiddenArmorContents = null;
        hiddenMainHand = null;
        hiddenOffHand = null;
        inventoryHidden = false;
    }

    /**
     * Whether this player's equipment is currently stashed via {@link #hideInventory()}.
     */
    public boolean isInventoryHidden() {
        return inventoryHidden;
    }

    private static ItemStack[] cloneItems(ItemStack[] items) {
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            copy[i] = items[i] != null ? items[i].clone() : null;
        }
        return copy;
    }

    /**
     * Hides a player's visible equipment if they're in a session; a no-op otherwise, since
     * there is no session-scoped instance to hold the snapshot for a later restore.
     */
    public static void hideInventory(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.hideInventory();
    }

    /**
     * Same as {@link #hideInventory(Player)}, but lets the caller leave the main-hand item
     * alone - see {@link #hideInventory(boolean)}.
     */
    public static void hideInventory(Player player, boolean hideMainHand) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.hideInventory(hideMainHand);
    }

    /**
     * Restores a player's equipment previously hidden by {@link #hideInventory(Player)}.
     */
    public static void restoreInventory(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.restoreInventory();
    }

    /**
     * Stashes the player's entire inventory contents (all 36 slots) and clears them, for
     * abilities that need to temporarily replace the whole inventory rather than just hide
     * equipped gear (see {@link #hideInventory()} for that case). No-op if already stashed, so a
     * repeat call can't clobber a saved snapshot with empty slots.
     */
    public void stashFullInventory() {
        if (stashedFullInventory != null || player == null) return;
        stashedFullInventory = cloneItems(player.getInventory().getContents());
        player.getInventory().clear();
    }

    /**
     * Restores whatever {@link #stashFullInventory()} stashed. No-op if nothing is stashed.
     */
    public void restoreFullInventory() {
        if (stashedFullInventory == null || player == null) return;
        player.getInventory().setContents(stashedFullInventory);
        stashedFullInventory = null;
    }

    /**
     * Whether this player's inventory is currently stashed via {@link #stashFullInventory()}.
     */
    public boolean hasFullInventoryStashed() {
        return stashedFullInventory != null;
    }

    /**
     * Stashes a player's full inventory if they're in a session; a no-op otherwise, since there
     * is no session-scoped instance to hold the snapshot for a later restore.
     */
    public static void stashFullInventory(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.stashFullInventory();
    }

    /**
     * Restores a player's inventory previously stashed by {@link #stashFullInventory(Player)}.
     */
    public static void restoreFullInventory(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.restoreFullInventory();
    }

    /**
     * Types currently tracked as plugin-applied.
     */
    public Map<PotionEffectType, PotionEffect> getTrackedEffects() {
        return Map.copyOf(trackedEffects);
    }

    // ---------- Static convenience (resolve the session's CashClashPlayer) ----------

    /**
     * Resolve the CashClashPlayer wrapper for a Bukkit player: their game session's, or the
     * practice range's while they're practicing, or null if they are in neither.
     */
    public static CashClashPlayer from(Player player) {
        if (player == null) return null;
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session != null) return session.getCashClashPlayer(player.getUniqueId());
        PracticeRangeManager practiceRange = CashClashPlugin.getInstance().getPracticeRangeManager();
        return practiceRange != null ? practiceRange.getPracticePlayer(player.getUniqueId()) : null;
    }

    /**
     * Apply a tracked potion effect to a player if they are in a session;
     * otherwise fall back to a direct, untracked application.
     */
    public static void applyEffect(Player player, PotionEffect effect) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) {
            ccp.applyEffect(effect);
        } else if (player != null) {
            Messages.debug(player, Messages.DebugCategory.PLAYER,"No session wrapper for " + player.getName()
                    + " - applying " + effect.getType().getKey().getKey() + " untracked");
            player.addPotionEffect(effect);
        }
    }

    /**
     * Apply a tracked potion effect (default flags) to a player if they are in a session.
     */
    public static void applyEffect(Player player, PotionEffectType type, int durationTicks, int amplifier) {
        applyEffect(player, new PotionEffect(type, durationTicks, amplifier, false, false));
    }

    /**
     * Apply a tracked potion effect with explicit ambient/particle flags.
     */
    public static void applyEffect(Player player, PotionEffectType type, int durationTicks, int amplifier, boolean ambient, boolean particles) {
        applyEffect(player, new PotionEffect(type, durationTicks, amplifier, ambient, particles));
    }

    /**
     * Apply a tracked potion effect with explicit ambient/particle/icon flags.
     */
    public static void applyEffect(Player player, PotionEffectType type, int durationTicks, int amplifier, boolean ambient, boolean particles, boolean icon) {
        applyEffect(player, new PotionEffect(type, durationTicks, amplifier, ambient, particles, icon));
    }

    /**
     * Remove a potion effect from a player, tracked if in a session.
     */
    public static void removeEffect(Player player, PotionEffectType type) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.removeEffect(type);
        else if (player != null) player.removePotionEffect(type);
    }

    /**
     * Whether a player currently has an active potion effect of this type.
     */
    public static boolean hasEffect(Player player, PotionEffectType type) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) return ccp.hasEffect(type);
        return player != null && player.hasPotionEffect(type);
    }

    /**
     * Get a player's active potion effect of this type, or null.
     */
    public static PotionEffect getEffect(Player player, PotionEffectType type) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) return ccp.getEffect(type);
        return player == null ? null : player.getPotionEffect(type);
    }

    /**
     * Clear plugin-applied effects for a player, tracked if in a session.
     */
    public static void clearPluginEffects(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.clearPluginEffects();
        else if (player != null) {
            player.getActivePotionEffects().stream()
                    .map(PotionEffect::getType)
                    .forEach(player::removePotionEffect);
        }
    }

    /**
     * Clear all active effects for a player, tracked if in a session.
     */
    public static void clearAllEffects(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.clearAllEffects();
        else if (player != null) {
            player.getActivePotionEffects().stream()
                    .map(PotionEffect::getType)
                    .forEach(player::removePotionEffect);
        }
    }

    /**
     * Get a player's max health through the centralized health system.
     * Falls back to the vanilla 20 outside a game session.
     */
    public static double getMaxHealth(Player player) {
        CashClashPlayer ccp = from(player);
        return ccp != null ? ccp.getMaxHealth() : 20.0;
    }

    /**
     * Heal a player through the centralized health system (clamped to max health).
     * Falls back to clamping against the vanilla 20 health when the player is not
     * inside a game session.
     * @return the amount of health actually restored
     */
    public static double heal(Player player, double amount) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) return ccp.heal(amount);
        if (player == null || !player.isOnline() || amount <= 0) return 0.0;
        double healed = Math.clamp(20.0 - player.getHealth(), 0.0, amount);
        if (healed > 0) {
            player.setHealth(player.getHealth() + healed);
        }
        return healed;
    }

    /**
     * Applies a healing-reduction debuff to a player. No-ops outside a game session, where
     * there is no wrapper to hold the debuff - every source of one is combat-only.
     */
    public static void reduceHealing(Player player, double multiplier, long durationSeconds) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.reduceHealing(multiplier, durationSeconds);
    }

    /**
     * @return the player's active healing multiplier, or 1.0 outside a game session
     */
    public static double getHealingMultiplier(Player player) {
        CashClashPlayer ccp = from(player);
        return ccp != null ? ccp.getHealingMultiplier() : 1.0;
    }

    /**
     * @return whether a healing-reduction debuff is currently active on the player
     */
    public static boolean isHealingReduced(Player player) {
        return getHealingMultiplier(player) < 1.0;
    }

    /** Clears any active healing-reduction debuff. No-ops outside a game session. */
    public static void clearHealingReduction(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) ccp.clearHealingReduction();
    }

    /**
     * Resolves a vanilla heal about to be applied by the server. Returns the amount unchanged
     * outside a game session, where no debuff can be held.
     *
     * @return the amount vanilla should be allowed to restore, 0.0 to cancel outright
     */
    public static double resolveVanillaHeal(Player player, double amount) {
        CashClashPlayer ccp = from(player);
        return ccp != null ? ccp.resolveVanillaHeal(amount) : amount;
    }

    /**
     * Set a player's health through the centralized health system, clamped to [0, max health].
     * Falls back to clamping against the vanilla 20 health outside a game session.
     */
    public static void setHealth(Player player, double health) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) {
            ccp.setHealth(health);
            return;
        }
        if (player == null || !player.isOnline()) return;
        player.setHealth(Math.clamp(health, 0.0, 20.0));
    }

    /**
     * Heal a player back up to full max health through the centralized health system.
     * Falls back to the vanilla 20 health outside a game session. Ignores healing-reduction
     * debuffs - see {@link #healToFull()}.
     */
    public static void healToFull(Player player) {
        CashClashPlayer ccp = from(player);
        if (ccp != null) {
            ccp.healToFull();
            return;
        }
        if (player != null && player.isOnline()) {
            player.setHealth(20.0);
        }
    }

    public UUID getUuid() {
        return uuid;
    }

    public Player getPlayer() {
        return player;
    }

    public long getCoins() {
        return coins;
    }

    public void setCoins(long coins) {
        this.coins = coins;
    }

    public long getInvestedCoins() {
        return investedCoins;
    }

    public void setInvestedCoins(long invested) {
        this.investedCoins = invested;
    }

    public Investment getCurrentInvestment() {
        return currentInvestment;
    }

    public void setCurrentInvestment(Investment investment) {
        this.currentInvestment = investment;
    }

    public int getDeathsThisRound() {
        return deathsThisRound;
    }

    public Kit getCurrentKit() {
        return currentKit;
    }

    public void setCurrentKit(Kit kit) {
        this.currentKit = kit;
    }

    public int getKillStreak() {
        return killStreak;
    }

    public int getTotalKills() {
        return totalKills;
    }

    public boolean hasFirstBlood() {
        return hasFirstBlood;
    }

    public void setFirstBlood(boolean firstBlood) {
        this.hasFirstBlood = firstBlood;
    }

    public int getLives() {
        return lives;
    }

    public void setLives(int lives) {
        this.lives = lives;
    }

    public int getRevivalStarsUsed() {
        return revivalStarsUsed;
    }

    public void incrementRevivalStarsUsed() {
        this.revivalStarsUsed++;
    }

    public UUID getFirstDeathRound() {
        return firstDeathRound;
    }

    public void setFirstDeathRound(UUID round) {
        this.firstDeathRound = round;
    }
    
    public Map<BonusType, Integer> getBonusesEarned() {
        return bonusesEarned;
    }
}
