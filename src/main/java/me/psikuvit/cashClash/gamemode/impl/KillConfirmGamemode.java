package me.psikuvit.cashClash.gamemode.impl;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.SuddenDeathManager;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.game.TimerDisplayUtils;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.RewardType;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.kc.KCZoneUtils;
import me.psikuvit.cashClash.util.game.kc.KCZoneValidator;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Kill Confirm Gamemode.
 * Kills don't score on their own: every death spawns a capture zone at the death location, and
 * only a confirmed tag scores a point - the killer's team confirms it, the victim's team can
 * deny it. Through combat a neutral money tag keeps spawning on the map's neutraltag spots,
 * announced by beam 1 a while before: either team can capture it for a point and the money bonus
 * (an extra heart in sudden death). Win condition and all bonuses/timers are config-driven
 * (config.yml: gamemodes.kill-confirm).
 */
public class KillConfirmGamemode extends Gamemode {

    private final int WIN_CONDITION;
    private final long ZONE_ACTIVATION_DELAY_MS;
    private final long ZONE_LIFESPAN_MS;
    private final long BONUS_ZONE_LIFESPAN_MS;
    private final long CAPTURE_DURATION_MS;
    private final long MONEY_BONUS;

    private final Map<TeamColor, Integer> teamScore;
    private final Map<TeamColor, Integer> suddenDeathCycleScore;
    private final List<KCZone> activeZones;
    // Where each player last stood on solid ground, for a fall into the void
    private final Map<UUID, Location> lastGroundLocations;

    private final SuddenDeathManager suddenDeathManager;
    private final FinalStandManager finalStandManager;
    private BukkitTask zoneTickTask;
    private int suddenDeathWinningTeam;

    // The neutral money tag's cycle, on the match clock: beam 1 goes up at nextNeutralWarningAt
    // (0 while a tag is out or waiting), the tag spawns at neutralSpawnAt (0 if none is waiting)
    private long nextNeutralWarningAt;
    private long neutralSpawnAt;
    private Location neutralSpot;
    private boolean neutralHeart;
    private BlockDisplay neutralBeam;

    public KillConfirmGamemode(GameSession session) {
        super(session, GamemodeType.KILL_CONFIRM);

        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        this.WIN_CONDITION = cfg.getKCScoreToWin();
        this.ZONE_ACTIVATION_DELAY_MS = cfg.getKCZoneActivationDelayMs();
        this.ZONE_LIFESPAN_MS = cfg.getKCZoneLifespanMs();
        this.BONUS_ZONE_LIFESPAN_MS = cfg.getKCBonusZoneLifespanMs();
        this.CAPTURE_DURATION_MS = cfg.getKCCaptureDurationMs();
        this.MONEY_BONUS = cfg.getKCMoneyBonus();

        this.teamScore = new EnumMap<>(TeamColor.class);
        this.suddenDeathCycleScore = new EnumMap<>(TeamColor.class);
        this.activeZones = new ArrayList<>();
        this.lastGroundLocations = new HashMap<>();
        this.suddenDeathManager = new SuddenDeathManager(session, this);
        this.finalStandManager = new FinalStandManager(session, this);
        this.zoneTickTask = null;
        this.suddenDeathWinningTeam = 0;

        teamScore.put(TeamColor.RED, 0);
        teamScore.put(TeamColor.BLUE, 0);
        suddenDeathCycleScore.put(TeamColor.RED, 0);
        suddenDeathCycleScore.put(TeamColor.BLUE, 0);
    }

    // ========= OVERRIDDEN METHODS =========

    @Override
    public void onGameStart() {
        Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Gamemode started");
        Messages.broadcast(session.getPlayers(), "gamemode-kc.game-started");
    }

    @Override
    public void onCombatPhaseStart() {
        Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Combat phase started");
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathManager.startCycleTimer();
            suddenDeathCycleScore.put(TeamColor.RED, 0);
            suddenDeathCycleScore.put(TeamColor.BLUE, 0);
            Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Sudden death cycle started - score counters reset");
        }

