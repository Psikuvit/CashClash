package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.DuelMode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages all active game sessions
 */
public class GameManager implements Shutdownable {

    private final Map<UUID, GameSession> activeSessions;
    private final Map<UUID, GameSession> playerToSession;
    private final Map<Integer, GameSession> arenaToSession;
    private final Map<UUID, GameSession> spectatorToSession;

    /**
     * Constructed once by {@link CashClashPlugin} at startup (it has no dependencies on other
     * managers). {@link CashClashPlugin#getGameManager()} exposes that instance to call sites not
     * worth threading a constructor reference through.
     */
    public GameManager() {
        this.activeSessions = new ConcurrentHashMap<>();
        this.playerToSession = new ConcurrentHashMap<>();
        this.arenaToSession = new ConcurrentHashMap<>();
        this.spectatorToSession = new ConcurrentHashMap<>();
    }

    public GameSession createSession(int arenaNumber) {
        GameSession session = new GameSession(arenaNumber, CashClashPlugin.getInstance());
        activeSessions.put(session.getSessionId(), session);
        arenaToSession.put(arenaNumber, session);
        Messages.debug(DebugCategory.GAME,"Registered new session " + session.getSessionId() + " for arena " + arenaNumber);
        return session;
    }

    /**
     * Loads a map for a duel. It plays in a world copy of its own, so it doesn't take the arena:
     * a game can start on the same one, and {@link #getSessionForArena} never returns a duel.
     */
    public GameSession createDuel(int arenaNumber, DuelMode mode) {
        GameSession session = new GameSession(arenaNumber, CashClashPlugin.getInstance(), mode);
        activeSessions.put(session.getSessionId(), session);
        Messages.debug(DebugCategory.GAME, "Registered " + mode + " duel " + session.getSessionId() + " on arena " + arenaNumber);
        return session;
    }

    /**
     * How many duels are running or loaded - or, with {@code duels} false, how many normal games.
     */
    public int countSessions(boolean duels) {
        return (int) activeSessions.values().stream().filter(session -> session.isDuel() == duels).count();
    }

    public GameSession getSessionForArena(int arenaNumber) {
        return arenaToSession.get(arenaNumber);
    }

    public void removeSession(UUID sessionId) {
        GameSession session = activeSessions.remove(sessionId);
        if (session != null) {
            session.getPlayers().forEach(playerToSession::remove);
            playerToSession.entrySet().removeIf(e ->
                    e.getValue() != null && e.getValue().getSessionId().equals(sessionId));
            arenaToSession.values().removeIf(s -> s.getSessionId().equals(sessionId));
            Messages.debug(DebugCategory.GAME,"Removed session " + sessionId);
        }
    }

    public GameSession getPlayerSession(Player player) {
        return playerToSession.get(player.getUniqueId());
    }

    /**
     * The game the player is watching from outside it (see {@link SpectatorManager}), or null.
     * They aren't part of it: {@link #getPlayerSession} is null for them.
     */
    public GameSession getSpectatedSession(Player player) {
        return spectatorToSession.get(player.getUniqueId());
    }

    /**
     * The game whose scoreboard the player sees: the one they play in, or else watch.
     */
    public GameSession getViewedSession(Player player) {
        GameSession session = getPlayerSession(player);
        return session != null ? session : getSpectatedSession(player);
    }

    /**
     * Records the game the player watches from now on, null for none.
     */
    public void setSpectatedSession(Player player, GameSession session) {
        if (session == null) spectatorToSession.remove(player.getUniqueId());
        else spectatorToSession.put(player.getUniqueId(), session);
    }

    public List<Player> getSpectators(GameSession session) {
        return spectatorToSession.entrySet().stream()
                .filter(entry -> entry.getValue() == session)
                .map(entry -> Bukkit.getPlayer(entry.getKey()))
                .filter(Objects::nonNull)
                .toList();
    }

    public void addPlayerToSession(Player player, GameSession session) {
        spectatorToSession.remove(player.getUniqueId());
        playerToSession.put(player.getUniqueId(), session);
        Messages.debug(player, DebugCategory.GAME,"Added to session " + session.getSessionId());
    }

    public void removePlayerFromSession(Player player) {
        playerToSession.remove(player.getUniqueId());
        Messages.debug(player, DebugCategory.GAME,"Removed from session");
    }

    public Collection<GameSession> getActiveSessions() {
        return activeSessions.values();
    }

    /**
     * Shutdown all game sessions and clear all data.
     * Called on plugin disable.
     */
    public void shutdown() {
        // End all active sessions
        for (GameSession session : activeSessions.values()) {
            try {
                session.end(false);
            } catch (Exception e) {
                Messages.debug(DebugCategory.GAME, "Error ending session " + session.getSessionId() + ": " + e.getMessage());
            }
        }

        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        activeSessions.clear();
        playerToSession.clear();
        arenaToSession.clear();

        Messages.debug(DebugCategory.GAME, "GameManager shutdown complete");
    }
}
