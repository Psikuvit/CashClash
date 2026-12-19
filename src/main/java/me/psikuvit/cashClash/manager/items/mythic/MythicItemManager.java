package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import me.psikuvit.cashClash.util.items.ItemFactory;
import me.psikuvit.cashClash.util.items.ItemUtils;
import me.psikuvit.cashClash.util.items.PDCSetter;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Registry of every mythic (legendary) item's behaviour, plus the game-wide
 * ownership and shop lifecycle. Each mythic item is handled by its own
 * {@link MythicItemHandler}; the manager looks handlers up by item or handler
 * type and fans out cleanup to every handler.
 *
 * <p>Purchase/ownership rules: each player can only purchase ONE mythic per
 * game, and each mythic can only be purchased ONCE per game (globally).</p>
 */
public class MythicItemManager {

    private final ItemsConfig cfg;
    private final CooldownManager cooldownManager;

    private final Map<UUID, Map<UUID, MythicItem>> playerMythics;
    private final Map<UUID, Set<MythicItem>> sessionPurchasedMythics;
    private final Map<UUID, List<MythicItem>> sessionAvailableMythics;
    // Mythics picked with /cc pickmythic for the next game to sell
    private final Set<MythicItem> pickedMythics = new LinkedHashSet<>();

    // Active tasks across all handlers, cancelled on per-player and global cleanup
    private final Map<UUID, List<BukkitTask>> activeTasks;

    // Tasks that outlive their owner's death (zones left on the field), cancelled on quit and global cleanup
    private final Map<UUID, List<BukkitTask>> lingeringTasks;

    // Until when each player's mythic HUD flashes red after using an ability on cooldown
    private final Map<UUID, Long> cooldownFlashUntil;

    // Entities a dealTrueDamage hit is landing on right now
    private final Set<UUID> trueDamageTargets;
    private boolean trueDamageTick;

    // Entities a hit without knockback is landing on right now
    private final Set<UUID> damageOnlyTargets;

    // Handler registry - one handler per mythic item
    private final Map<MythicItem, MythicItemHandler> handlers;
    private final List<MythicItemHandler> allHandlers;

    private final ItemFactory itemFactory;

    public MythicItemManager(ItemsConfig itemsConfig, CooldownManager cooldownManager, ItemFactory itemFactory) {
        this.cfg = itemsConfig;
        this.cooldownManager = cooldownManager;
        this.itemFactory = itemFactory;

        playerMythics = new ConcurrentHashMap<>();
        sessionPurchasedMythics = new ConcurrentHashMap<>();
        sessionAvailableMythics = new ConcurrentHashMap<>();
        activeTasks = new ConcurrentHashMap<>();
        lingeringTasks = new ConcurrentHashMap<>();
        cooldownFlashUntil = new ConcurrentHashMap<>();
        trueDamageTargets = ConcurrentHashMap.newKeySet();
        damageOnlyTargets = ConcurrentHashMap.newKeySet();

        handlers = new EnumMap<>(MythicItem.class);
        allHandlers = new ArrayList<>();

        register(CarlsBattleaxeHandler::new, MythicItem.CARLS_BATTLEAXE);
        register(WindBowHandler::new, MythicItem.WIND_BOW);
        register(ElectricEelHandler::new, MythicItem.ELECTRIC_EEL_SWORD);
        register(GoblinSpearHandler::new, MythicItem.GOBLIN_SPEAR);
        register(BloodwrenchHandler::new, MythicItem.BLOODWRENCH_CROSSBOW);
        register(WardenGlovesHandler::new, MythicItem.WARDEN_GLOVES);
        register(BlazebiteHandler::new, MythicItem.BLAZEBITE_CROSSBOWS);
        register(AlchemistWandHandler::new, MythicItem.ALCHEMIST_WAND);
    }

    private void register(java.util.function.Function<MythicItemManager, ? extends MythicItemHandler> factory, MythicItem item) {
        MythicItemHandler handler = factory.apply(this);
        allHandlers.add(handler);
        handlers.put(item, handler);
    }

    /**
     * Looks up the handler for a mythic item.
     *
     * @throws IllegalArgumentException when no handler is registered for the item
     */
    public MythicItemHandler getHandler(MythicItem item) {
        MythicItemHandler handler = handlers.get(item);
        if (handler == null) {
            throw new IllegalArgumentException("No mythic handler registered for " + item);
        }
        return handler;
    }

    /**
     * Looks up a handler by its concrete type, e.g. {@code getHandler(WindBowHandler.class)}.
     *
     * @throws IllegalArgumentException when no handler of that type is registered
     */
    public <T extends MythicItemHandler> T getHandler(Class<T> type) {
        for (MythicItemHandler handler : allHandlers) {
            if (type.isInstance(handler)) {
                return type.cast(handler);
            }
        }
        throw new IllegalArgumentException("No mythic handler registered for " + type.getSimpleName());
    }

