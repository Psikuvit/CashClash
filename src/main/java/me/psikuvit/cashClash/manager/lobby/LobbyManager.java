package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.manager.player.ScoreboardManager;
import me.psikuvit.cashClash.manager.player.TabListManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.items.PDCSetter;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Manages lobby items and logic for Cash Clash.
 * Handles giving lobby items, clearing them, and checking for them.
 */
public class LobbyManager {

    // Lobby item types
    public enum LobbyItemType {
        STATS("stats"),
        JOIN_QUEUE("join_queue"),
        PRACTICE_RANGE("practice_range"),
        LAYOUT_CONFIGURATOR("layout_configurator"),
        LEAVE_QUEUE("leave_queue"),
        LEAVE_PRACTICE("leave_practice"),
        DUEL_AGAIN("duel_again"),
        LEAVE_DUEL("leave_duel");

        private final String id;

        LobbyItemType(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static LobbyItemType fromId(String id) {
            for (LobbyItemType type : values()) {
                if (type.getId().equals(id)) {
                    return type;
                }
            }
            return null;
        }
    }

    private final ItemsConfig itemsConfig;
    private final ArenaManager arenaManager;
    private final ScoreboardManager scoreboardManager;
    private final TabListManager tabListManager;

    public LobbyManager(ItemsConfig itemsConfig, ArenaManager arenaManager, ScoreboardManager scoreboardManager, TabListManager tabListManager) {
        this.itemsConfig = itemsConfig;
        this.arenaManager = arenaManager;
        this.scoreboardManager = scoreboardManager;
        this.tabListManager = tabListManager;
    }

    /**
     * Puts a player in the plain lobby state - survival, empty inventory, full health and food,
     * no effects, at the lobby spawn with the lobby items, lobby scoreboard and lobby tab list.
     * Used on join and by /hub and /cc leave; call it only after the player is out of any game
     * session, or the scoreboard and tab list resolve to that game instead.
     */
    public void sendToLobby(Player player) {
        Location lobbySpawn = arenaManager.getServerLobbySpawn();
        if (lobbySpawn != null) {
            player.teleport(LocationUtils.clone(lobbySpawn));
        }
        resetToLobby(player);
    }

    /**
     * {@link #sendToLobby(Player)} without the teleport - the plain lobby state where the player
     * already stands, e.g. someone going from the practice range into the queue.
     */
    public void resetToLobby(Player player) {
        player.setGameMode(GameMode.SURVIVAL);
        player.getInventory().clear();
        CashClashPlayer.resetToDefaultHealth(player);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        CashClashPlayer.clearAllEffects(player);

        giveLobbyItems(player);
        scoreboardManager.setScoreboard(player);
        tabListManager.setPlayerToLobby(player);
    }

    /**
     * Give all lobby items to a player.
     *
     * @param player The player to give items to
     */
    public void giveLobbyItems(Player player) {
        clearLobbyItems(player);

        ItemsConfig config = itemsConfig;

        // Stats item (slot from config, default 0)
        setLobbyItemSafely(player, config.getLobbyStatsSlot(), createStatsItem(), "stats");

        setLobbyItemSafely(player, config.getLobbyItemSlot("join-queue"), createJoinQueueItem(player), "join-queue");

        setLobbyItemSafely(player, config.getLobbyItemSlot("practice-range"),
                createConfiguredItem("practice-range", Material.TARGET, LobbyItemType.PRACTICE_RANGE), "practice-range");

        // Layout configurator item (slot from config, default 8)
        setLobbyItemSafely(player, config.getLobbyLayoutConfiguratorSlot(), createLayoutConfiguratorItem(), "layout-configurator");
    }

