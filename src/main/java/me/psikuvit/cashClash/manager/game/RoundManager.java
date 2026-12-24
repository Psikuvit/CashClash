package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.manager.items.armor.FlamebringerSetHandler;
import me.psikuvit.cashClash.manager.items.armor.TectonicCapHandler;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.BloodwrenchHandler;
import me.psikuvit.cashClash.manager.items.mythic.CarlsBattleaxeHandler;
import me.psikuvit.cashClash.manager.items.mythic.ElectricEelHandler;
import me.psikuvit.cashClash.manager.items.mythic.GoblinSpearHandler;
import me.psikuvit.cashClash.manager.player.BonusManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.sequence.Sequences;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.SummaryUtils;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages round progression and timing
 */
public class RoundManager {

    // How long into the buy phase every player's equipment is re-sent (refreshEquipment)
    private static final long EQUIPMENT_REFRESH_DELAY_TICKS = 2L;

    private final GameSession session;
    private BukkitTask phaseTask;
    private int timeRemaining;
    private boolean buffSelectionPhase;
    private boolean shoppingRunning;

    public RoundManager(GameSession session) {
        this.session = session;
    }

    /**
     * Whether the buy phase proper is on: its timer is running, after any reveal sequence and
     * PTP's buff selection, until combat starts.
     */
    public boolean isShoppingRunning() {
        return shoppingRunning;
    }

    /**
     * Whether the presidents are picking their buffs. The session's state stays SHOPPING for
     * this phase, so this is the only way to tell it apart.
     */
    public boolean isBuffSelectionPhase() {
        return buffSelectionPhase;
    }

    public void startShoppingPhase(int roundNumber) {
        Messages.debug(DebugCategory.GAME,"Starting shopping phase for round " + roundNumber + " in session " + session.getSessionId());
        shoppingRunning = false;

        // Get players to the shop area before any freeze/reveal sequence plays (PTP
        // president reveal, sudden death) so they aren't blind/frozen wherever they
        // happened to be standing.
        teleportToBuyPhase();

        prepareSuddenDeathRoundIfNeeded(roundNumber);
    }

