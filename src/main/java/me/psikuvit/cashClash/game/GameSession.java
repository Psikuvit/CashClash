package me.psikuvit.cashClash.game;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.chat.ChatChannel;
import me.psikuvit.cashClash.chat.ChatManager;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.event.PlayerBackToGameEvent;
import me.psikuvit.cashClash.game.round.RoundData;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.impl.DuelGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.kit.DuelKits;
import me.psikuvit.cashClash.kit.Kit;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.listener.BlockListener;
import me.psikuvit.cashClash.manager.game.EconomyManager;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.game.GamemodeManager;
import me.psikuvit.cashClash.manager.game.RejoinData;
import me.psikuvit.cashClash.manager.game.RejoinManager;
import me.psikuvit.cashClash.manager.game.RespawnManager;
import me.psikuvit.cashClash.manager.game.RoundManager;
import me.psikuvit.cashClash.manager.game.TeamOutlineManager;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.manager.items.armor.GuardianVestHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.custom.RespawnAnchorHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.items.weapon.WeaponItemManager;
import me.psikuvit.cashClash.manager.lobby.LobbyManager;
import me.psikuvit.cashClash.manager.player.BonusManager;
import me.psikuvit.cashClash.manager.player.PlayerDataManager;
import me.psikuvit.cashClash.manager.player.RewardManager;
import me.psikuvit.cashClash.manager.player.ScoreboardManager;
import me.psikuvit.cashClash.manager.player.TabListManager;
import me.psikuvit.cashClash.manager.shop.ShopManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.sequence.SequenceManager;
import me.psikuvit.cashClash.sequence.Sequences;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.DuelMode;
import me.psikuvit.cashClash.util.game.SummaryUtils;
import me.psikuvit.cashClash.util.items.GuideBooks;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BlockVector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Represents a single Cash Clash game instance
 */
public class GameSession {

    // Re-sent every second, so it stays a little past the next one and reads as one steady title
    private static final long PAUSE_TITLE_STAY_MS = 1500;

    // How long the last death stays on screen before a duel's ending starts
    private static final long DUEL_END_DELAY_TICKS = 20L;

    private final UUID sessionId;
    private final DuelMode duelMode;
    private final int arenaNumber;
    private final World gameWorld;
    private final GameStateMachine stateMachine;
    private int currentRound;

    private final Team teamRed;
    private final Team teamBlue;
    private final Map<UUID, CashClashPlayer> players;

    private RoundData currentRoundData;
    private RoundData previousRoundData;
    private final List<RoundData> playedRounds = new ArrayList<>();
    private final Map<UUID, PlayerData> matchStats = new HashMap<>();
    private int roundWinner = SummaryUtils.NO_RESULT;

    private RoundManager roundManager;
    //private CashQuakeManager cashQuakeManager;
    private BonusManager bonusManager;
    private final RewardManager rewardManager;
    private final AssistTracker assistTracker;
    private final SequenceManager sequenceManager;
    private int sequenceLockCount;
    private boolean actionsRestricted;
    private boolean damageDisabled;
    private boolean roundEnding;
    private long pausedAtMs;
    private long pausedTotalMs;
    private BukkitTask pauseTitleTask;

    private Gamemode gamemode;
    private final GamemodeManager gamemodeManager;
    private final RejoinManager rejoinManager;
    private final RespawnManager respawnManager;
    private final ArenaManager arenaManager;
    private final ShopManager shopManager;
    private final ScoreboardManager scoreboardManager;
    private final TabListManager tabListManager;
    private final ConfigManager configManager;
    private final PlayerDataManager playerDataManager;
    private final MythicItemManager mythicItemManager;
    private final CustomArmorManager customArmorManager;
    private final CustomItemManager customItemManager;
    private final WeaponItemManager weaponItemManager;
    private final LobbyManager lobbyManager;
    private final GameManager gameManager;
    private final TeamOutlineManager teamOutlineManager;

    // Track round wins for each team (incremented when team wins a round)
    private final Map<Integer, Integer> roundWins; // 1 = Red, 2 = Blue
    private final Set<UUID> lateJoiners = new HashSet<>();

    public GameSession(int arenaNumber, CashClashPlugin plugin) {
        this(arenaNumber, plugin, null);
    }

    /**
     * @param duelMode the duel this session plays, or null for a normal game
     */
    public GameSession(int arenaNumber, CashClashPlugin plugin, DuelMode duelMode) {
        this.duelMode = duelMode;
        this.sessionId = UUID.randomUUID();
        this.arenaNumber = arenaNumber;
        this.gamemodeManager = plugin.getGamemodeManager();
        this.rejoinManager = plugin.getRejoinManager();
        this.respawnManager = plugin.getRespawnManager();
        this.arenaManager = plugin.getArenaManager();
        this.shopManager = plugin.getShopManager();
        this.scoreboardManager = plugin.getScoreboardManager();
        this.tabListManager = plugin.getTabListManager();
        this.configManager = plugin.getConfigManager();
        this.playerDataManager = plugin.getPlayerDataManager();
        this.mythicItemManager = plugin.getMythicItemManager();
        this.customArmorManager = plugin.getCustomArmorManager();
        this.customItemManager = plugin.getCustomItemManager();
        this.weaponItemManager = plugin.getWeaponItemManager();
        this.lobbyManager = plugin.getLobbyManager();
        this.gameManager = plugin.getGameManager();
        this.teamOutlineManager = plugin.getTeamOutlineManager();
        this.stateMachine = new GameStateMachine(GameState.WAITING);
        this.currentRound = 1;
        this.teamRed = new Team(1);
        this.teamBlue = new Team(2);
        this.players = new HashMap<>();
        this.roundWins = new HashMap<>();
        this.roundWins.put(1, 0);
        this.roundWins.put(2, 0);

        this.sequenceManager = new SequenceManager(this);
        this.rewardManager = new RewardManager(this);
        this.assistTracker = new AssistTracker();

        // Get the fixed arena
        Arena arena = arenaManager.getArena(arenaNumber);
        if (arena == null) {
            throw new IllegalStateException("Arena " + arenaNumber + " not found!");
        }

        this.gameWorld = arena.createWorldCopy(sessionId);
        if (this.gameWorld == null) {
            throw new IllegalStateException("Failed to create world copy for session " + sessionId);
        }

        Messages.debug(DebugCategory.GAME, "GameSession " + sessionId + " created for Arena " + arenaNumber + " with world: " + gameWorld.getName());

        // create shops in the copied world for this session
        shopManager.createShopsForSession(this);
    }

