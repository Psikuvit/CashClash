package me.psikuvit.cashClash.gamemode.impl;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.SuddenDeathManager;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.PresidentialBuff;
import me.psikuvit.cashClash.util.enums.RewardType;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.MoneyBonusMeter;
import me.psikuvit.cashClash.util.game.ptp.PTPBuffies;
import me.psikuvit.cashClash.util.game.ptp.PTPFinalStandUtils;
import me.psikuvit.cashClash.util.game.ptp.PTPInventoryUtils;
import me.psikuvit.cashClash.util.game.ptp.PresidentialEffectsUtils;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Protect the President Gamemode
 * Goal: Best of 7 series - first to 2 assassinations wins each round
 */
public class ProtectThePresidentGamemode extends Gamemode {

    private final int SELECTION_TIME;
    private final int KILL_BONUS_THRESHOLD;
    private final long KILL_BONUS_AMOUNT;
    private final int WIN_CONDITION;

    private final Map<TeamColor, President> presidents;
    private final MoneyBonusMeter<TeamColor> teamKillCount;
    private final Map<TeamColor, Integer> suddenDeathPresidentKills;
    private final Map<UUID, List<PresidentialBuff>> selectedBuffs;
    private final Map<TeamColor, BukkitTask> glowingTasks;
    // A president who left mid-combat -> the timer for their second death
    private final Map<UUID, BukkitTask> presidentLeftTimers;
    // Each team's latest president and how many rounds running they've been it
    private final Map<TeamColor, UUID> lastPresidents;
    private final Map<TeamColor, Integer> presidentRuns;
    private final Map<TeamColor, UUID> awayPresidents;

    private final SuddenDeathManager suddenDeathManager;
    private final FinalStandManager finalStandManager;
    private final PTPBuffies buffies;
    private boolean selectionPhaseActive;
    private boolean presidentRevealed;
    private boolean buffSelectionFinalized;
    private BukkitTask selectionTask;
    private int selectionTimeRemaining;
    private int suddenDeathWinningTeam;
    private PTPFinalStandUtils.BorderSnapshot preFinalStandBorderSnapshot;
    // Track the most recent team that received an extra-heart bonus and when it was awarded
    private int recentHeartBonusTeam;
    private long recentHeartBonusAwardMs;

    public ProtectThePresidentGamemode(GameSession session) {
        super(session, GamemodeType.PROTECT_THE_PRESIDENT);

        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        this.SELECTION_TIME = cfg.getPTPSelectionTimeSeconds();
        this.KILL_BONUS_THRESHOLD = cfg.getPTPKillBonusThreshold();
        this.KILL_BONUS_AMOUNT = cfg.getPTPKillBonusAmount();
        this.WIN_CONDITION = cfg.getPTPCapturesToWin();

        this.presidents = new EnumMap<>(TeamColor.class);
        this.teamKillCount = new MoneyBonusMeter<>(session, KILL_BONUS_THRESHOLD, this::presidentsInCombat, this::paysHeartBonuses);
        this.suddenDeathPresidentKills = new EnumMap<>(TeamColor.class);
        this.selectedBuffs = new HashMap<>();
        this.glowingTasks = new EnumMap<>(TeamColor.class);
        this.presidentLeftTimers = new HashMap<>();
        this.lastPresidents = new EnumMap<>(TeamColor.class);
        this.presidentRuns = new EnumMap<>(TeamColor.class);
        this.awayPresidents = new EnumMap<>(TeamColor.class);
        this.suddenDeathManager = new SuddenDeathManager(session, this);
        this.finalStandManager = new FinalStandManager(session, this);
        this.buffies = new PTPBuffies(session, this);
        this.selectionPhaseActive = false;
        this.buffSelectionFinalized = false;
        this.selectionTask = null;
        this.selectionTimeRemaining = SELECTION_TIME;
        this.suddenDeathWinningTeam = 0;
        this.preFinalStandBorderSnapshot = null;
        this.recentHeartBonusTeam = 0;
        this.recentHeartBonusAwardMs = 0L;

        suddenDeathPresidentKills.put(TeamColor.RED, 0);
        suddenDeathPresidentKills.put(TeamColor.BLUE, 0);
    }

    @Override
    public void onGameStart() {
        // Select a random president for each team - the reveal itself happens via the
        // Protect the President sequence at the start of every buy phase, round 1 included.
        selectPresidents();

        Messages.broadcast(session.getPlayers(), "gamemode-ptp.game-started");
        teamKillCount.start();
    }

    /**
     * Each president during combat, with their team - who sees the kill bonus meter.
     */
    private Map<Player, TeamColor> presidentsInCombat() {
        Map<Player, TeamColor> shown = new HashMap<>();
        if (session.getState() != GameState.COMBAT) return shown;
        presidents.forEach((color, pres) -> {
            Player player = Bukkit.getPlayer(pres.uuid());
            if (player != null) shown.put(player, color);
        });
        return shown;
    }

    @Override
    public void onPlayerAssist(Player assister) {
        int team = findPresidentTeam(assister.getUniqueId());
        if (team != 0) addTeamKillCredit(team, CashClashPlugin.getInstance().getConfigManager().getPTPKillBonusAssistCredit(), assister);
    }

    @Override
    public void onCombatPhaseStart() {
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Combat phase started");
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathManager.startCycleTimer();
            // Reset sudden death kill counters for this cycle
            suddenDeathPresidentKills.put(TeamColor.RED, 0);
            suddenDeathPresidentKills.put(TeamColor.BLUE, 0);
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Sudden death cycle started - kill counters reset");
        }

