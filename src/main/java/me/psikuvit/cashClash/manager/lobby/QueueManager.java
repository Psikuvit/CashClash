package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.game.GamemodeManager;
import me.psikuvit.cashClash.party.Party;
import me.psikuvit.cashClash.party.PartyManager;
import me.psikuvit.cashClash.util.ActionBarQueue;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The single queue every game is filled from. Players - a party owner brings their whole party -
 * wait in the shared waiting room. Once {@code game.min-players} are queued a countdown runs;
 * when it ends, up to {@code game.max-players} of them start a game on a random free map, party
 * members on the same team. The map is loaded as the countdown starts, so the copy doesn't stall
 * the game's start, and players never see which map it is until they're in it.
 */
public class QueueManager implements Shutdownable, Listener {

    public enum LeaveResult {
        NOT_QUEUED,
        LEFT,
        /** A party member other than the owner - refused, the party queues as one. */
        PARTY_MEMBER
    }

    private final GameManager gameManager;
    private final GamemodeManager gamemodeManager;
    private final ArenaManager arenaManager;
    private final ConfigManager configManager;
    private final PartyManager partyManager;
    private final LobbyManager lobbyManager;
    private final LayoutManager layoutManager;
    private final MessagesConfig messagesConfig;

    private final List<UUID> queue = new ArrayList<>();
    private final List<String> tipBag = new ArrayList<>();
    private BukkitTask tickTask;
    private GameSession reservedSession;
    private GamemodeType nextGamemode;
    private String nextMapTemplate;
    private int countdownRemaining = -1;
    private boolean forceStart;
    private boolean waitingForArenaNotified;
    private int tipClock;
    private String currentTip;
    private String lastTip;

    public QueueManager(GameManager gameManager, GamemodeManager gamemodeManager, ArenaManager arenaManager,
                        ConfigManager configManager, PartyManager partyManager, LobbyManager lobbyManager,
                        LayoutManager layoutManager, MessagesConfig messagesConfig) {
        this.gameManager = gameManager;
        this.gamemodeManager = gamemodeManager;
        this.arenaManager = arenaManager;
        this.configManager = configManager;
        this.partyManager = partyManager;
        this.lobbyManager = lobbyManager;
        this.layoutManager = layoutManager;
        this.messagesConfig = messagesConfig;
    }

    public void start() {
        tickTask = SchedulerUtils.runTaskTimer(this::tick, 20L, 20L);
    }

    public boolean isQueued(Player player) {
        return queue.contains(player.getUniqueId());
    }

    public int getQueuedCount() {
        return queue.size();
    }

    /**
     * Queues a player - or, for a party owner, every online member of their party - and sends
     * them to the waiting room.
     */
    public void join(Player player) {
        if (gameManager.getPlayerSession(player) != null) {
            Messages.send(player, "arena.already-in-game");
            return;
        }
        if (layoutManager.isEditing(player)) {
            Messages.send(player, "arena.cannot-join-while-editing");
            Messages.send(player, "arena.layout-finish-help");
            return;
        }
        if (isQueued(player)) {
            Messages.send(player, "queue.already-queued");
            return;
        }

        Collection<Player> joining = List.of(player);
        Party party = partyManager.getPlayerParty(player);
        if (party != null) {
            if (!party.isOwner(player.getUniqueId())) {
                Player owner = party.getOwnerPlayer();
                Messages.send(player, "arena.only-party-owner-can-join");
                Messages.send(player, "arena.ask-owner-to-join", "owner_name", owner != null ? owner.getName() : "the party owner");
                return;
            }
            joining = party.getOnlineMembers();
            for (Player member : joining) {
                if (gameManager.getPlayerSession(member) != null) {
                    Messages.send(player, "arena.party-member-in-game", "player_name", member.getName());
                    return;
                }
                if (layoutManager.isEditing(member)) {
                    Messages.send(player, "arena.party-member-editing-layout", "player_name", member.getName());
                    return;
                }
            }
        }

        for (Player member : joining) {
            if (isQueued(member)) continue;
            if (CashClashPlugin.getInstance().getPracticeRangeManager().remove(member)) {
                lobbyManager.resetToLobby(member);
            }
            queue.add(member.getUniqueId());
            Messages.debug(member, Messages.DebugCategory.LOBBY, "Joined the queue" + (member.equals(player) ? "" : " with " + player.getName())
                    + " - " + queue.size() + " queued");

            Location waitingRoom = arenaManager.getWaitingLobbySpawn();
            if (waitingRoom != null) member.teleport(waitingRoom);
            lobbyManager.giveQueueItems(member);

            if (member.equals(player)) {
                Messages.send(member, "queue.joined");
            } else {
                Messages.send(member, "queue.joined-with-party", "owner_name", player.getName());
            }
        }
    }