    public UUID getSessionId() {
        return sessionId;
    }

    /**
     * The duel this session plays, or null for a normal game.
     */
    public DuelMode getDuelMode() {
        return duelMode;
    }

    public boolean isDuel() {
        return duelMode != null;
    }

    /**
     * Whether a duel is over and its players are looking at the result, free to queue again or leave.
     */
    public boolean isDuelOver() {
        return isDuel() && getState() == GameState.ENDING;
    }

    public int getArenaNumber() {
        return arenaNumber;
    }

    public World getGameWorld() {
        return gameWorld;
    }

    public GameState getState() {
        return stateMachine.getCurrent();
    }

    public int getCurrentRound() {
        return currentRound;
    }

    public Team getTeamRed() {
        return teamRed;
    }

    public Team getTeamBlue() {
        return teamBlue;
    }

    public Collection<UUID> getPlayers() {
        return players.keySet();
    }

    public CashClashPlayer getCashClashPlayer(UUID uuid) {
        return players.get(uuid);
    }

    public Collection<CashClashPlayer> getCashClashPlayers() {
        return players.values();
    }

    public RoundData getCurrentRoundData() {
        return currentRoundData;
    }

    /**
     * The round that was played before the current one, or null during the first round.
     */
    public RoundData getPreviousRoundData() {
        return previousRoundData;
    }

    /**
     * The data of every round so far, the current one included.
     */
    public List<RoundData> getPlayedRounds() {
        return playedRounds;
    }

    /**
     * Remembers who won the round that just ended (0 for a draw), for its summary in chat.
     */
    public void setRoundWinner(int roundWinner) {
        this.roundWinner = roundWinner;
    }

    public BonusManager getBonusManager() {
        return bonusManager;
    }

    public RewardManager getRewardManager() {
        return rewardManager;
    }

    public AssistTracker getAssistTracker() {
        return assistTracker;
    }

    public Gamemode getGamemode() {
        return gamemode;
    }

    public SequenceManager getSequenceManager() {
        return sequenceManager;
    }

    /**
     * Whether a {@link me.psikuvit.cashClash.sequence.Sequence} is currently locking
     * players (movement cancelled in MoveListener, game-affecting death handling
     * suppressed in GameListener). Only {@link SequenceManager} and the sequence bodies in
     * {@link me.psikuvit.cashClash.sequence.Sequences} should set this - it's ref-counted so
     * two overlapping sequences (e.g. sudden-death title over a PTP president reveal) don't
     * unlock each other early.
     */
    public boolean isSequenceLocked() {
        return sequenceLockCount > 0 || isPaused();
    }

    /**
     * Whether an admin has paused the match ({@code /cc pause}): everyone is frozen with actions
     * restricted, and every match timer stops - they count on {@link #now()} or wait through
     * {@link #runTaskLater}.
     */
    public boolean isPaused() {
        return pausedAtMs > 0;
    }

    /**
     * Pauses the match: the pause title on everyone's screen until {@link #unpause()}.
     *
     * @return false if it's already paused, or not running
     */
    public boolean pause() {
        if (isPaused() || getState() == GameState.WAITING || getState() == GameState.ENDING) return false;
        pausedAtMs = System.currentTimeMillis();
        Title.Times times = Title.Times.times(Duration.ZERO, Duration.ofMillis(PAUSE_TITLE_STAY_MS),
                Duration.ofMillis(configManager.getDefaultTitleFadeOutMs()));
        pauseTitleTask = SchedulerUtils.runTaskTimer(() -> getOnlinePlayers()
                .forEach(player -> Messages.sendTitle(player, "admin.paused-title", "admin.paused-subtitle", times)), 0L, 20L);
        Messages.broadcast(getPlayers(), "admin.paused-broadcast");
        Messages.debug(DebugCategory.GAME, "Session " + sessionId + " paused");
        return true;
    }

    /**
     * @return false if it wasn't paused
     */
    public boolean unpause() {
        if (!isPaused()) return false;
        stopPause();
        Messages.broadcast(getPlayers(), "admin.unpaused-broadcast");
        return true;
    }

    private void stopPause() {
        if (!isPaused()) return;
        pausedTotalMs += System.currentTimeMillis() - pausedAtMs;
        pausedAtMs = 0;
        pauseTitleTask.cancel();
        pauseTitleTask = null;
        getOnlinePlayers().forEach(Player::clearTitle);
        Messages.debug(DebugCategory.GAME, "Session " + sessionId + " unpaused after " + pausedTotalMs + "ms paused in total");
    }

    /**
     * The match clock: wall-clock millis minus all the time spent paused. Match timers measured
     * in millis use this rather than {@link System#currentTimeMillis()} so a pause stops them.
     */
    public long now() {
        long current = System.currentTimeMillis();
        return current - pausedTotalMs - (isPaused() ? current - pausedAtMs : 0);
    }

