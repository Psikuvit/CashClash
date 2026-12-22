package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.lobby.LobbyManager;
import me.psikuvit.cashClash.manager.lobby.PracticeRangeManager;
import me.psikuvit.cashClash.manager.lobby.QueueManager;
import me.psikuvit.cashClash.manager.player.ScoreboardManager;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.LeaveResult;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.ptp.PTPFinalStandUtils;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Players watching a game from outside it ({@code /spectatematch} or the spectate villager). They
 * never join the session: they're in spectator mode in its world with its scoreboard, and follow
 * it from phase to phase - a random team's shop in the buy phase, the map's spectator spawn in
 * combat. In combat they can't get past the map's border corners, in the buy phase not further
 * than {@code spectating.buy-phase-distance} from one player of that team.
 */
public class SpectatorManager implements Listener, Shutdownable {

    /**
     * @param buyPhase whether they were last sent to the buy phase
     * @param anchor   the player they have to stay near in the buy phase, null in combat
     */
    private record Watch(boolean buyPhase, UUID anchor) {}

    private final GameManager gameManager;
    private final ArenaManager arenaManager;
    private final ConfigManager configManager;
    private final LobbyManager lobbyManager;
    private final ScoreboardManager scoreboardManager;
    private final QueueManager queueManager;
    private final PracticeRangeManager practiceRangeManager;
    private final Map<UUID, Watch> watches = new HashMap<>();

    public SpectatorManager(CashClashPlugin plugin) {
        this.gameManager = plugin.getGameManager();
        this.arenaManager = plugin.getArenaManager();
        this.configManager = plugin.getConfigManager();
        this.lobbyManager = plugin.getLobbyManager();
        this.scoreboardManager = plugin.getScoreboardManager();
        this.queueManager = plugin.getQueueManager();
        this.practiceRangeManager = plugin.getPracticeRangeManager();
    }

    public void start() {
        SchedulerUtils.runTaskTimer(this::followPhases, 1L, 1L);
    }

    /**
     * Every game being played right now: not one still waiting for its start, nor one that's over.
     */
    public List<GameSession> getRunningGames() {
        return gameManager.getActiveSessions().stream().filter(SpectatorManager::isRunning).toList();
    }

    private static boolean isRunning(GameSession session) {
        return session.getGamemode() != null && session.getState() != GameState.WAITING && session.getState() != GameState.ENDING;
    }

    public String getMapName(GameSession session) {
        Arena arena = arenaManager.getArena(session.getArenaNumber());
        return arena == null ? "?" : arena.getDisplayName();
    }

    /**
     * Sends a player to watch a game, out of the queue, the practice range or another game they
     * were watching.
     */
    public void watch(Player player, GameSession session) {
        if (gameManager.getPlayerSession(player) != null) {
            Messages.send(player, "spectate.in-game");
            return;
        }
        if (!isRunning(session)) {
            Messages.send(player, "spectate.not-running");
            return;
        }
        if (queueManager.leave(player) == LeaveResult.PARTY_MEMBER) return;
        practiceRangeManager.remove(player);

        gameManager.setSpectatedSession(player, session);
        player.setGameMode(GameMode.SPECTATOR);
        sendToPhase(player, session);
        scoreboardManager.setScoreboard(player);
        Messages.debug(player, DebugCategory.GAME, "Watching session " + session.getSessionId());
        Messages.send(player, "spectate.started", "map", getMapName(session),
                "gamemode", session.getGamemode().getType().getDisplayName());
    }

    /**
     * Sends a player watching a game back to the hub. Returns whether they were watching one.
     */
    public boolean stop(Player player, String messageKey) {
        if (gameManager.getSpectatedSession(player) == null) return false;
        forget(player);
        lobbyManager.sendToLobby(player);
        Messages.send(player, messageKey);
        return true;
    }

    /**
     * Sends everyone watching the game back to the hub, before its world goes.
     */
    public void stopAll(GameSession session) {
        gameManager.getSpectators(session).forEach(player -> stop(player, "spectate.game-over"));
    }

    private void forget(Player player) {
        gameManager.setSpectatedSession(player, null);
        watches.remove(player.getUniqueId());
    }

    private void followPhases() {
        for (GameSession session : gameManager.getActiveSessions()) {
            for (Player player : gameManager.getSpectators(session)) {
                Watch watch = watches.get(player.getUniqueId());
                if (session.getState() != GameState.ENDING && (watch == null || watch.buyPhase() != isBuyPhase(session))) {
                    sendToPhase(player, session);
                }
            }
        }
    }

