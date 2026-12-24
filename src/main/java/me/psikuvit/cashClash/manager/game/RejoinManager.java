package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.event.PlayerBackToGameEvent;
import me.psikuvit.cashClash.event.PlayerLeaveGameEvent;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.player.PurchaseRecord;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;

/**
 * Manages player rejoin data for disconnected players.
 * Allows players to rejoin their game session if they reconnect within the timeout period.
 */
public class RejoinManager implements Shutdownable {

    private final Map<UUID, RejoinData> pendingRejoins;
    // The game each player last walked out of, so /rejoin can tell "over" from "never left one"
    private final Map<UUID, UUID> lastLeftSessions;
    private BukkitTask cleanupTask;
    private final ConfigManager configManager;
    private final GameManager gameManager;
    private final RespawnManager respawnManager;

    public RejoinManager(ConfigManager configManager, GameManager gameManager, RespawnManager respawnManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
        this.respawnManager = respawnManager;
        this.pendingRejoins = new HashMap<>();
        this.lastLeftSessions = new HashMap<>();
        startCleanupTask();
    }

    /** What {@link #rejoinViaCommand} found. */
    public enum RejoinResult { REJOINED, NOTHING_TO_REJOIN, GAME_OVER, TOO_LATE }

    /**
     * Takes a player out of their game the way disconnecting does: whoever hit them last gets the
     * kill ({@link PlayerLeaveGameEvent}), the gamemode handles them leaving, and with rejoining
     * on their spot is kept until the timeout; otherwise they're out for good. A player who
     * disconnected stays on the session's lists, where being offline keeps the game off them;
     * one who used /leave is still online, so they come off every list and {@link
     * GameSession#rejoinPlayer} puts them back.
     *
     * @return whether their spot is kept for a rejoin
     */
    public boolean leaveGame(Player player, GameSession session, boolean disconnecting) {
        Bukkit.getPluginManager().callEvent(new PlayerLeaveGameEvent(player, session));
        if (!session.isDuel()) lastLeftSessions.put(player.getUniqueId(), session.getSessionId());

        boolean kept = saveRejoinData(player, session);
        respawnManager.cancel(player.getUniqueId());
        if (kept && disconnecting) {
            session.markPlayerDisconnected(player);
            return true;
        }
        session.removePlayer(player);
        gameManager.removePlayerFromSession(player);
        return kept;
    }

    /**
     * Players away from {@code session} with their spot kept who are no longer on its player
     * list - the ones who used /leave - so buy phases still note what they'd have been paid.
     */
    public List<UUID> getAwayPlayers(GameSession session) {
        List<UUID> away = new ArrayList<>();
        for (RejoinData data : pendingRejoins.values()) {
            if (data.sessionId().equals(session.getSessionId()) && !session.getPlayers().contains(data.playerUuid())) {
                away.add(data.playerUuid());
            }
        }
        return away;
    }

    /**
     * /rejoin: puts a player who walked out of a game back into it, if it's still going and
     * their spot is still kept.
     */
    public RejoinResult rejoinViaCommand(Player player) {
        UUID uuid = player.getUniqueId();
        if (hasPendingRejoin(uuid) && processRejoin(player)) return RejoinResult.REJOINED;

        UUID left = lastLeftSessions.get(uuid);
        if (left == null) return RejoinResult.NOTHING_TO_REJOIN;

        GameSession session = findSessionById(left);
        if (session == null || session.getState() == GameState.ENDING || session.getState() == GameState.WAITING) {
            lastLeftSessions.remove(uuid);
            return RejoinResult.GAME_OVER;
        }
        return RejoinResult.TOO_LATE;
    }

    /**
     * Start the periodic cleanup task that removes expired rejoin data.
     */
    private void startCleanupTask() {
        // Run every 5 seconds (100 ticks)
        cleanupTask = SchedulerUtils.runTaskTimer(this::cleanupExpiredData, 100L, 100L);
    }

    /**
     * Clean up expired rejoin data and notify sessions.
     */
    private void cleanupExpiredData() {
        if (!configManager.isRejoinEnabled()) {
            pendingRejoins.clear();
            return;
        }

        int timeout = configManager.getRejoinTimeoutSeconds();

        List<RejoinData> expired = pendingRejoins.values().stream()
                .filter(data -> data.isExpired(timeout))
                .toList();

        for (RejoinData data : expired) {
            if (pendingRejoins.get(data.playerUuid()) != data) continue;
            pendingRejoins.remove(data.playerUuid());

            GameSession session = gameManager.getActiveSessions().stream()
                    .filter(s -> s.getSessionId().equals(data.sessionId()))
                    .findFirst()
                    .orElse(null);

            if (session != null) {
                session.handleRejoinTimeout(data.playerUuid());
                Messages.broadcast(session.getPlayers(), "rejoin.timeout-removed-broadcast",
                        "player_name", getPlayerName(data.playerUuid()));
            }

            Messages.debug(DebugCategory.PLAYER,"Removed expired rejoin data for " + data.playerUuid());
        }
    }