    /**
     * {@link SchedulerUtils#runTaskLater} whose delay doesn't count down while the match is paused.
     */
    public BukkitTask runTaskLater(Runnable task, long delayTicks) {
        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private long left = delayTicks;

            @Override
            public void run() {
                if (isPaused() || --left > 0) return;
                cancel();
                task.run();
            }
        }, 1L, 1L);
    }

    private List<Player> getOnlinePlayers() {
        return players.keySet().stream().map(Bukkit::getPlayer).filter(player -> player != null && player.isOnline()).toList();
    }

    public void setSequenceLocked(boolean locked) {
        sequenceLockCount = locked ? sequenceLockCount + 1 : Math.max(0, sequenceLockCount - 1);
        Messages.debug(DebugCategory.SEQUENCE, "setSequenceLocked(" + locked + ") on session " + sessionId
                + " -> count=" + sequenceLockCount);
    }

    /**
     * Hard reset of the sequence lock, bypassing ref-counting - used when a session ends or is
     * force-progressed and any in-flight sequences are being abandoned outright.
     */
    public void resetSequenceLocked() {
        sequenceLockCount = 0;
        Messages.debug(DebugCategory.SEQUENCE, "resetSequenceLocked() on session " + sessionId);
    }

    /**
     * Whether a {@link me.psikuvit.cashClash.sequence.Sequence} wants shopping-phase-parity
     * restrictions applied (no custom item use, no block placement, no damage, no scoreboard
     * updates) without freezing movement. Set by {@link SequenceManager#playRestricted}.
     */
    public boolean isActionsRestricted() {
        return actionsRestricted || isPaused();
    }

    public void setActionsRestricted(boolean actionsRestricted) {
        this.actionsRestricted = actionsRestricted;
        Messages.debug(DebugCategory.SEQUENCE, "setActionsRestricted(" + actionsRestricted + ") on session " + sessionId);
    }

    /**
     * Whether a {@link me.psikuvit.cashClash.sequence.Sequence} wants damage/PvP disabled
     * without any other restriction. Set by {@link SequenceManager#playDamageDisabled}.
     */
    public boolean isDamageDisabled() {
        return damageDisabled;
    }

    public void setDamageDisabled(boolean damageDisabled) {
        this.damageDisabled = damageDisabled;
        Messages.debug(DebugCategory.SEQUENCE, "setDamageDisabled(" + damageDisabled + ") on session " + sessionId);
    }

    /**
     * Whether a round has been decided and the session is on its way to the next buy phase (or
     * the end of the match). PvP is off for all of it - the round-end sequence alone left a gap
     * after it where the state was still COMBAT.
     */
    public boolean isRoundEnding() {
        return roundEnding;
    }

    public void setRoundEnding(boolean roundEnding) {
        this.roundEnding = roundEnding;
    }

    /**
     * Get the number of round wins (objectives completed) for a team so far this game
     * In CTF: number of flag captures
     * In PTP: number of president eliminations
     *
     * @param teamNumber Team number (1 for Red, 2 for Blue)
     * @return Number of round wins
     */
    public int getRoundWins(int teamNumber) {
        return roundWins.getOrDefault(teamNumber, 0);
    }

    /**
     * Increment round wins for a team
     * Called when a team completes an objective (captures flag, kills president, etc.)
     *
     * @param teamNumber Team number (1 for Red, 2 for Blue)
     */
    public void incrementRoundWins(int teamNumber) {
        roundWins.put(teamNumber, roundWins.getOrDefault(teamNumber, 0) + 1);
    }

    /**
     * Whether the match goes on to another round. Drawn rounds aren't won by anyone, so they
     * don't count toward {@code game.total-rounds}: the match keeps going - past round 7 if it
     * has to - until that many rounds have been won with one team ahead.
     */
    public boolean hasRoundsLeft() {
        if (isDuel()) return false;
        int redWins = getRoundWins(1);
        int blueWins = getRoundWins(2);
        return redWins + blueWins < configManager.getTotalRounds() || redWins == blueWins;
    }

    /**
     * Whether this round decides the match - both teams one win short of it (3-3 in a best of
     * 7). A draw leaves the score as it is, so every round after a drawn one is one too.
     */
    public boolean isSuddenDeathRound() {
        int decidingScore = configManager.getTotalRounds() / 2;
        return getRoundWins(1) == decidingScore && getRoundWins(2) == decidingScore;
    }

    /**
     * Reset round wins for a new game
     */
    public void resetRoundWins() {
        roundWins.put(1, 0);
        roundWins.put(2, 0);
    }

    /**
     * Get the arena template for this session
     */
    public TemplateWorld getArenaTemplate() {
        Arena arena = arenaManager.getArena(arenaNumber);
        if (arena == null) return null;
        return arenaManager.getTemplate(arena.getTemplateId());
    }

    /**
     * public CashQuakeManager getCashQuakeManager() {
     * return cashQuakeManager;
     * }
     */

    public void start() {
        if (getState() != GameState.WAITING) return;
        if (gameWorld == null) throw new IllegalStateException("Game world is null for session " + sessionId);

        // Play game start sound (warden sonic boom)
        if (!isDuel()) SoundUtils.playTo(players.keySet(), Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.0f);

        stateMachine.transitionTo(GameState.SHOPPING);

        currentRoundData = new RoundData(players.keySet());
        playedRounds.add(currentRoundData);
        players.values().forEach(CashClashPlayer::initializeRound1);

        roundManager = new RoundManager(this);
        //cashQuakeManager = new CashQuakeManager(this);
        if (!isDuel()) bonusManager = new BonusManager(this);

        // Select a random gamemode for this session
        gamemode = gamemodeManager.selectGamemode(this);
        if (isDuel()) {
            startDuel();
            return;
        }

        // Get players to the shop area before the round-start sequence freezes/blinds them
        roundManager.teleportToBuyPhase();

        Arena arena = arenaManager.getArena(arenaNumber);
        sequenceManager.play(Sequences.roundStart(gamemode, arena != null ? arena.getDisplayName() : ""), true, () -> {
            for (UUID uuid : players.keySet()) {
                Player player = Bukkit.getPlayer(uuid);
                Team team = getPlayerTeam(uuid);
                if (player != null && team != null) {
                    Messages.send(player, "round.team-assignment", "team_color", team.getColoredName());
                }
            }
            scoreboardManager.createBoardForSession(this);
            gamemode.onGameStart();
            if (!(gamemode instanceof ProtectThePresidentGamemode)) {
                giveStartingKits();
            }
            roundManager.startShoppingPhase(currentRound);
        });

        Messages.debug(DebugCategory.GAME, "GameSession " + sessionId + " started in Arena " + arenaNumber);
    }

    /**
     * A kit duel puts everyone at their spawn with their kit, frozen for a chat countdown. A shop
     * duel plays its reveal in the shopping area, then hands out the coins and opens the buy phase.
     */
    private void startDuel() {
        scoreboardManager.createBoardForSession(this);
        Messages.debug(DebugCategory.GAME, "Duel " + sessionId + " (" + duelMode + ") started in arena " + arenaNumber);

        if (duelMode.hasShop()) {
            roundManager.teleportToBuyPhase();
            sequenceManager.play(Sequences.duelReveal(duelMode), true, () -> {
                if (roundEnding) return;
                players.keySet().forEach(this::applyKit);
                players.values().forEach(ccp -> ccp.setCoins(configManager.getDuelCoins(duelMode)));
                roundManager.startShoppingPhase(currentRound);
            });
            return;
        }

        getOnlinePlayers().forEach(player -> {
            player.setGameMode(GameMode.SURVIVAL);
            teleportPlayerToSpawn(player, player.getUniqueId());
            roundManager.resetCooldowns(player);
            DuelKits.give(player, duelMode);
        });
        healAllPlayers();
        sequenceManager.play(Sequences.duelCountdown(), true, () -> {
            if (roundEnding) return;
            startCombatPhase();
            roundManager.startCombatPhase();
            Messages.broadcast(getPlayers(), "duels.fight");
        });
    }

    /**
     * Settles a duel for {@code winningTeam} (0 for a draw) and starts its ending a moment later.
     * Only the first result counts.
     */
    public void decideDuel(int winningTeam) {
        if (roundEnding || getState() == GameState.WAITING || getState() == GameState.ENDING) return;
        roundEnding = true;
        roundWinner = winningTeam;
        roundManager.cleanup();
        Messages.debug(DebugCategory.GAME, "Duel " + sessionId + " decided for team " + winningTeam);
        SchedulerUtils.runTaskLater(() -> endDuel(true), DUEL_END_DELAY_TICKS);
    }

    /**
     * The duel's ending: everyone's gear goes, the stats are shown and players can queue again or
     * leave, until the fireworks are over and {@link #finishDuel} sends them back.
     *
     * @param countsForStats false when it was cut short: nobody wins or loses it, and everyone
     *                       goes back at once
     */
    private void endDuel(boolean countsForStats) {
        boolean alreadyEnding = getState() == GameState.ENDING;
        if (alreadyEnding && countsForStats) return;
        if (!alreadyEnding) {
            stopPause();
            stateMachine.transitionTo(GameState.ENDING);
            cleanupDuelItems();
            SummaryUtils.sendDuelSummary(this, countsForStats ? roundWinner : SummaryUtils.NO_RESULT);
        }
        if (!countsForStats) {
            sequenceManager.cleanup();
            finishDuel();
            return;
        }

        recordDuelStats();
        getOnlinePlayers().forEach(player -> {
            clearPlayerKit(player);
            player.closeInventory();
            player.setFoodLevel(20);
            if (player.getGameMode() != GameMode.SURVIVAL) {
                player.setGameMode(GameMode.SURVIVAL);
                teleportPlayerToSpawn(player, player.getUniqueId());
            }
            lobbyManager.giveDuelOverItems(player);
        });
        sequenceManager.playDamageDisabled(Sequences.duelOver(roundWinner), this::finishDuel);
    }

    private void finishDuel() {
        Location lobby = determineFinalSpawn();
        getOnlinePlayers().forEach(player -> {
            if (lobby != null) player.teleport(lobby);
            preparePlayerForGameEnd(player);
        });
        cleanupArena();
        cleanupPlayers();
        releaseGamemode();
    }

    /**
     * Stops whatever the duelists' items still have running. The item managers can only be
     * cleared for every game at once, so that's left for when no other game is on.
     */
    private void cleanupDuelItems() {
        if (gameManager.getActiveSessions().size() == 1) {
            cleanupManagers();
        } else {
            teamOutlineManager.clearOutlines(this);
            roundManager.cleanup();
        }
        for (Player player : getOnlinePlayers()) {
            customItemManager.getHandler(InvisCloakHandler.class).clearInvisCloakOnDeath(player);
            customItemManager.getHandler(RespawnAnchorHandler.class).forget(player.getUniqueId());
            customArmorManager.getHandler(GuardianVestHandler.class).forget(player.getUniqueId());
            mythicItemManager.cleanupOnQuit(player);
            roundManager.resetCooldowns(player);
        }
    }

    /**
     * A duel only counts as a duel won or lost, for everyone who started it: its kills, deaths
     * and coins aren't added to anyone's stats.
     */
    private void recordDuelStats() {
        if (roundWinner == 0) return;
        ((DuelGamemode) gamemode).getFighters().forEach((uuid, team) -> {
            PlayerData duel = new PlayerData(uuid);
            if (team == roundWinner) duel.incDuelWins();
            else duel.incDuelLosses();
            playerDataManager.addMatchStats(duel);
        });
    }

    /**
     * Round 1's starting kit, then the gamemode's guide book (the kit clears the inventory). Right
     * after the round-start sequence - except in Protect the President, where the presidents'
     * buff selection comes first and the gamemode calls this once it's over.
     */
    public void giveStartingKits() {
        players.keySet().forEach(this::applyKit);
        players.keySet().forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) GuideBooks.give(player, gamemode.getType());
        });
    }

    /**
     * Expose remaining time from the active RoundManager for scoreboard {time} placeholder.
     */
    public int getTimeRemaining() {
        return roundManager.getTimeRemaining();
    }

    /**
     * Whether the PTP presidents are picking their buffs this buy phase.
     */
    public boolean isBuffSelectionPhase() {
        return roundManager != null && roundManager.isBuffSelectionPhase();
    }

    /**
     * Whether the buy phase proper is on - see {@link RoundManager#isShoppingRunning}.
     */
    public boolean isShoppingRunning() {
        return roundManager != null && roundManager.isShoppingRunning();
    }

    /**
     * Plays the "ROUND N / Fight!" title and goat horn - see {@link RoundManager#playCombatStart}.
     */
    public void playCombatStart() {
        if (roundManager != null) roundManager.playCombatStart();
    }

    public void startCombatPhase() {
        stateMachine.transitionTo(GameState.COMBAT);

        //if (cashQuakeManager != null) cashQuakeManager.startEventScheduler();

        if (gamemode != null) {
            gamemode.onCombatPhaseStart();
        }

        // Prepare all players for combat - a kit duel's already stand at their spawns
        if (!isDuel() || duelMode.hasShop()) preparePlayers();
        if (isDuel() && duelMode.hasShop()) roundManager.playCombatStart();
    }

    /**
     * Prepare all players for combat phase (teleport, effects)
     */
    private void preparePlayers() {
        players.keySet().forEach(uuid -> {
            CashClashPlayer ccp = players.get(uuid);
            Player p = ccp.getPlayer();
            if (!isPlayerOnline(p)) return;

            teleportPlayerToSpawn(p, uuid);
        });
    }

    /**
     * Check if player is online
     */
    private boolean isPlayerOnline(Player player) {
        return player != null && player.isOnline();
    }

    /**
     * Teleport player to their team spawn
     */
    private void teleportPlayerToSpawn(Player player, UUID uuid) {
        Location spawn = getSpawnForPlayer(uuid);
        if (spawn != null) player.teleport(spawn);
    }

    private void applyKit(UUID uuid) {
        CashClashPlayer ccp = players.get(uuid);
        Player p = Bukkit.getPlayer(uuid);
        if (p == null || !p.isOnline() || ccp == null) return;

        Kit kitToApply = determineKitForRound(ccp);
        applyKitToPlayer(p, ccp, kitToApply);
    }

    /**
     * Determine which kit to apply based on round
     */
    private Kit determineKitForRound(CashClashPlayer ccp) {
        if (currentRound == 1) {
            return selectAndAssignRandomKit(ccp);
        } else {
            return getOrFallbackKit(ccp);
        }
    }

    /**
     * Select a random kit and assign it to player
     */
    private Kit selectAndAssignRandomKit(CashClashPlayer ccp) {
        Kit kitToApply = getRandomKit();
        ccp.setCurrentKit(kitToApply);
        return kitToApply;
    }

    /**
     * Get player's current kit or fallback to random
     */
    private Kit getOrFallbackKit(CashClashPlayer ccp) {
        Kit kitToApply = ccp.getCurrentKit();
        if (kitToApply == null) {
            kitToApply = getRandomKit();
            ccp.setCurrentKit(kitToApply);
        }
        return kitToApply;
    }

    /**
     * Apply kit to player with layout or default
     */
    private void applyKitToPlayer(Player p, CashClashPlayer ccp, Kit kitToApply) {
        if (currentRound == 1) {
            applyKitWithLayout(p, ccp.getUuid(), kitToApply);
        } else {
            KitService.apply(kitToApply, p, currentRound);
        }
    }

    /**
     * Apply kit with layout if available
     */
    private void applyKitWithLayout(Player p, UUID uuid, Kit kit) {
        PlayerData playerData = playerDataManager.getData(uuid);
        if (playerData.hasKitLayout(kit.name())) {
            Map<Integer, String> layout = playerData.getKitLayout(kit.name());
            KitService.applyWithLayout(kit, p, layout, currentRound);
        } else {
            KitService.apply(kit, p, currentRound);
        }
    }

    /**
     * Get a spawn location for a player (based on their team and available template spawns), adjusted for the session world.
     */
    public Location getSpawnForPlayer(UUID playerUuid) {
        Team team = teamRed.hasPlayer(playerUuid) ? teamRed : (teamBlue.hasPlayer(playerUuid) ? teamBlue : null);
        if (team == null) return null;

        Location override = gamemode != null ? gamemode.getSpawnOverride(playerUuid) : null;
        if (override != null) return override;

        Arena arena = arenaManager.getArena(arenaNumber);
        if (arena == null) return null;

        TemplateWorld tpl = arenaManager.getTemplate(arena.getTemplateId());
        if (tpl == null) return gameWorld != null ? gameWorld.getSpawnLocation() : null;

        int idx = (int) (new Random().nextDouble() * 3);

        Location templateLoc = team == teamRed ? tpl.getTeamRedSpawn(idx) : tpl.getTeamBlueSpawn(idx);
        if (templateLoc == null) return gameWorld != null ? gameWorld.getSpawnLocation() : null;

        return LocationUtils.copyToWorld(templateLoc, gameWorld);
    }

    public void nextRound() {
        sequenceManager.cleanup(); // This make sure admin force is safe to use

        if (!hasRoundsLeft()) {
            end();
            return;
        }
        currentRound++;

        selectLegForRoundTwo();
        initializeRoundData();
        resetRoundState();
        transitionToShoppingPhase();
    }

    /**
     * Select legendaries for round 2
     */
    private void selectLegForRoundTwo() {
        if (currentRound == 2) {
            mythicItemManager.selectLegendariesForSession(this);
        }
    }

    /**
     * Initialize round data
     */
    private void initializeRoundData() {
        previousRoundData = currentRoundData;
        roundWinner = SummaryUtils.NO_RESULT;
        currentRoundData = new RoundData(players.keySet());
        playedRounds.add(currentRoundData);
        players.values().forEach(p -> p.initializeRound(currentRound));
    }

    /**
     * Reset all round state
     */
    private void resetRoundState() {
        customArmorManager.resetRoundTracking();
        BlockListener.cleanupRound(sessionId);
        restoreRespawningWater();
    }

    /**
     * Puts back every respawning water source (see {@code /cc template set <id> respawning
     * water source}) drained during the last round, as a source vanilla water flows from.
     */
    private void restoreRespawningWater() {
        TemplateWorld template = getArenaTemplate();
        if (template == null || gameWorld == null) return;
        for (BlockVector pos : template.getRespawningWater()) {
            Block block = gameWorld.getBlockAt(pos.getBlockX(), pos.getBlockY(), pos.getBlockZ());
            if (block.getType() == Material.WATER && block.getBlockData() instanceof Levelled water && water.getLevel() == 0) continue;
            block.setType(Material.WATER);
        }
    }

    /**
     * Transition to shopping phase
     */
    private void transitionToShoppingPhase() {
        stateMachine.transitionTo(GameState.SHOPPING);
        roundEnding = false;
        lateJoiners.clear();
        teamOutlineManager.clearOutlines(this);
        gamemode.onRoundEnd();

        SchedulerUtils.runTask(() -> {
            players.keySet().forEach(this::applyKit);
            healAllPlayers();
        });

        if (roundManager != null) roundManager.startShoppingPhase(currentRound);
    }

    /**
     * Throws away a session nobody ever joined: deletes its map copy and unregisters it. Used for a
     * map the queue loaded ahead of a countdown that was then cancelled.
     */
    public void discard() {
        if (getState() != GameState.WAITING || !players.isEmpty()) return;
        cleanupArena();
    }

    /**
     * Ends the match, counting it toward everyone's stats.
     */
    public void end() {
        end(true);
    }

    /**
     * @param countsForStats false for a match that was cut short (/cc stop, the server shutting
     *                       down): nothing done in it is added to anyone's stats
     */
    public void end(boolean countsForStats) {
        if (isDuel() && gamemode != null) {
            endDuel(false);
            return;
        }
        stopPause();
        if (getState() != GameState.ENDING) {
            SummaryUtils.sendRoundSummaries(this, roundWinner, true);
            if (countsForStats) recordMatchStats();
            Messages.debug(DebugCategory.GAME, "Session " + sessionId + " ended, stats " + (countsForStats ? "saved" : "thrown away"));
        }
        stateMachine.transitionTo(GameState.ENDING);

        // Clear any pending rejoins for this session
        rejoinManager.clearSessionRejoins(sessionId);

        cleanupManagers();
        if (gamemode != null) gamemode.onGameEnd();

        Team winner = calculateWinner();
        Location finalSpawn = determineFinalSpawn();

        sequenceManager.playDamageDisabled(Sequences.gameVictory(winner), () -> {
            notifyGameEnd(winner, finalSpawn);
            cleanupArena();
            cleanupPlayers();
            releaseGamemode();

            Messages.debug(DebugCategory.GAME, "Arena " + arenaNumber + " reset to WAITING state after game ended");
        });
    }

    /**
     * Clean up all game managers
     */
    private void cleanupManagers() {
        teamOutlineManager.clearOutlines(this);
        if (roundManager != null) roundManager.cleanup();
        if (bonusManager != null) bonusManager.cleanup();
        customArmorManager.cleanup();
        customItemManager.cleanup();
        mythicItemManager.cleanup();
        weaponItemManager.cleanup();
    }

    /**
     * Release the gamemode instance (and its scheduled tasks via {@code Gamemode#cleanup}).
     * Deferred until after the victory sequence completes since ScoreboardProvider still
     * reads {@link #getGamemode()} for players lingering through it.
     */
    private void releaseGamemode() {
        if (gamemode != null) {
            gamemodeManager.removeGamemode(sessionId);
            gamemode = null;
        }
    }

    /**
     * Clean up all players and teams
     */
    private void cleanupPlayers() {
        List<UUID> uuids = new ArrayList<>(players.keySet());

        for (UUID u : uuids) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && p.isOnline()) {
                clearPlayerKit(p);
                lobbyManager.giveLobbyItems(p);
            }
        }

        removeAllPlayersFromTeams();

        // Only now (after team/players membership is actually cleared) is a returning player's
        // tab list / scoreboard eligible to resolve back to the lobby - resolving it any earlier
        // would still detect this now-ending session and rebuild a game-context board instead.
        for (UUID u : uuids) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && p.isOnline()) {
                gameManager.removePlayerFromSession(p);
                scoreboardManager.setScoreboard(p);
                tabListManager.setPlayerToLobby(p);
            }
        }
        SchedulerUtils.runTaskLater(() -> resetFormerPlayers(uuids), 1L);
    }

    /**
     * Once the game has fully gone - the end teleport and the world copy's removal both move
     * players about while this game still counts them - everyone who was in it is put back to
     * the hub's look once more: no [R]/[B] or team colour in the tab list or over their head, and
     * no team or game chat channel left pointing at teammates who aren't theirs any more.
     */
    private void resetFormerPlayers(List<UUID> uuids) {
        ChatManager chatManager = CashClashPlugin.getInstance().getChatManager();
        for (UUID u : uuids) {
            Player p = Bukkit.getPlayer(u);
            if (p == null || !p.isOnline() || gameManager.getPlayerSession(p) != null) continue;

            tabListManager.setPlayerToLobby(p);
            ChatChannel channel = chatManager.getPlayerChannel(p);
            if (channel == ChatChannel.TEAM || channel == ChatChannel.GAME) chatManager.setPlayerChannel(p, ChatChannel.GLOBAL);
        }
    }

    /**
     * What a player has done in this match: kills, deaths, coins earned. It only reaches their
     * own stats once the match is played out ({@link #end(boolean)}).
     */
    public PlayerData getMatchStats(UUID uuid) {
        return matchStats.computeIfAbsent(uuid, PlayerData::new);
    }

    /**
     * Adds the match to everyone's stats, those who left included, with a win for the winning
     * team and a loss for the losing one.
     */
    private void recordMatchStats() {
        Team winner = calculateWinner();
        winner.getPlayers().forEach(u -> getMatchStats(u).incWins());
        getOpposingTeam(winner).getPlayers().forEach(u -> getMatchStats(u).incLosses());
        matchStats.values().forEach(playerDataManager::addMatchStats);
    }

    /**
     * Remove all players from teams
     */
    private void removeAllPlayersFromTeams() {
        new ArrayList<>(teamRed.getPlayers()).forEach(teamRed::removePlayer);
        new ArrayList<>(teamBlue.getPlayers()).forEach(teamBlue::removePlayer);
        players.clear();
    }

    /**
     * Clean up arena and shops
     */
    private void cleanupArena() {
        BlockListener.cleanupSession(sessionId);
        CashClashPlugin.getInstance().getSpectatorManager().stopAll(this);
        scoreboardManager.removeBoard(sessionId);

        if (gameWorld != null) {
            Arena arena = arenaManager.getArena(arenaNumber);
            if (arena != null) {
                shopManager.removeShopsForSession(this);
                arena.deleteWorldCopy(gameWorld);
            }
        }

        arenaManager.setArenaPlayerCount(arenaNumber, 0);

        gameManager.removeSession(sessionId);
    }

    /**
     * Remove items and potion effects granted by kits from the player.
     */
    private void clearPlayerKit(Player player) {
        try {
            if (player == null) return;

            // Clear inventory and armor
            KitService.remove(null, player);
            player.getInventory().setItemInOffHand(null);

            CashClashPlayer ccp = getCashClashPlayer(player.getUniqueId());
            if (ccp != null) {
                ccp.resetHealthModifier();
            }
            CashClashPlayer.clearPluginEffects(player);
            CashClashPlayer.setHealth(player, 20.0);

        } catch (Exception t) {
            Messages.debug(DebugCategory.GAME, "Failed to clear kit for player " + player.getName() + ": " + t.getMessage());
        }
    }

    private Team calculateWinner() {
        return getRoundWins(1) > getRoundWins(2) ? teamRed : teamBlue;
    }

    public long getTeamRedCoins() {
        return teamRed.getPlayers().stream().mapToLong(p -> players.get(p).getCoins()).sum();
    }

    public long getTeamBlueCoins() {
        return teamBlue.getPlayers().stream().mapToLong(p -> players.get(p).getCoins()).sum();
    }

    public void addPlayer(Player player, int teamNumber) {
        // Clear lobby items when joining a game
        lobbyManager.clearLobbyItems(player);
        CashClashPlayer.clearAllEffects(player);

        CashClashPlayer ccPlayer = new CashClashPlayer(player);
        players.put(player.getUniqueId(), ccPlayer);

        if (teamNumber == 1) teamRed.addPlayer(player.getUniqueId());
        else teamBlue.addPlayer(player.getUniqueId());
        arenaManager.incrementPlayerCount(arenaNumber);
    }

    public void removePlayer(Player player) {
        if (player == null) return;

        // Clean up kit items and effects before removing player from session
        clearPlayerKit(player);

        // Notify gamemode about player removal for any special cleanup (e.g., banners in CTF)
        if (gamemode != null) {
            gamemode.onPlayerRemove(player);
        }

        players.remove(player.getUniqueId());
        teamRed.removePlayer(player.getUniqueId());
        teamBlue.removePlayer(player.getUniqueId());
        teamOutlineManager.forgetPlayer(player.getUniqueId());
        arenaManager.decrementPlayerCount(arenaNumber);
    }

    public Team getPlayerTeam(Player player) {
        UUID uuid = player.getUniqueId();
        if (teamRed.hasPlayer(uuid)) return teamRed;
        if (teamBlue.hasPlayer(uuid)) return teamBlue;
        return null;
    }

    public Team getPlayerTeam(UUID uuid) {
        if (teamRed.hasPlayer(uuid)) return teamRed;
        if (teamBlue.hasPlayer(uuid)) return teamBlue;
        return null;
    }

    public Team getOpposingTeam(Team team) {
        return team == teamRed ? teamBlue : teamRed;
    }

    private Kit getRandomKit() {
        Kit[] kits = Kit.values();
        return kits[(int) (Math.random() * kits.length)];
    }

    private Location determineFinalSpawn() {
        Location spawnLoc = arenaManager.getServerLobbySpawn();
        if (spawnLoc != null) return spawnLoc;
        World mainWorld = Bukkit.getWorlds().getFirst();
        return mainWorld != null ? mainWorld.getSpawnLocation() : null;
    }

    private void notifyGameEnd(Team winner, Location finalSpawn) {
        Team loser = (winner == teamRed) ? teamBlue : teamRed;
        String winnerList = formatPlayerList(winner);
        String loserList = formatPlayerList(loser);

        players.keySet().forEach(uuid -> sendGameEndMessages(uuid, winner, winnerList, loserList, finalSpawn));
    }

    /**
     * Format a player list for display
     */
    private String formatPlayerList(Team team) {
        return team.getPlayers().stream()
                .map(uuid -> {
                    Player p = Bukkit.getPlayer(uuid);
                    return p != null ? p.getName() : uuid.toString();
                })
                .reduce((a, b) -> a + ", " + b).orElse("");
    }

    /**
     * Send game end messages to a player
     */
    private void sendGameEndMessages(UUID uuid, Team winner, String winnerList, String loserList, Location finalSpawn) {
        Player player = Bukkit.getPlayer(uuid);
        if (!isPlayerOnline(player)) return;

        if (finalSpawn != null) player.teleport(finalSpawn);

        preparePlayerForGameEnd(player);

        boolean isWinner = winner.getPlayers().contains(uuid);
        Messages.send(player, isWinner ? "round.game-end-win" : "round.game-end-lose");
        Messages.send(player, "round.game-end-winners",
                "team_color", winner.getColoredName());
        Messages.send(player, "round.game-end-winner-list",
                "players", winnerList);
        Messages.send(player, "round.game-end-loser-list",
                "players", loserList);
        Messages.send(player, "round.game-end-thanks");
    }

    /**
     * Prepare player for game end (heal, food, etc.)
     */
    private void preparePlayerForGameEnd(Player player) {
        player.setGameMode(GameMode.SURVIVAL);
        getCashClashPlayer(player.getUniqueId()).resetHealthModifier();
        player.setFoodLevel(20);
        player.closeInventory();
    }

    public void healAllPlayers() {
        for (UUID uuid : players.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                CashClashPlayer.healToFull(player);
                player.setFoodLevel(20);
            }
        }
    }

    // ==================== REJOIN SYSTEM ====================

    /**
     * Mark a player as disconnected but keep their data for potential rejoin.
     * This is called when a player disconnects during an active game.
     *
     * @param player The player who disconnected
     */
    public void markPlayerDisconnected(Player player) {
        UUID uuid = player.getUniqueId();
        CashClashPlayer ccp = players.get(uuid);
        if (ccp == null) return;

        Messages.debug(DebugCategory.PLAYER, "Marking player " + player.getName() + " as disconnected in session " + sessionId);

        // Don't remove from teams - just mark for potential rejoin
        // The RejoinManager will handle the timeout and removal if they don't return

        // Gamemode-specific state tied to being physically present (e.g. CTF: drop a carried
        // flag where they stood) can't wait for a rejoin that may never come.
        if (gamemode != null) {
            gamemode.onPlayerRemove(player);
        }
    }

    /**
     * Handle a player's rejoin timeout expiring.
     * Called by RejoinManager when a player doesn't rejoin in time.
     *
     * @param playerUuid The UUID of the player who didn't rejoin
     */
    public void handleRejoinTimeout(UUID playerUuid) {
        CashClashPlayer ccp = players.remove(playerUuid);
        if (ccp != null) {
            teamRed.removePlayer(playerUuid);
            teamBlue.removePlayer(playerUuid);
            arenaManager.decrementPlayerCount(arenaNumber);
            Messages.debug(DebugCategory.PLAYER, "Player " + playerUuid + " removed due to rejoin timeout");
        }

        // Check if we need to end the game due to not enough players
        checkForceEndGame();
    }

    /**
     * Rejoin a player to the session, restoring their data.
     *
     * @param player The player rejoining
     * @param data   The rejoin data containing their saved state
     * @return true if rejoin was successful
     */
    /**
     * {@code /cc forcejoin}: puts a player into this running game on a team, in their team's
     * shopping area, with round 1's loot and the standard share of every pool paid so far
     * ({@link EconomyManager#averagePoolMoney}). Joining during combat, they stay in the shopping
     * area until they click the ready sign ({@link #sendLateJoinerToCombat}).
     *
     * @return false if the game isn't running
     */
    public boolean forceJoin(Player player, int teamNumber) {
        GameState state = getState();
        if (state == GameState.WAITING || state == GameState.ENDING) return false;

        UUID uuid = player.getUniqueId();
        player.setGameMode(GameMode.SURVIVAL);
        player.getInventory().clear();
        addPlayer(player, teamNumber);
        gameManager.addPlayerToSession(player, this);

        CashClashPlayer ccp = players.get(uuid);
        ccp.initializeRound(currentRound);
        ccp.applyHealth();
        ccp.healToFull();
        player.setFoodLevel(20);
        ccp.setCoins(EconomyManager.averagePoolMoney(this));

        Kit kit = selectAndAssignRandomKit(ccp);
        PlayerData playerData = playerDataManager.getData(uuid);
        if (playerData.hasKitLayout(kit.name())) {
            KitService.applyWithLayout(kit, player, playerData.getKitLayout(kit.name()), 1);
        } else {
            KitService.apply(kit, player, 1);
        }
        GuideBooks.give(player, gamemode.getType());

        if (roundManager != null) roundManager.teleportToBuyPhase(player);
        if (state == GameState.COMBAT) lateJoiners.add(uuid);

        scoreboardManager.setScoreboard(player);
        tabListManager.setPlayerToSession(player, this);
        return true;
    }

    /**
     * {@code /cc swap}: moves a player to the other team with all their gear, to that team's
     * shopping area in the buy phase or its spawn in combat. The gamemode lets go of them first
     * (a carried flag drops, a president hands over).
     *
     * Players on opposite teams trade places; players on the same team both move.
     *
     * @return false (and nobody moves) if one isn't on a team here or a team would go over 4
     */
    public boolean swapTeams(List<Player> swapped) {
        Map<Player, Team> targets = new LinkedHashMap<>();
        for (Player player : swapped) {
            Team from = getPlayerTeam(player.getUniqueId());
            if (from == null) return false;
            targets.put(player, getOpposingTeam(from));
        }
        for (Team team : List.of(teamRed, teamBlue)) {
            long in = targets.values().stream().filter(t -> t == team).count();
            long out = targets.values().stream().filter(t -> t != team).count();
            if (team.getSize() - out + in > 4) return false;
        }

        targets.forEach((player, to) -> {
            if (gamemode != null) gamemode.onPlayerSwapTeam(player);
            getOpposingTeam(to).removePlayer(player.getUniqueId());
        });
        targets.forEach((player, to) -> {
            to.addPlayer(player.getUniqueId());
            Messages.debug(player, DebugCategory.GAME, player.getName() + " swapped to Team " + to.getTeamNumber());

            if (getState() == GameState.SHOPPING && roundManager != null) {
                roundManager.teleportToBuyPhase(player);
            } else if (player.getGameMode() != GameMode.SPECTATOR) {
                Location spawn = getSpawnForPlayer(player.getUniqueId());
                if (spawn != null) player.teleport(spawn);
            }
            scoreboardManager.setScoreboard(player);
            Messages.send(player, "swap.you-were-swapped", "team", to.getColoredName());
        });

        for (UUID id : getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) tabListManager.setPlayerToSession(p, this);
        }
        if (getState() == GameState.COMBAT) {
            teamOutlineManager.clearOutlines(this);
            teamOutlineManager.showOutlines(this);
        }
        return true;
    }

    /**
     * Whether a force-joined player is still waiting in the shopping area to be sent into combat.
     */
    public boolean isLateJoiner(UUID uuid) {
        return lateJoiners.contains(uuid);
    }

    /**
     * A force-joined player clicking the ready sign during combat: off to their team's spawn,
     * as if they'd just respawned.
     */
    public void sendLateJoinerToCombat(Player player) {
        if (!lateJoiners.remove(player.getUniqueId())) return;

        Location spawn = getSpawnForPlayer(player.getUniqueId());
        if (spawn != null) player.teleport(spawn);
        CashClashPlayer ccp = players.get(player.getUniqueId());
        if (ccp != null) ccp.setRespawnProtection(configManager.getRespawnProtection() * 1000L);
        Messages.send(player, "forcejoin.entered-combat");
        Bukkit.getPluginManager().callEvent(new PlayerBackToGameEvent(player));
    }

    public boolean rejoinPlayer(Player player, RejoinData data) {
        UUID uuid = player.getUniqueId();

        // The CashClashPlayer kept around across the disconnect (markPlayerDisconnected
        // deliberately leaves it in `players` so lives/coins survive until the rejoin timeout)
        // still wraps the OLD, now-offline Player object - its `player` field is final, so every
        // instance method that checks isOnline() (heal, setHealth, ...) silently no-ops against
        // it forever. A fresh wrapper around the actual reconnected Player is required; all the
        // data that matters is restored from RejoinData immediately below regardless.
        boolean wasOnTeam = teamRed.hasPlayer(uuid) || teamBlue.hasPlayer(uuid);
        CashClashPlayer existingCcp = new CashClashPlayer(player);
        players.put(uuid, existingCcp);

        if (!wasOnTeam) {
            if (data.teamNumber() == 1) {
                teamRed.addPlayer(uuid);
            } else {
                teamBlue.addPlayer(uuid);
            }
            arenaManager.incrementPlayerCount(arenaNumber);
        }

        // Restore player state from rejoin data
        rejoinManager.restorePlayerState(player, existingCcp, data);
        EconomyManager.payMissedShares(this, player, data.missedShares());

        if (!respawnManager.resumeAfterRejoin(player, this, data, existingCcp)) {
            if (getState() == GameState.SHOPPING && roundManager != null) {
                roundManager.teleportToBuyPhase(player);
            } else {
                Location spawn = getSpawnForPlayer(uuid);
                if (spawn != null) {
                    player.teleport(spawn);
                } else if (gameWorld != null) {
                    player.teleport(gameWorld.getSpawnLocation());
                }
            }
            existingCcp.setRespawnProtection(configManager.getRespawnProtection() * 1000L);
        }

        // Set up scoreboard
        scoreboardManager.setScoreboard(player);
        tabListManager.setPlayerToSession(player, this);

        Messages.send(player, "round.rejoin-success");
        Messages.send(player, "round.rejoin-status",
                "round", String.valueOf(currentRound),
                "lives", String.valueOf(existingCcp.getLives()));

        // PlayerBackToGameEvent fires from the caller once GameManager's mapping is restored.
        return true;
    }

    /**
     * Check if the game should be force-ended due to not enough players.
     */
    private void checkForceEndGame() {
        // If both teams have no players, end the game
        if (teamRed.getPlayers().isEmpty() && teamBlue.getPlayers().isEmpty()) {
            Messages.debug(DebugCategory.GAME, "Force ending game - no players remain");
            end();
            return;
        }

        // If one team has no players and the game is active
        GameState currentState = getState();
        if (currentState != GameState.WAITING && currentState != GameState.ENDING) {
            if (teamRed.getPlayers().isEmpty() || teamBlue.getPlayers().isEmpty()) {
                Messages.broadcast(players.keySet(), "round.game-force-end");
                end();
            }
        }
    }
}
