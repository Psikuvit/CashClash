package me.psikuvit.cashClash.gamemode.impl;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.SuddenDeathManager;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.DropSpotUtils;
import me.psikuvit.cashClash.util.game.MoneyBonusMeter;
import me.psikuvit.cashClash.util.game.ctf.FlagBannerUtils;
import me.psikuvit.cashClash.util.game.ctf.FlagBaseMechanicsUtils;
import me.psikuvit.cashClash.util.game.ctf.FlagBossBars;
import me.psikuvit.cashClash.util.game.ctf.FlagEffectsUtils;
import me.psikuvit.cashClash.util.game.ctf.FlagPickupValidator;
import me.psikuvit.cashClash.util.enums.RewardType;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Capture the Flag Gamemode
 * Goal: Steal the enemy flag and return it to your base (first to 2 captures wins)
 */
public class CaptureTheFlagGamemode extends Gamemode {

     // Config-driven (config.yml: gamemodes.capture-the-flag) rather than hardcoded, so a server
     // admin can retune win conditions/bonuses/timers without a rebuild.
     private final int WIN_CONDITION;
     private final int CARRIER_KILLS_PER_BONUS;
     private final long CARRIER_KILL_BONUS;
     private final long FLAG_PICKUP_DURATION_MS;
     private final long FLAG_RETURN_MS;
     private final long FLAG_CAPTURE_DURATION_MS;

    private final Map<TeamColor, Integer> flagCaptures;
    private final Map<TeamColor, Integer> suddenDeathCycleCaptures;
    private final Map<TeamColor, FlagState> flagStates;
    private final Map<TeamColor, Location> flagBaseLocations;
    private final Map<TeamColor, Block> flagBlocks = new EnumMap<>(TeamColor.class);
    private final Map<Block, BlockData> replacedFloor = new HashMap<>(); // the map's own blocks where flag blocks went
    private final Map<TeamColor, BukkitTask> flagReturnTasks;
    private final Map<TeamColor, BukkitTask> flagReturnDisplayTasks;
    private final Map<TeamColor, Long> flagReturnExpiry; // scheduled return time (ms) for dropped flags
    private final Set<TeamColor> overdueReturns; // dropped flags whose return timer ran out mid-pickup
    private final Map<TeamColor, TextDisplay> overtimeLabels; // "Overtime!" over each overdue flag
    private final Map<UUID, Long> playerCircleTimestamps; // when the player entered a pickup circle
    private final Map<UUID, Long> captureStartedAt; // when a carrier started standing in their scoring circle
    private final Map<UUID, Integer> playerNearestFlagTeam;
    private final Set<UUID> stalemateMsgShown; // told about the both-flags-held block in the current state
    private final Set<UUID> blockedCarrierWarned; // carriers shown "Kill {name}" on their current visit to their capture area
    private final Map<UUID, Location> carrierLastGround; // where each carrier last stood, for a void death's drop
    private final MoneyBonusMeter<UUID> carrierKills; // kill credit each player has made this round while carrying a flag

      private final SuddenDeathManager suddenDeathManager;
      private final FinalStandManager finalStandManager;
      private final FlagBossBars flagBars;
      private BukkitTask carrierGlowTask;
      private BukkitTask bannerRotationTask;
      private BukkitTask flagPickupTask;
      private BukkitTask flagBarTask;
      private int suddenDeathWinningTeam;

    public CaptureTheFlagGamemode(GameSession session) {
        super(session, GamemodeType.CAPTURE_THE_FLAG);

        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        this.WIN_CONDITION = cfg.getCTFCapturesToWin();
        this.CARRIER_KILLS_PER_BONUS = Math.max(1, cfg.getCTFCarrierKillsPerBonus());
        this.CARRIER_KILL_BONUS = cfg.getCTFCarrierKillBonusCoins();
        this.FLAG_PICKUP_DURATION_MS = cfg.getCTFPlateActivationTimeMs();
        this.FLAG_RETURN_MS = cfg.getCTFFlagReturnTimeMs();
        this.FLAG_CAPTURE_DURATION_MS = cfg.getCTFCaptureTimeMs();

        this.flagCaptures = new EnumMap<>(TeamColor.class);
        this.suddenDeathCycleCaptures = new EnumMap<>(TeamColor.class);
        this.flagStates = new EnumMap<>(TeamColor.class);
        this.flagBaseLocations = new EnumMap<>(TeamColor.class);
        this.flagReturnTasks = new EnumMap<>(TeamColor.class);
        this.flagReturnDisplayTasks = new EnumMap<>(TeamColor.class);
        this.flagReturnExpiry = new EnumMap<>(TeamColor.class);
        this.overdueReturns = EnumSet.noneOf(TeamColor.class);
        this.overtimeLabels = new EnumMap<>(TeamColor.class);
        this.playerCircleTimestamps = new HashMap<>();
        this.captureStartedAt = new HashMap<>();
        this.playerNearestFlagTeam = new HashMap<>();
        this.stalemateMsgShown = new HashSet<>();
        this.blockedCarrierWarned = new HashSet<>();
        this.carrierLastGround = new HashMap<>();
        this.carrierKills = new MoneyBonusMeter<>(session, CARRIER_KILLS_PER_BONUS, this::carriersByUuid, this::paysHeartBonuses);
         this.suddenDeathManager = new SuddenDeathManager(session, this);
         this.finalStandManager = new FinalStandManager(session, this);
         this.flagBars = new FlagBossBars();
         this.carrierGlowTask = null;
         this.bannerRotationTask = null;
         this.flagPickupTask = null;
         this.suddenDeathWinningTeam = 0;

        flagCaptures.put(TeamColor.RED, 0);
        flagCaptures.put(TeamColor.BLUE, 0);
        suddenDeathCycleCaptures.put(TeamColor.RED, 0);
        suddenDeathCycleCaptures.put(TeamColor.BLUE, 0);
        flagStates.put(TeamColor.RED, FlagState.create());
        flagStates.put(TeamColor.BLUE, FlagState.create());
    }

    // ========= OVERRIDDEN METHODS =========