    /**
     * Physically teleport all players to their team's shop area. Safe to call multiple
     * times per round (e.g. once up front before any freeze/reveal sequence, then again
     * once the actual shopping/buff-selection phase begins) - re-teleporting a player who's
     * already there is a no-op in practice.
     */
    public void teleportToBuyPhase() {
        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) teleportToBuyPhase(p);
        }
    }

    /**
     * Sends one player to their team's shop area - the round's buy phase spot, also where a
     * player rejoining during the buy phase lands.
     */
    public void teleportToBuyPhase(Player p) {
        Arena arena = CashClashPlugin.getInstance().getArenaManager().getArena(session.getArenaNumber());
        if (arena == null || session.getGameWorld() == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(arena.getTemplateId());
        if (tpl == null) return;
        World copiedWorld = session.getGameWorld();

        Location destTemplate = shopSpot(p, tpl);

        if (destTemplate == null) {
            Messages.send(p, "round.shopping-area-missing");
            destTemplate = tpl.getSpectatorSpawn();
        }

        if (destTemplate != null) {
            Location dest = LocationUtils.copyToWorld(destTemplate, copiedWorld);
            p.setGameMode(GameMode.SURVIVAL);
            p.teleport(dest);
            p.closeInventory();
        }
        resetCooldowns(p);
    }

    /**
     * A player's own spot in their team's shop area, one per teammate, or the team's first one
     * where the map doesn't have theirs.
     */
    private Location shopSpot(Player p, TemplateWorld tpl) {
        Team team = session.getPlayerTeam(p);
        if (team == null) return null;
        TeamColor color = TeamColor.fromTeamNumber(team.getTeamNumber());
        int index = team.getPlayers().stream().sorted().toList().indexOf(p.getUniqueId());
        Location spot = tpl.getShopSpawn(color, index % TemplateWorld.SHOP_SPOTS + 1);
        return spot != null ? spot : tpl.getShopSpawn(color, 1);
    }

    /**
     * Re-sends every player's armor and held items, to themselves and to everyone who can see
     * them, a moment into the buy phase: after the teleport and the armor changes there a client
     * can keep drawing a piece as missing - an invisible helmet - until its slot is clicked.
     */
    private void refreshEquipment() {
        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !p.isOnline()) continue;

            p.updateInventory();
            Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);
            for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                    EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                equipment.put(slot, p.getInventory().getItem(slot));
            }
            for (Player viewer : p.getWorld().getPlayers()) {
                if (!viewer.equals(p) && viewer.canSee(p)) viewer.sendEquipmentChange(p, equipment);
            }
        }
    }

    /**
     * Puts every item cooldown back to zero for the buy phase, so nothing is left counting down
     * on the action bar: the shared cooldowns, the charge timers Tectonic Cap and Electric Eel
     * keep themselves, and the gray overlays on the hotbar. Dragon Scales go too, as those charged
     * in the practice range would otherwise carry into a match. A Taunt, Tidy Up or spin still
     * running is ended first, as its cooldown starts when it ends.
     */
    public void resetCooldowns(Player p) {
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        plugin.getMythicItemManager().getHandler(AlchemistWandHandler.class).cleanupPlayer(p);
        plugin.getMythicItemManager().getHandler(CarlsBattleaxeHandler.class).stopSpin(p);
        plugin.getCooldownManager().clearAllCooldowns(p.getUniqueId());
        plugin.getCustomArmorManager().getHandler(TectonicCapHandler.class).resetCharges(p.getUniqueId());
        plugin.getCustomArmorManager().getHandler(DragonSetHandler.class).resetCharges(p.getUniqueId());
        plugin.getMythicItemManager().getHandler(ElectricEelHandler.class).resetCharges(p.getUniqueId());
        plugin.getMythicItemManager().getHandler(GoblinSpearHandler.class).resetVoidCooldown(p.getUniqueId());
        plugin.getMythicItemManager().getHandler(BloodwrenchHandler.class).resetHits(p.getUniqueId());
        for (NamespacedKey group : Keys.COOLDOWN_GROUPS) {
            p.setCooldown(group, 0);
        }
    }

    /**
     * Begins the actual buy phase for a round: for Protect the President, reveals the
     * president to each team first, then starts the appropriate phase.
     */
    private void beginBuyPhase(int roundNumber) {
        if (session.getGamemode() instanceof ProtectThePresidentGamemode ptp) {
            // Selection happens now so the reveal sequence shows a settled name
            ptp.selectPresidentsForRound();
            session.getSequenceManager().play(Sequences.presidentReveal(ptp, roundNumber), true, () -> {
                ptp.beginBuffSelectionPhase();
                startPhase(roundNumber, GameState.BUFF_SELECTION);
            });
            return;
        }

        // Run shopping phase directly
        startPhase(roundNumber, GameState.SHOPPING);
    }

    /**
     * PAUSED: sudden death's own rules are switched off - a 3-3 round is a normal round. Only
     * its announcement still plays, in that round's buy phase and every one after a drawn
     * round: it blinds and freezes everyone like the other reveals, and the buy phase (and its
     * timer) only begins once it's over.
     */
    private void prepareSuddenDeathRoundIfNeeded(int roundNumber) {
        if (session.getGamemode() == null || !session.isSuddenDeathRound()) {
            beginBuyPhase(roundNumber);
            return;
        }

        // session.getGamemode().prepareSuddenDeathRound();
        session.getSequenceManager().play(Sequences.suddenDeath(), true, () -> beginBuyPhase(roundNumber));
    }

    /**
     * Common phase startup logic.
     * Handles setup for both buff selection and shopping phases.
     * Teleports players, sets up the environment, and starts the appropriate timer.
     */
    private void startPhase(int roundNumber, GameState phaseType) {
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }
        buffSelectionPhase = phaseType == GameState.BUFF_SELECTION;
        shoppingRunning = phaseType == GameState.SHOPPING;

        // Set duration based on phase type
        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        if (phaseType == GameState.BUFF_SELECTION) {
            timeRemaining = config.getBuffSelectionDuration();
        } else {
            timeRemaining = session.isDuel() ? config.getDuelBuySeconds() : config.getShoppingPhaseDuration();
        }
        Messages.debug(DebugCategory.GAME, "Round " + roundNumber + " " + phaseType + " phase: " + timeRemaining + "s");

        // Broadcast phase messages
        if (phaseType == GameState.BUFF_SELECTION) {
            Messages.broadcast(session.getPlayers(), "round.buff-selection-title",
                "round", String.valueOf(roundNumber));
            Messages.broadcast(session.getPlayers(), "round.buff-selection-time");
        } else {
            if (!session.isDuel()) Messages.broadcast(session.getPlayers(), "round.shopping-phase-title",
                "round", String.valueOf(roundNumber));
            Messages.broadcast(session.getPlayers(), "round.shopping-phase-time",
                "time_remaining", String.valueOf(timeRemaining));
            // A duel hands out its coins once, up front
            if (!session.isDuel()) EconomyManager.payRoundShare(session);
        }

        // Players are already teleported to their team's shop area by teleportToBuyPhase()
        // (called before any freeze/reveal sequence up in startShoppingPhase()). Re-teleport
        // here too in case a player wasn't online for that earlier call, then heal/refill for
        // the shopping phase specifically.
        teleportToBuyPhase();

        Team teamRed = session.getTeamRed();
        Team teamBlue = session.getTeamBlue();

        if (phaseType == GameState.SHOPPING) {
            // Before the refill: an active cloak holds the off hand, where a bucket may be
            CashClashPlugin.getInstance().getCustomItemManager().getHandler(InvisCloakHandler.class).disableAll();
            CashClashPlugin.getInstance().getMythicItemManager().getHandler(GoblinSpearHandler.class).returnToOwner(session);
            for (UUID uuid : session.getPlayers()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline()) continue;

                CashClashPlayer.healToFull(p);
                p.setFoodLevel(20);
                p.setSaturation(0.0f);
                KitService.restoreStarterArmor(p);
                if (roundNumber > 1) KitService.restoreBuckets(p);
                if (!session.isDuel()) EconomyManager.sendRoundEarnings(session, p);
            }
            SchedulerUtils.runTaskLater(this::refreshEquipment, EQUIPMENT_REFRESH_DELAY_TICKS);
        }

        // Start the appropriate phase timer
        if (phaseType == GameState.BUFF_SELECTION) {
            startBuffSelectionTimer(roundNumber);
        } else {
            // Notify gamemode when shopping phase starts (for cleanup, banner removal, etc.)
            if (session.getGamemode() instanceof CaptureTheFlagGamemode ctf) {
                ctf.onShoppingPhaseStart();
            }
            startShoppingTimer(teamRed, teamBlue);
        }
    }

    /**
     * Timer logic for buff selection phase
     */
    private void startBuffSelectionTimer(int roundNumber) {
        int warningSeconds = CashClashPlugin.getInstance().getConfigManager().getPhaseCountdownWarningSeconds();
        phaseTask = SchedulerUtils.runTaskTimer(() -> {
            if (session.isPaused()) return;
            timeRemaining--;

            if (timeRemaining <= warningSeconds && timeRemaining > 0) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
            }

            if (timeRemaining <= 0) {
                endBuffSelectionPhase(roundNumber);
            }
        }, 0, 20L);
    }

    /**
     * Timer logic for shopping phase
     */
    private void startShoppingTimer(Team teamRed, Team teamBlue) {
        int warningSeconds = CashClashPlugin.getInstance().getConfigManager().getPhaseCountdownWarningSeconds();
        phaseTask = SchedulerUtils.runTaskTimer(() -> {
            if (session.isPaused()) return;
            if (teamRed.isTeamReady() && teamBlue.isTeamReady()) {
                Messages.broadcast(session.getPlayers(), "round.both-teams-ready");
                endShoppingPhase();
                return;
            }
            timeRemaining--;

            if (timeRemaining <= warningSeconds && timeRemaining > 0) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
            }

            if (timeRemaining <= 0) {
                endShoppingPhase();
            } else if (timeRemaining <= warningSeconds) {
                Messages.broadcast(session.getPlayers(), "round.shopping-countdown",
                    "time_remaining", String.valueOf(timeRemaining));
            }
        }, 0, 20L);
    }

    /**
     * Called when buff selection phase ends.
     * Transitions to shopping phase.
     */
    private void endBuffSelectionPhase(int roundNumber) {
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }

        Messages.broadcast(session.getPlayers(), "round.buff-selection-complete");

        // Start the shopping phase
        startPhase(roundNumber, GameState.SHOPPING);
    }

    public void endShoppingPhase() {
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }
        shoppingRunning = false;
        Messages.debug(DebugCategory.GAME, "Buy phase over with " + timeRemaining + "s left");

        // Unready all players when combat phase starts
        Team teamRed = session.getTeamRed();
        Team teamBlue = session.getTeamBlue();
        teamRed.resetReadyStatus();
        teamBlue.resetReadyStatus();

        // Close all player inventories/shops when combat starts
        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                p.closeInventory();
            }
        }

        Messages.broadcast(session.getPlayers(), "round.combat-phase-starting");
        session.startCombatPhase();
        startCombatPhase();
    }

    public void startCombatPhase() {
        Messages.debug(DebugCategory.GAME,"Starting combat phase for round " + session.getCurrentRound() + " in session " + session.getSessionId());
        // ensure previous task is cancelled to avoid double timers
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }

        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        boolean suddenDeathRound = session.getGamemode() != null
                && session.getGamemode().getSuddenDeathManager().isInSuddenDeath();
        int suddenDeathPhaseSeconds = config.getSuddenDeathPhaseDuration();
        int warningSeconds = config.getPhaseCountdownWarningSeconds();
        Gamemode roundGamemode = session.getGamemode();
        timeRemaining = suddenDeathRound ? suddenDeathPhaseSeconds
                : roundGamemode != null ? roundGamemode.getCombatPhaseDuration(session.getCurrentRound()) : config.getCombatPhaseDuration();
        Messages.debug(DebugCategory.GAME, "Combat phase: " + timeRemaining + "s");

        // fireDamage can be switched off on a loaded world from outside the plugin - lava then stops hurting
        if (session.getGameWorld() != null) {
            session.getGameWorld().setGameRule(GameRule.FIRE_DAMAGE, true);
        }

        float startSaturation = (float) config.getRoundStartSaturation();
        for (UUID uuid : session.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) p.setSaturation(startSaturation);
        }

        // Teammate outlines, visible only to each player's own team (Feature #7-8)
        CashClashPlugin.getInstance().getTeamOutlineManager().showOutlines(session);
        if (roundGamemode == null || !roundGamemode.playsOwnCombatStart()) playCombatStart();
        int timeWarningSeconds = config.getCombatTimeWarningSeconds();

        // Start countdown
        phaseTask = SchedulerUtils.runTaskTimer(() -> {
            if (session.isPaused()) return;
            Gamemode gamemode = session.getGamemode();
            boolean finalStandActive = gamemode != null && (gamemode.isFinalStandActive() || gamemode.holdsRoundTimer());
            if (!finalStandActive) {
                timeRemaining--;
            }

            if (!finalStandActive && timeRemaining <= 0) {
                if (suddenDeathRound) {
                    timeRemaining = suddenDeathPhaseSeconds;
                    Messages.debug(DebugCategory.GAME, "Sudden death cycle expired; restarting combat timer for the next cycle");
                } else if (gamemode == null || !gamemode.onRoundTimerExpired()) {
                    resolveRoundOnTimer();
                    return;
                }
            } else if (!finalStandActive && timeRemaining <= warningSeconds) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
                Messages.broadcast(session.getPlayers(), "round.combat-countdown",
                    "time_remaining", String.valueOf(timeRemaining));
            } else if (!finalStandActive && timeRemaining == timeWarningSeconds) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.0f);
                Messages.broadcast(session.getPlayers(), "round.time-warning",
                    "seconds", String.valueOf(timeWarningSeconds));
            }

            // Check armor effects for all players (Flamebringer fire)
            for (UUID uuid : session.getPlayers()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null && p.isOnline()) {
                    CashClashPlugin.getInstance().getCustomArmorManager().getHandler(FlamebringerSetHandler.class).onFlamebringerFireTick(p);
                }
            }

            // Check win conditions
            checkWinCondition();
        }, 0, 20L);
    }

    /**
     * "ROUND N" - "DUEL!" in a duel - with "Fight!" under it, and the goat horn.
     */
    public void playCombatStart() {
        session.getSequenceManager().playUntracked(session.isDuel() ? Sequences.duelStart() : Sequences.combatStart(session.getCurrentRound()));
        float volume = CashClashPlugin.getInstance().getConfigManager().getRoundStartHornVolume();
        // a tick after the combat teleport, and from each player's own body: a sound left at the
        // spot they were teleported away from goes silent
        SchedulerUtils.runTaskLater(() -> {
            Messages.debug(DebugCategory.GAME,"Combat start horn, round " + session.getCurrentRound() + ", to "
                    + session.getPlayers().size() + " player(s) at volume " + volume);
            SoundUtils.playFollowing(session.getPlayers(), Sound.ITEM_GOAT_HORN_SOUND_0, volume, 1.0f);
        }, 1L);
    }

    public void endCombatPhase(int winningTeam) {
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }
        session.setRoundEnding(true);

        SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.2f, 1.4f);

        Messages.broadcast(session.getPlayers(), "round.round-ended",
            "round", String.valueOf(session.getCurrentRound()));

        BonusManager bonusManager = session.getBonusManager();
        if (bonusManager != null) {
            bonusManager.awardEndRoundBonuses();
        }

        EconomyManager.resolveRoundInvestments(session);

        // The last round's goes out with the end-of-game messages
        if (session.hasRoundsLeft()) SummaryUtils.sendRoundSummaries(session, winningTeam, false);

        // Hold the win/loss result on screen (shopping-phase-parity restrictions + damage
        // off, movement stays free) before moving to the next round or ending the game.
        session.getSequenceManager().playRestricted(Sequences.roundEnd(winningTeam), () -> {
            if (!session.hasRoundsLeft()) {
                session.end();
            } else {
                SchedulerUtils.runTaskLater(session::nextRound, 20L);
            }
        });
    }

    /**
     * Ends the round once the gamemode has a result - its win condition, or a draw when both
     * teams met it on the same tick - or once a team is out of lives. Both teams out at once
     * (e.g. trading the last kills on the same tick) is a draw too. A duel settles itself
     * ({@link GameSession#decideDuel}).
     */
    private void checkWinCondition() {
        if (session.isDuel()) return;
        if (session.getGamemode() != null && session.getGamemode().checkGameWinner()) {
            int winnerTeam = session.getGamemode().getWinningTeam();
            if (winnerTeam > 0) {
                String winnerName = winnerTeam == 1 ? session.getTeamRed().getName() : session.getTeamBlue().getName();
                Messages.broadcast(session.getPlayers(), "round.team-wins-round",
                        "team_name", winnerName);
                awardRound(winnerTeam);
            } else {
                endRoundAsDraw();
            }
            return;
        }

        int teamRedAlive = countWithLivesLeft(session.getTeamRed());
        int teamBlueAlive = countWithLivesLeft(session.getTeamBlue());

        if (teamRedAlive == 0 && teamBlueAlive == 0) {
            endRoundAsDraw();
        } else if (teamRedAlive == 0) {
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.2f, 1.4f);
            Messages.broadcast(session.getPlayers(), "round.team-blue-wins");
            awardRound(2);
        } else if (teamBlueAlive == 0) {
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.2f, 1.4f);
            Messages.broadcast(session.getPlayers(), "round.team-red-wins");
            awardRound(1);
        }
    }

    /**
     * Gives {@code winnerTeam} the round - and the match, if that clinches it.
     */
    private void awardRound(int winnerTeam) {
        session.incrementRoundWins(winnerTeam);
        session.setRoundWinner(winnerTeam);
        Messages.debug(DebugCategory.GAME, "Round " + session.getCurrentRound() + " won by team " + winnerTeam + " with " + timeRemaining
                + "s left - rounds " + session.getRoundWins(1) + ":" + session.getRoundWins(2));
        if (checkGameEndCondition(winnerTeam)) {
            return;
        }
        endCombatPhase(winnerTeam);
    }

    /**
     * Nobody wins the round. It doesn't count toward the match, so a draw adds a round on the
     * end (a round 8 or later if it has to).
     */
    private void endRoundAsDraw() {
        Messages.debug(DebugCategory.GAME, "Round " + session.getCurrentRound() + " is a draw - rounds "
                + session.getRoundWins(1) + ":" + session.getRoundWins(2));
        Messages.broadcast(session.getPlayers(), "round.round-draw");
        session.setRoundWinner(0);
        endCombatPhase(0);
    }

    /**
     * Team members still in the round - out of lives means out until the next round.
     */
    private int countWithLivesLeft(Team team) {
        int count = 0;
        for (UUID uuid : team.getPlayers()) {
            CashClashPlayer ccp = session.getCashClashPlayer(uuid);
            if (ccp != null && ccp.getLives() > 0) count++;
        }
        return count;
    }

    /**
     * Check if the game should end early based on dynamic win condition
     * If the winning team needs fewer additional wins than rounds remaining, they've mathematically won
     * Returns true if game ends immediately, false if it continues
     */
    private boolean checkGameEndCondition(int winnerTeam) {
        int team1Wins = session.getRoundWins(1);
        int team2Wins = session.getRoundWins(2);
        int winnerWins = winnerTeam == 1 ? team1Wins : team2Wins;
        int loserWins = winnerTeam == 1 ? team2Wins : team1Wins;

        // Total rounds in the game
        int totalRounds = CashClashPlugin.getInstance().getConfigManager().getTotalRounds();
        int roundsPlayed = team1Wins + team2Wins;
        int roundsRemaining = totalRounds - roundsPlayed;

        // Wins needed for loser to tie
        int winsNeededToTie = winnerWins - loserWins;

        // If loser needs more wins to tie than rounds remaining, winner has won the game
        if (winsNeededToTie > roundsRemaining) {
            String winnerName = winnerTeam == 1 ? session.getTeamRed().getName() : session.getTeamBlue().getName();
            Messages.broadcast(session.getPlayers(), "round.team-wins-match",
                    "team_name", winnerName,
                    "score", winnerWins + "-" + loserWins);
            Messages.debug(DebugCategory.GAME,"Game ended early: " + winnerName + " wins " + winnerWins + "-" + loserWins +
                    " (" + winsNeededToTie + " wins needed to tie, only " + roundsRemaining + " rounds remain)");
            session.end();
            return true;
        }

        return false;
    }

    /**
     * The round's timer ran out with nobody having won outright: the team ahead on the objective
     * takes the round, and a level score goes to Final Stand.
     */
    private void resolveRoundOnTimer() {
        Gamemode gamemode = session.getGamemode();
        FinalStandManager finalStand = gamemode != null ? gamemode.getFinalStandManager() : null;
        if (finalStand == null) {
            endRoundAsDraw();
            return;
        }

        int leader = gamemode.getLeadingTeam();
        if (leader != 0) {
            String leaderName = leader == 1 ? session.getTeamRed().getName() : session.getTeamBlue().getName();
            Messages.broadcast(session.getPlayers(), "round.team-wins-round", "team_name", leaderName);
            awardRound(leader);
            return;
        }

        Messages.debug(DebugCategory.GAME, "Round timer ran out with the score level - Final Stand");
        finalStand.startUntilWin();
    }

    public void cleanup() {
        if (phaseTask != null) {
            phaseTask.cancel();
            phaseTask = null;
        }
    }

    public int getTimeRemaining() {
        return timeRemaining;
    }
}