    /**
     * Every registered handler, for cross-cutting fan-out (cleanup).
     */
    public Collection<MythicItemHandler> getHandlers() {
        return Collections.unmodifiableList(allHandlers);
    }

    // ---- Shared dependencies handed to every handler ----

    ItemsConfig getCfg() {
        return cfg;
    }

    CooldownManager getCooldownManager() {
        return cooldownManager;
    }

    /**
     * Flashes the player's mythic HUD red - called when they try an ability that's on cooldown.
     */
    void flashCooldown(Player player) {
        cooldownFlashUntil.put(player.getUniqueId(), System.currentTimeMillis() + cfg.getMythicHudCooldownFlashMs());
    }

    public boolean isCooldownFlashing(UUID uuid) {
        Long until = cooldownFlashUntil.get(uuid);
        if (until == null) return false;
        if (System.currentTimeMillis() < until) return true;
        cooldownFlashUntil.remove(uuid);
        return false;
    }

    /**
     * Deals damage that armor, Protection and Resistance don't reduce, still credited to
     * {@code source}. Armor is skipped by the damage type itself; the damage listener clears the
     * rest for targets marked here (see {@link #isTakingTrueDamage}). I-frames don't stop it.
     */
    void dealTrueDamage(LivingEntity target, double amount, Player source) {
        UUID id = target.getUniqueId();
        target.setNoDamageTicks(0);
        trueDamageTargets.add(id);
        try {
            target.damage(amount, DamageSource.builder(DamageType.INDIRECT_MAGIC)
                    .withCausingEntity(source)
                    .withDirectEntity(source)
                    .build());
        } finally {
            trueDamageTargets.remove(id);
        }
    }

    /**
     * {@link #dealTrueDamage} for a zone that keeps ticking: like poison, it never starts a damage
     * stacking window of its own (see {@link #isTakingTrueDamageTick}).
     */
    void dealTrueDamageTick(LivingEntity target, double amount, Player source) {
        trueDamageTick = true;
        try {
            dealTrueDamage(target, amount, source);
        } finally {
            trueDamageTick = false;
        }
    }

    /**
     * Runs a hit that only deals damage: its knockback is refused ({@code DamageStackingListener})
     * and a player's client keeps the speed it has.
     */
    void withoutKnockback(LivingEntity target, Runnable hit) {
        UUID id = target.getUniqueId();
        if (target instanceof Player player) {
            CashClashPlugin.getInstance().getClientMotionManager().holdVelocity(player, player.getVelocity());
        }
        damageOnlyTargets.add(id);
        try {
            hit.run();
        } finally {
            damageOnlyTargets.remove(id);
        }
    }

    public boolean isTakingDamageOnly(UUID uuid) {
        return damageOnlyTargets.contains(uuid);
    }

    public boolean isTakingTrueDamage(UUID uuid) {
        return trueDamageTargets.contains(uuid);
    }

    public boolean isTakingTrueDamageTick(UUID uuid) {
        return trueDamageTick && isTakingTrueDamage(uuid);
    }

    /**
     * Registers a scheduled task to be cancelled when the owning player quits
     * or dies, or when the plugin shuts down.
     */
    void trackTask(UUID uuid, BukkitTask task) {
        activeTasks.computeIfAbsent(uuid, k -> new ArrayList<>()).add(task);
    }

    /**
     * Registers a scheduled task that keeps running through its owner's death, like a zone left
     * on the field; it's only cancelled when the owner quits or the plugin cleans up.
     */
    void trackLingeringTask(UUID uuid, BukkitTask task) {
        lingeringTasks.computeIfAbsent(uuid, k -> new ArrayList<>()).add(task);
    }

    // ==================== PURCHASE & OWNERSHIP ====================

    /**
     * Check if a player has already purchased a mythic (only one per player per game).
     * @return true if player already owns a mythic
     */
    public boolean hasPlayerPurchasedMythic(GameSession session, UUID playerUuid) {
        if (session == null || playerUuid == null) return false;
        UUID sessionId = session.getSessionId();
        Map<UUID, MythicItem> sessionPlayerMythics = playerMythics.get(sessionId);
        if (sessionPlayerMythics == null) return false;
        return sessionPlayerMythics.containsKey(playerUuid);
    }

