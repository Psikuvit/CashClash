package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.party.Party;
import me.psikuvit.cashClash.party.PartyManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.ActionBarQueue;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.DuelMode;
import me.psikuvit.cashClash.util.enums.LeaveResult;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The duels' queues, one per {@link DuelMode}, joined from the duels villager. Players wait where
 * they are; the moment enough are queued their map is loaded, "Match Found" counts down on their
 * screens and the duel starts. Someone gone by then sends the rest back to the front of the queue.
 */
public class DuelManager implements Shutdownable {

    // Longer than a second, so a countdown title never fades before the next one replaces it
    private static final Title.Times MATCH_TITLE_TIMES = Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ZERO);

    private final GameManager gameManager;
    private final ArenaManager arenaManager;
    private final ConfigManager configManager;
    private final MessagesConfig messagesConfig;
    private final PartyManager partyManager;
    private final LobbyManager lobbyManager;
    private final LayoutManager layoutManager;
    private final QueueManager queueManager;
    private final PracticeRangeManager practiceRangeManager;

    private final Map<DuelMode, List<UUID>> queues = new EnumMap<>(DuelMode.class);
    private final List<Match> matches = new ArrayList<>();
    private BukkitTask tickTask;

    /** Players on their way into a duel. The first half of them is red, the rest blue. */
    private static final class Match {
        private final DuelMode mode;
        private final List<UUID> players;
        private final GameSession session;
        private int secondsLeft;

        private Match(DuelMode mode, List<UUID> players, GameSession session, int secondsLeft) {
            this.mode = mode;
            this.players = players;
            this.session = session;
            this.secondsLeft = secondsLeft;
        }
    }

    public DuelManager(CashClashPlugin plugin) {
        this.gameManager = plugin.getGameManager();
        this.arenaManager = plugin.getArenaManager();
        this.configManager = plugin.getConfigManager();
        this.messagesConfig = plugin.getMessagesConfig();
        this.partyManager = plugin.getPartyManager();
        this.lobbyManager = plugin.getLobbyManager();
        this.layoutManager = plugin.getLayoutManager();
        this.queueManager = plugin.getQueueManager();
        this.practiceRangeManager = plugin.getPracticeRangeManager();
        for (DuelMode mode : DuelMode.values()) queues.put(mode, new ArrayList<>());
    }

    public void start() {
        tickTask = SchedulerUtils.runTaskTimer(this::tick, 20L, 20L);
    }

    public int getQueuedCount(DuelMode mode) {
        return queues.get(mode).size();
    }

    /**
     * The duel a player is queued for, or null.
     */
    public DuelMode getQueuedMode(Player player) {
        for (DuelMode mode : DuelMode.values()) {
            if (queues.get(mode).contains(player.getUniqueId())) return mode;
        }
        return null;
    }

    /**
     * Queues a player for a duel, out of whatever else they were queued for. Joining the one
     * they're already in the queue of leaves it.
     */
    public void join(Player player, DuelMode mode) {
        if (gameManager.getPlayerSession(player) != null) {
            Messages.send(player, "arena.already-in-game");
            return;
        }
        if (layoutManager.isEditing(player)) {
            Messages.send(player, "arena.cannot-join-while-editing");
            Messages.send(player, "arena.layout-finish-help");
            return;
        }
        if (matchOf(player) != null) return;
        DuelMode queued = getQueuedMode(player);
        if (queued == mode) {
            leave(player);
            return;
        }
        if (findMaps(mode).isEmpty()) {
            Messages.send(player, "duels.no-arena");
            return;
        }
        if (queueManager.leave(player) == LeaveResult.PARTY_MEMBER) return;
        if (practiceRangeManager.remove(player)) lobbyManager.resetToLobby(player);

        if (queued != null) queues.get(queued).remove(player.getUniqueId());
        queues.get(mode).add(player.getUniqueId());
        lobbyManager.giveDuelQueueItems(player);
        Messages.send(player, "duels.joined", "duel", mode.getDisplayName());
        Messages.debug(player, DebugCategory.LOBBY, "Queued for a " + mode + " duel - " + getQueuedCount(mode) + " queued");
    }

    /**
     * Takes a player out of the duel queue, or calls off the match they were about to start, and
     * gives them their hub items back.
     *
     * @return false if they were in neither
     */
    public boolean leave(Player player) {
        Match match = matchOf(player);
        DuelMode queued = getQueuedMode(player);
        if (match == null && queued == null) return false;

        if (queued != null) queues.get(queued).remove(player.getUniqueId());
        if (match != null) {
            match.players.remove(player.getUniqueId());
            clearMatchScreen(player);
            cancel(match);
        }
        lobbyManager.giveLobbyItems(player);
        Messages.send(player, "queue.left");
        return true;
    }

    /**
     * Takes a player out of a duel that's over, back to the hub.
     */
    public void leaveFinishedDuel(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null || !session.isDuelOver()) return;
        session.removePlayer(player);
        gameManager.removePlayerFromSession(player);
        lobbyManager.sendToLobby(player);
    }

    /**
     * {@link #leaveFinishedDuel}, straight into the queue for another one of the same.
     */
    public void queueAgain(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null || !session.isDuelOver()) return;
        leaveFinishedDuel(player);
        join(player, session.getDuelMode());
    }

    private void tick() {
        queues.values().forEach(queue -> queue.removeIf(uuid -> !isWaiting(uuid)));

        for (Match match : List.copyOf(matches)) {
            if (match.players.removeIf(uuid -> !isWaiting(uuid))) {
                cancel(match);
            } else if (--match.secondsLeft > 0) {
                showCountdown(match);
            } else {
                matches.remove(match);
                startDuel(match);
            }
        }

        queues.forEach((mode, queue) -> {
            if (queue.size() >= mode.getPlayers()) findMatch(mode, queue);
            for (UUID uuid : queue) {
                ActionBarQueue.get().sendRaw(uuid, messagesConfig.getMessage("duels.waiting-action-bar",
                        "duel", mode.getDisplayName(), "current", String.valueOf(queue.size()),
                        "max", String.valueOf(mode.getPlayers())));
            }
        });
    }

    /**
     * Whether a player is still standing around for a duel: online, and not off playing, watching,
     * practicing, editing a layout or queued for a normal game.
     */
    private boolean isWaiting(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return player != null && player.isOnline() && gameManager.getPlayerSession(player) == null
                && gameManager.getSpectatedSession(player) == null && !practiceRangeManager.isPracticing(player)
                && !layoutManager.isEditing(player) && !queueManager.isQueued(player);
    }

    private Match matchOf(Player player) {
        return matches.stream().filter(match -> match.players.contains(player.getUniqueId())).findFirst().orElse(null);
    }

    private void findMatch(DuelMode mode, List<UUID> queue) {
        if (gameManager.countSessions(true) >= configManager.getDuelMaxConcurrent()) return;
        List<Integer> maps = findMaps(mode);
        if (maps.isEmpty()) return;

        int arenaNumber = maps.get(ThreadLocalRandom.current().nextInt(maps.size()));
        GameSession session;
        try {
            session = gameManager.createDuel(arenaNumber, mode);
        } catch (RuntimeException e) {
            CashClashPlugin.getInstance().getLogger().warning("Failed to load arena " + arenaNumber + " for a duel: " + e.getMessage());
            return;
        }

        List<UUID> found = new ArrayList<>(queue.subList(0, mode.getPlayers()));
        queue.removeAll(found);
        keepPartyTogether(found);
        Match match = new Match(mode, found, session, configManager.getDuelMatchFoundSeconds());
        matches.add(match);

        for (UUID uuid : found) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            player.closeInventory();
            CashClashPlayer.applyEffect(player, PotionEffectType.BLINDNESS, PotionEffect.INFINITE_DURATION, 0, false, false);
        }
        SoundUtils.playTo(found, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        showCountdown(match);
        Messages.debug(DebugCategory.LOBBY, "Found a " + mode + " duel for " + found + " in arena " + arenaNumber);
    }

    /**
     * Two party members in a 2v2 play on the same team: they're moved to the front of the list.
     */
    private void keepPartyTogether(List<UUID> players) {
        if (players.size() <= 2) return;
        for (UUID uuid : List.copyOf(players)) {
            Party party = partyManager.getPlayerParty(uuid);
            if (party == null) continue;
            List<UUID> members = players.stream().filter(party::isMember).toList();
            if (members.size() < 2) continue;
            players.removeAll(members);
            players.addAll(0, members);
            return;
        }
    }

    private void showCountdown(Match match) {
        for (UUID uuid : match.players) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                Messages.sendTitle(player, "duels.match-found-title", "duels.match-found-subtitle", MATCH_TITLE_TIMES,
                        "seconds", String.valueOf(match.secondsLeft));
            }
        }
    }

    /**
     * Calls a match off: whoever is still there goes back to the front of the queue.
     */
    private void cancel(Match match) {
        matches.remove(match);
        match.session.discard();
        for (UUID uuid : match.players) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            clearMatchScreen(player);
            Messages.send(player, "duels.match-cancelled");
        }
        queues.get(match.mode).addAll(0, match.players);
    }

    private static void clearMatchScreen(Player player) {
        player.clearTitle();
        CashClashPlayer.removeEffect(player, PotionEffectType.BLINDNESS);
    }

    private void startDuel(Match match) {
        GameSession session = match.session;
        for (int i = 0; i < match.players.size(); i++) {
            Player player = Bukkit.getPlayer(match.players.get(i));
            if (player == null) continue;
            player.clearTitle();
            player.closeInventory();
            player.getInventory().clear();
            session.addPlayer(player, i < match.mode.getTeamSize() ? 1 : 2);
            gameManager.addPlayerToSession(player, session);
        }
        session.start();
    }

    /**
     * The arenas a duel can play on: ready, not a payload map, and on one of the templates in
     * {@code duels.maps.<duel>} when any are listed.
     */
    private List<Integer> findMaps(DuelMode mode) {
        List<String> templates = configManager.getDuelMaps(mode);
        List<Integer> maps = new ArrayList<>();
        for (Map.Entry<Integer, Arena> entry : arenaManager.getAllArenas().entrySet()) {
            Arena arena = entry.getValue();
            if (!arena.isReady() || (!templates.isEmpty() && !templates.contains(arena.getTemplateId()))) continue;
            TemplateWorld template = arenaManager.getTemplate(arena.getTemplateId());
            if (template != null && !template.isPayloadMap()) maps.add(entry.getKey());
        }
        return maps;
    }

    @Override
    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        matches.forEach(match -> {
            match.players.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).forEach(DuelManager::clearMatchScreen);
            match.session.discard();
        });
        matches.clear();
        queues.values().forEach(List::clear);
    }
}
