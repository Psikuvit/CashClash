package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.scoreboard.ScoreboardProvider;
import me.psikuvit.cashClash.scoreboard.context.ContextType;
import me.psikuvit.cashClash.scoreboard.context.ScoreboardContext;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.TeamColorUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Unified scoreboard manager for both lobby and game scoreboards.
 * Automatically switches between contexts based on player state (lobby or game).
 * Uses ScoreboardProvider to auto-detect gamemode and context.
 */
public class ScoreboardManager implements Shutdownable {

    private final Map<UUID, Map<UUID, Scoreboard>> gamePlayerBoards;
    private final Map<UUID, Scoreboard> lobbyPlayerBoards;
    private final Map<UUID, BukkitTask> sessionUpdateTasks;
    private final Map<UUID, ContextType> playerContexts;
    private final Map<UUID, Set<String>> lastScoreboardEntries;

    private final GameManager gameManager;
    private final TabListManager tabListManager;

    public ScoreboardManager(GameManager gameManager, TabListManager tabListManager) {
        this.gameManager = gameManager;
        this.tabListManager = tabListManager;
        this.gamePlayerBoards = new HashMap<>();
        this.lobbyPlayerBoards = new HashMap<>();
        this.sessionUpdateTasks = new HashMap<>();
        this.playerContexts = new HashMap<>();
        this.lastScoreboardEntries = new HashMap<>();
    }

    /**
     * Set the scoreboard for a player (auto-detects lobby vs game and gamemode)
     */
    public void setScoreboard(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        // Detect context using ScoreboardProvider
        ScoreboardContext context = ScoreboardProvider.getContext(player);
        ContextType contextType = context.getContextType();

       ContextType previousContext = playerContexts.get(player.getUniqueId());
        if (previousContext != null && previousContext == contextType && hasCurrentBoard(player, contextType)) {
            updatePlayerScoreboard(player);
            return;
        }
        removeScoreboard(player);

        if (contextType == ContextType.LOBBY) {
            createLobbyScoreboard(player);
        } else {
            createGameScoreboard(player);
        }

        playerContexts.put(player.getUniqueId(), contextType);
    }

    /**
     * Whether a board already exists for the player's current context - specifically, for game
     * context, whether a board exists for their *current session id*, not just for their
     * gamemode's {@link ContextType} in general (boards are keyed by session id since each game
     * gets its own).
     */
    private boolean hasCurrentBoard(Player player, ContextType contextType) {
        if (contextType == ContextType.LOBBY) {
            return lobbyPlayerBoards.containsKey(player.getUniqueId());
        }

        GameSession session = gameManager.getViewedSession(player);
        if (session == null) {
            return false;
        }

        Map<UUID, Scoreboard> playerBoards = gamePlayerBoards.get(player.getUniqueId());
        return playerBoards != null && playerBoards.containsKey(session.getSessionId());
    }

    /**
     * Registers the below-nametag health indicator on a freshly-created board. Uses vanilla's
     * own {@link Criteria#HEALTH} - the client keeps every visible entity's score in sync with
     * their actual health on its own, no manual updates needed.
     */
    private void registerHealthIndicator(Scoreboard board) {
        Objective health = board.registerNewObjective("health", Criteria.HEALTH, Messages.parse("<red>❤</red>"));
        health.setDisplaySlot(DisplaySlot.BELOW_NAME);
    }

    /**
     * Create scoreboard for lobby players
     */
    private void createLobbyScoreboard(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        Scoreboard board = Objects.requireNonNull(Bukkit.getScoreboardManager()).getNewScoreboard();
        lobbyPlayerBoards.put(player.getUniqueId(), board);
        player.setScoreboard(board);

        updatePlayerScoreboard(player);
    }

    /**
     * Create scoreboard for game players
     */
    private void createGameScoreboard(Player player) {
        GameSession session = gameManager.getViewedSession(player);
        if (session == null || !player.isOnline()) {
            return;
        }

        // Remove from lobby scoreboard
        removeScoreboard(player);

        Scoreboard board = Objects.requireNonNull(Bukkit.getScoreboardManager()).getNewScoreboard();
        registerHealthIndicator(board);

        // Setup team colors
        TeamColorUtils.assignPlayersToTeams(board, session);

        // Store in game boards
        UUID sessionId = session.getSessionId();
        gamePlayerBoards.computeIfAbsent(player.getUniqueId(), k -> new HashMap<>()).put(sessionId, board);

        player.setScoreboard(board);

        // Update tab list - a spectator keeps their own name there
        if (gameManager.getPlayerSession(player) != null) tabListManager.setPlayerToSession(player, session);

        // Update immediately
        updatePlayerScoreboard(player);

        if (!sessionUpdateTasks.containsKey(sessionId)) {
            BukkitTask task = SchedulerUtils.runTaskTimer(() -> updateSessionScoreboards(sessionId), 0L, 20L);
            sessionUpdateTasks.put(sessionId, task);
        }
    }

    /**
     * Remove scoreboard from a player
     */
    public void removeScoreboard(Player player) {
        if (player == null) {
            return;
        }

        UUID playerUuid = player.getUniqueId();

        // Remove lobby scoreboard
        Scoreboard lobbyBoard = lobbyPlayerBoards.remove(playerUuid);
        if (lobbyBoard != null) {
            lobbyBoard.getObjectives().forEach(Objective::unregister);
        }

        // Remove game scoreboards
        Map<UUID, Scoreboard> gameBoards = gamePlayerBoards.remove(playerUuid);
        if (gameBoards != null) {
            gameBoards.values().forEach(board -> board.getObjectives().forEach(Objective::unregister));
        }

        // Remove context
        playerContexts.remove(playerUuid);
        lastScoreboardEntries.remove(playerUuid);

        // Reset to main scoreboard
        if (player.isOnline()) {
            player.setScoreboard(Objects.requireNonNull(Bukkit.getScoreboardManager()).getMainScoreboard());
        }
    }