    /**
     * Check if a specific mythic has been purchased by anyone.
     * @return true if mythic is already purchased
     */
    public boolean isMythicPurchased(GameSession session, MythicItem mythic) {
        if (session == null || mythic == null) return false;
        UUID sessionId = session.getSessionId();
        Set<MythicItem> purchased = sessionPurchasedMythics.get(sessionId);
        if (purchased == null) return false;
        return purchased.contains(mythic);
    }

    /**
     * Get the player who owns a specific mythic, if any.
     */
    public UUID getMythicOwner(GameSession session, MythicItem mythic) {
        if (session == null || mythic == null) return null;
        UUID sessionId = session.getSessionId();

        Map<UUID, MythicItem> sessionPlayerMythics = playerMythics.get(sessionId);
        if (sessionPlayerMythics == null) return null;

        for (Map.Entry<UUID, MythicItem> entry : sessionPlayerMythics.entrySet()) {
            if (entry.getValue() == mythic) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * Register that a player has purchased a mythic.
     */
    public void registerMythicPurchase(GameSession session, UUID playerUuid, MythicItem mythic) {
        if (session == null || playerUuid == null || mythic == null) return;
        Messages.debug(Bukkit.getPlayer(playerUuid), DebugCategory.MYTHIC, "Bought " + mythic);
        UUID sessionId = session.getSessionId();
        playerMythics.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>())
                   .put(playerUuid, mythic);
        sessionPurchasedMythics.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet())
                               .add(mythic);
    }

    /**
     * Get the mythic owned by a player, if any.
     */
    public MythicItem getPlayerMythic(GameSession session, UUID playerUuid) {
        if (session == null || playerUuid == null) return null;
        UUID sessionId = session.getSessionId();

        Map<UUID, MythicItem> sessionPlayerMythics = playerMythics.get(sessionId);
        if (sessionPlayerMythics == null) return null;
        return sessionPlayerMythics.getOrDefault(playerUuid, null);
    }

    // ==================== RANDOM LEGENDARY SELECTION ====================

    /**
     * Picks a mythic for the next game to sell ({@code /cc pickmythic}).
     *
     * @return false if it was already picked
     */
    public boolean pickMythic(MythicItem mythic) {
        return pickedMythics.add(mythic);
    }

    public void clearPickedMythics() {
        pickedMythics.clear();
    }

    public List<MythicItem> getPickedMythics() {
        return List.copyOf(pickedMythics);
    }

    /**
     * Selects the legendaries (per {@link ItemsConfig#getLegendsPerGame()}) a game session sells:
     * the ones picked with {@code /cc pickmythic} first - all of them, even past the count - then
     * random ones for any slots left. The picks are used up by the first game to get here.
     */
    public void selectLegendariesForSession(GameSession session) {
        if (session == null) return;
        UUID sessionId = session.getSessionId();

        List<MythicItem> selectedMythics = new ArrayList<>(pickedMythics);
        pickedMythics.clear();

        List<MythicItem> others = new ArrayList<>(Arrays.asList(MythicItem.values()));
        others.removeAll(selectedMythics);
        Collections.shuffle(others, ThreadLocalRandom.current());
        int fill = Math.max(0, cfg.getLegendsPerGame() - selectedMythics.size());
        selectedMythics.addAll(others.subList(0, Math.min(fill, others.size())));
        int count = selectedMythics.size();

        sessionAvailableMythics.put(sessionId, selectedMythics);

        Messages.debug(DebugCategory.MYTHIC,"Selected " + count + " legendaries for session " + sessionId + ": " +
            selectedMythics.stream().map(MythicItem::getDisplayName).reduce((a, b) -> a + ", " + b).orElse("none")
        );
    }

    /**
     * Get the available legendaries for a game session.
     * Returns an empty list if none have been selected.
     */
    public List<MythicItem> getAvailableMythics(GameSession session) {
        if (session == null) return Collections.emptyList();
        UUID sessionId = session.getSessionId();
        return sessionAvailableMythics.getOrDefault(sessionId, Collections.emptyList());
    }

    /**
     * Create the mythic item with proper tags and appearance.
     */
    public ItemStack createMythicItem(MythicItem mythic, Player owner) {
        ItemStack item = new ItemStack(mythic.getMaterial());

        PDCSetter tags = PDCSetter.of(item);

        String name = cfg.getItemName("mythic-items", mythic.getConfigKey(), mythic.getDisplayName());
        tags.meta().displayName(Messages.parse("<light_purple><bold>" + name + "</bold></light_purple>"));

        // Lore
        List<Component> lore = itemFactory.getGameplayFactory().getConfiguredLore(mythic);
        if (!lore.isEmpty()) {
            tags.meta().lore(lore);
        }

        // PDC tags
        tags.set(Keys.ITEM_ID, PersistentDataType.STRING, mythic.name());
        tags.set(Keys.ITEM_OWNER, PersistentDataType.STRING, owner.getUniqueId().toString());

        // Apply special attributes based on mythic type
        applyMythicAttributes(mythic, tags.meta());
        ItemUtils.applyPermanentEnchants(tags.meta(), mythic.getConfigKey());

        tags.meta().setUnbreakable(true);
        tags.meta().addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        tags.apply();

        // Apply custom model data using string key for resource pack
        CustomModelDataMapper.applyCustomModel(item, mythic);

        return item;
    }

