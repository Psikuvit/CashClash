package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.event.PlayerBackToGameEvent;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.impl.PayloadGamemode;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.FormatUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.SpawnZoneUtils;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Respawn timers: how long a death keeps a player spectating ({@code respawn-delay} plus the
 * seconds of the spawn zone they died in), the countdown title, and the respawn itself. Each
 * timer is kept as a deadline, so a player who leaves while it runs comes back to whatever is
 * left of it ({@link #resumeAfterRejoin}).
 */
public class RespawnManager implements Shutdownable {

    // A respawn countdown title outlives its one-second tick slightly, so the next number lands first
    private static final long RESPAWN_TITLE_STAY_MS = 1200L;

    private final ConfigManager configManager;
    private final GameManager gameManager;
    // player -> when their respawn timer runs out (their session's GameSession#now)
    private final Map<UUID, Long> deadlines;
    private final Map<UUID, BukkitTask> respawnTasks;
    private final Map<UUID, BukkitTask> countdownTasks;
    private final Map<UUID, RoundPenalty> roundPenalties;
    // player -> where their last death was
    private final Map<UUID, DeathZone> deathZones;

    public RespawnManager(ConfigManager configManager, GameManager gameManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
        this.roundPenalties = new ConcurrentHashMap<>();
        this.deathZones = new ConcurrentHashMap<>();
        this.deadlines = new ConcurrentHashMap<>();
        this.respawnTasks = new ConcurrentHashMap<>();
        this.countdownTasks = new ConcurrentHashMap<>();
    }

    /**
     * Records a death at {@code deathLocation} and returns the respawn timer it gives: every death
     * in a round adds the seconds of the zone it happened in (own zone, neutral, enemy zone) to
     * the player's timer, which starts each round at {@code respawn-delay}. Each death adds only
     * what its own spot is worth - an earlier death's zone never changes what a later one adds.
     * Payload has its own timer instead, {@code gamemodes.payload.respawn-seconds}, and while
     * {@code increase-payload-respawn-timer} is on each death after the first in a round adds its
     * seconds on top of the last one's.
     */
    public double recordDeath(Player player, GameSession session, Location deathLocation) {
        boolean payload = session.getGamemode() instanceof PayloadGamemode;
        UUID uuid = player.getUniqueId();
        if (payload) deathZones.put(uuid, DeathZone.PAYLOAD);
        if (payload && !configManager.isPayloadRespawnIncreasing()) return configManager.getPayloadRespawnSeconds();
        RoundPenalty earlier = roundPenalties.get(uuid);
        boolean sameRound = earlier != null && earlier.sessionId().equals(session.getSessionId())
                && earlier.round() == session.getCurrentRound();
        if (payload) {
            double added = sameRound ? earlier.seconds() + configManager.getPayloadRespawnIncreaseSeconds() : 0;
            roundPenalties.put(uuid, new RoundPenalty(session.getSessionId(), session.getCurrentRound(), added));
            return configManager.getPayloadRespawnSeconds() + added;
        }
        DeathZone zone = deathZone(player, session, deathLocation);
        deathZones.put(uuid, zone);
        double added = (sameRound ? earlier.seconds() : 0) + switch (zone) {
            case NONE, PAYLOAD -> 0;
            case OWN -> configManager.getRespawnDelayOwnZone();
            case NEUTRAL -> configManager.getRespawnDelayNeutralZone();
            case ENEMY -> configManager.getRespawnDelayEnemyZone();
        };

        roundPenalties.put(uuid, new RoundPenalty(session.getSessionId(), session.getCurrentRound(), added));
        return configManager.getRespawnDelay() + added;
    }

    /** The seconds a player's deaths in one round of one game have added to their timer. */
    private record RoundPenalty(UUID sessionId, int round, double seconds) {}

    /** Where a death happened, for its respawn seconds and the colour of its countdown title. */
    private enum DeathZone {
        NONE("neutral"),
        PAYLOAD("payload"),
        OWN("own"),
        NEUTRAL("neutral"),
        ENEMY("enemy");

        private final String colourKey;

        DeathZone(String colourKey) {
            this.colourKey = colourKey;
        }
    }

    /**
     * Whether a death happened in your own team's zone, in the neutral zone or in the enemy's
     * zone. Height doesn't count, and a death on a line counts as inside its zone. NONE until both
     * teams have both lines.
     */
    private DeathZone deathZone(Player player, GameSession session, Location deathLocation) {
        TemplateWorld template = session.getArenaTemplate();
        Team team = session.getPlayerTeam(player);
        if (team == null || !SpawnZoneUtils.hasZones(template)) return DeathZone.NONE;

        TeamColor own = TeamColor.fromTeamNumber(team.getTeamNumber());
        if (SpawnZoneUtils.isInZone(template, own, deathLocation)) return DeathZone.OWN;
        if (SpawnZoneUtils.isInZone(template, own.opposite(), deathLocation)) return DeathZone.ENEMY;
        return DeathZone.NEUTRAL;
    }

    /**
     * Starts a spectating player's respawn timer: the "respawning in" message, the countdown
     * title, and the respawn once it runs out.
     */
    public void startRespawnTimer(Player player, GameSession session, double seconds) {
        UUID uuid = player.getUniqueId();
        cancel(uuid);
        deadlines.put(uuid, session.now() + Math.round(seconds * 1000));
        Messages.debug(player, DebugCategory.PLAYER, "Respawn timer started: " + seconds + "s");

        Messages.send(player, "listener.respawn-delay", "seconds", FormatUtils.formatDecimal(seconds, 2));
        track(countdownTasks, uuid, startCountdown(player, seconds));
        track(respawnTasks, uuid, session.runTaskLater(() -> respawn(uuid), Math.max(1L, Math.round(seconds * 20))));
    }

    private static void track(Map<UUID, BukkitTask> tasks, UUID uuid, BukkitTask task) {
        if (task != null) tasks.put(uuid, task);
    }

    /**
     * When the player's running respawn timer ends (on their session's {@code GameSession#now}), or 0 if they aren't waiting on one.
     */
    public long getDeadline(UUID uuid) {
        return deadlines.getOrDefault(uuid, 0L);
    }

    /**
     * Stops a player's respawn timer, e.g. as they leave the game - {@link #getDeadline} has to be
     * read before this to carry it over to a rejoin.
     */
    public void cancel(UUID uuid) {
        deadlines.remove(uuid);
        BukkitTask respawn = respawnTasks.remove(uuid);
        if (respawn != null) {
            respawn.cancel();
            Messages.debug(Bukkit.getPlayer(uuid), DebugCategory.PLAYER, "Respawn timer stopped");
        }
        BukkitTask countdown = countdownTasks.remove(uuid);
        if (countdown != null) countdown.cancel();
    }

    /**
     * Puts a player rejoining during the combat round they left in back where leaving left them,
     * so leaving can't skip a respawn timer: a player who left while waiting on one is put back
     * spectating where they were, for whatever is left of it (none left: false, they come back at
     * the spawn as usual). Leaving alive counts as a normal death where they stood. Out of lives,
     * or in a round nobody respawns in, they spectate for the rest of it.
     *
     * @return whether they were put back spectating, rather than at their spawn
     */
    public boolean resumeAfterRejoin(Player player, GameSession session, RejoinData data, CashClashPlayer ccp) {
        if (session.getState() != GameState.COMBAT || session.isRoundEnding()) return false;
        if (data.leftRound() != session.getCurrentRound() || data.leftAt() == null) return false;

        Location spot = data.leftAt();
        boolean waiting = data.respawnAt() > 0;
        boolean leftAlive = !waiting && data.lives() > 0;
        Messages.debug(player, DebugCategory.PLAYER, "Back in the round they left - " + (waiting
                ? "was waiting to respawn, " + (data.respawnAt() - session.now()) + "ms left"
                : leftAlive ? "left alive, counts as a death" : "was out of lives"));
        if (leftAlive) ccp.handleDeath();

        Gamemode gamemode = session.getGamemode();
        boolean respawnAllowed = gamemode == null || gamemode.allowsRespawn();
        if (ccp.getLives() <= 0 || !respawnAllowed) {
            ccp.setLives(0);
            spectate(player, spot, leftAlive);
            if (leftAlive) Messages.sendTitle(player, "listener.you-died-title", null);
            Messages.send(player, respawnAllowed ? "listener.out-of-lives" : "listener.no-respawn-final-stand");
            return true;
        }

        double seconds;
        if (waiting) {
            long leftMs = data.respawnAt() - session.now();
            if (leftMs <= 0) return false;
            seconds = Math.ceil(leftMs / 1000.0);
        } else {
            seconds = recordDeath(player, session, spot);
        }

        spectate(player, spot, leftAlive);
        startRespawnTimer(player, session, seconds);
        return true;
    }

    private void spectate(Player player, Location spot, boolean rise) {
        player.setGameMode(GameMode.SPECTATOR);
        player.teleport(spot);
        if (rise) riseSpectator(player);
    }

    /**
     * "Respawning in N seconds" as a title, counting down once a second until the respawn. Each
     * title stays a little past the next tick and never fades in, so the count reads as one
     * steady title; it stops if the round's combat ends first. A timer with a fraction shows it
     * until that's over, then whole seconds (6.5, 6, 5...). Its colour says where the death
     * was: {@code respawn-title-colour-own}, {@code -neutral} or {@code -enemy}.
     */
    private BukkitTask startCountdown(Player player, double seconds) {
        Title.Times times = Title.Times.times(Duration.ZERO, Duration.ofMillis(RESPAWN_TITLE_STAY_MS),
                Duration.ofMillis(configManager.getDefaultTitleFadeOutMs()));
        String colour = CashClashPlugin.getInstance().getMessagesConfig().getRaw("listener.respawn-title-colour-"
                + deathZones.getOrDefault(player.getUniqueId(), DeathZone.NONE).colourKey);
        Messages.debug(player, DebugCategory.PLAYER,"Respawn title: died in " + deathZones.getOrDefault(player.getUniqueId(), DeathZone.NONE)
                + " zone, text colour " + colour + ", number white");

        int wholeSeconds = (int) seconds;
        long fractionTicks = Math.round((seconds - wholeSeconds) * 20);
        if (fractionTicks > 0) {
            Messages.sendTitle(player, "listener.respawn-countdown-title-zone", null, times,
                    "seconds", FormatUtils.formatDecimal(seconds, 2), "colour", colour);
        }

        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int remaining = wholeSeconds;

            @Override
            public void run() {
                GameSession session = gameManager.getPlayerSession(player);
                if (remaining <= 0 || !player.isOnline() || session == null || session.getState() != GameState.COMBAT
                        || session.isRoundEnding() || (session.getGamemode() != null && !session.getGamemode().allowsRespawn())) {
                    cancel();
                    return;
                }
                if (session.isPaused()) return;
                String titleKey = remaining == 1 ? "listener.respawn-countdown-title-zone-one" : "listener.respawn-countdown-title-zone";
                Messages.sendTitle(player, titleKey, null, times, "seconds", String.valueOf(remaining), "colour", colour);
                remaining--;
            }
        }, fractionTicks, 20L);
    }

    /**
     * Final Stand: everyone in the game still waiting out a respawn timer comes back at once - even
     * in PTP, where nobody respawns after that.
     */
    public void respawnWaitingNow(GameSession session) {
        for (UUID uuid : List.copyOf(deadlines.keySet())) {
            if (!session.getPlayers().contains(uuid)) continue;
            cancel(uuid);
            respawn(uuid, true);
        }
    }

    private void respawn(UUID uuid) {
        respawn(uuid, false);
    }

    /**
     * @param instant a Final Stand respawn ({@link #respawnWaitingNow}), which skips the gamemode's
     *                no-respawn rule and says so
     */
    private void respawn(UUID uuid, boolean instant) {
        respawnTasks.remove(uuid);
        countdownTasks.remove(uuid);
        deadlines.remove(uuid);

        Player player = Bukkit.getPlayer(uuid);
        if (player == null) return;
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null) return;

        if (session.getState() != GameState.COMBAT || session.isRoundEnding()) {
            Messages.send(player, "listener.round-ended-no-respawn");
            return;
        }

        Gamemode gamemode = session.getGamemode();
        if (!instant && gamemode != null && !gamemode.allowsRespawn()) {
            CashClashPlayer ccp = session.getCashClashPlayer(uuid);
            if (ccp != null) ccp.setLives(0);
            Messages.send(player, "listener.no-respawn-final-stand");
            return;
        }

        int respawnProtectionSec = configManager.getRespawnProtection();
        Messages.debug(player, DebugCategory.PLAYER,"Respawning " + player.getName() + " with " + respawnProtectionSec + "s protection");

        Location spawnLocation = session.getSpawnForPlayer(uuid);
        if (spawnLocation != null) player.teleport(spawnLocation);

        CashClashPlayer ccp = session.getCashClashPlayer(uuid);
        if (ccp != null) {
            ccp.applyHealth();
            ccp.healToFull();
            ccp.setRespawnProtection(respawnProtectionSec * 1000L);
        }
        player.setFoodLevel(20);
        player.setGameMode(GameMode.SURVIVAL);
        player.clearTitle();
        Messages.send(player, instant ? "listener.respawned-instantly" : "listener.respawned");

        Bukkit.getPluginManager().callEvent(new PlayerBackToGameEvent(player));
    }

    /**
     * Rises a freshly-spectating player a short distance straight up, instead of dropping them
     * motionless at the spectator location - fast at the start and easing off toward the top, so
     * it reads as an upward boost rather than a slow elevator ride, and gets them up to a
     * spectating vantage point over the fight quickly. Spectators aren't subject to normal
     * velocity/gravity, so this is animated via incremental teleports rather than
     * {@code setVelocity}. Y is driven off the original death location so it isn't thrown off by
     * the player freely flying around mid-animation (spectators can move); X/Z/facing are read
     * fresh each tick so their own movement/looking still works normally. Self-cancels if the
     * player leaves spectator mode (e.g. respawned) before it finishes.
     */
    public void riseSpectator(Player player) {
        double totalHeight = configManager.getDeathSpectatorRiseHeight();
        int totalTicks = configManager.getDeathSpectatorRiseTicks();
        double baseY = player.getLocation().getY();

        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.getGameMode() != GameMode.SPECTATOR || ticks >= totalTicks) {
                    cancel();
                    return;
                }
                ticks++;
                double progress = (double) ticks / totalTicks;
                // Ease-out (1 - (1-x)^2): most of the climb happens in the first few ticks, then
                // eases off - a boost, not a steady lift.
                double eased = 1 - Math.pow(1 - progress, 2);
                Location current = player.getLocation();
                current.setY(baseY + totalHeight * eased);
                player.teleport(current);
            }
        }, 0L, 1L);
    }

    @Override
    public void shutdown() {
        respawnTasks.values().forEach(BukkitTask::cancel);
        countdownTasks.values().forEach(BukkitTask::cancel);
        respawnTasks.clear();
        countdownTasks.clear();
        deadlines.clear();
        roundPenalties.clear();
    }
}