    /**
     * Save rejoin data for a disconnected player.
     *
     * @param player  The player who disconnected
     * @param session The game session they were in
     * @return true if data was saved successfully
     */
    public boolean saveRejoinData(Player player, GameSession session) {
        if (!configManager.isRejoinEnabled() || session.isDuel()) {
            return false;
        }

        // Don't save rejoin data for games that are ending or waiting
        GameState state = session.getState();
        if (state == GameState.ENDING || state == GameState.WAITING) {
            return false;
        }

        CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
        if (ccp == null) {
            return false;
        }

        // Determine team number
        Team playerTeam = session.getPlayerTeam(player);
        int teamNumber = playerTeam == session.getTeamRed() ? 1 : 2;

        // Clone inventory contents
        ItemStack[] inventoryContents = cloneItemArray(player.getInventory().getContents());
        ItemStack[] armorContents = cloneItemArray(player.getInventory().getArmorContents());
        ItemStack offhandItem = player.getInventory().getItemInOffHand().clone();

        // Clone purchase history
        Queue<PurchaseRecord> purchaseHistory = new ArrayDeque<>(ccp.getPurchaseHistory());

        RejoinData data = new RejoinData(
                player.getUniqueId(),
                session.getSessionId(),
                teamNumber,
                ccp.getCurrentKit(),
                ccp.getCoins(),
                ccp.getLives(),
                ccp.getKillStreak(),
                ccp.getTotalKills(),
                inventoryContents,
                armorContents,
                offhandItem,
                purchaseHistory,
                System.currentTimeMillis(),
                new ArrayList<>(),
                state == GameState.COMBAT && !session.isRoundEnding() ? session.getCurrentRound() : -1,
                player.getLocation().clone(),
                respawnManager.getDeadline(player.getUniqueId())
        );

        pendingRejoins.put(player.getUniqueId(), data);
        Messages.debug(DebugCategory.PLAYER,"Saved rejoin data for " + player.getName() + " in session " + session.getSessionId());

        // Notify team
        int timeout = configManager.getRejoinTimeoutSeconds();
        Messages.broadcast(session.getPlayers(), "rejoin.disconnect-warning",
                "player_name", player.getName(), "timeout_seconds", String.valueOf(timeout));

        return true;
    }

    /**
     * Notes down the standard share a player who's away from {@code session} would have been paid
     * at this buy phase, to pay when they come back.
     *
     * @return false if the player isn't away from that session, so they should be paid now
     */
    public boolean recordMissedShare(UUID playerUuid, GameSession session, long amount) {
        RejoinData data = pendingRejoins.get(playerUuid);
        if (data == null || !data.sessionId().equals(session.getSessionId())) return false;

        data.missedShares().add(new RejoinData.MissedShare(session.getCurrentRound(), amount));
        return true;
    }

    /**
     * Check if a player has pending rejoin data.
     *
     * @param playerUuid The player's UUID
     * @return true if they have pending rejoin data
     */
    public boolean hasPendingRejoin(UUID playerUuid) {
        if (!configManager.isRejoinEnabled()) {
            return false;
        }

        RejoinData data = pendingRejoins.get(playerUuid);
        if (data == null) {
            return false;
        }

        // Check if expired
        int timeout = configManager.getRejoinTimeoutSeconds();
        if (data.isExpired(timeout)) {
            pendingRejoins.remove(playerUuid);
            return false;
        }

        // Check if session still exists and is active
        GameSession session = findSessionById(data.sessionId());
        if (session == null || session.getState() == GameState.ENDING || session.getState() == GameState.WAITING) {
            pendingRejoins.remove(playerUuid);
            return false;
        }

        return true;
    }

    /**
     * Get pending rejoin data for a player.
     *
     * @param playerUuid The player's UUID
     * @return The rejoin data, or null if none exists
     */
    public RejoinData getRejoinData(UUID playerUuid) {
        return pendingRejoins.get(playerUuid);
    }