    /**
     * Swaps a queued player's lobby items for the waiting room's: Leave Queue, and the practice
     * range (queued players can practice while they wait).
     */
    public void giveQueueItems(Player player) {
        clearLobbyItems(player);
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("practice-range", "queue-slot", 0),
                createConfiguredItem("practice-range", Material.TARGET, LobbyItemType.PRACTICE_RANGE), "practice-range");
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("leave-queue"),
                createConfiguredItem("leave-queue", Material.RED_BED, LobbyItemType.LEAVE_QUEUE), "leave-queue");
    }

    /**
     * Swaps a player's lobby items for just Leave Queue, while they wait for a duel.
     */
    public void giveDuelQueueItems(Player player) {
        clearLobbyItems(player);
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("leave-queue"),
                createConfiguredItem("leave-queue", Material.RED_BED, LobbyItemType.LEAVE_QUEUE), "leave-queue");
    }

    /**
     * Queue Again and Leave, once a player's duel is over.
     */
    public void giveDuelOverItems(Player player) {
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("duel-again"),
                createConfiguredItem("duel-again", Material.PAPER, LobbyItemType.DUEL_AGAIN), "duel-again");
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("leave-duel"),
                createConfiguredItem("leave-duel", Material.RED_BED, LobbyItemType.LEAVE_DUEL), "leave-duel");
    }

    /**
     * Swaps a player's lobby items for the practice range's Back to Hub item, plus Leave Queue
     * for a player practicing while queued.
     */
    public void givePracticeItems(Player player, boolean queued) {
        clearLobbyItems(player);
        if (queued) {
            setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("leave-queue", "practice-slot", 7),
                    createConfiguredItem("leave-queue", Material.RED_BED, LobbyItemType.LEAVE_QUEUE), "leave-queue");
        }
        setLobbyItemSafely(player, itemsConfig.getLobbyItemSlot("leave-practice"),
                createConfiguredItem("leave-practice", Material.OAK_DOOR, LobbyItemType.LEAVE_PRACTICE), "leave-practice");
    }

    /**
     * Places a lobby item at its configured slot, guarding against an out-of-range value (e.g.
     * a misconfigured items.yml) throwing ArrayIndexOutOfBoundsException and aborting the whole
     * PlayerJoinEvent handler chain - previously a single bad slot here could break join setup
     * entirely instead of just that one item.
     */
    private void setLobbyItemSafely(Player player, int slot, ItemStack item, String itemName) {
        int size = player.getInventory().getSize();
        if (slot < 0 || slot >= size) {
            Messages.debug(DebugCategory.LOBBY,"Lobby item '" + itemName + "' has an invalid configured slot ("
                    + slot + "), skipping - valid range is 0-" + (size - 1));
            return;
        }
        if (isLobbyItem(player.getInventory().getItem(slot))) {
            int free = player.getInventory().firstEmpty();
            Messages.debug(DebugCategory.LOBBY,"Lobby item '" + itemName + "' shares slot " + slot
                    + " with another lobby item, moved to slot " + free);
            if (free < 0) return;
            slot = free;
        }
        player.getInventory().setItem(slot, item);
    }

    /**
     * Clear all lobby items from a player's inventory.
     *
     * @param player The player to clear items from
     */
    public void clearLobbyItems(Player player) {
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            ItemStack item = player.getInventory().getItem(i);
            if (isLobbyItem(item)) {
                player.getInventory().setItem(i, null);
            }
        }
    }

    /**
     * Check if an item is a lobby item.
     *
     * @param item The item to check
     * @return true if it's a lobby item
     */
    public boolean isLobbyItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(Keys.LOBBY_ITEM, PersistentDataType.STRING);
    }

    /**
     * Get the lobby item type from an item.
     *
     * @param item The item to check
     * @return The lobby item type, or null if not a lobby item
     */
    public LobbyItemType getLobbyItemType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String typeId = item.getItemMeta().getPersistentDataContainer().get(Keys.LOBBY_ITEM, PersistentDataType.STRING);
        return typeId != null ? LobbyItemType.fromId(typeId) : null;
    }

    /**
     * Create the stats item.
     */
    private ItemStack createStatsItem() {
        ItemsConfig config = itemsConfig;

        Material material = Material.matchMaterial(config.getLobbyStatsMaterial());
        if (material == null) material = Material.PAPER;

        ItemStack item = new ItemStack(material);
        PDCSetter tags = PDCSetter.of(item);

        tags.meta().displayName(Messages.parse(config.getLobbyStatsName()));
        tags.meta().lore(config.getLobbyStatsLore().stream()
                .map(Messages::parse)
                .toList());

        tags.set(Keys.LOBBY_ITEM, PersistentDataType.STRING, LobbyItemType.STATS.getId());

        tags.apply();
        return item;
    }

    /**
     * A lobby item configured under {@code lobby-items.<configId>} in items.yml.
     */
    private ItemStack createConfiguredItem(String configId, Material fallback, LobbyItemType type) {
        Material material = Material.matchMaterial(itemsConfig.getLobbyItemMaterial(configId));
        if (material == null) material = fallback;

        ItemStack item = new ItemStack(material);
        PDCSetter tags = PDCSetter.of(item);

        tags.meta().displayName(Messages.parse(itemsConfig.getLobbyItemName(configId)));
        tags.meta().lore(itemsConfig.getLobbyItemLore(configId).stream()
                .map(Messages::parse)
                .toList());

        tags.set(Keys.LOBBY_ITEM, PersistentDataType.STRING, type.getId());

        tags.apply();
        return item;
    }

    /**
     * The hotbar compass that joins the queue, drawn as a lodestone compass like the arena
     * villager's join button.
     */
    private ItemStack createJoinQueueItem(Player player) {
        ItemStack item = createConfiguredItem("join-queue", Material.COMPASS, LobbyItemType.JOIN_QUEUE);
        if (item.getItemMeta() instanceof CompassMeta compass) {
            compass.setLodestone(player.getLocation());
            compass.setLodestoneTracked(false);
            item.setItemMeta(compass);
        }
        return item;
    }

    /**
     * Create the layout configurator item.
     */
    private ItemStack createLayoutConfiguratorItem() {
        ItemsConfig config = itemsConfig;

        Material material = Material.matchMaterial(config.getLobbyLayoutConfiguratorMaterial());
        if (material == null) material = Material.ANVIL;

        ItemStack item = new ItemStack(material);
        PDCSetter tags = PDCSetter.of(item);

        tags.meta().displayName(Messages.parse(config.getLobbyLayoutConfiguratorName()));
        tags.meta().lore(config.getLobbyLayoutConfiguratorLore().stream()
                .map(Messages::parse)
                .toList());

        tags.set(Keys.LOBBY_ITEM, PersistentDataType.STRING, LobbyItemType.LAYOUT_CONFIGURATOR.getId());

        tags.apply();
        return item;
    }
}

