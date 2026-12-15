package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.game.RejoinData;
import me.psikuvit.cashClash.manager.game.RejoinManager;
import me.psikuvit.cashClash.manager.lobby.LayoutManager;
import me.psikuvit.cashClash.manager.lobby.LobbyManager;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.player.PlayerDataManager;
import me.psikuvit.cashClash.manager.player.ScoreboardManager;
import me.psikuvit.cashClash.manager.player.TabListManager;
import me.psikuvit.cashClash.manager.player.WorldVisibilityManager;
import me.psikuvit.cashClash.party.PartyManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Handles player connection events
 */
public class PlayerConnectionListener implements Listener {

    private final ConfigManager configManager;
    private final GameManager gameManager;
    private final LayoutManager layoutManager;
    private final LobbyManager lobbyManager;
    private final MythicItemManager mythicItemManager;
    private final PartyManager partyManager;
    private final PlayerDataManager playerDataManager;
    private final RejoinManager rejoinManager;
    private final ScoreboardManager scoreboardManager;
    private final TabListManager tabListManager;
    private final WorldVisibilityManager worldVisibilityManager;

    public PlayerConnectionListener(ConfigManager configManager, GameManager gameManager,
                                   LayoutManager layoutManager, LobbyManager lobbyManager, MythicItemManager mythicItemManager,
                                   PartyManager partyManager, PlayerDataManager playerDataManager, RejoinManager rejoinManager,
                                   ScoreboardManager scoreboardManager, TabListManager tabListManager,
                                   WorldVisibilityManager worldVisibilityManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
        this.layoutManager = layoutManager;
        this.lobbyManager = lobbyManager;
        this.mythicItemManager = mythicItemManager;
        this.partyManager = partyManager;
        this.playerDataManager = playerDataManager;
        this.rejoinManager = rejoinManager;
        this.scoreboardManager = scoreboardManager;
        this.tabListManager = tabListManager;
        this.worldVisibilityManager = worldVisibilityManager;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        // No join broadcast at all.
        event.joinMessage(null);

        // Load player data first
        playerDataManager.getOrLoadData(player.getUniqueId());
        playerDataManager.markJoined(player.getUniqueId(), System.currentTimeMillis());
        Messages.debug(player, Messages.DebugCategory.PLAYER, "Player joined and data loaded");

        // Still in a game with no rejoin kept: their quit never got handled (a kick or time-out
        // can cut it short), so the game still holds their old, offline player. Leave it now -
        // the inventory and spot they logged out with are what they'd have left with.
        var staleSession = gameManager.getPlayerSession(player);
        if (staleSession != null && !rejoinManager.hasPendingRejoin(player.getUniqueId())) {
            Messages.debug(player, Messages.DebugCategory.PLAYER, "Joined still mapped to session " + staleSession.getSessionId() + " - leaving it first");
            rejoinManager.leaveGame(player, staleSession, true);
        }

        // Check for pending rejoin
        if (rejoinManager.hasPendingRejoin(player.getUniqueId())) {
            RejoinData rejoinData = rejoinManager.getRejoinData(player.getUniqueId());
            int timeRemaining = rejoinData.getSecondsRemaining(configManager.getRejoinTimeoutSeconds());

            Messages.send(player, "lobby-messages.rejoin-available");
            Messages.send(player, "lobby-messages.rejoin-time-remaining",
                    "time_remaining", String.valueOf(timeRemaining));

            // Process the rejoin
            boolean rejoined = rejoinManager.processRejoin(player);
            if (rejoined) {
                Messages.debug(player, Messages.DebugCategory.PLAYER, "Successfully rejoined game");
                worldVisibilityManager.refreshVisibility(player);
                return; // Don't set up lobby state if they rejoined a game
            } else {
                Messages.send(player, "lobby-messages.rejoin-failed");
            }
        }

        // Standard join - set up lobby state
        setupLobbyState(player);
        worldVisibilityManager.refreshVisibility(player);
    }

    /**
     * Set up the player for the lobby state.
     */
    private void setupLobbyState(Player player) {
        lobbyManager.sendToLobby(player);

        Messages.send(player, "lobby-messages.welcome-title");
        Messages.send(player, "lobby-messages.welcome-arenas");
        Messages.send(player, "lobby-messages.welcome-help");
    }

    /**
     * Arriving anywhere outside a game also puts the tab entry back to its lobby look, however
     * the player got there - no [R]/[B] or team colour can outlive the game.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        Messages.debug(player, Messages.DebugCategory.PLAYER, "Changed world: " + event.getFrom().getName() + " -> " + player.getWorld().getName());
        worldVisibilityManager.refreshVisibility(player);
        if (gameManager.getPlayerSession(player) == null) {
            tabListManager.setPlayerToLobby(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();

        // No quit broadcast at all.
        event.quitMessage(null);

        // First, so a kick or time-out whose dead connection trips up any of the cleanup below
        // still leaves the game properly and keeps the player's spot for a rejoin
        var session = gameManager.getPlayerSession(player);
        if (session != null) {
            Messages.debug(player, Messages.DebugCategory.PLAYER, "Quit (" + event.getReason() + ") while in session " + session.getSessionId());
            boolean kept = rejoinManager.leaveGame(player, session, true);
            Messages.debug(player, Messages.DebugCategory.PLAYER, kept ? "Rejoin data saved for player" : "Player removed from session (rejoin not applicable)");
        } else {
            Messages.debug(player, Messages.DebugCategory.PLAYER, "Quit (" + event.getReason() + ") outside a game");
        }

        // Accumulate playtime and persist player data
        playerDataManager.markLeft(player.getUniqueId(), System.currentTimeMillis());

        // Clean up layout editing state
        layoutManager.handleDisconnect(player.getUniqueId());

        // Cleanup mythic state
        mythicItemManager.cleanupOnQuit(player);

        if (partyManager.isInParty(player)) {
            partyManager.leaveParty(player);
        }

        // Remove lobby scoreboard
        scoreboardManager.setScoreboard(player);

        // Reset tab list
        tabListManager.resetPlayer(player);
    }
}