    @Override
    public void onGameStart() {
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Gamemode started");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.game-started");
        carrierKills.start();
    }

    /**
     * Every player carrying a flag, by their own id - who sees the carrier kill bonus meter.
     */
    private Map<Player, UUID> carriersByUuid() {
        Map<Player, UUID> carriers = new HashMap<>();
        for (FlagState flag : flagStates.values()) {
            if (!flag.isHeld()) continue;
            Player holder = Bukkit.getPlayer(flag.holder());
            if (holder != null) carriers.put(holder, holder.getUniqueId());
        }
        return carriers;
    }

    @Override
    public void onCombatPhaseStart() {
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Combat phase started");
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathManager.startCycleTimer();
            suddenDeathCycleCaptures.put(TeamColor.RED, 0);
            suddenDeathCycleCaptures.put(TeamColor.BLUE, 0);
            Messages.debug(DebugCategory.GAMEMODE, "[CTF] Sudden death cycle started - capture counters reset");
        }

        initializeBanners();

        flagStates.put(TeamColor.RED, flagStates.get(TeamColor.RED).withoutHolder());
        flagStates.put(TeamColor.BLUE, flagStates.get(TeamColor.BLUE).withoutHolder());

        playerCircleTimestamps.clear();
        playerNearestFlagTeam.clear();
        captureStartedAt.clear();
        stalemateMsgShown.clear();
        blockedCarrierWarned.clear();

         startCarrierGlowEffect();
         startBannerRotationTask();
         startFlagPickupTask();
         flagBarTask = SchedulerUtils.runTaskTimer(this::updateFlagBars, 0, 2);
     }

    @Override
    public void onRoundEnd() {
        removeBannersFromPlayers();

        suddenDeathManager.resetForNewRound();
        finalStandManager.cancel();
        flagCaptures.put(TeamColor.RED, 0);
        flagCaptures.put(TeamColor.BLUE, 0);
        suddenDeathCycleCaptures.put(TeamColor.RED, 0);
        suddenDeathCycleCaptures.put(TeamColor.BLUE, 0);
        suddenDeathWinningTeam = 0;
        resetRoundResult();
        flagReturnTasks.values().forEach(this::cancelTask);
        flagReturnTasks.clear();
        flagReturnDisplayTasks.values().forEach(this::cancelTask);
        flagReturnDisplayTasks.clear();
        flagReturnExpiry.clear();
        clearAllOvertime();
        List<Player> carriers = onlineCarriers();
        resetFlagBases();
        returnFlagToBase(1);
        returnFlagToBase(2);
        // They only glow in combat, whose start spawns new, glowing ones
        for (FlagState flag : flagStates.values()) {
            if (flag.bannerDisplay() != null) flag.bannerDisplay().setGlowing(false);
        }
        for (Player carrier : carriers) {
            clearCarrierPenalties(carrier);
        }
        stalemateMsgShown.clear();
        blockedCarrierWarned.clear();

        playerCircleTimestamps.clear();
        playerNearestFlagTeam.clear();
        captureStartedAt.clear();
        carrierLastGround.clear();
        carrierKills.reset();

         // Recreated in the next combat phase. The banner rotation keeps running through the
         // buy phase, so the banners never stand still.
         cancelTask(carrierGlowTask);
         cancelTask(flagPickupTask);
         cancelTask(flagBarTask);
         this.carrierGlowTask = null;
         this.flagPickupTask = null;
         this.flagBarTask = null;
         flagBars.hideAll();
    }

    /**
     * Takes every flag off its carrier before the victory sequence sends players to the lobby -
     * {@link #cleanup()} only runs once the sequence is over.
     */
    @Override
    public void onGameEnd() {
        cancelTask(carrierGlowTask);
        cancelTask(flagPickupTask);
        cancelTask(flagBarTask);
        for (TeamColor color : TeamColor.values()) {
            FlagState flag = flagStates.get(color);
            if (flag == null) continue;
            if (flag.isHeld()) {
                Player holder = Bukkit.getPlayer(flag.holder());
                if (holder != null) clearCarrierPenalties(holder);
            }
            returnFlagToBase(color.getTeamNumber());
        }
        flagBars.hideAll();
    }

    @Override
    public void onPlayerDeath(Player victim, Player killer) {
        UUID victimUuid = victim.getUniqueId();

        handleFlagHolderDeath(1, victimUuid, victim);
        handleFlagHolderDeath(2, victimUuid, victim);

        if (killer != null && !killer.equals(victim) && isSilenced(killer.getUniqueId())) {
            onCarrierKill(killer);
        }
    }

    @Override
    public void onPlayerAssist(Player assister) {
        if (isSilenced(assister.getUniqueId())) {
            addCarrierCredit(assister, CashClashPlugin.getInstance().getConfigManager().getCTFCarrierAssistCredit());
        }
    }

    /**
     * A flag carrier's kill. Every {@code carrier-kills-per-bonus} kills they make while
     * carrying, counted over the round, earns their team the carrier kill bonus.
     */
    private void onCarrierKill(Player carrier) {
        addCarrierCredit(carrier, 1.0);
    }

    /**
     * Kill credit toward the carrier kill bonus - an assist counts {@code carrier-assist-credit}
     * of a kill, and credit past the bonus doesn't carry over.
     */
    private void addCarrierCredit(Player carrier, double credit) {
        if (!carrierKills.add(carrier.getUniqueId(), credit)) return;

        Team team = session.getPlayerTeam(carrier);
        if (team != null) awardCarrierKillBonus(team, carrier);
    }

    /**
     * Nobody spawns holding a flag: one picked up on the tick its carrier died goes back to its
     * base.
     */
    @Override
    public void onPlayerSpawn(Player player) {
        removeFlagIfCarriedByPlayer(1, player.getUniqueId(), player);
        removeFlagIfCarriedByPlayer(2, player.getUniqueId(), player);
        suddenDeathManager.onPlayerSpawn(player);
    }

    @Override
    public void onPlayerRemove(Player player) {
        UUID playerUuid = player.getUniqueId();

        dropFlagIfCarriedBy(1, player);
        dropFlagIfCarriedBy(2, player);
        flagBars.hideFor(player);
        carrierLastGround.remove(playerUuid);
    }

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
        int red = getFlagCaptures(1);
        int blue = getFlagCaptures(2);
        return red > blue ? 1 : blue > red ? 2 : 0;
    }

     @Override
     public void cleanup() {
         removeBannersFromPlayers();

         cancelTask(carrierGlowTask);
         cancelTask(bannerRotationTask);
         cancelTask(flagPickupTask);
         cancelTask(flagBarTask);
         flagBars.hideAll();
         carrierKills.stop();
         flagReturnTasks.values().forEach(this::cancelTask);
         flagReturnTasks.clear();
         flagReturnDisplayTasks.values().forEach(this::cancelTask);
         flagReturnDisplayTasks.clear();
         flagReturnExpiry.clear();
         clearAllOvertime();

         for (FlagState flag : flagStates.values()) {
             if (flag == null) continue;
             if (flag.carryingTask() != null) {
                 cancelTask(flag.carryingTask());
             }
             if (flag.isHeld()) {
                 Player holder = Bukkit.getPlayer(flag.holder());
                 if (holder != null) clearCarrierPenalties(holder);
             }
         }

         finalStandManager.cancel();
         suddenDeathManager.cleanup();

         FlagBannerUtils.cleanupAllBanners(flagStates);

         flagStates.clear();
         flagBaseLocations.clear();
         flagCaptures.clear();
         playerCircleTimestamps.clear();
         playerNearestFlagTeam.clear();
         captureStartedAt.clear();
     }

    @Override
    public String getRoundStartMessage() {
        return CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-ctf.round-start-message");
    }

    @Override
    public String getBuyPhaseMessage() {
        return CashClashPlugin.getInstance().getMessagesConfig().getMessage("gamemode-ctf.buy-phase-message",
                "win_condition", String.valueOf(WIN_CONDITION));
    }

    @Override
    public String getObjectiveShort() {
        return "Capture " + WIN_CONDITION + " Flags";
    }

    // ========= PUBLIC METHODS (non-overridden) =========

    /**
     * Handle shopping phase start - remove banners from players
     */
    public void onShoppingPhaseStart() {
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Shopping phase starting - removing banners from players");
        removeBannersFromPlayers();
    }

     public void flagPickup(Player player, int enemyTeamNumber) {
         UUID playerUuid = player.getUniqueId();
         long now = session.now();

         FlagState flag = flagStates.get(TeamColor.fromTeamNumber(enemyTeamNumber));
         if (flag == null) return;
         boolean pickedUpFromBase = isFlagAtBase(enemyTeamNumber, flag);
         cancelFlagReturnTask(enemyTeamNumber);

         FlagState updatedFlag = flag.withHolder(playerUuid, pickedUpFromBase ? now : 0L);
         if (enemyTeamNumber == 1) {
             flagStates.put(TeamColor.RED, updatedFlag);
             Messages.debug(DebugCategory.GAMEMODE, "[CTF] " + player.getName() + " picked up Team Red's flag");
             Messages.broadcast(session.getPlayers(), "gamemode-ctf.flag-stolen-red",
                     "player_name", player.getName());
         } else {
             flagStates.put(TeamColor.BLUE, updatedFlag);
             Messages.debug(DebugCategory.GAMEMODE, "[CTF] " + player.getName() + " picked up Team Blue's flag");
             Messages.broadcast(session.getPlayers(), "gamemode-ctf.flag-stolen-blue",
                     "player_name", player.getName());
         }
         Messages.sendTitle(player, "gamemode-ctf.flag-picked-up-title", "gamemode-ctf.flag-picked-up-subtitle");
         Messages.send(player, "gamemode-ctf.silenced-activated");
         Messages.debug(DebugCategory.GAMEMODE, "[CTF] Applied silenced ability to flag carrier: " + player.getName());

         ConfigManager carrierCfg = CashClashPlugin.getInstance().getConfigManager();
         CashClashPlayer.removeEffect(player, PotionEffectType.SPEED);
         CashClashPlayer.applyEffect(player, PotionEffectType.SLOWNESS, PotionEffect.INFINITE_DURATION,
                 carrierCfg.getCTFCarrierSlownessAmplifier(), false, false);

         moveBannerToPlayer(updatedFlag.bannerDisplay(), player);

         SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.5f);
     }

    /**
     * Handle flag capture (returning to base)
     */
    public void flagCapture(Player player, int teamNumber) {
        TeamColor teamColor = TeamColor.fromTeamNumber(teamNumber);
        flagCaptures.merge(teamColor, 1, Integer::sum);
        if (suddenDeathManager.isInSuddenDeath()) {
            suddenDeathCycleCaptures.merge(teamColor, 1, Integer::sum);
        }
        int captures = flagCaptures.get(teamColor);
        int targetCaptures = WIN_CONDITION;
        if (isFinalStandActive() || (!suddenDeathManager.isInSuddenDeath() && captures >= WIN_CONDITION)) {
            recordRoundWin(teamNumber);
        }

        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Team " + teamNumber + " captured a flag! Total captures: " + captures + "/" + targetCaptures
                + " (no Investor's pay on a capture)");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.flag-captured-by-player",
                "player_name", player.getName(),
                "captures", String.valueOf(captures),
                "win_condition", String.valueOf(targetCaptures));

        SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
        clearCarrierPenalties(player);

        resetFlagsAfterCapture(teamNumber);

        // A 2-2 cycle score in sudden death is a tie, which restarts the cycle.
        // restartCycle() itself broadcasts the tie/restart message (gamemode-ctf.sudden-death-
        // tied-restart) and sound - no separate broadcast needed here.
        if (suddenDeathManager.isInSuddenDeath()) {
            int redC = suddenDeathCycleCaptures.getOrDefault(TeamColor.RED, 0);
            int blueC = suddenDeathCycleCaptures.getOrDefault(TeamColor.BLUE, 0);
            if (redC >= 2 && blueC >= 2) {
                suddenDeathManager.restartCycle();
            }
        }
    }

    public UUID getFlagHolder(int teamNumber) {
        FlagState flag = flagStates.get(TeamColor.fromTeamNumber(teamNumber));
        return flag != null ? flag.holder() : null;
    }

    /**
     * Whether a team's flag is lying on the ground away from its base, waiting to be picked up
     * or returned.
     */
    public boolean isFlagDropped(int teamNumber) {
        return isDroppedFlagWaitingForReturn(teamNumber);
    }

    public int getFlagCaptures(int teamNumber) {
        return flagCaptures.get(TeamColor.fromTeamNumber(teamNumber));
    }

    /**
     * Near a flag that's down (at its base or dropped), or - for a carrier - on a base they could
     * score at. A base whose flag was taken is only a scoring spot, so it doesn't count for
     * anyone else walking over it.
     */
    @Override
    public boolean isInCaptureArea(Player player) {
        boolean carrier = isSilenced(player.getUniqueId());
        for (TeamColor color : TeamColor.values()) {
            FlagState flag = flagStates.get(color);
            if (flag != null && !flag.isHeld() && isPlayerNearFlag(player, flag)) return true;
            Location base = flagBaseLocations.get(color);
            if (carrier && base != null && isPlayerInScoringZone(player, base)) return true;
        }
        return false;
    }

    public boolean isSilenced(UUID playerUuid) {
        FlagState redFlag = flagStates.get(TeamColor.RED);
        FlagState blueFlag = flagStates.get(TeamColor.BLUE);

        return (redFlag != null && redFlag.isHeld() && redFlag.holder().equals(playerUuid)) ||
                (blueFlag != null && blueFlag.isHeld() && blueFlag.holder().equals(playerUuid));
    }

    // ========= PRIVATE HELPER METHODS =========

     /**
      * Initialize banners for both flags at their base locations
      * Banners are BlockDisplay entities that rotate around the flag plates
      */
     private void initializeBanners() {
         FlagBannerUtils.cleanupAllBanners(flagStates);

         Location redFlagLoc = getRedFlagLocation();
         Location blueFlagLoc = getBlueFlagLocation();

         Map<TeamColor, FlagState> newFlags = FlagBannerUtils.initializeFlagBanners(redFlagLoc, blueFlagLoc);
         flagStates.putAll(newFlags);
         resetFlagBases();
     }

    /**
     * Puts both bases back at their usual spots and the map's own blocks back where Final Stand
     * left its gold and coal.
     */
    private void resetFlagBases() {
        replacedFloor.forEach((block, original) -> block.setBlockData(original, false));
        replacedFloor.clear();

        Location redFlagLoc = getRedFlagLocation();
        if (redFlagLoc != null) {
            flagBaseLocations.put(TeamColor.RED, redFlagLoc);
            placeFlagBlock(TeamColor.RED, redFlagLoc);
        }
        Location blueFlagLoc = getBlueFlagLocation();
        if (blueFlagLoc != null) {
            flagBaseLocations.put(TeamColor.BLUE, blueFlagLoc);
            placeFlagBlock(TeamColor.BLUE, blueFlagLoc);
        }
    }

    /**
     * Marks a flag's spot: a gold block (or, with {@code gold-block.team-wool}, wool in the team's
     * colour) in the floor right under it, moved {@code height-offset} blocks up from there. It
     * replaces the floor block rather than sitting on it. Only the game's own world copy changes.
     */
    private void placeFlagBlock(TeamColor color, Location base) {
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        if (!cfg.isCTFGoldBlockEnabled() || base.getWorld() == null) return;

        Block floor = base.getBlock();
        int minY = Math.max(base.getWorld().getMinHeight(), floor.getY() - cfg.getCTFGoldBlockFloorSearchDepth());
        while (!floor.getType().isSolid() && floor.getY() > minY) {
            floor = floor.getRelative(BlockFace.DOWN);
        }
        if (!floor.getType().isSolid()) {
            Messages.debug(DebugCategory.GAMEMODE, "[CTF] No floor under the " + color.getDisplayName() + " flag for its block");
            return;
        }

        Material material = cfg.isCTFGoldBlockTeamWool() ? (color == TeamColor.RED ? Material.RED_WOOL : Material.BLUE_WOOL) : Material.GOLD_BLOCK;
        Block block = floor.getRelative(BlockFace.UP, cfg.getCTFGoldBlockHeightOffset());
        replacedFloor.putIfAbsent(block, block.getBlockData());
        block.setType(material, false);
        flagBlocks.put(color, block);
    }

    private Location getRedFlagLocation() {
        TemplateWorld template = session.getArenaTemplate();
        if (template != null && template.getRedFlagLoc() != null) {
            return LocationUtils.copyToWorld(template.getRedFlagLoc(), session.getGameWorld());
        }
        return null;
    }

    private Location getBlueFlagLocation() {
        TemplateWorld template = session.getArenaTemplate();
        if (template != null && template.getBlueFlagLoc() != null) {
            return LocationUtils.copyToWorld(template.getBlueFlagLoc(), session.getGameWorld());
        }
        return null;
    }

    private void handleFlagHolderDeath(int teamNumber, UUID victimUuid, Player victim) {
        if (!isCarrying(teamNumber, victimUuid)) return;

        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Team " + teamNumber + " flag holder eliminated: " + victim.getName());
        dropCarriedFlag(teamNumber, victim, "gamemode-ctf.flag-holder-eliminated");
    }

    /**
     * A carrier who disconnects or leaves the game drops the flag where they were, the same way
     * as dying with it: it waits there to be picked up or returned. Reconnecting doesn't give it
     * back.
     */
    @Override
    public void onPlayerSwapTeam(Player player) {
        dropFlagIfCarriedBy(1, player);
        dropFlagIfCarriedBy(2, player);
    }

    private void dropFlagIfCarriedBy(int teamNumber, Player player) {
        if (!isCarrying(teamNumber, player.getUniqueId())) return;

        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Team " + teamNumber + " flag holder left the game: " + player.getName());
        dropCarriedFlag(teamNumber, player, "gamemode-ctf.flag-holder-left");
    }

    private boolean isCarrying(int teamNumber, UUID playerUuid) {
        FlagState flag = flagStates.get(TeamColor.fromTeamNumber(teamNumber));
        return flag != null && flag.isHeld() && flag.holder().equals(playerUuid);
    }

    /**
     * The flag drop: announced with {@code messageKey}, dropped on the ground near the carrier
     * with its return timer running, and the carrier's penalties lifted.
     */
    private void dropCarriedFlag(int teamNumber, Player carrier, String messageKey) {
        String teamName = teamNumber == 1 ? "Red" : "Blue";
        String colorTag = teamNumber == 1 ? "red" : "blue";
        Messages.broadcast(session.getPlayers(), messageKey,
                "color", colorTag,
                "team_name", teamName);

        dropFlagAtLocation(teamNumber, flagDropSpot(carrier));
        carrierLastGround.remove(carrier.getUniqueId());
        SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f, 0.5f);

        clearCarrierPenalties(carrier);

        // One flag is down again, so the both-flags-held block no longer applies.
        stalemateMsgShown.clear();
        blockedCarrierWarned.clear();
    }

    private void removeFlagIfCarriedByPlayer(int teamNumber, UUID playerUuid, Player player) {
        FlagState flag = flagStates.get(TeamColor.fromTeamNumber(teamNumber));
        if (flag == null || !flag.isHeld() || !flag.holder().equals(playerUuid)) {
            return;
        }

        String teamName = teamNumber == 1 ? "Red" : "Blue";
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Removing player " + player.getName() + " who was carrying " + teamName + " flag");

        if (flag.bannerDisplay() != null && !flag.bannerDisplay().isDead()) {
            if (flag.bannerDisplay().getVehicle() != null) {
                flag.bannerDisplay().getVehicle().removePassenger(flag.bannerDisplay());
            }
        }
        returnFlagToBase(teamNumber);

        clearCarrierPenalties(player);
    }

    /** A point ~1.5 blocks behind where the player was facing, so a dropped flag doesn't spawn in front of (or inside) whoever just killed them. */
    private Location behindPlayer(Player player) {
        Location loc = player.getLocation();
        return loc.clone().subtract(loc.getDirection().setY(0).normalize().multiply(1.5));
    }

    /**
     * Where a killed carrier's flag lands, placed like a Kill Confirm tag: on the ground and out
     * of any wall. It starts behind the carrier; a carrier who fell into the void drops it on the
     * ledge they last stood on, and one whose spot behind has no ground under it drops it where
     * they are.
     */
    private Location flagDropSpot(Player victim) {
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        int maxDepth = cfg.getCTFDropGroundSearchMaxDepth();
        Location lastGround = carrierLastGround.get(victim.getUniqueId());
        EntityDamageEvent lastDamage = victim.getLastDamageCause();
        boolean fellIntoVoid = lastDamage != null && lastDamage.getCause() == EntityDamageEvent.DamageCause.VOID;

        Location behind = behindPlayer(victim);
        Location start;
        if (fellIntoVoid && lastGround != null) {
            start = lastGround;
        } else if (DropSpotUtils.hasGroundBelow(behind, maxDepth)) {
            start = behind;
        } else if (DropSpotUtils.hasGroundBelow(victim.getLocation(), maxDepth) || lastGround == null) {
            start = victim.getLocation();
        } else {
            start = lastGround;
        }
        return DropSpotUtils.findSafeSpot(start, maxDepth, cfg.getCTFDropSafeSpotSearchRadius());
    }

    private void recordCarrierGround(UUID holder) {
        Player player = Bukkit.getPlayer(holder);
        if (player == null || !player.isOnGround()) return;
        if (!player.getLocation().subtract(0, 0.1, 0).getBlock().getType().isSolid()) return;
        carrierLastGround.put(holder, player.getLocation());
    }

    /**
     * The online players still holding a flag. A round often ends with one held - the other team
     * scores, or the timer runs out - and the carrier's penalties have to come off before the next
     * round, since only a capture, drop or death takes them off otherwise.
     */
    private List<Player> onlineCarriers() {
        List<Player> carriers = new ArrayList<>();
        for (FlagState flag : flagStates.values()) {
            if (flag == null || !flag.isHeld()) continue;
            Player holder = Bukkit.getPlayer(flag.holder());
            if (holder != null) carriers.add(holder);
        }
        return carriers;
    }

    /** Removes the flag-carrier slowness and glowing. */
    private void clearCarrierPenalties(Player player) {
        CashClashPlayer.removeEffect(player, PotionEffectType.SLOWNESS);
        CashClashPlayer.removeEffect(player, PotionEffectType.GLOWING);
    }

    private void cancelTask(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * Start task to show glowing effect on flag carriers every 5 seconds
     */
    private void startCarrierGlowEffect() {
        carrierGlowTask = FlagEffectsUtils.startCarrierGlowEffectTask(() -> flagStates);
    }

    /**
     * Remove all banners from players and move them back to their plates
     */
    private void removeBannersFromPlayers() {
        FlagBannerUtils.removeAllBannersFromPlayers(flagStates, this::cancelTask);
    }

    @Override
    public boolean isFinalStandActive() {
        return finalStandManager.isActive();
    }

    /**
     * Final Stand: the flags move to their closer Final Stand spots, the next capture wins the
     * round, everyone is on their last life, and carriers aren't silenced any more.
     */
    @Override
    public void onFinalStandActivated() {
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.final-stand-started");
        moveFlagsCloser();
        putPlayersOnLastLife();
    }

    /**
     * Sends each flag that has a Final Stand spot on this map ({@code /cc template set <id>
     * finalstandflag}) there for the rest of the round - its base and scoring circle move with
     * it, and a carrier drops it. The next round's banners go back to the usual spots.
     */
    private void moveFlagsCloser() {
        TemplateWorld template = session.getArenaTemplate();
        for (TeamColor color : TeamColor.values()) {
            Location spot = template != null ? template.getFinalStandFlag(color) : null;
            if (spot == null) {
                Messages.debug(DebugCategory.GAMEMODE, "[CTF] No Final Stand spot for the " + color.getDisplayName() + " flag - it stays where it is");
                continue;
            }

            FlagState flag = flagStates.get(color);
            Player carrier = flag != null && flag.isHeld() ? Bukkit.getPlayer(flag.holder()) : null;
            flagBaseLocations.put(color, LocationUtils.copyToWorld(spot, session.getGameWorld()));
            Block oldSpot = flagBlocks.get(color);
            if (oldSpot != null) oldSpot.setType(Material.COAL_BLOCK, false);
            placeFlagBlock(color, flagBaseLocations.get(color));
            returnFlagToBase(color.getTeamNumber());
            if (carrier != null) {
                clearCarrierPenalties(carrier);
            }
        }
    }

    @Override
    public void onSuddenDeathCycleEnded() {
        int team1Captures = suddenDeathCycleCaptures.getOrDefault(TeamColor.RED, 0);
        int team2Captures = suddenDeathCycleCaptures.getOrDefault(TeamColor.BLUE, 0);

        if (team1Captures != team2Captures) {
            suddenDeathWinningTeam = team1Captures > team2Captures ? 1 : 2;
            Messages.debug(DebugCategory.GAMEMODE, "[CTF] Sudden death cycle winner determined: Team " + suddenDeathWinningTeam + " with " + Math.max(team1Captures, team2Captures) + " captures");
        } else {
            Messages.debug(DebugCategory.GAMEMODE, "[CTF] Sudden death cycle tied " + team1Captures + "-" + team2Captures + "; restarting");
        }
    }

    @Override
    public void onSuddenDeathCycleRestart() {
        suddenDeathCycleCaptures.put(TeamColor.RED, 0);
        suddenDeathCycleCaptures.put(TeamColor.BLUE, 0);
        flagCaptures.put(TeamColor.RED, 0);
        flagCaptures.put(TeamColor.BLUE, 0);

        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                CashClashPlugin.getInstance().getScoreboardManager().updatePlayerScoreboard(p);
                Messages.send(p, "gamemode-ctf.sudden-death-timer-start");
            }
        }

        // The tie/restart chat message and sound are already sent once by
        // SuddenDeathManager#broadcastCycleRestartMessage() - don't duplicate them here.
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Sudden death capture counters and scoreboard indicators reset for next cycle");
    }

    @Override
    public String getSuddenDeathTiedRestartMessageKey() {
        return "gamemode-ctf.sudden-death-tied-restart";
    }

    @Override
    public SuddenDeathManager getSuddenDeathManager() {
        return suddenDeathManager;
    }

    @Override
    public FinalStandManager getFinalStandManager() {
        return finalStandManager;
    }

    /**
     * Start flag pickup task - checks if players are standing in flag capture circles
     * Players must stand in the circle for 3 seconds to pick up the flag
     */
    private void startFlagPickupTask() {
        flagPickupTask = SchedulerUtils.runTaskTimer(this::checkFlagPickupProgress, 0, 5);
    }

    /**
     * Check if a player is within the capture circle radius of a flag
     */
    private boolean isPlayerNearFlag(Player player, FlagState flag) {
        if (flag == null || flag.flagLoc() == null) return false;
        return FlagPickupValidator.isPlayerNearFlag(player, flag.flagLoc());
    }

    /**
     * Check if a player is inside a circular scoring zone around a banner/plate location.
     */
    private boolean isPlayerInScoringZone(Player player, Location bannerLoc) {
        return FlagPickupValidator.isPlayerInScoringZone(player, bannerLoc);
    }

    /**
     * Check if a player carrying enemy flag is in their own scoring area, where they score after
     * standing for the capture time - which only counts while their own flag is at base.
     *
     * @return true while the player is scoring there (or just scored)
     */
    private boolean tryHandleFlagCapture(Player player, int playerTeam, FlagState redFlag, FlagState blueFlag) {
        UUID playerUuid = player.getUniqueId();
        Location redBase = flagBaseLocations.get(TeamColor.RED);
        Location blueBase = flagBaseLocations.get(TeamColor.BLUE);
        if (redBase == null || blueBase == null) {
            return false;
        }

        // Neither side can score while both flags are held - a mutual stalemate.
        boolean bothFlagsHeld = redFlag.isHeld() && blueFlag.isHeld();
        if (bothFlagsHeld) {
            if (!stalemateMsgShown.contains(playerUuid)) {
                Messages.send(player, "gamemode-ctf.both-flags-held");
                stalemateMsgShown.add(playerUuid);
            }
            if (playerTeam == 1) {
                warnBlockedCarrier(player, blueFlag, redFlag, redBase);
            } else {
                warnBlockedCarrier(player, redFlag, blueFlag, blueBase);
            }
            return false;
        } else {
            stalemateMsgShown.remove(playerUuid);
            blockedCarrierWarned.remove(playerUuid);
        }

        // A team whose own flag is away from base - held or dropped and counting down -
        // cannot score, which is what rules out a double capture.
        if (playerTeam == 1 && redFlag.isHeld()) {
            return false;
        }
        if (playerTeam == 2 && blueFlag.isHeld()) {
            return false;
        }

        // Team 1 carries Team 2's (Blue) flag and scores at Team 1's (Red) plate.
        if (playerTeam == 1 && isDroppedFlagWaitingForReturn(1)) {
            return false;
        }
        if (playerTeam == 1 && blueFlag != null
                && blueFlag.isHeld()
                && playerUuid.equals(blueFlag.holder())
                && isPlayerInScoringZone(player, redBase)) {
            return progressCapture(player, 1);
        }

        // Team 2 carries Team 1's (Red) flag and scores at Team 2's (Blue) plate.
        if (playerTeam == 2 && isDroppedFlagWaitingForReturn(2)) {
            return false;
        }
        if (playerTeam == 2 && redFlag.isHeld() &&
                playerUuid.equals(redFlag.holder()) &&
                isPlayerInScoringZone(player, blueBase)) {
            return progressCapture(player, 2);
        }

        return false;
    }

    /**
     * One step of a carrier standing in their scoring circle: starts their timer on the first,
     * scores once it has run the capture time.
     */
    private boolean progressCapture(Player player, int teamNumber) {
        long now = session.now();
        long startedAt = captureStartedAt.computeIfAbsent(player.getUniqueId(), k -> now);
        if (now - startedAt >= FLAG_CAPTURE_DURATION_MS) {
            captureStartedAt.remove(player.getUniqueId());
            flagCapture(player, teamNumber);
        }
        return true;
    }

    /**
     * Tells a carrier standing on their own capture area while the enemy holds their flag who
     * they have to take out before they can score. Shown once per visit to the area rather than
     * on every check, which would restart the title four times a second.
     */
    private void warnBlockedCarrier(Player player, FlagState carriedFlag, FlagState ownFlag, Location ownBase) {
        UUID playerUuid = player.getUniqueId();
        if (!playerUuid.equals(carriedFlag.holder()) || !isPlayerInScoringZone(player, ownBase)) {
            blockedCarrierWarned.remove(playerUuid);
            return;
        }
        if (blockedCarrierWarned.contains(playerUuid)) return;

        Player enemyCarrier = Bukkit.getPlayer(ownFlag.holder());
        if (enemyCarrier == null) return;

        blockedCarrierWarned.add(playerUuid);
        Messages.sendTitle(player, "gamemode-ctf.kill-flag-carrier-title", "gamemode-ctf.kill-flag-carrier-subtitle",
                "name", enemyCarrier.getName());
    }

     /**
      * Reset flag holders and move banners back to plates after capture
      */
     private void resetFlagsAfterCapture(int teamNumber) {
         int enemyTeam = teamNumber == 1 ? 2 : 1;
         returnFlagToBase(enemyTeam);
     }

     private void returnFlagToBase(int teamNumber) {
         cancelFlagReturnTask(teamNumber);
         TeamColor color = TeamColor.fromTeamNumber(teamNumber);
         FlagState flag = flagStates.get(color);

         if (flag != null && flag.carryingTask() != null) {
             flag.carryingTask().cancel();
         }

         FlagBaseMechanicsUtils.returnFlagToBase(teamNumber, flagStates, flagBaseLocations);
         FlagState returnedFlag = flagStates.get(color);
         if (returnedFlag != null) {
             moveBannerBack(returnedFlag.bannerDisplay(), returnedFlag.getFlagLoc());
         }
     }

    private void cancelFlagReturnTask(int teamNumber) {
        TeamColor color = TeamColor.fromTeamNumber(teamNumber);
        BukkitTask task = flagReturnTasks.remove(color);
        if (task != null) {
            cancelTask(task);
        }
        flagReturnExpiry.remove(color);
        endOvertime(color);
    }

    /**
     * The flag's return timer ran out mid-pickup: it stays down, with "Overtime!" floating in the
     * middle of its circle ({@code overtime-text-height} above it), until {@link #endOvertime}.
     */
    private void startOvertime(TeamColor color) {
        overdueReturns.add(color);
        FlagState flag = flagStates.get(color);
        if (flag == null || flag.flagLoc() == null || flag.flagLoc().getWorld() == null || overtimeLabels.containsKey(color)) return;

        double height = CashClashPlugin.getInstance().getConfigManager().getCTFOvertimeTextHeight();
        Location at = flag.flagLoc().clone().add(0, height, 0);
        overtimeLabels.put(color, at.getWorld().spawn(at, TextDisplay.class, display -> {
            display.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-ctf.flag-overtime")));
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            display.setShadowed(false);
        }));
    }

    private void endOvertime(TeamColor color) {
        overdueReturns.remove(color);
        TextDisplay label = overtimeLabels.remove(color);
        if (label != null) label.remove();
    }

    private void clearAllOvertime() {
        for (TeamColor color : TeamColor.values()) {
            endOvertime(color);
        }
    }

    /**
     * A dropped flag goes home when its return timer runs out - unless someone is picking it up
     * right then, like an overtime KC tag: it then stays on the ground until they finish or step
     * out of the circle (see {@link #returnOverdueFlags}).
     */
    private void scheduleFlagReturnTimer(int teamNumber) {
        TeamColor color = TeamColor.fromTeamNumber(teamNumber);
        if (flagReturnTasks.containsKey(color)) {
            return;
        }
        flagReturnExpiry.put(color, session.now() + FLAG_RETURN_MS);

        BukkitTask returnTask = session.runTaskLater(() -> {
            flagReturnTasks.remove(color);
            if (isAnyonePickingUp(color)) {
                startOvertime(color);
                return;
            }
            returnFlagToBase(teamNumber);
        }, Math.max(1L, FLAG_RETURN_MS / 50L));
        flagReturnTasks.put(color, returnTask);
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Scheduled return timer for Team " + teamNumber + " flag to " + FLAG_RETURN_MS + "ms");
    }

     private boolean isDroppedFlagWaitingForReturn(int teamNumber) {
         return FlagBaseMechanicsUtils.isDroppedFlagWaitingForReturn(teamNumber, flagStates, flagBaseLocations, flagReturnExpiry);
     }

     private boolean isFlagAtBase(int teamNumber, FlagState flag) {
         Location base = flagBaseLocations.get(TeamColor.fromTeamNumber(teamNumber));
         Location flagLoc = flag != null ? flag.flagLoc() : null;
         if (base == null || flagLoc == null || base.getWorld() != flagLoc.getWorld()) {
             return false;
         }
         return flagLoc.distanceSquared(base) <= 0.25;
     }

    /**
     * Check flag pickup progress for all online players
     */
    private void checkFlagPickupProgress() {
        if (session.isPaused()) return;
        for (UUID playerUuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(playerUuid);
            boolean usingOverdrive = CashClashPlugin.getInstance().getCustomItemManager()
                    .getHandler(OverdriveHandler.class).isOverdriveInvincible(playerUuid);
            if (player == null || !player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR || usingOverdrive) {
                playerCircleTimestamps.remove(playerUuid);
                playerNearestFlagTeam.remove(playerUuid);
                captureStartedAt.remove(playerUuid);
                continue;
            }

            FlagState redFlag = flagStates.get(TeamColor.RED);
            FlagState blueFlag = flagStates.get(TeamColor.BLUE);

            int playerTeam = session.getPlayerTeam(player).getTeamNumber();

            if (tryHandleFlagCapture(player, playerTeam, redFlag, blueFlag)) {
                playerCircleTimestamps.remove(playerUuid);
                playerNearestFlagTeam.remove(playerUuid);
                continue;
            }
            captureStartedAt.remove(playerUuid);

            // Only the enemy team can pick a flag up, so the team check decides eligibility.
            Integer nearestTeam = null;
            boolean nearRedFlag = isPlayerNearFlag(player, redFlag);
            boolean nearBlueFlag = isPlayerNearFlag(player, blueFlag);

            if (nearRedFlag && !redFlag.isHeld() && playerTeam == 2) {
                nearestTeam = 1;
            }

            if (nearBlueFlag && !blueFlag.isHeld() && playerTeam == 1) {
                nearestTeam = 2;
            }

            if (nearestTeam != null) {
                long now = session.now();
                Long prevTime = playerCircleTimestamps.get(playerUuid);
                Integer prevTeam = playerNearestFlagTeam.get(playerUuid);

                if (prevTeam == null || !prevTeam.equals(nearestTeam)) {
                    // Entering a circle - or switching to a different one - restarts the timer.
                    playerCircleTimestamps.put(playerUuid, now);
                    playerNearestFlagTeam.put(playerUuid, nearestTeam);
                } else if (prevTime != null) {
                    long elapsedMs = now - prevTime;

                    if (elapsedMs >= FLAG_PICKUP_DURATION_MS) {
                        flagPickup(player, nearestTeam);
                        playerCircleTimestamps.remove(playerUuid);
                        playerNearestFlagTeam.remove(playerUuid);
                    }
                }
            } else {
                playerCircleTimestamps.remove(playerUuid);
                playerNearestFlagTeam.remove(playerUuid);
            }
        }
        returnOverdueFlags();
    }

    /**
     * Re-applies the boss bars: a dropped flag's return countdown for everyone in the game, except
     * players picking that flag up, who see their own pickup progress instead and drop back to the
     * return countdown, wherever it has got to, the moment they stop. A carrier standing in their
     * scoring circle sees their scoring progress, in the colour of the flag they carry.
     */
    private void updateFlagBars() {
        long now = session.now();
        for (TeamColor color : TeamColor.values()) {
            Long expiry = flagReturnExpiry.get(color);
            if (expiry == null) {
                flagBars.hideReturn(color);
            } else {
                flagBars.showReturn(color, expiry - now, FLAG_RETURN_MS, session.getPlayers(),
                        uuid -> isPickingUp(uuid, color));
            }
        }

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            Long scoringSince = captureStartedAt.get(uuid);
            Team team = session.getPlayerTeam(uuid);
            if (scoringSince != null && team != null) {
                TeamColor carriedFlag = TeamColor.fromTeamNumber(team.getTeamNumber()).opposite();
                flagBars.showProgress(player, carriedFlag, "gamemode-ctf.flag-capture-bar",
                        FLAG_CAPTURE_DURATION_MS - (now - scoringSince), FLAG_CAPTURE_DURATION_MS);
                continue;
            }

            Integer flagTeam = playerNearestFlagTeam.get(uuid);
            Long startedAt = playerCircleTimestamps.get(uuid);
            if (flagTeam == null || startedAt == null) {
                flagBars.hideProgress(player);
            } else {
                flagBars.showProgress(player, TeamColor.fromTeamNumber(flagTeam), "gamemode-ctf.flag-pickup-bar",
                        FLAG_PICKUP_DURATION_MS - (now - startedAt), FLAG_PICKUP_DURATION_MS);
            }
        }
    }

    private boolean isPickingUp(UUID playerUuid, TeamColor flag) {
        Integer flagTeam = playerNearestFlagTeam.get(playerUuid);
        return flagTeam != null && flagTeam == flag.getTeamNumber() && playerCircleTimestamps.containsKey(playerUuid);
    }

    private boolean isAnyonePickingUp(TeamColor flag) {
        return session.getPlayers().stream().anyMatch(uuid -> isPickingUp(uuid, flag));
    }

    /**
     * Sends home every flag whose return timer ran out mid-pickup, once nobody is picking it up.
     */
    private void returnOverdueFlags() {
        for (TeamColor color : new ArrayList<>(overdueReturns)) {
            if (!isAnyonePickingUp(color)) {
                returnFlagToBase(color.getTeamNumber());
            }
        }
    }

    /**
     * Apply extra heart to a player in CTF (for final stand)
     */
     private void applyExtraHeartCTF(Player player) {
         suddenDeathManager.applyExtraHeart(player);
     }

    /**
     * Enter sudden death immediately, including starting its cycle timer right away - used for
     * admin-forced testing, which bypasses the normal buy-phase/combat-phase split.
     */
    private void enterSuddenDeath() {
        suddenDeathManager.enterSuddenDeath();
        suddenDeathManager.startCycleTimer();
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Entering sudden death mode - match score is 3-3");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.sudden-death");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.sudden-death-timer-start");
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Entered sudden death - 3-minute sudden-death initial period started");
    }

     private void dropFlagAtLocation(int teamNumber, Location location) {
         TeamColor color = TeamColor.fromTeamNumber(teamNumber);
         FlagState flag = flagStates.get(color);
         if (flag == null || location == null) {
             return;
         }

         cancelFlagReturnTask(teamNumber);

         Location dropLocation = location.clone();
         if (dropLocation.getWorld() == null) {
             dropLocation.setWorld(session.getGameWorld());
         }

         if (flag.carryingTask() != null) {
             flag.carryingTask().cancel();
         }

         FlagBaseMechanicsUtils.dropFlagAtLocation(teamNumber, dropLocation, flagStates);
         FlagState droppedFlag = flagStates.get(color);

         moveBannerBack(flag.bannerDisplay(), droppedFlag.getFlagLoc());
         scheduleFlagReturnTimer(teamNumber);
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
        
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Prepared sudden death round - match score is 3-3.");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.sudden-death");
        Messages.broadcast(session.getPlayers(), "gamemode-ctf.sudden-death-timer-start");
    }

    /**
     * The carrier kill bonus, split across the carrier's team - or, in a sudden death round, an
     * extra heart each.
     */
    private void awardCarrierKillBonus(Team team, Player carrier) {
        long bonusPerPlayer = CARRIER_KILL_BONUS / 4;
        Messages.debug(DebugCategory.GAMEMODE, "[CTF] " + carrier.getName() + " earned the carrier kill bonus for Team " + team.getTeamNumber());
        session.getRewardManager().grantKillOrObjective(carrier, RewardType.OBJECTIVE_GAMEMODE_BONUS, 0);

        for (UUID uuid : team.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null) continue;
            playBonusFlourish(p);
            if (paysHeartBonuses()) {
                applyExtraHeartCTF(p);
                Messages.send(p, "gamemode-ctf.carrier-kill-bonus-heart");
            } else {
                session.getRewardManager().grant(p, RewardType.CTF_CARRIER_KILL_BONUS, bonusPerPlayer,
                        "amount", String.format("%,d", bonusPerPlayer));
            }
        }

        Messages.broadcast(session.getPlayers(), "gamemode-ctf.carrier-kill-bonus-broadcast",
                "player_name", carrier.getName(),
                "kills", String.valueOf(CARRIER_KILLS_PER_BONUS),
                "team_name", team.getTeamNumber() == 1 ? "Red" : "Blue");
    }

    /**
     * Start carrying task for flag - banner is attached to player's head and rotates with them
     * Uses a direct teleport approach for instant rotation with player
     */
    private void moveBannerToPlayer(BlockDisplay banner, Player player) {
        if (banner == null || banner.isDead() || !player.isOnline()) {
            return;
        }

        TeamColor teamColor = null;
        for (TeamColor color : TeamColor.values()) {
            FlagState flag = flagStates.get(color);
            if (flag != null && flag.bannerDisplay() == banner) {
                teamColor = color;
                break;
            }
        }

        if (teamColor == null) return;

        FlagState flagState = flagStates.get(teamColor);

        if (flagState.carryingTask() != null) {
            flagState.carryingTask().cancel();
        }

        final TeamColor finalTeamColor = teamColor;

        BukkitTask task = FlagBannerUtils.createCarryingTask(banner, player, () -> {
            FlagState current = flagStates.get(finalTeamColor);
            if (current != null && current.carryingTask() != null) {
                flagStates.put(finalTeamColor, current.withCarryingTask(null));
            }
        });

        FlagState updatedFlag = flagState.withCarryingTask(task);
        flagStates.put(teamColor, updatedFlag);

        Messages.debug(DebugCategory.GAMEMODE, "[CTF] Started carrying task for banner on " + player.getName());
    }

    /**
     * Stop carrying task and move banner back to plate
     */
    private void moveBannerBack(BlockDisplay banner, Location location) {
        if (banner == null || banner.isDead() || location == null) {
            return;
        }

        for (TeamColor color : TeamColor.values()) {
            FlagState flag = flagStates.get(color);
            if (flag != null && flag.bannerDisplay() == banner) {
                FlagBannerUtils.stopCarryingBanner(banner, location, flag.carryingTask());
                flagStates.put(color, flag.withCarryingTask(null));
                break;
            }
        }
    }

     /**
      * Start task to rotate banners
      */
     private void startBannerRotationTask() {
         if (bannerRotationTask != null) return;
         bannerRotationTask = SchedulerUtils.runTaskTimer(this::updateBannerRotations, 0, 1);
     }

      /**
       * Update banner rotations and particle effects for both flags
       */
      private void updateBannerRotations() {
          for (TeamColor color : TeamColor.values()) {
              FlagState flag = flagStates.get(color);

              if (flag != null) {
                  if (flag.isHeld() && flag.holder() != null) {
                      recordCarrierGround(flag.holder());
                      Location basePlate = flagBaseLocations.get(color);
                      if (basePlate != null) {
                          FlagBannerUtils.spawnBannerParticles(basePlate, 0);
                      }
                      continue;
                  }

                  // The flag's own location - its base, or wherever it was dropped.
                  Location centerPlate = flag.flagLoc() != null ? flag.flagLoc() : flagBaseLocations.get(color);
                  if (centerPlate == null) {
                      continue;
                  }

                  FlagState rotatedFlag = FlagBannerUtils.rotateBanner(flag, centerPlate);
                  flagStates.put(color, rotatedFlag);

                  FlagBannerUtils.spawnBannerParticles(centerPlate, color.getTeamNumber());
              }
          }
      }
}