    /**
     * Takes a player out of the queue where they stand - no teleport - and gives them their hub
     * items back. A party queues as one: its owner takes every queued member out with them, and
     * any other member is refused until they leave the party.
     */
    public LeaveResult leave(Player player) {
        if (!isQueued(player)) return LeaveResult.NOT_QUEUED;

        Party party = partyManager.getPlayerParty(player);
        if (party != null && !party.isOwner(player.getUniqueId())) {
            Messages.send(player, "queue.leave-party-first");
            return LeaveResult.PARTY_MEMBER;
        }

        List<Player> leaving = party != null ? groupOf(player.getUniqueId()) : List.of(player);
        for (Player member : leaving) {
            queue.remove(member.getUniqueId());
            Messages.debug(member, Messages.DebugCategory.LOBBY, "Left the queue" + (member.equals(player) ? "" : " with " + player.getName())
                    + " - " + queue.size() + " queued");
            if (CashClashPlugin.getInstance().getPracticeRangeManager().isPracticing(member)) {
                lobbyManager.givePracticeItems(member, false);
            } else {
                lobbyManager.giveLobbyItems(member);
            }
            if (member.equals(player)) {
                Messages.send(member, "queue.left");
            } else {
                Messages.send(member, "queue.party-left", "owner_name", player.getName());
            }
        }
        return LeaveResult.LEFT;
    }

    /**
     * Puts a queued player back in the waiting room with its items - leaving the practice range
     * while still queued.
     */
    public void returnToWaitingRoom(Player player) {
        lobbyManager.resetToLobby(player);
        Location waitingRoom = arenaManager.getWaitingLobbySpawn();
        if (waitingRoom == null) waitingRoom = arenaManager.getServerLobbySpawn();
        if (waitingRoom != null) player.teleport(waitingRoom.clone());
        lobbyManager.giveQueueItems(player);
        Messages.debug(player, Messages.DebugCategory.LOBBY, "Back from the practice range, still queued ("
                + queue.contains(player.getUniqueId()) + "), at " + (waitingRoom == null ? "nowhere set" : waitingRoom));
    }

    /**
     * Takes a player out of the queue without touching their party - one who left the server,
     * or was force-joined into a game.
     */
    public void remove(Player player) {
        queue.remove(player.getUniqueId());
    }

    /**
     * Plays the queue's next game in this gamemode instead of a random one (admin override).
     */
    public void setNextGamemode(GamemodeType type) {
        nextGamemode = type;
        if (reservedSession == null) return;

        Arena reserved = arenaManager.getArena(reservedSession.getArenaNumber());
        if (reserved != null && suitsNextGamemode(reserved)) return;

        reservedSession.discard();
        reservedSession = null;
        reserveMap();
    }

    /**
     * Whether a ready arena could play {@code type} - a payload map for Payload, any other map
     * for the rest.
     */
    public boolean hasReadyArenaFor(GamemodeType type) {
        return arenaManager.getAllArenas().values().stream()
                .anyMatch(arena -> arena.isReady() && isPayloadMap(arena) == type.needsOwnMap());
    }