        // Apply buffs to presidents now that combat has started
        for (int team = 1; team <= 2; team++) {
            President pres = presidents.get(TeamColor.fromTeamNumber(team));
            if (pres != null && pres.hasSelectedBuff()) {
                refreshPresidentEffects(pres, true);
            }
        }

        teamKillCount.reset();
        buffies.start();

        for (int team = 1; team <= 2; team++) {
            Player presPlayer = getPresidentPlayerByTeam(team);
            if (presPlayer != null) {
                schedulePresidentGlow(team, presPlayer);
            }
        }
    }

    @Override
    public void onRoundEnd() {
        // Clear all buffs and reset for next round
        clearPresidentialBuffs();
        buffies.stop();

        // Cancel all glowing tasks
        glowingTasks.values().forEach(this::cancelTask);
        glowingTasks.clear();
        presidentLeftTimers.values().forEach(this::cancelTask);
        presidentLeftTimers.clear();
        awayPresidents.clear();

        // Reset deaths for next round
        presidents.replaceAll((team, pres) -> pres.withResetDeaths());
        suddenDeathManager.resetForNewRound();
        suddenDeathWinningTeam = 0;
        resetRoundResult();
        finalStandManager.cancel();
        resetFinalStandBorder();
        // Reset recent heart bonus tracking
        recentHeartBonusTeam = 0;
        recentHeartBonusAwardMs = 0L;
    }

    /**
     * Called at the start of each round's buy phase, before the president-reveal
     * sequence plays. Selects new presidents (except round 1, already selected in
     * {@link #onGameStart()}) and resets their deaths - selection only, no UI/phase
     * start, so the sequence can reveal a name that's already settled.
     */
    public void selectPresidentsForRound() {
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Selecting presidents for round: " + session.getCurrentRound());

        selectedBuffs.clear();
        presidentRevealed = false;

        // Select new presidents for this round (except round 1, presidents already selected)
        if (session.getCurrentRound() > 1) {
            selectPresidents();
        }

        // Reset deaths for this round
        presidents.replaceAll((team, pres) -> pres.withResetDeaths());
    }

    /**
     * Starts the buff selection UI/phase, once the president-reveal sequence has
     * finished showing each team their president.
     */
    public void beginBuffSelectionPhase() {
        presidentRevealed = true;
        startPresidentSelectionPhase();
    }

    /**
     * Whether this round's presidents have been shown yet - false from their selection until the
     * reveal sequence finishes, so the scoreboard doesn't give the names away first.
     */
    public boolean isPresidentRevealed() {
        return presidentRevealed;
    }

    /**
     * Clear all presidential buffs from current presidents
     */
    private void clearPresidentialBuffs() {
        for (int team = 1; team <= 2; team++) {
            TeamColor color = TeamColor.fromTeamNumber(team);
            Player presPlayer = getPresidentPlayerByTeam(team);
            if (presPlayer != null && presPlayer.isOnline()) {
                clearPresidentEffects(presPlayer);

                // Reset health modifier through CashClashPlayer
                UUID presUuid = presPlayer.getUniqueId();
                var cashPlayer = session.getCashClashPlayer(presUuid);
                if (cashPlayer != null) {
                    cashPlayer.resetHealthModifier();
                }

                Messages.debug(DebugCategory.GAMEMODE, "[PTP] Cleared all buffs for president: " + presPlayer.getName());
            }

            // Reset buff in president record
            President pres = presidents.get(color);
            if (pres != null) {
                presidents.put(color, pres.withResetBuff());
            }
        }
    }

    @Override
    public void onPlayerDeath(Player victim, Player killer) {
        UUID victimUuid = victim.getUniqueId();
        buffies.lose(victim);

        // Check if victim is a president
        int presidentTeam = findPresidentTeam(victimUuid);

        if (presidentTeam != 0) {
            // Clear health modifier when president dies so they don't keep extra hearts on
            // respawn - value only, not a full reset: this runs mid PlayerDeathEvent, and
            // resetHealthModifier()'s healToFull() would set their HP back up while they're
            // still dying, leaving the client's own death screen stuck over an "alive" player.
            var cashPlayer = session.getCashClashPlayer(victimUuid);
            if (cashPlayer != null) {
                cashPlayer.clearHealthModifierValue();
                Messages.debug(DebugCategory.GAMEMODE, "[PTP] Cleared health modifier for deceased president: " + victim.getName());
            }

            recordPresidentDeath(presidentTeam, killer);
        } else if (killer != null) {
            // Regular player died, award killer's team if killer is a president
            int killerPresidentTeam = findPresidentTeam(killer.getUniqueId());
            if (killerPresidentTeam != 0) {
                addTeamKill(killerPresidentTeam, killer);
            }
        }
    }

    /**
     * Counts a death against a team's president: the other team scores it like an assassination,
     * and enough of them win the round.
     */
    private void recordPresidentDeath(int presidentTeam, Player killer) {
        TeamColor presidentColor = TeamColor.fromTeamNumber(presidentTeam);
        President updatedPresident = presidents.get(presidentColor).withDeath();
        presidents.put(presidentColor, updatedPresident);
        int deaths = updatedPresident.deaths();
        int killerTeam = (presidentTeam == 1) ? 2 : 1;

        Messages.debug(DebugCategory.GAMEMODE, "[PTP] President died! Team " + presidentTeam + " - Deaths: " + deaths + " | Killer team: " + killerTeam);

        if (deaths == 1) {
            String presTeamName = presidentTeam == 1 ? "Red" : "Blue";
            String colorTag = presTeamName.toLowerCase();
            Messages.broadcast(session.getPlayers(), "gamemode-ptp.president-died",
                    "color", colorTag,
                    "team_name", presTeamName,
                    "win_condition", String.valueOf(WIN_CONDITION));
        }

        if (killer != null && findPresidentTeam(killer.getUniqueId()) == killerTeam) addTeamKill(killerTeam, killer);
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathPresidentKills.merge(TeamColor.fromTeamNumber(killerTeam), 1, Integer::sum);
            checkSuddenDeathCycleTie();
        }
        if (finalStandManager.isActive() || (!suddenDeathManager.isInSuddenDeath() && deaths >= WIN_CONDITION)) {
            recordRoundWin(killerTeam);
        }
    }

    /**
     * A president who disconnects or leaves during combat takes a death for it, and a second one
     * if they still aren't back after {@code president-left-second-death-seconds}. Coming back in
     * time costs nothing more.
     */
    @Override
    public void onPlayerRemove(Player player) {
        UUID uuid = player.getUniqueId();
        buffies.lose(player);
        int presidentTeam = findPresidentTeam(uuid);
        if (presidentTeam == 0 || session.getState() != GameState.COMBAT || session.isRoundEnding()) return;

        cancelTask(presidentLeftTimers.remove(uuid));
        broadcastPresidentLeft("gamemode-ptp.president-left", presidentTeam);
        recordPresidentDeath(presidentTeam, null);

        int round = session.getCurrentRound();
        int seconds = CashClashPlugin.getInstance().getConfigManager().getPTPPresidentLeftSecondDeathSeconds();
        presidentLeftTimers.put(uuid, session.runTaskLater(() -> {
            presidentLeftTimers.remove(uuid);
            Player back = Bukkit.getPlayer(uuid);
            boolean returned = back != null && CashClashPlugin.getInstance().getGameManager().getPlayerSession(back) == session;
            if (returned || session.getCurrentRound() != round || session.getState() != GameState.COMBAT
                    || session.isRoundEnding() || findPresidentTeam(uuid) != presidentTeam) return;

            broadcastPresidentLeft("gamemode-ptp.president-left-timeout", presidentTeam);
            recordPresidentDeath(presidentTeam, null);
        }, seconds * 20L));
    }

    /**
     * A president swapped to the other team hands the job to a random teammate, who keeps the
     * president's deaths and buffs this round.
     */
    @Override
    public void onPlayerSwapTeam(Player player) {
        UUID uuid = player.getUniqueId();
        int team = findPresidentTeam(uuid);
        if (team == 0) return;

        TeamColor color = TeamColor.fromTeamNumber(team);
        cancelTask(glowingTasks.remove(color));
        cancelTask(presidentLeftTimers.remove(uuid));
        clearPresidentEffects(player);
        PresidentialEffectsUtils.removeGlowEffect(player);

        Team teamObj = team == 1 ? session.getTeamRed() : session.getTeamBlue();
        Set<UUID> others = new HashSet<>(teamObj.getPlayers());
        others.remove(uuid);
        others.removeIf(id -> Bukkit.getPlayer(id) == null);
        UUID chosen = randomPlayer(others);
        Player newPresident = chosen != null ? Bukkit.getPlayer(chosen) : null;
        if (newPresident == null) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Swapped president " + player.getName() + " had no teammate to take over");
            return;
        }

        movePresidency(color, uuid, newPresident);

        Messages.debug(DebugCategory.GAMEMODE, "[PTP] " + player.getName() + " swapped teams - " + newPresident.getName() + " is Team " + team + "'s president now");
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.president-swapped",
                "color", team == 1 ? "red" : "blue", "player", newPresident.getName());
        if (session.getState() == GameState.COMBAT && !selectionPhaseActive) {
            refreshPresidentEffects(presidents.get(color), true);
            schedulePresidentGlow(team, newPresident);
        }
    }

    /**
     * A president leaving in the buy phase (buff selection included) hands the job, with their
     * buff, to a random teammate until they're back ({@link #giveBackPresidency}). Runs before
     * their rejoin data is saved, so a stashed inventory is put back first.
     */
    public void handOffOnLeave(Player player) {
        UUID uuid = player.getUniqueId();
        int team = findPresidentTeam(uuid);
        if (team == 0 || session.getState() != GameState.SHOPPING) return;
        if (selectionPhaseActive) PTPInventoryUtils.restoreInventory(player);

        Team teamObj = team == 1 ? session.getTeamRed() : session.getTeamBlue();
        Set<UUID> others = new HashSet<>(teamObj.getPlayers());
        others.remove(uuid);
        others.removeIf(id -> Bukkit.getPlayer(id) == null);
        UUID chosen = randomPlayer(others);
        Player standIn = chosen != null ? Bukkit.getPlayer(chosen) : null;
        if (standIn == null) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] President " + player.getName() + " left in the buy phase with no teammate to stand in");
            return;
        }

        TeamColor color = TeamColor.fromTeamNumber(team);
        movePresidency(color, uuid, standIn);
        awayPresidents.put(color, uuid);
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] President " + player.getName() + " left in the buy phase - " + standIn.getName() + " stands in");
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.president-swapped",
                "color", team == 1 ? "red" : "blue", "player", standIn.getName());
    }

    /**
     * A president who left in the buy phase and is back this round takes the job and buff back
     * from whoever stood in.
     */
    private void giveBackPresidency(Player player) {
        UUID uuid = player.getUniqueId();
        for (TeamColor color : TeamColor.values()) {
            if (!uuid.equals(awayPresidents.get(color))) continue;
            awayPresidents.remove(color);
            President pres = presidents.get(color);
            if (pres == null || session.isRoundEnding() || session.getState() == GameState.ENDING) return;

            Player standIn = Bukkit.getPlayer(pres.uuid());
            if (standIn != null) {
                cancelTask(glowingTasks.remove(color));
                clearPresidentEffects(standIn);
                PresidentialEffectsUtils.removeGlowEffect(standIn);
                if (selectionPhaseActive) PTPInventoryUtils.restoreInventory(standIn);
                CashClashPlayer standInCcp = session.getCashClashPlayer(standIn.getUniqueId());
                if (standInCcp != null && session.getState() == GameState.COMBAT && getSelectedBuffs(pres.uuid()).contains(PresidentialBuff.HP)) {
                    standInCcp.removeHealthModifierValue(CashClashPlugin.getInstance().getConfigManager().getPTPHpHealAmount());
                    standInCcp.applyHealth();
                }
            }
            movePresidency(color, pres.uuid(), player);
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] " + player.getName() + " is back - Team " + color.getTeamNumber() + "'s president again");
            Messages.broadcast(session.getPlayers(), "gamemode-ptp.president-swapped",
                    "color", color == TeamColor.RED ? "red" : "blue", "player", player.getName());
            return;
        }
    }

    /**
     * Makes {@code to} their team's president in {@code from}'s place, with the same deaths and
     * buffs; during buff selection they get the selection items.
     */
    private void movePresidency(TeamColor color, UUID from, Player to) {
        UUID toUuid = to.getUniqueId();
        presidents.computeIfPresent(color, (k, old) -> new President(toUuid, old.team(), old.deaths(), old.selectedBuff()));
        List<PresidentialBuff> buffs = selectedBuffs.remove(from);
        if (buffs != null) selectedBuffs.put(toUuid, buffs);
        lastPresidents.put(color, toUuid);
        if (selectionPhaseActive) PTPInventoryUtils.giveBuffSelectionItems(to);
    }

    private void broadcastPresidentLeft(String messageKey, int presidentTeam) {
        String teamName = presidentTeam == 1 ? "Red" : "Blue";
        Messages.broadcast(session.getPlayers(), messageKey,
                "color", teamName.toLowerCase(),
                "team_name", teamName,
                "seconds", String.valueOf(CashClashPlugin.getInstance().getConfigManager().getPTPPresidentLeftSecondDeathSeconds()));
    }

    @Override
    public void onPlayerSpawn(Player player) {
        UUID playerUuid = player.getUniqueId();
        giveBackPresidency(player);

        // Check if this player is a president
        int presidentTeam = findPresidentTeam(playerUuid);
        if (presidentTeam != 0 && session.getState() == GameState.COMBAT && !selectionPhaseActive) {
            President pres = presidents.get(TeamColor.fromTeamNumber(presidentTeam));
            refreshPresidentEffects(pres, true);
            schedulePresidentGlow(presidentTeam, player);
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Refreshed president effects on spawn: " + player.getName());
        }

        // Apply extra heart effect if in sudden death
        suddenDeathManager.onPlayerSpawn(player);
        buffies.onSpawn(player);
    }

    /**
     * Over once a president has been assassinated {@code WIN_CONDITION} times (or, in Final
     * Stand, once at all) - a draw if both went down on the same tick.
     */
    @Override
    public boolean checkGameWinner() {
        if (suddenDeathWinningTeam > 0) {
            return true;
        }
        return getRecordedRoundWinner() != 0 || isRoundDraw();
    }

    @Override
    public int getWinningTeam() {
        if (suddenDeathWinningTeam > 0) {
            return suddenDeathWinningTeam;
        }
        return getRecordedRoundWinner();
    }

    /**
     * The team that has killed the enemy president more times this round.
     */
    @Override
    public int getLeadingTeam() {
        int redKills = getPresidentDeaths(2);
        int blueKills = getPresidentDeaths(1);
        return redKills > blueKills ? 1 : blueKills > redKills ? 2 : 0;
    }

    /**
     * Buffies stop as the game ends - the victory sequence runs before {@link #cleanup}.
     */
    @Override
    public void onGameEnd() {
        buffies.stop();
    }

    public PTPBuffies getBuffies() {
        return buffies;
    }

    /**
     * Whether positive effects on this player last longer: a president who picked Potion
     * Duration, or the holder of that buffie.
     */
    public boolean hasPotionDurationBonus(UUID uuid) {
        return hasBuff(uuid, PresidentialBuff.POTION_DURATION) || buffies.has(uuid, PresidentialBuff.POTION_DURATION);
    }

    @Override
    public void cleanup() {
        buffies.stop();
        clearPresidentialBuffs();
        cancelTask(selectionTask);
        glowingTasks.values().forEach(this::cancelTask);
        glowingTasks.clear();
        presidentLeftTimers.values().forEach(this::cancelTask);
        presidentLeftTimers.clear();
        finalStandManager.cancel();
        resetFinalStandBorder();
        suddenDeathManager.cleanup();
        presidents.clear();
        teamKillCount.stop();
        // Reset recent heart bonus tracking on cleanup
        recentHeartBonusTeam = 0;
        recentHeartBonusAwardMs = 0L;
    }

    private void cancelTask(BukkitTask task) {
        if (task != null && !task.isCancelled()) {
            task.cancel();
        }
    }

    private void schedulePresidentGlow(int team, Player player) {
        TeamColor color = TeamColor.fromTeamNumber(team);
        cancelTask(glowingTasks.remove(color));

        int delaySeconds = CashClashPlugin.getInstance().getConfigManager().getPTPGlowDelaySeconds();
        BukkitTask task = session.runTaskLater(() -> {
            if (player.isOnline()) {
                PresidentialEffectsUtils.applyGlowEffect(player);
                Messages.debug(DebugCategory.GAMEMODE, "[PTP] President glowing activated after " + delaySeconds + "s delay for: " + player.getName());
            }
            glowingTasks.remove(color);
        }, Math.max(1L, delaySeconds * 20L));

        glowingTasks.put(color, task);
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Scheduled glowing for " + player.getName() + " in " + delaySeconds + "s");
    }

    @Override
    public String getRoundStartMessage() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return CashClashPlugin.getInstance().getMessagesConfig().getMessage("gamemode-ptp.round-start-message-sudden-death",
                    "president1_name", getPresidentName(1),
                    "president2_name", getPresidentName(2));
        }
        return CashClashPlugin.getInstance().getMessagesConfig().getMessage("gamemode-ptp.round-start-message",
                "president_name", getPresidentName(1));
    }

    private String getPresidentName(int team) {
        President pres = presidents.get(TeamColor.fromTeamNumber(team));
        if (pres == null) return "Unknown";
        Player presPlayer = Bukkit.getPlayer(pres.uuid());
        return presPlayer != null ? presPlayer.getName() : "Unknown";
    }

    @Override
    public String getBuyPhaseMessage() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-ptp.sudden-death-timer-start");
        }

        return CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-ptp.buy-phase-message");
    }

    @Override
    public String getObjectiveShort() {
        return "Kill the President Twice";
    }

    @Override
    public void onFinalStandActivated() {
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.final-stand-started");
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.border-closing");
        putPlayersOnLastLife();
        PTPFinalStandUtils.notifyPresidents(session, this::findPresidentTeam, this::getPresidentName);
        startFinalStandBorder();
    }

    /**
     * A cycle score of {@code WIN_CONDITION}-{@code WIN_CONDITION} (both teams assassinating the
     * enemy president the same number of times needed to win a normal round) is an immediate tie -
     * restart the cycle right away rather than waiting for its 3-minute timeout to expire.
     */
    private void checkSuddenDeathCycleTie() {
        int redKills = suddenDeathPresidentKills.getOrDefault(TeamColor.RED, 0);
        int blueKills = suddenDeathPresidentKills.getOrDefault(TeamColor.BLUE, 0);
        if (redKills >= WIN_CONDITION && blueKills >= WIN_CONDITION) {
            suddenDeathManager.restartCycle();
        }
    }

    @Override
    public void onSuddenDeathCycleEnded() {
        int team1Kills = suddenDeathPresidentKills.getOrDefault(TeamColor.RED, 0);
        int team2Kills = suddenDeathPresidentKills.getOrDefault(TeamColor.BLUE, 0);

        if (team1Kills != team2Kills) {
            suddenDeathWinningTeam = team1Kills > team2Kills ? 1 : 2;
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Sudden death cycle winner determined: Team " + suddenDeathWinningTeam + " with " + Math.max(team1Kills, team2Kills) + " president kills");
        } else {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Sudden death cycle tied " + team1Kills + "-" + team2Kills + "; restarting");
        }
    }

    @Override
    public void onSuddenDeathCycleRestart() {
        suddenDeathPresidentKills.put(TeamColor.RED, 0);
        suddenDeathPresidentKills.put(TeamColor.BLUE, 0);
        
        // Reset scoreboard indicators and show timer start
        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                CashClashPlugin.getInstance().getScoreboardManager().updatePlayerScoreboard(p);
                Messages.send(p, "gamemode-ptp.sudden-death-timer-start");
            }
        }

        // The tie/restart chat message and sound are already sent once by
        // SuddenDeathManager#broadcastCycleRestartMessage() - don't duplicate them here.
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Sudden death president kill counters reset for next cycle");
    }

    /**
     * Select random presidents for each team. {@code Stream#findAny()} on an unmodified
     * {@code Set<UUID>} isn't actually random - it consistently returns the same element for
     * the same set (backed by the set's iteration order, not a coin flip), which is why the
     * same players kept getting picked round after round. Shuffling a copy of each team's
     * roster first is what actually randomizes it.
     */
    private void selectPresidents() {
        for (TeamColor color : TeamColor.values()) {
            Team team = color == TeamColor.RED ? session.getTeamRed() : session.getTeamBlue();
            UUID chosen = choosePresident(color, team.getPlayers());
            presidents.put(color, President.create(chosen, color.getTeamNumber()));
        }
    }

    /**
     * A random player from the team, leaving out whoever has just been president
     * {@code max-terms-in-a-row} rounds running - unless they're the only one there is. Being
     * picked again extends their run; anyone else starts a new one.
     */
    private UUID choosePresident(TeamColor color, Set<UUID> players) {
        UUID last = lastPresidents.get(color);
        int run = presidentRuns.getOrDefault(color, 0);
        int maxTerms = CashClashPlugin.getInstance().getConfigManager().getPTPMaxPresidentTermsInARow();

        Set<UUID> candidates = new HashSet<>(players);
        if (last != null && run >= maxTerms && candidates.size() > 1) candidates.remove(last);

        UUID chosen = randomPlayer(candidates);
        presidentRuns.put(color, chosen != null && chosen.equals(last) ? run + 1 : 1);
        lastPresidents.put(color, chosen);
        return chosen;
    }

    private UUID randomPlayer(Set<UUID> players) {
        if (players.isEmpty()) return null;
        List<UUID> shuffled = new ArrayList<>(players);
        Collections.shuffle(shuffled);
        return shuffled.getFirst();
    }

    /**
     * Start the 15-second president buff selection phase
     */
    private void startPresidentSelectionPhase() {
        selectionPhaseActive = true;
        buffSelectionFinalized = false;
        selectionTimeRemaining = SELECTION_TIME;

        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Starting president buff selection phase (15 seconds)");

        Player presPlayer1 = getPresidentPlayerByTeam(1);
        Player presPlayer2 = getPresidentPlayerByTeam(2);

        if (presPlayer1 != null && presPlayer2 != null) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Both presidents found, giving buff selection items");
            PTPInventoryUtils.giveBuffSelectionItems(presPlayer1);
            PTPInventoryUtils.giveBuffSelectionItems(presPlayer2);
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Buff selection items given to both presidents");
        } else {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] ERROR: One or both presidents are null!");
        }

        selectionTask = SchedulerUtils.runTaskTimer(this::updateSelectionCountdown, 0, 20);
    }
    
    private void updateSelectionCountdown() {
        if (session.isPaused()) return;
        if (selectionTimeRemaining > 0) {
            if (selectionTimeRemaining <= 3) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
                Messages.broadcast(session.getPlayers(), "round.buff-selection-countdown-ptp",
                        "time_remaining", String.valueOf(selectionTimeRemaining));
            }
            selectionTimeRemaining--;
        } else if (!buffSelectionFinalized) {
            // Only execute once when timer expires
            buffSelectionFinalized = true;
            applyBuffsToPresidents();
            if (selectionTask != null) selectionTask.cancel();
        }
    }

    /**
     * Apply default random buffs to presidents who didn't select
     */
    private void applyBuffsToPresidents() {
        selectionPhaseActive = false;
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Selection phase ended - Applying buffs");

        PresidentialBuff[] buffs = PresidentialBuff.values();

        for (int team = 1; team <= 2; team++) {
            TeamColor color = TeamColor.fromTeamNumber(team);
            President pres = presidents.get(color);
            if (pres != null && getSelectedBuffs(pres.uuid()).isEmpty()) {
                List<PresidentialBuff> randomBuffs = new ArrayList<>(List.of(buffs));
                Collections.shuffle(randomBuffs);

                int randomBuffCount = suddenDeathManager.isInSuddenDeath() ? 2 : 1;
                randomBuffs = new ArrayList<>(randomBuffs.subList(0, randomBuffCount));

                President updatedPres = pres.withBuff(randomBuffs.getFirst());
                presidents.put(color, updatedPres);
                selectedBuffs.put(pres.uuid(), randomBuffs);

                Player presPlayer = getPresidentPlayerByTeam(team);
                if (presPlayer != null) {
                    String buffNames = randomBuffs.stream()
                            .map(PresidentialBuff::getName)
                            .reduce((first, second) -> first + ", " + second)
                            .orElse("None");
                    Messages.debug(DebugCategory.GAMEMODE, "[PTP] Team " + team + " - Applied random buffs: " + buffNames);
                    Messages.send(presPlayer, "gamemode-ptp.no-buff-selected", "buff_name", buffNames);
                }
            } else if (pres != null) {
                Messages.debug(DebugCategory.GAMEMODE, "[PTP] Team " + team + " - President selected buffs: " + getPresidentBuff(team));
                // Don't apply glow here - will be applied at combat start
            }
        }
        
        // Restore inventories for all presidents before combat
        for (int team = 1; team <= 2; team++) {
            Player presPlayer = getPresidentPlayerByTeam(team);
            if (presPlayer != null) {
                PTPInventoryUtils.restoreInventory(presPlayer);
                // The buy phase's refill may have run while this inventory was stashed
                if (session.getCurrentRound() > 1) KitService.restoreBuckets(presPlayer);
            }
        }
        if (session.getCurrentRound() == 1) {
            session.giveStartingKits();
        }

        // Unlock the shop for all players
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.buff-selected");
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Shop unlocked - All presidents have buffs selected");
    }

    private void refreshPresidentEffects(President pres, boolean applyBuff) {
        if (pres != null) {
            Player presPlayer = Bukkit.getPlayer(pres.uuid());
            if (presPlayer != null && presPlayer.isOnline()) {
                clearPresidentEffects(presPlayer);
                if (applyBuff) {
                    applyPresidentialBuff(presPlayer);
                }
            }
        }
    }

    private void clearPresidentEffects(Player player) {
        PresidentialEffectsUtils.clearPresidentialEffects(player);
    }

    private void addTeamKill(int team, Player killer) {
        addTeamKillCredit(team, 1.0, killer);
    }

    /**
     * Kill credit toward a team's kill bonus - a president's assist counts
     * {@code kill-bonus-assist-credit} of a kill, and credit past the bonus doesn't carry over.
     * {@code completer} (null when nobody did it, e.g. a president leaving) gets the Investor's
     * objective payout if their credit fills the bonus.
     */
    private void addTeamKillCredit(int team, double credit, Player completer) {
        if (teamKillCount.add(TeamColor.fromTeamNumber(team), credit)) {
            Team teamObj = team == 1 ? session.getTeamRed() : session.getTeamBlue();

            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Team " + team + " filled its kill bonus - Awarding bonus"
                    + (completer != null ? " (completed by " + completer.getName() + ")" : ""));
            if (completer != null && teamObj.getPlayers().contains(completer.getUniqueId())) {
                session.getRewardManager().grantKillOrObjective(completer, RewardType.OBJECTIVE_GAMEMODE_BONUS, 0);
            }
            for (UUID uuid : teamObj.getPlayers()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null) playBonusFlourish(p);
            }

            if (paysHeartBonuses()) {
                // In sudden death: award extra hearts instead of coins
                for (UUID uuid : teamObj.getPlayers()) {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null && p.isOnline()) {
                        suddenDeathManager.applyExtraHeart(p);
                        Messages.send(p, "gamemode-ptp.kill-bonus-heart");
                        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Applied extra heart bonus to: " + p.getName());
                    }
                }
                // Record which team received the recent heart bonus and timestamp (for scoreboard placeholders)
                recentHeartBonusTeam = team;
                recentHeartBonusAwardMs = System.currentTimeMillis();
            } else {
                // Normal mode: award coins split among team
                long bonusPerPlayer = KILL_BONUS_AMOUNT / 4;
                for (UUID uuid : teamObj.getPlayers()) {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null) {
                        session.getRewardManager().grant(p, RewardType.PTP_KILL_STREAK_BONUS, bonusPerPlayer,
                                "amount", String.format("%,d", bonusPerPlayer));
                    }
                }
            }
        }
    }

    /**
     * Apply the selected presidential buff to a president
     */
    private void applyPresidentialBuff(Player presPlayer) {
        if (isNotPresident(presPlayer.getUniqueId())) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Non-president tried to get buff applied");
            return;
        }

        President pres = getPresidentByUUID(presPlayer.getUniqueId());
        List<PresidentialBuff> buffs = getSelectedBuffs(presPlayer.getUniqueId());
        if (pres == null || buffs.isEmpty()) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] No buff found for president: " + presPlayer.getName());
            return;
        }

        for (PresidentialBuff buff : buffs) {
            switch (buff) {
                case OFFENSE -> PresidentialEffectsUtils.applyPotionEffect(presPlayer, PotionEffectType.STRENGTH);
                case SPEED -> PresidentialEffectsUtils.applyPotionEffect(presPlayer, PotionEffectType.SPEED);
                case HP -> PresidentialEffectsUtils.applyHpBuff(presPlayer);
                case POTION_DURATION -> Messages.debug(DebugCategory.GAMEMODE, "[PTP] Potion Duration buff active for: " + presPlayer.getName());
            }
        }
    }

    public boolean isNotPresident(UUID uuid) {
        return findPresidentTeam(uuid) == 0;
    }

    /**
     * Whether this player is a president this round and picked {@code buff}.
     */
    public boolean hasBuff(UUID uuid, PresidentialBuff buff) {
        return !isNotPresident(uuid) && getSelectedBuffs(uuid).contains(buff);
    }

    /**
     * Presidents glow in their team's colour for everyone, their own team included, so they stand
     * out from the green teammate outlines.
     */
    @Override
    public boolean keepsTeamColorOutline(UUID playerId) {
        return !isNotPresident(playerId);
    }

    /**
     * Find which team a player is president of
     * @return team number (1 or 2) or null if not a president
     */
    private int findPresidentTeam(UUID uuid) {
        for (int team = 1; team <= 2; team++) {
            President pres = presidents.get(TeamColor.fromTeamNumber(team));
            if (pres != null && pres.uuid().equals(uuid)) {
                return team;
            }
        }
        return 0;
    }

    /**
     * Get the President object by player UUID
     */
    private President getPresidentByUUID(UUID uuid) {
        int team = findPresidentTeam(uuid);
        return team == 0 ? null : presidents.get(TeamColor.fromTeamNumber(team));
    }

    /**
     * Get the online Player for a president team
     */
    private Player getPresidentPlayerByTeam(int team) {
        President pres = presidents.get(TeamColor.fromTeamNumber(team));
        return pres != null ? Bukkit.getPlayer(pres.uuid()) : null;
    }

    /**
     * Get death count for a president's team
     */
    private int getPresidentDeaths(int team) {
        President pres = presidents.get(TeamColor.fromTeamNumber(team));
        return pres != null ? pres.deaths() : 0;
    }

    /**
     * Get president UUID for a specific team
     */
    public UUID getPresident(int teamNumber) {
        President pres = presidents.get(TeamColor.fromTeamNumber(teamNumber));
        return pres != null ? pres.uuid() : null;
    }

    /**
     * Get assassination count for a specific team - the match-wide total normally, but during
     * sudden death this switches to the current cycle's count instead, since that's the number
     * actually resetting and relevant at that point. This keeps the existing
     * {@code red_assassinations}/{@code red_assassination_circles} placeholders correct during
     * sudden death without requiring a scoreboard config change (see
     * {@link #getSuddenDeathCycleKills} for a raw, always-per-cycle accessor).
     */
    public int getAssassinationCount(int teamNumber) {
        if (suddenDeathManager.isInSuddenDeath()) {
            return getSuddenDeathCycleKills(teamNumber);
        }
        return getPresidentDeaths(teamNumber);
    }

    /**
     * Get this sudden-death cycle's president-kill count for a specific team - resets to 0 on
     * every cycle restart, unlike the match-wide {@link #getPresidentDeaths}.
     */
    public int getSuddenDeathCycleKills(int teamNumber) {
        return suddenDeathPresidentKills.getOrDefault(TeamColor.fromTeamNumber(teamNumber), 0);
    }

    /**
     * Enter sudden death mode immediately, including starting its cycle timer right away -
     * used for admin-forced testing, which bypasses the normal buy-phase/combat-phase split.
     */
    public void enterSuddenDeath() {
        suddenDeathManager.enterSuddenDeath();
        suddenDeathManager.startCycleTimer();
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.sudden-death");
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.sudden-death-timer-start");
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] Entered sudden death - 3-minute sudden-death initial period started");
    }

    @Override
    public boolean forceSuddenDeathForTesting() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return false;
        }

        enterSuddenDeath();
        return true;
    }

    @Override
    public void prepareSuddenDeathRound() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return;
        }

        suddenDeathManager.enterSuddenDeath();

        Messages.broadcast(session.getPlayers(), "gamemode-ptp.sudden-death");
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.sudden-death-timer-start");
    }

    private void startFinalStandBorder() {
        preFinalStandBorderSnapshot = PTPFinalStandUtils.startFinalStandBorder(session);
    }

    private void resetFinalStandBorder() {
        PTPFinalStandUtils.resetFinalStandBorder(session, preFinalStandBorderSnapshot);
        preFinalStandBorderSnapshot = null;
    }

    /**
     * Get the buff for a president's team
     */
    public String getPresidentBuff(int teamNumber) {
        President pres = presidents.get(TeamColor.fromTeamNumber(teamNumber));
        // Hidden until the selection ends, or the scoreboard gives a pick away while the other president still chooses
        if (pres == null || selectionPhaseActive || getSelectedBuffs(pres.uuid()).isEmpty()) {
            return "None";
        }
        return getSelectedBuffs(pres.uuid()).stream()
                .map(PresidentialBuff::getName)
                .reduce((first, second) -> first + ", " + second)
                .orElse("None");
    }

    /**
     * Check if buff selection phase is active (shop should be locked)
     */
    public boolean isBuffSelectionActive() {
        return selectionPhaseActive;
    }

    /**
     * Handle buff selection from a president
     * @return true if the buff selection was successful
     */
    public boolean handlePresidentBuffSelection(Player player, int slot) {
        UUID playerUuid = player.getUniqueId();
        if (isNotPresident(playerUuid)) {
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] Non-president " + player.getName() + " tried to select buff");
            return false;
        }

        PresidentialBuff buff;
        
        switch (slot) {
            case 1 -> buff = PresidentialBuff.OFFENSE;       // Strength
            case 3 -> buff = PresidentialBuff.SPEED;
            case 5 -> buff = PresidentialBuff.POTION_DURATION;
            case 7 -> buff = PresidentialBuff.HP;            // Health
            default -> {
                Messages.debug(DebugCategory.GAMEMODE, "[PTP] Invalid slot clicked: " + slot);
                return false;
            }
        }
        
        // Find the president record for this team
        int presTeam = findPresidentTeam(playerUuid);
        if (presTeam == 0) {
            return false;
        }
        TeamColor presColor = TeamColor.fromTeamNumber(presTeam);

        President pres = presidents.get(presColor);
        if (pres == null) {
            return false;
        }
        List<PresidentialBuff> buffs = selectedBuffs.computeIfAbsent(playerUuid, uuid -> new ArrayList<>());

        // In sudden death presidents can select up to 2 buffs; otherwise only 1
        int maxBuffs = suddenDeathManager.isInSuddenDeath() ? 2 : 1;

        // Check if already selected - if so, deselect
        if (buffs.contains(buff)) {
            buffs.remove(buff);
            President updatedPres = buffs.isEmpty() ? pres.withResetBuff() : pres.withBuff(buffs.getFirst());
            presidents.put(presColor, updatedPres);
            Messages.debug(DebugCategory.GAMEMODE, "[PTP] " + player.getName() + " deselected buff: " + buff.getName());
            Messages.send(player, "gamemode-ptp.buff-deselected");
            SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.8f);
            return true;
        }

        if (buffs.size() >= maxBuffs) {
            buffs.removeFirst();
        }

        buffs.add(buff);
        President updatedPres = pres.withBuff(buff);
        presidents.put(presColor, updatedPres);
        Messages.debug(DebugCategory.GAMEMODE, "[PTP] " + player.getName() + " selected buff: " + buff.getName());
        Messages.send(player, "gamemode-ptp.buff-selected-player", "buff_name", buff.getName());
        SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.2f);
        return true;
    }

    private List<PresidentialBuff> getSelectedBuffs(UUID playerUuid) {
        return selectedBuffs.getOrDefault(playerUuid, List.of());
    }

    @Override
    public boolean isFinalStandActive() {
        return finalStandManager.isActive();
    }

    /**
     * Nobody respawns during Final Stand - the spawns are outside the closing border, so anyone
     * still waiting on a respawn when it starts stays out.
     */
    @Override
    public boolean allowsRespawn() {
        return !isFinalStandActive();
    }

    /**
     * Return the team number that most recently received an extra-heart bonus, or 0 if none or expired.
     * The recorded value expires after 3 minutes.
     */
    public int getRecentHeartBonusTeam() {
        if (recentHeartBonusTeam == 0) return 0;
        long elapsed = System.currentTimeMillis() - recentHeartBonusAwardMs;
        if (elapsed > 3 * 60 * 1000L) { // 3 minutes
            return 0;
        }
        return recentHeartBonusTeam;
    }

    /**
     * Get remaining milliseconds for the recent heart bonus indicator (for scoreboard timers), or 0 if expired.
     */
    public long getRecentHeartBonusRemainingMs() {
        if (recentHeartBonusTeam == 0) return 0L;
        long elapsed = System.currentTimeMillis() - recentHeartBonusAwardMs;
        long remaining = 3 * 60 * 1000L - elapsed;
        return Math.max(0L, remaining);
    }

    public boolean isInBuffSelectionPhase() {
        return selectionPhaseActive;
    }

    @Override
    public String getSuddenDeathTiedRestartMessageKey() {
        return "gamemode-ptp.sudden-death-tied-restart";
    }

    @Override
    public SuddenDeathManager getSuddenDeathManager() {
        return suddenDeathManager;
    }

    @Override
    public FinalStandManager getFinalStandManager() {
        return finalStandManager;
    }
}