    /**
     * Process a player rejoining their game.
     *
     * @param player The player who is rejoining
     * @return true if rejoin was successful
     */
    public boolean processRejoin(Player player) {
        if (!configManager.isRejoinEnabled()) {
            return false;
        }

        RejoinData data = pendingRejoins.get(player.getUniqueId());
        if (data == null) {
            return false;
        }

        int timeout = configManager.getRejoinTimeoutSeconds();
        if (data.isExpired(timeout)) {
            pendingRejoins.remove(player.getUniqueId());
            return false;
        }

        // Find the session
        GameSession session = findSessionById(data.sessionId());
        if (session == null) {
            Messages.send(player, "rejoin.session-ended");
            pendingRejoins.remove(player.getUniqueId());
            return false;
        }

        // Check if session is still active
        if (session.getState() == GameState.ENDING || session.getState() == GameState.WAITING) {
            Messages.send(player, "rejoin.game-ended");
            pendingRejoins.remove(player.getUniqueId());
            return false;
        }

        // Restore the player to the session
        boolean restored = session.rejoinPlayer(player, data);
        if (restored) {
            // Add player back to GameManager tracking
            gameManager.addPlayerToSession(player, session);

            pendingRejoins.remove(player.getUniqueId());
            lastLeftSessions.remove(player.getUniqueId());
            Messages.debug(DebugCategory.PLAYER,"Successfully restored " + player.getName() + " to session " + session.getSessionId());

            // Notify team
            Messages.broadcast(session.getPlayers(), "rejoin.reconnected-broadcast",
                    "player_name", player.getName());

            // Fired only after the GameManager mapping above is in place, so its handlers
            // (team outlines, gamemode spawn hooks) can actually resolve this session. A player
            // put back on a respawn timer gets it when they respawn.
            if (player.getGameMode() != GameMode.SPECTATOR) {
                Bukkit.getPluginManager().callEvent(new PlayerBackToGameEvent(player));
            }
        }

        return restored;
    }

    /**
     * Restore a player's state from rejoin data.
     */
    public void restorePlayerState(Player player, CashClashPlayer ccp, RejoinData data) {
        // Restore kit
        if (data.kit() != null) {
            ccp.setCurrentKit(data.kit());
        }

        // Restore economy
        if (configManager.isRejoinRestoreBalance()) {
            ccp.setCoins(data.coins());
        }

        // Restore lives and stats
        ccp.setLives(data.lives());

        // Restore inventory
        if (configManager.isRejoinRestoreInventory()) {
            player.getInventory().clear();

            if (data.inventoryContents() != null) {
                player.getInventory().setContents(data.inventoryContents());
            }
            if (data.armorContents() != null) {
                player.getInventory().setArmorContents(data.armorContents());
            }
            if (data.offhandItem() != null) {
                player.getInventory().setItemInOffHand(data.offhandItem());
            }
        } else {
            // Apply kit if not restoring inventory
            if (data.kit() != null) {
                KitService.apply(data.kit(), player);
            }
        }

        // Restore purchase history
        if (data.purchaseHistory() != null) {
            for (PurchaseRecord record : data.purchaseHistory()) {
                ccp.addPurchase(record);
            }
        }

        // Reset health and food using centralized health system
        ccp.resetHealthModifier();
        ccp.setHealth(20.0);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setGameMode(GameMode.SURVIVAL);

        // Full wipe, not just tracked: a disconnect can leave an effect (e.g. carrier Slowness)
        // active in saved NBT that this rejoin's fresh CashClashPlayer never tracked.
        ccp.clearAllEffects();
    }

    /**
     * Remove rejoin data for a player (e.g., when they manually leave).
     *
     * @param playerUuid The player's UUID
     */
    public void removeRejoinData(UUID playerUuid) {
        pendingRejoins.remove(playerUuid);
    }

    /**
     * Clear all pending rejoins for a specific session (e.g., when session ends).
     *
     * @param sessionId The session ID
     */
    public void clearSessionRejoins(UUID sessionId) {
        pendingRejoins.entrySet().removeIf(entry -> entry.getValue().sessionId().equals(sessionId));
    }

    /**
     * Shutdown the rejoin manager.
     */
    public void shutdown() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        pendingRejoins.clear();
        lastLeftSessions.clear();
    }

    // ==================== HELPER METHODS ====================

    private GameSession findSessionById(UUID sessionId) {
        return gameManager.getActiveSessions().stream()
                .filter(s -> s.getSessionId().equals(sessionId))
                .findFirst()
                .orElse(null);
    }

    private ItemStack[] cloneItemArray(ItemStack[] items) {
        if (items == null) return new ItemStack[0];
        ItemStack[] cloned = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            if (items[i] != null) {
                cloned[i] = items[i].clone();
            }
        }
        return cloned;
    }

    private String getPlayerName(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            return player.getName();
        }
        // Try to get offline player name
        return Bukkit.getOfflinePlayer(uuid).getName();
    }
}