    /**
     * Whether the arena's map can play the gamemode the queue's next game was set to: payload
     * maps only play Payload, and Payload only plays on them.
     */
    private boolean suitsNextGamemode(Arena arena) {
        return nextGamemode == null || isPayloadMap(arena) == nextGamemode.needsOwnMap();
    }

    private boolean isPayloadMap(Arena arena) {
        TemplateWorld template = arena.getTemplateId() != null ? arenaManager.getTemplate(arena.getTemplateId()) : null;
        return template != null && template.isPayloadMap();
    }

    /**
     * Plays the queue's next game on an arena using this template instead of a random free one
     * (admin override). A map already loaded for a running countdown is swapped out for it.
     */
    public void setNextMap(String templateId) {
        nextMapTemplate = templateId;
        if (reservedSession == null) return;

        Arena reserved = arenaManager.getArena(reservedSession.getArenaNumber());
        if (reserved != null && templateId.equals(reserved.getTemplateId())) return;

        reservedSession.discard();
        reservedSession = null;
        reserveMap();
    }

    /**
     * Whether any ready arena uses this template, i.e. whether the queue could ever play it.
     */
    public boolean hasReadyArena(String templateId) {
        return arenaManager.getAllArenas().values().stream()
                .anyMatch(arena -> arena.isReady() && templateId.equals(arena.getTemplateId()));
    }

    /**
     * Starts a game with whoever is queued, skipping the countdown and the minimum player count.
     *
     * @return false if nobody is queued
     */
    public boolean forceStart() {
        if (queue.isEmpty()) return false;
        forceStart = true;
        countdownRemaining = 0;
        return true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        remove(event.getPlayer());
    }

    private void tick() {
        queue.removeIf(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            return player == null || !player.isOnline() || gameManager.getPlayerSession(player) != null;
        });

        if (queue.isEmpty()) {
            if (countdownRemaining >= 0) resetCountdown();
            tipClock = 0;
            currentTip = null;
            return;
        }

