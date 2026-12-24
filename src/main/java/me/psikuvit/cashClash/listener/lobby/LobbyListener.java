package me.psikuvit.cashClash.listener.lobby;


import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gui.LayoutKitSelectorGUI;
import me.psikuvit.cashClash.gui.StatsGUI;
import me.psikuvit.cashClash.listener.BlockListener;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.lobby.DuelManager;
import me.psikuvit.cashClash.manager.lobby.LayoutManager;
import me.psikuvit.cashClash.manager.lobby.LobbyManager;
import me.psikuvit.cashClash.manager.lobby.LobbyManager.LobbyItemType;
import me.psikuvit.cashClash.manager.lobby.PracticeRangeManager;
import me.psikuvit.cashClash.manager.lobby.QueueManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Listener for handling lobby item interactions.
 * Handles the Stats, Join Queue, Practice Range, Layout Configurator, Leave Queue and Back to Hub items.
 */
public class LobbyListener implements Listener {

    private final GameManager gameManager;
    private final LobbyManager lobbyManager;
    private final LayoutManager layoutManager;
    private final ConfigManager configManager;
    private final QueueManager queueManager;
    private final PracticeRangeManager practiceRangeManager;
    private final DuelManager duelManager;

    public LobbyListener(GameManager gameManager, LobbyManager lobbyManager, LayoutManager layoutManager,
                         ConfigManager configManager, QueueManager queueManager, PracticeRangeManager practiceRangeManager,
                         DuelManager duelManager) {
        this.gameManager = gameManager;
        this.lobbyManager = lobbyManager;
        this.layoutManager = layoutManager;
        this.configManager = configManager;
        this.queueManager = queueManager;
        this.practiceRangeManager = practiceRangeManager;
        this.duelManager = duelManager;
    }

    /**
     * Whether a player is in a game, which has no lobby items. A duel that's over does.
     */
    private boolean isPlaying(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        return session != null && !session.isDuelOver();
    }

    /**
     * Hub blocks can only be broken while {@code hub.block-breaking} is on (/cc hubbreak), or by
     * a player in creative mode - apart from the blocks practicing players placed, which they can
     * always break. Blocks inside a game are left to {@code BlockListener}.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHubBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (gameManager.getPlayerSession(player) != null) return;
        if (player.getGameMode() == GameMode.CREATIVE || configManager.isHubBlockBreaking()) return;
        if (practiceRangeManager.isPracticing(player) && BlockListener.isPracticePlacedBlock(event.getBlock())) return;

        event.setCancelled(true);
    }

    /**
     * Nobody tramples farmland, and the crops on it, outside a game.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFarmlandTrample(EntityChangeBlockEvent event) {
        if (event.getBlock().getType() != Material.FARMLAND) return;
        World world = event.getBlock().getWorld();
        if (gameManager.getActiveSessions().stream().noneMatch(session -> world.equals(session.getGameWorld()))) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;

        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        if (item == null) return;

        // Only handle if player is NOT in a game
        if (isPlaying(player)) return;

        LobbyItemType type = lobbyManager.getLobbyItemType(item);
        if (type == null) return;

        // Cancel the event to prevent placing blocks, etc.
        event.setCancelled(true);

        // Only respond to right clicks
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        switch (type) {
            case STATS -> handleStatsItem(player);
            case JOIN_QUEUE -> queueManager.join(player);
            case PRACTICE_RANGE -> practiceRangeManager.enter(player);
            case LAYOUT_CONFIGURATOR -> handleLayoutConfiguratorItem(player);
            case LEAVE_QUEUE -> {
                if (!duelManager.leave(player)) queueManager.leave(player);
            }
            case DUEL_AGAIN -> duelManager.queueAgain(player);
            case LEAVE_DUEL -> duelManager.leaveFinishedDuel(player);
            case LEAVE_PRACTICE -> {
                if (practiceRangeManager.leave(player)) Messages.send(player, "practice.left");
            }
        }
    }

    /**
     * Handle the stats item - Opens the stats GUI.
     */
    private void handleStatsItem(Player player) {
        StatsGUI.openStatsGUI(player);
    }

    /**
     * Handle the layout configurator item - Opens the layout kit selector GUI.
     */
    private void handleLayoutConfiguratorItem(Player player) {
        // Check if already editing a layout
        if (layoutManager.isEditing(player)) {
            Messages.send(player, "lobby.layout-currently-editing");
            Messages.send(player, "lobby.layout-currently-editing-help");
            return;
        }

        LayoutKitSelectorGUI.open(player);
    }

    // ==================== PREVENT LOBBY ITEM MANIPULATION ====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.isCancelled()) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;

        // Only protect if player is NOT in a game
        if (isPlaying(player)) return;

        // Allow clicks when editing a layout
        if (layoutManager.isEditing(player)) return;

        ItemStack clicked = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack swapped = switch (event.getClick()) {
            case NUMBER_KEY -> player.getInventory().getItem(event.getHotbarButton());
            case SWAP_OFFHAND -> player.getInventory().getItemInOffHand();
            default -> null;
        };

        // A number key or F moves the hotbar/offhand item without it ever being the clicked one
        boolean toOffhand = event.getClick() == ClickType.SWAP_OFFHAND
                && (lobbyManager.isLobbyItem(clicked) || lobbyManager.isLobbyItem(swapped));
        if (toOffhand || isFixed(clicked) || isFixed(cursor) || isFixed(swapped)) {
            event.setCancelled(true);
        }
    }

    /**
     * A lobby item that stays where it was put. The practice range's door and the Leave Queue bed
     * can be moved around the inventory.
     */
    private boolean isFixed(ItemStack item) {
        LobbyItemType type = lobbyManager.getLobbyItemType(item);
        return lobbyManager.isLobbyItem(item) && type != LobbyItemType.LEAVE_QUEUE && type != LobbyItemType.LEAVE_PRACTICE;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (isPlaying(player) || layoutManager.isEditing(player)) return;

        if (isFixed(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();

        // Only protect if player is NOT in a game
        if (isPlaying(player)) return;

        ItemStack dropped = event.getItemDrop().getItemStack();

        if (lobbyManager.isLobbyItem(dropped)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();

        // Only protect if player is NOT in a game
        if (isPlaying(player)) return;

        ItemStack mainHand = event.getMainHandItem();
        ItemStack offHand = event.getOffHandItem();

        if (lobbyManager.isLobbyItem(mainHand) || lobbyManager.isLobbyItem(offHand)) {
            event.setCancelled(true);
        }
    }
}