    /**
     * Each melee mythic's damage is {@code mythic-items.<key>.melee-damage} in items.yml; its
     * swing speed stays its base material's - axe, sword, trident - with Warden Gloves (a
     * Netherite Sword underneath) at diamond-sword speed.
     */
    private static final double DIAMOND_SWORD_DAMAGE = 7.0;

    private void applyMythicAttributes(MythicItem mythic, ItemMeta meta) {
        switch (mythic) {
            case CARLS_BATTLEAXE ->
                    ItemUtils.setAttackStats(meta, Keys.MYTHIC_CARLS_BATTLEAXE_DAMAGE, Keys.MYTHIC_CARLS_BATTLEAXE_SPEED,
                            cfg.getMythicMeleeDamage("carls-battleaxe", 11.5), 1.0);
            case ELECTRIC_EEL_SWORD ->
                    ItemUtils.setAttackStats(meta, Keys.MYTHIC_ELECTRIC_EEL_DAMAGE, Keys.MYTHIC_ELECTRIC_EEL_SPEED,
                            cfg.getMythicMeleeDamage("electric-eel", DIAMOND_SWORD_DAMAGE), ItemUtils.SWORD_ATTACK_SPEED);
            case GOBLIN_SPEAR -> {
                ItemUtils.setAttackStats(meta, Keys.MYTHIC_GOBLIN_SPEAR_DAMAGE, Keys.MYTHIC_GOBLIN_SPEAR_SPEED,
                        cfg.getMythicMeleeDamage("goblin-spear", 9.0), 1.1);
                ItemUtils.setCooldownGroup(meta, Keys.GOBLIN_SPEAR_COOLDOWN_GROUP);
            }
            case WARDEN_GLOVES ->
                    ItemUtils.setAttackStats(meta, Keys.MYTHIC_WARDEN_GLOVES_DAMAGE, Keys.MYTHIC_WARDEN_GLOVES_SPEED,
                            cfg.getMythicMeleeDamage("warden-gloves", DIAMOND_SWORD_DAMAGE), ItemUtils.SWORD_ATTACK_SPEED);
            default -> {
            }
        }
    }

    /**
     * Check if a specific mythic is available in this session.
     */
    public boolean isUnavailable(GameSession session, MythicItem mythic) {
        if (session == null || mythic == null) return true;
        List<MythicItem> available = getAvailableMythics(session);
        return !available.contains(mythic);
    }

    // ==================== CLEANUP ====================

    /**
     * Clean up all state for a specific player (on death or quit).
     */
    public void cleanup(Player player) {
        UUID uuid = player.getUniqueId();

        // Release each handler's per-player state
        for (MythicItemHandler handler : allHandlers) {
            handler.cleanupPlayer(player);
        }
        cooldownFlashUntil.remove(uuid);

        cancelTasks(activeTasks.remove(uuid));
    }

    /**
     * Clean up all state for a player who quit, including what they left on the field.
     */
    public void cleanupOnQuit(Player player) {
        cleanup(player);
        cancelTasks(lingeringTasks.remove(player.getUniqueId()));
    }

    private static void cancelTasks(List<BukkitTask> tasks) {
        if (tasks == null) return;
        tasks.forEach(task -> {
            if (task != null && !task.isCancelled()) task.cancel();
        });
    }

    /**
     * Clean up all state on plugin shutdown.
     */
    public void cleanup() {
        CashClashPlugin.getInstance().getLogger().info("[MythicItemManager] Cleaning up all mythic data...");

        // Clear session data
        playerMythics.clear();
        sessionPurchasedMythics.clear();
        sessionAvailableMythics.clear();

        // Clear each handler's state
        for (MythicItemHandler handler : allHandlers) {
            handler.cleanup();
        }

        // Cancel all active tasks
        activeTasks.values().forEach(MythicItemManager::cancelTasks);
        activeTasks.clear();
        lingeringTasks.values().forEach(MythicItemManager::cancelTasks);
        lingeringTasks.clear();
        cooldownFlashUntil.clear();

        CashClashPlugin.getInstance().getLogger().info("[MythicItemManager] Cleanup complete");
    }
}