        updateActionBars();
        runCountdown();
    }

    /**
     * Every queued player's action bar: how many are waiting, swapped for a tip for
     * {@code duration-seconds} every {@code interval-seconds}.
     */
    private void updateActionBars() {
        int interval = configManager.getQueueTipIntervalSeconds();
        int duration = configManager.getQueueTipDurationSeconds();

        tipClock++;
        boolean showTip = false;
        if (interval > 0) {
            int phase = tipClock % interval;
            if (phase == 0) currentTip = nextTip();
            showTip = currentTip != null && phase < duration;
        }

        String text = showTip
                ? messagesConfig.getMessage("queue.tip", "tip", currentTip)
                : messagesConfig.getMessage("queue.waiting-action-bar",
                        "current", String.valueOf(Math.min(queue.size(), configManager.getMaxPlayers())),
                        "max", String.valueOf(configManager.getMaxPlayers()));
        for (UUID uuid : queue) {
            ActionBarQueue.get().sendRaw(uuid, text);
        }
    }

    /**
     * The next tip, dealt from a shuffled bag so every tip is shown once before any repeats.
     */
    private String nextTip() {
        if (tipBag.isEmpty()) {
            List<String> tips = configManager.getQueueTips();
            if (tips.isEmpty()) return null;
            tipBag.addAll(tips);
            Collections.shuffle(tipBag, ThreadLocalRandom.current());
            if (tipBag.size() > 1 && tipBag.getFirst().equals(lastTip)) {
                Collections.swap(tipBag, 0, tipBag.size() - 1);
            }
        }
        lastTip = tipBag.removeFirst();
        return lastTip;
    }

    /**
     * The same chat countdown a game's own start countdown always used: the start line, then
     * every 30s and each of the last 5 seconds, with a ping for the last 5.
     */
    private void runCountdown() {
        int minPlayers = configManager.getMinPlayers();

        if (countdownRemaining < 0) {
            if (queue.size() < minPlayers) return;
            countdownRemaining = configManager.getQueueCountdownSeconds();
            Messages.broadcast(queue, "round.game-countdown-start", "seconds", String.valueOf(countdownRemaining));
            reserveMap();
            Messages.debug(Messages.DebugCategory.LOBBY, "Queue countdown started: " + countdownRemaining + "s with " + queue.size() + " queued, "
                    + (reservedSession != null ? "arena " + reservedSession.getArenaNumber() + " loaded" : "no free arena yet"));
        }

        if (!forceStart && queue.size() < minPlayers) {
            Messages.debug(Messages.DebugCategory.LOBBY, "Queue countdown cancelled - " + queue.size() + " of " + minPlayers + " needed");
            Messages.broadcast(queue, "round.game-countdown-cancelled");
            resetCountdown();
            return;
        }

        if (!waitingForArenaNotified && (countdownRemaining % 30 == 0 || countdownRemaining <= 5)) {
            Messages.broadcast(queue, "round.game-countdown-tick", "seconds", String.valueOf(countdownRemaining));
        }
        if (countdownRemaining > 0 && countdownRemaining <= 5) {
            SoundUtils.playTo(queue, Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
        }

        if (countdownRemaining <= 0) {
            tryStartGame();
            return;
        }
        countdownRemaining--;
    }

    private void resetCountdown() {
        countdownRemaining = -1;
        forceStart = false;
        waitingForArenaNotified = false;
        if (reservedSession != null) {
            reservedSession.discard();
            reservedSession = null;
        }
    }

    /**
     * Starts the game, or - while every arena is busy or the concurrent-game limit is reached -
     * tells the queue once and tries again every second.
     */
    private void tryStartGame() {
        reserveMap();
        if (reservedSession == null) {
            if (!waitingForArenaNotified) {
                Messages.debug(Messages.DebugCategory.LOBBY, "Queue can't start a game - " + gameManager.getActiveSessions().size() + " of "
                        + configManager.getQueueMaxConcurrentGames() + " games running, next gamemode " + nextGamemode + ", next map " + nextMapTemplate);
                Messages.broadcast(queue, hasReadyArena() ? "queue.waiting-for-arena" : "queue.no-arena");
                waitingForArenaNotified = true;
            }
            return;
        }

        List<List<Player>> groups = pickGroups(configManager.getMaxPlayers());
        if (groups.isEmpty()) return;

        GameSession session = reservedSession;
        reservedSession = null;
        countdownRemaining = -1;
        forceStart = false;
        waitingForArenaNotified = false;

        Map<Player, Integer> teams = assignTeams(groups);
        List<UUID> starting = teams.keySet().stream().map(Player::getUniqueId).toList();
        queue.removeAll(starting);

        Messages.broadcast(starting, "round.game-starting");
        teams.forEach((player, teamNumber) -> {
            if (CashClashPlugin.getInstance().getPracticeRangeManager().remove(player)) clearPracticeItems(player);
            session.addPlayer(player, teamNumber);
            gameManager.addPlayerToSession(player, session);
        });

        if (nextGamemode != null) {
            gamemodeManager.setNextGamemode(session.getSessionId(), nextGamemode);
            nextGamemode = null;
        }
        nextMapTemplate = null;

        Messages.debug(Messages.DebugCategory.LOBBY,"Queue started a game in arena " + session.getArenaNumber() + " with " + starting.size() + " player(s)");
        session.start();
    }

    /**
     * Everything a player had in the practice range goes the moment the game takes them - their
     * inventory, the item on their cursor and their crafting grid, which closing the inventory
     * would otherwise hand back.
     */
    private static void clearPracticeItems(Player player) {
        if (player.getOpenInventory().getTopInventory() instanceof CraftingInventory grid) grid.clear();
        player.setItemOnCursor(null);
        player.getInventory().clear();
        player.closeInventory();
        Messages.debug(player, Messages.DebugCategory.LOBBY,"Practice range items cleared on game start");
    }

    /**
     * Loads a random free, ready map for the next game - one on the {@code /cc pickmap} template
     * if one was picked - unless one is loaded already or the concurrent-game limit is reached.
     */
    private void reserveMap() {
        if (reservedSession != null) return;
        if (gameManager.getActiveSessions().size() >= configManager.getQueueMaxConcurrentGames()) return;

        List<Integer> free = new ArrayList<>();
        for (Map.Entry<Integer, Arena> entry : arenaManager.getAllArenas().entrySet()) {
            Arena arena = entry.getValue();
            if (nextMapTemplate != null && !nextMapTemplate.equals(arena.getTemplateId())) continue;
            if (nextMapTemplate == null && !suitsNextGamemode(arena)) continue;
            if (arena.isReady() && gameManager.getSessionForArena(entry.getKey()) == null) {
                free.add(entry.getKey());
            }
        }
        if (free.isEmpty()) return;

        int arenaNumber = free.get(ThreadLocalRandom.current().nextInt(free.size()));
        try {
            reservedSession = gameManager.createSession(arenaNumber);
        } catch (RuntimeException e) {
            Messages.debug(Messages.DebugCategory.LOBBY,"Queue failed to load arena " + arenaNumber + ": " + e.getMessage());
        }
    }

    private boolean hasReadyArena() {
        return arenaManager.getAllArenas().values().stream().anyMatch(Arena::isReady);
    }

    /**
     * Who plays next, in queue order: each player comes with every queued member of their party,
     * and a party that doesn't fit in the slots left waits for the next game instead of being
     * split across two.
     */
    private List<List<Player>> pickGroups(int maxPlayers) {
        List<List<Player>> groups = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        int slotsLeft = maxPlayers;

        for (UUID uuid : queue) {
            if (slotsLeft == 0) break;
            if (seen.contains(uuid)) continue;

            List<Player> group = groupOf(uuid);
            group.forEach(member -> seen.add(member.getUniqueId()));
            if (group.size() > maxPlayers) group = group.subList(0, maxPlayers);
            if (group.size() > slotsLeft) continue;

            groups.add(group);
            slotsLeft -= group.size();
        }
        return groups;
    }

    private List<Player> groupOf(UUID uuid) {
        Party party = partyManager.getPlayerParty(uuid);
        List<Player> group = new ArrayList<>();
        for (UUID queued : queue) {
            boolean sameGroup = party != null ? party.isMember(queued) : queued.equals(uuid);
            Player player = Bukkit.getPlayer(queued);
            if (sameGroup && player != null) group.add(player);
        }
        return group;
    }

    /**
     * Splits the players into two teams as evenly as possible, biggest party first, each party
     * onto the team with the most room left. A party only gets split when it can't fit on either.
     */
    private Map<Player, Integer> assignTeams(List<List<Player>> groups) {
        int total = groups.stream().mapToInt(List::size).sum();
        int capacity = (total + 1) / 2;
        int[] teamSizes = {0, 0};

        List<List<Player>> bySize = new ArrayList<>(groups);
        bySize.sort(Comparator.comparingInt((List<Player> group) -> group.size()).reversed());

        Map<Player, Integer> teams = new LinkedHashMap<>();
        for (List<Player> group : bySize) {
            int primary = teamSizes[0] <= teamSizes[1] ? 0 : 1;
            int room = capacity - teamSizes[primary];
            for (int i = 0; i < group.size(); i++) {
                int team = i < room ? primary : 1 - primary;
                teams.put(group.get(i), team + 1);
                teamSizes[team]++;
            }
            if (group.size() > room) {
                group.forEach(member -> Messages.send(member, "arena.party-split"));
            }
        }
        return teams;
    }

    @Override
    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (reservedSession != null) {
            reservedSession.discard();
            reservedSession = null;
        }
        queue.clear();
    }
}