    private static boolean isBuyPhase(GameSession session) {
        return session.getState() == GameState.SHOPPING || session.getState() == GameState.BUFF_SELECTION;
    }

    private void sendToPhase(Player player, GameSession session) {
        TemplateWorld template = session.getArenaTemplate();
        if (template == null || session.getGameWorld() == null) return;

        boolean buyPhase = isBuyPhase(session);
        Location spot = null;
        UUID anchor = null;
        if (buyPhase) {
            boolean red = ThreadLocalRandom.current().nextBoolean();
            spot = template.getShopSpawn(red ? TeamColor.RED : TeamColor.BLUE, 1);
            anchor = randomPlayer((red ? session.getTeamRed() : session.getTeamBlue()).getPlayers());
        }
        if (spot == null) spot = template.getSpectatorSpawn();
        watches.put(player.getUniqueId(), new Watch(buyPhase, anchor));
        if (spot == null) return;

        // Looking through another entity's eyes, they'd be pulled straight back to it
        player.setSpectatorTarget(null);
        player.teleport(LocationUtils.copyToWorld(spot, session.getGameWorld()));
    }

    private static UUID randomPlayer(Iterable<UUID> team) {
        List<Player> online = new ArrayList<>();
        team.forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) online.add(player);
        });
        return online.isEmpty() ? null : online.get(ThreadLocalRandom.current().nextInt(online.size())).getUniqueId();
    }

    /**
     * The closest spot to {@code to} the player is allowed at: {@code to} itself when it's fine.
     */
    private Location limit(Player player, GameSession session, Location to) {
        Watch watch = watches.get(player.getUniqueId());
        if (watch == null) return to;

        if (!watch.buyPhase()) {
            TemplateWorld template = session.getArenaTemplate();
            PTPFinalStandUtils.BorderArea area = template == null ? null : PTPFinalStandUtils.getBorderArea(template);
            if (area == null) return to;

            double half = area.size() / 2.0;
            Location inside = to.clone();
            inside.setX(Math.clamp(to.getX(), area.centerX() - half, area.centerX() + half));
            inside.setZ(Math.clamp(to.getZ(), area.centerZ() - half, area.centerZ() + half));
            return inside.equals(to) ? to : inside;
        }

        Player anchor = watch.anchor() == null ? null : Bukkit.getPlayer(watch.anchor());
        if (anchor == null || gameManager.getPlayerSession(anchor) != session) {
            UUID next = randomPlayer(session.getPlayers());
            watches.put(player.getUniqueId(), new Watch(true, next));
            return to;
        }
        double max = configManager.getSpectatorBuyPhaseDistance();
        if (!anchor.getWorld().equals(to.getWorld()) || anchor.getLocation().distanceSquared(to) <= max * max) return to;

        Vector offset = to.toVector().subtract(anchor.getLocation().toVector()).normalize().multiply(max);
        Location inside = anchor.getLocation().add(offset);
        inside.setYaw(to.getYaw());
        inside.setPitch(to.getPitch());
        return inside;
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.hasChangedPosition()) return;
        GameSession session = gameManager.getSpectatedSession(event.getPlayer());
        if (session == null) return;

        Location allowed = limit(event.getPlayer(), session, event.getTo());
        if (allowed != event.getTo()) event.setTo(allowed);
    }

    /**
     * Spectator mode's own menu can teleport to any player on the server - only to one of this
     * game's, inside the same limits, is allowed.
     */
    @EventHandler(ignoreCancelled = true)
    public void onSpectatorMenuTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        GameSession session = gameManager.getSpectatedSession(event.getPlayer());
        if (session == null) return;

        if (!Objects.equals(event.getTo().getWorld(), session.getGameWorld())
                || limit(event.getPlayer(), session, event.getTo()) != event.getTo()) {
            event.setCancelled(true);
        }
    }

    /**
     * Leaving the game's world any way at all - /hub, the queue's waiting room, the practice
     * range - is leaving the game.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChangeWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        GameSession session = gameManager.getSpectatedSession(player);
        if (session == null || player.getWorld().equals(session.getGameWorld())) return;

        forget(player);
        player.setGameMode(GameMode.SURVIVAL);
        scoreboardManager.setScoreboard(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        forget(event.getPlayer());
    }

    @Override
    public void shutdown() {
        gameManager.getActiveSessions().forEach(this::stopAll);
    }
}