    /**
     * Update scoreboard for a specific player
     */
    public void updatePlayerScoreboard(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        GameSession session = gameManager.getViewedSession(player);
        ScoreboardContext context = ScoreboardProvider.getContext(player);

        Scoreboard board = null;
        if (session != null) {
            Map<UUID, Scoreboard> playerBoards = gamePlayerBoards.get(player.getUniqueId());
            if (playerBoards != null) {
                board = playerBoards.get(session.getSessionId());
            }
        } else {
            board = lobbyPlayerBoards.get(player.getUniqueId());
        }

        if (board == null) {
            return;
        }

        updateScoreboard(player, board, context, session);
    }

    /**
     * Update all scoreboards for a session
     */
    private void updateSessionScoreboards(UUID sessionId) {
        GameSession session = gameManager.getActiveSessions().stream()
                .filter(s -> s.getSessionId().equals(sessionId))
                .findFirst()
                .orElse(null);

        if (session == null) {
            cancelUpdateTask(sessionId);
            return;
        }

        // A round-end Sequence is holding the result on screen - freeze the scoreboard too.
        if (session.isActionsRestricted()) {
            return;
        }

        for (UUID playerUuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(playerUuid);
            if (player == null || !player.isOnline()) {
                continue;
            }

            updatePlayerScoreboard(player);
        }
        gameManager.getSpectators(session).forEach(this::updatePlayerScoreboard);
    }

    /**
     * Internal: Update a specific scoreboard.
     *
     * Updates the existing objective/entries in place rather than unregistering and recreating
     * the objective every call - this ran once per second via the session update task, and
     * tearing the SIDEBAR objective down and rebuilding it that often caused a visible
     * disappear/reappear flicker on the client. Line entries are still content-keyed (a line's
     * entry name embeds its own text, since that's the only per-line identity a scoreboard
     * "fake player" entry has), so a changed line becomes a *new* entry each update - the diff
     * against the previous tick's entries is what lets stale ones get cleared individually via
     * {@link Scoreboard#resetScores} instead of nuking everything.
     */
    private void updateScoreboard(Player player, Scoreboard board, ScoreboardContext context, GameSession session) {
        Component title = context.getTitle(player, session);
        List<String> lines = context.getLines(player, session);

        String objName = "scoreboard_" + player.getUniqueId().toString().substring(0, 8);

        Objective objective = board.getObjective(objName);
        if (objective == null) {
            objective = board.registerNewObjective(objName, Criteria.DUMMY, title);
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        } else {
            objective.displayName(title);
        }

        UUID playerUuid = player.getUniqueId();
        Set<String> newEntries = new HashSet<>(lines.size());

        int score = lines.size();
        int lineIndex = 0;
        for (String line : lines) {
            String filled = context.fillPlaceholders(line, player, session);

            if (filled.length() > 40) {
                filled = filled.substring(0, 40);
                // Remove incomplete color tags at the end
                filled = filled.replaceAll("</?[a-z]*$", "");
            }

            // Create unique entry name using line index to prevent duplicates
            String entryName = filled.isEmpty() ? "§" + Integer.toHexString(lineIndex % 16) : filled;
            // Append line index to ensure uniqueness
            String uniqueEntry = entryName + "§r" + lineIndex;
            newEntries.add(uniqueEntry);

            Score scoreObj = objective.getScore(uniqueEntry);
            scoreObj.customName(Messages.parse(filled.isEmpty() ? entryName : filled));
            scoreObj.setScore(score--);
            lineIndex++;
        }

        Set<String> previousEntries = lastScoreboardEntries.get(playerUuid);
        if (previousEntries != null) {
            for (String stale : previousEntries) {
                if (!newEntries.contains(stale)) {
                    board.resetScores(stale);
                }
            }
        }
        lastScoreboardEntries.put(playerUuid, newEntries);

        if (player.getScoreboard() != board) {
            player.setScoreboard(board);
        }
    }

    /**
     * Remove all scoreboards for a session
     */
    public void removeBoard(UUID sessionId) {
        cancelUpdateTask(sessionId);

        for (Map<UUID, Scoreboard> playerBoards : gamePlayerBoards.values()) {
            Scoreboard board = playerBoards.remove(sessionId);
            if (board != null) {
                board.getObjectives().forEach(Objective::unregister);
            }
        }
    }

    /**
     * Cancel update task for a session
     */
    private void cancelUpdateTask(UUID sessionId) {
        BukkitTask task = sessionUpdateTasks.remove(sessionId);
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * Shutdown all scoreboards
     */
    public void shutdown() {
        sessionUpdateTasks.values().forEach(BukkitTask::cancel);
        sessionUpdateTasks.clear();

        gamePlayerBoards.forEach((playerUuid, boards) ->
                boards.values().forEach(board -> board.getObjectives().forEach(Objective::unregister))
        );
        gamePlayerBoards.clear();

        lobbyPlayerBoards.values().forEach(board -> board.getObjectives().forEach(Objective::unregister));
        lobbyPlayerBoards.clear();

        playerContexts.clear();
    }

    public void createBoardForSession(GameSession session) {
        for (UUID playerUuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(playerUuid);
            if (player != null && player.isOnline()) {
                setScoreboard(player);
            }
        }
    }
}