        cancelTask(zoneTickTask);
        zoneTickTask = SchedulerUtils.runTaskTimer(this::tickCaptureZones, 0, 5);
        scheduleNeutralTag(session.now());
    }

    /**
     * Tags and the money tag cycle stop as the game ends - the victory sequence runs before
     * {@link #cleanup}, and a tag could still spawn or be scored through it.
     */
    @Override
    public void onGameEnd() {
        cancelTask(zoneTickTask);
        zoneTickTask = null;
        clearAllZones();
        clearNeutralTag();
        Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Game ended - tags and the money tag cycle stopped");
    }

    @Override
    public void onRoundEnd() {
        cancelTask(zoneTickTask);
        zoneTickTask = null;
        clearAllZones();
        clearNeutralTag();
        lastGroundLocations.clear();

        suddenDeathManager.resetForNewRound();
        finalStandManager.cancel();
        teamScore.put(TeamColor.RED, 0);
        teamScore.put(TeamColor.BLUE, 0);
        suddenDeathCycleScore.put(TeamColor.RED, 0);
        suddenDeathCycleScore.put(TeamColor.BLUE, 0);
        suddenDeathWinningTeam = 0;
        resetRoundResult();
    }

    @Override
    public void onPlayerDeath(Player victim, Player killer) {
        if (killer == null) {
            onNaturalDeath(victim);
            return;
        }

        Team killerTeamObj = session.getPlayerTeam(killer);
        if (killerTeamObj == null) return;

        spawnConfirmZone(tagLocationFor(victim), killerTeamObj.getTeamNumber(), victim.getName(), KCZone.ZoneKind.NAMETAG);
    }

    /**
     * A death with no killer (fall, fire, drowning, void, ...) still drops a confirmable tag for
     * the victim's enemy team, which the victim's own team can deny, same as any other tag.
     */
    private void onNaturalDeath(Player victim) {
        Team victimTeamObj = session.getPlayerTeam(victim);
        if (victimTeamObj == null) return;

        int enemyTeam = victimTeamObj.getTeamNumber() == 1 ? 2 : 1;
        spawnConfirmZone(tagLocationFor(victim), enemyTeam, victim.getName(), KCZone.ZoneKind.NAMETAG);
    }

    /**
     * Where a death drops its tag: where the player died, or - for a fall into the void, where
     * there's no ground to put it on - the last spot they stood on, i.e. the ledge they fell from.
     */
    private Location tagLocationFor(Player victim) {
        EntityDamageEvent lastDamage = victim.getLastDamageCause();
        Location lastGround = lastGroundLocations.get(victim.getUniqueId());
        if (lastDamage != null && lastDamage.getCause() == EntityDamageEvent.DamageCause.VOID && lastGround != null) {
            return lastGround.clone();
        }
        return victim.getLocation();
    }

    private void recordGroundLocations() {
        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || CashClashPlayer.isPlayerDead(player) || !player.isOnGround()) continue;
            if (!player.getLocation().subtract(0, 0.1, 0).getBlock().getType().isSolid()) continue;
            lastGroundLocations.put(uuid, player.getLocation());
        }
    }

    @Override
    public void onPlayerSpawn(Player player) {
        suddenDeathManager.onPlayerSpawn(player);
    }

    /**
     * A player who disconnects or leaves mid-combat drops a tag where they stood, the same as a
     * death with no killer.
     */
    @Override
    public void onPlayerRemove(Player player) {
        UUID uuid = player.getUniqueId();
        if (session.getState() == GameState.COMBAT && !session.isRoundEnding() && !CashClashPlayer.isPlayerDead(player)) {
            onNaturalDeath(player);
        }
        for (KCZone zone : activeZones) {
            zone.getOccupantEntryTimestamps().remove(uuid);
        }
        lastGroundLocations.remove(uuid);
        TimerDisplayUtils.stopCountdownTimer(player);
    }

    /**
     * Over once a team has confirmed {@code WIN_CONDITION} tags - a draw if both got there on the
     * same tick.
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

    @Override
    public int getLeadingTeam() {
        int red = getTeamScore(1);
        int blue = getTeamScore(2);
        return red > blue ? 1 : blue > red ? 2 : 0;
    }

    @Override
    public void cleanup() {
        cancelTask(zoneTickTask);
        zoneTickTask = null;
        clearAllZones();
        clearNeutralTag();
        lastGroundLocations.clear();

        finalStandManager.cancel();
        suddenDeathManager.cleanup();

        teamScore.clear();
        suddenDeathCycleScore.clear();
    }

    @Override
    public String getRoundStartMessage() {
        return CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-kc.round-start-message");
    }

    @Override
    public String getBuyPhaseMessage() {
        return CashClashPlugin.getInstance().getMessagesConfig().getMessage("gamemode-kc.buy-phase-message",
                "win_condition", String.valueOf(WIN_CONDITION));
    }

    @Override
    public String getObjectiveShort() {
        return "Confirm " + WIN_CONDITION + " Tags";
    }

    /**
     * Final Stand: the next confirmed tag wins the round, tags stay down until someone takes
     * them, and everyone is on their last life.
     */
    @Override
    public void onFinalStandActivated() {
        Messages.broadcast(session.getPlayers(), "gamemode-kc.final-stand-started");
        putPlayersOnLastLife();
    }

    @Override
    public void onSuddenDeathCycleEnded() {
        int score1 = suddenDeathCycleScore.getOrDefault(TeamColor.RED, 0);
        int score2 = suddenDeathCycleScore.getOrDefault(TeamColor.BLUE, 0);

        if (score1 != score2) {
            suddenDeathWinningTeam = score1 > score2 ? 1 : 2;
            Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Sudden death cycle winner determined: Team " + suddenDeathWinningTeam);
        } else {
            Messages.debug(Messages.DebugCategory.GAMEMODE, "[KC] Sudden death cycle tied " + score1 + "-" + score2 + "; restarting");
        }
    }

    @Override
    public void onSuddenDeathCycleRestart() {
        suddenDeathCycleScore.put(TeamColor.RED, 0);
        suddenDeathCycleScore.put(TeamColor.BLUE, 0);
        teamScore.put(TeamColor.RED, 0);
        teamScore.put(TeamColor.BLUE, 0);

        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                CashClashPlugin.getInstance().getScoreboardManager().updatePlayerScoreboard(p);
                Messages.send(p, "gamemode-kc.sudden-death-timer-start");
            }
        }

        // The tie/restart chat message and sound are already sent once by
        // SuddenDeathManager#broadcastCycleRestartMessage() - don't duplicate them here.
    }

    /**
     * A cycle score of WIN_CONDITION-WIN_CONDITION (both teams reaching the same score needed to
     * win a normal round) is an immediate tie - restart the cycle right away rather than waiting
     * for its 3-minute timeout to expire.
     */
    private void checkSuddenDeathCycleTie() {
        int redScore = suddenDeathCycleScore.getOrDefault(TeamColor.RED, 0);
        int blueScore = suddenDeathCycleScore.getOrDefault(TeamColor.BLUE, 0);
        if (redScore >= WIN_CONDITION && blueScore >= WIN_CONDITION) {
            suddenDeathManager.restartCycle();
        }
    }

    @Override
    public boolean forceSuddenDeathForTesting() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return false;
        }
        prepareSuddenDeathRound();
        suddenDeathManager.startCycleTimer();
        return true;
    }

    @Override
    public void prepareSuddenDeathRound() {
        if (suddenDeathManager.isInSuddenDeath()) {
            return;
        }

        suddenDeathManager.enterSuddenDeath();
        Messages.broadcast(session.getPlayers(), "gamemode-kc.sudden-death");
        Messages.broadcast(session.getPlayers(), "gamemode-kc.sudden-death-timer-start");
    }

    @Override
    public String getSuddenDeathTiedRestartMessageKey() {
        return "gamemode-kc.sudden-death-tied-restart";
    }

    @Override
    public SuddenDeathManager getSuddenDeathManager() {
        return suddenDeathManager;
    }

    @Override
    public FinalStandManager getFinalStandManager() {
        return finalStandManager;
    }

    @Override
    public boolean isInCaptureArea(Player player) {
        long now = session.now();
        for (KCZone zone : activeZones) {
            if (!zone.isPendingActivation(now) && KCZoneValidator.isPlayerInZone(player, zone.getCenter())) return true;
        }
        return false;
    }

    // ========= PUBLIC ACCESSORS (for scoreboard placeholders) =========

    public int getTeamScore(int team) {
        return teamScore.getOrDefault(TeamColor.fromTeamNumber(team), 0);
    }

    public int getWinCondition() {
        return WIN_CONDITION;
    }

    // ========= PRIVATE HELPERS =========

    private void cancelTask(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private void spawnConfirmZone(Location deathLoc, int killerTeam, String victimName, KCZone.ZoneKind kind) {
        if (deathLoc == null || deathLoc.getWorld() == null) return;

        long now = session.now();
        long activatesAt = now + ZONE_ACTIVATION_DELAY_MS;
        long lifespanMs = kind == KCZone.ZoneKind.NAMETAG ? ZONE_LIFESPAN_MS : BONUS_ZONE_LIFESPAN_MS;
        long expiresAt = activatesAt + lifespanMs;

        Location safeCenter = KCZoneValidator.findSafeCenter(deathLoc);
        KCZone zone = new KCZone(safeCenter.clone(), killerTeam, victimName, kind, activatesAt, expiresAt);
        KCZoneUtils.spawnZoneEntities(zone, now);
        activeZones.add(zone);
    }

    /**
     * Starts the wait before the next neutral tag's beam 1: a random
     * {@code neutral-tag.interval-min-seconds} to {@code interval-max-seconds} from {@code now}.
     */
    private void scheduleNeutralTag(long now) {
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        int seconds = ThreadLocalRandom.current().nextInt(cfg.getKCNeutralIntervalMinSeconds(), cfg.getKCNeutralIntervalMaxSeconds() + 1);
        nextNeutralWarningAt = now + seconds * 1000L;
        neutralSpawnAt = 0;
    }

    /**
     * The neutral tag's cycle: beam 1 and its warning when the wait ends, then the tag itself
     * {@code warning-seconds} later. Nothing spawns on a map without neutraltag spots, or while a
     * round is ending.
     */
    private void tickNeutralTag(long now) {
        if (session.isRoundEnding() || session.getState() != GameState.COMBAT) return;
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();

        if (nextNeutralWarningAt > 0 && now >= nextNeutralWarningAt) {
            nextNeutralWarningAt = 0;
            TemplateWorld template = session.getArenaTemplate();
            List<Location> spots = template != null ? template.getNeutralTags() : List.of();
            if (spots.isEmpty()) return;

            neutralSpot = LocationUtils.copyToWorld(spots.get(ThreadLocalRandom.current().nextInt(spots.size())), session.getGameWorld());
            neutralHeart = paysHeartBonuses();
            neutralSpawnAt = now + cfg.getKCNeutralWarningSeconds() * 1000L;
            neutralBeam = KCZoneUtils.spawnNeutralBeam(neutralSpot, neutralHeart);
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_PREPARE_ATTACK,
                    cfg.getKCNeutralWarningSoundVolume(), cfg.getKCNeutralWarningSoundPitch());
            Messages.broadcast(session.getPlayers(), neutralKey("neutral-tag-warning", neutralHeart),
                    "seconds", String.valueOf(cfg.getKCNeutralWarningSeconds()));
            Messages.debug(Messages.DebugCategory.GAMEMODE, "KC neutral tag warning, heart variant: " + neutralHeart);
        }

        if (neutralSpawnAt > 0 && now >= neutralSpawnAt) {
            neutralSpawnAt = 0;
            removeNeutralBeam();
            long activatesAt = now + ZONE_ACTIVATION_DELAY_MS;
            KCZone zone = new KCZone(KCZoneValidator.findSafeCenter(neutralSpot), 0, "",
                    neutralHeart ? KCZone.ZoneKind.HEART : KCZone.ZoneKind.MONEY, activatesAt, activatesAt + BONUS_ZONE_LIFESPAN_MS);
            KCZoneUtils.spawnZoneEntities(zone, now);
            activeZones.add(zone);
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_PREPARE_ATTACK,
                    cfg.getKCNeutralSpawnSoundVolume(), cfg.getKCNeutralSpawnSoundPitch());
            Messages.broadcast(session.getPlayers(), neutralKey("neutral-tag-spawned", neutralHeart));
        }
    }

    /**
     * A neutral tag message key, its sudden death (heart bonus) variant when {@code heart}.
     */
    private static String neutralKey(String key, boolean heart) {
        return "gamemode-kc." + key + (heart ? "-heart" : "");
    }

    private void removeNeutralBeam() {
        if (neutralBeam != null && !neutralBeam.isDead()) neutralBeam.remove();
        neutralBeam = null;
    }

    private void clearNeutralTag() {
        removeNeutralBeam();
        nextNeutralWarningAt = 0;
        neutralSpawnAt = 0;
        neutralSpot = null;
    }

    private void clearAllZones() {
        for (KCZone zone : activeZones) {
            KCZoneUtils.despawnZoneEntities(zone);
            stopAllOccupantDisplays(zone);
        }
        activeZones.clear();
    }

    /**
     * Poll every active zone: track each occupant's own hold time, resolve the zone the moment
     * any single player finishes their hold (first of either team to do so wins the zone).
     * A zone that reaches its normal expiry while a killer-team member is still standing in it
     * goes into overtime instead of despawning - it stays alive (showing "Overtime!" on its timer)
     * until it's captured or the killer's team steps off it.
     */
    private void tickCaptureZones() {
        recordGroundLocations();
        if (session.isSequenceLocked() || session.isActionsRestricted()) return;

        long now = session.now();
        tickNeutralTag(now);
        if (activeZones.isEmpty()) return;

        Iterator<KCZone> it = activeZones.iterator();
        while (it.hasNext()) {
            KCZone zone = it.next();

            if (zone.isPendingActivation(now)) {
                KCZoneUtils.updatePendingActivationDisplay(zone, now);
                continue;
            }

            if (!zone.isActivated()) {
                KCZoneUtils.activateZoneEntities(zone);
                KCZoneUtils.spawnActivationBeam(zone);
                zone.setActivated(true);
            }

            if (!zone.isHalfwayPulseFired() && now >= zone.getHalfwayAtMs()) {
                KCZoneUtils.spawnActivationBeam(zone);
                SoundUtils.playAt(zone.getCenter(), Sound.BLOCK_CONDUIT_DEACTIVATE, 1.0f, 1.0f);
                zone.setHalfwayPulseFired(true);
            }

            if (isFinalStandActive()) {
                KCZoneUtils.showNoTimeLimit(zone);
            } else if (zone.isExpired(now)) {
                if (isKillerTeamInZone(zone)) {
                    KCZoneUtils.showOvertime(zone);
                } else {
                    resolveZoneExpired(zone);
                    it.remove();
                    continue;
                }
            } else {
                KCZoneUtils.updateTimerDisplay(zone, now);
            }

            if (tickZoneOccupants(zone, now)) {
                it.remove();
            }
        }
    }

    /**
     * Whether any online member of the zone's killer team (the killer themselves included -
     * they're part of their own team's player set) is currently standing in the zone - anyone at
     * all, for the neutral tag.
     */
    private boolean isKillerTeamInZone(KCZone zone) {
        if (zone.isNeutral()) return !teamsInZone(zone).isEmpty();
        Team killerTeamObj = zone.getKillerTeam() == 1 ? session.getTeamRed() : session.getTeamBlue();
        for (UUID uuid : killerTeamObj.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && isHoldingZone(p, zone)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a player counts as standing on a tag: alive, out of spectator, and not using
     * Overdrive's invincibility.
     */
    private boolean isHoldingZone(Player player, KCZone zone) {
        if (!player.isOnline() || player.getGameMode() == GameMode.SPECTATOR || CashClashPlayer.isPlayerDead(player)) {
            return false;
        }
        boolean usingOverdrive = CashClashPlugin.getInstance().getCustomItemManager()
                .getHandler(OverdriveHandler.class).isOverdriveInvincible(player.getUniqueId());
        return !usingOverdrive && KCZoneValidator.isPlayerInZone(player, zone.getCenter());
    }

    /**
     * Each team standing on the tag this tick, by team number.
     */
    private Set<Integer> teamsInZone(KCZone zone) {
        Set<Integer> teams = new HashSet<>();
        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            Team team = player != null ? session.getPlayerTeam(player) : null;
            if (team != null && isHoldingZone(player, zone)) teams.add(team.getTeamNumber());
        }
        return teams;
    }

    /**
     * Holds keep counting while an enemy is on the tag too, but a finished one can't take it -
     * the tag shows "Contested!" until the enemy steps off or dies, and then the first finished
     * hold takes it straight away.
     *
     * @return true if the zone was resolved (captured or denied) this tick
     */
    private boolean tickZoneOccupants(KCZone zone, long now) {
        long requiredMs = CAPTURE_DURATION_MS;
        Map<UUID, Long> occupants = zone.getOccupantEntryTimestamps();
        Set<Integer> teamsPresent = teamsInZone(zone);
        boolean anyoneHolding = false;
        boolean contested = false;

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                occupants.remove(uuid);
                continue;
            }

            if (!isHoldingZone(player, zone)) {
                if (occupants.remove(uuid) != null) {
                    TimerDisplayUtils.stopCountdownTimer(player);
                    Messages.send(player, zone.isNeutral() ? neutralKey("neutral-tag-capture-cancelled", zone.getKind() == KCZone.ZoneKind.HEART)
                                    : "gamemode-kc.zone-capture-cancelled",
                            "victim_name", zone.getVictimName());
                }
                continue;
            }

            Long entry = occupants.get(uuid);
            if (entry == null) {
                entry = now;
                occupants.put(uuid, now);
                Messages.send(player, zone.isNeutral() ? neutralKey("neutral-tag-capturing", zone.getKind() == KCZone.ZoneKind.HEART)
                                : "gamemode-kc.zone-capturing",
                        "victim_name", zone.getVictimName());
            }

            anyoneHolding = true;
            long elapsed = now - entry;
            if (elapsed >= requiredMs) {
                Team playerTeam = session.getPlayerTeam(player);
                if (playerTeam == null) continue;
                if (teamsPresent.size() > 1) {
                    contested = true;
                    continue;
                }
                resolveZone(zone, player, playerTeam.getTeamNumber());
                return true;
            }

            long remainingMs = requiredMs - elapsed;
            TimerDisplayUtils.startCountdownTimer(player, remainingMs, 1,
                    secondsRemaining -> "<gold>Capturing: " + secondsRemaining + "s</gold>");
        }

        if (contested) {
            KCZoneUtils.showContested(zone);
        } else {
            KCZoneUtils.hideContested(zone);
        }
        if (anyoneHolding) {
            KCZoneUtils.spawnCaptureProgressParticles(zone.getCenter());
        }

        return false;
    }

    private void resolveZone(KCZone zone, Player resolver, int resolvingTeam) {
        KCZoneUtils.despawnZoneEntities(zone);
        stopAllOccupantDisplays(zone);

        if (zone.isNeutral() || resolvingTeam == zone.getKillerTeam()) {
            resolveZoneCaptured(zone, resolver, resolvingTeam);
        } else {
            resolveZoneDenied(zone, resolver, resolvingTeam);
        }
    }

    private void resolveZoneCaptured(KCZone zone, Player capturer, int capturingTeam) {
        TeamColor color = TeamColor.fromTeamNumber(capturingTeam);
        if (!zone.isNeutral()) SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);

        // Investor's Set: reward the confirming player's team on objective completion
        session.getRewardManager().grantKillOrObjective(capturer, RewardType.OBJECTIVE_KC_CONFIRM, 0);

        teamScore.merge(color, 1, Integer::sum);
        if (isFinalStandActive() || (!suddenDeathManager.isInSuddenDeath() && teamScore.get(color) >= WIN_CONDITION)) {
            recordRoundWin(capturingTeam);
        }
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathCycleScore.merge(color, 1, Integer::sum);
            checkSuddenDeathCycleTie();
        }

        String messageKey = switch (zone.getKind()) {
            case NAMETAG -> "gamemode-kc.tag-confirmed";
            case MONEY -> "gamemode-kc.money-tag-scored";
            case HEART, BUFFIE -> "gamemode-kc.neutral-tag-scored-heart";
        };
        if (zone.isNeutral()) {
            awardConfirmBonus(capturingTeam, zone.getKind() == KCZone.ZoneKind.HEART);
            scheduleNeutralTag(session.now());
        }
        Messages.broadcast(session.getPlayers(), messageKey,
                "player_name", capturer.getName(),
                "team_name", color.getDisplayName(),
                "score", String.valueOf(teamScore.get(color)),
                "win_condition", String.valueOf(WIN_CONDITION));
    }

    private void resolveZoneDenied(KCZone zone, Player denier, int denyingTeam) {
        String teamName = denyingTeam == 1 ? "Red" : "Blue";
        SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.7f);
        Messages.broadcast(session.getPlayers(), "gamemode-kc.tag-denied",
                "player_name", denier.getName(),
                "team_name", teamName);
    }

    private void resolveZoneExpired(KCZone zone) {
        KCZoneUtils.despawnZoneEntities(zone);
        stopAllOccupantDisplays(zone);
        if (zone.isNeutral()) {
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_CAST_SPELL, 1.0f, 1.0f);
            Messages.broadcast(session.getPlayers(), neutralKey("neutral-tag-expired", zone.getKind() == KCZone.ZoneKind.HEART));
            scheduleNeutralTag(session.now());
            return;
        }
        Messages.broadcast(session.getPlayers(), "gamemode-kc.tag-expired",
                "victim_name", zone.getVictimName());
    }

    private void stopAllOccupantDisplays(KCZone zone) {
        for (UUID uuid : zone.getOccupantEntryTimestamps().keySet()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                TimerDisplayUtils.stopCountdownTimer(p);
            }
        }
        zone.getOccupantEntryTimestamps().clear();
    }

    /**
     * Split the money bonus across the team that captured the neutral tag - money normally, or an
     * extra heart per player during sudden death.
     */
    private void awardConfirmBonus(int team, boolean heartVariant) {
        Team teamObj = team == 1 ? session.getTeamRed() : session.getTeamBlue();
        Set<UUID> members = teamObj.getPlayers();
        if (members.isEmpty()) return;

        long share = MONEY_BONUS / members.size();
        Messages.debug(Messages.DebugCategory.GAMEMODE, "KC neutral tag captured by team " + team + ": " + (heartVariant ? "heart bonus" : share + " coins each"));
        float soundVolume = CashClashPlugin.getInstance().getConfigManager().getKCNeutralCaptureSoundVolume();

        for (UUID uuid : members) {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !p.isOnline()) continue;
            playBonusFlourish(p, heartVariant, soundVolume);

            if (heartVariant) {
                suddenDeathManager.applyExtraHeart(p);
                Messages.send(p, "gamemode-kc.neutral-tag-bonus-heart");
            } else {
                session.getRewardManager().grant(p, RewardType.KC_CONFIRM_BONUS, share,
                        "amount", String.format("%,d", share));
            }
        }
    }
}
