package me.psikuvit.cashClash.gamemode.impl;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.PayloadCheckpoint;
import me.psikuvit.cashClash.arena.PayloadPoint;
import me.psikuvit.cashClash.arena.PayloadTrail;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.SuddenDeathManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.sequence.Sequences;
import me.psikuvit.cashClash.util.FormatUtils;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.payload.PayloadAnimation;
import me.psikuvit.cashClash.util.game.payload.PayloadCart;
import me.psikuvit.cashClash.util.game.payload.PayloadPath;
import me.psikuvit.cashClash.util.game.payload.PayloadProjectiles;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Payload: red attacks and blue defends for the whole game. Each round the attackers push the
 * payload along the current checkpoint's route; getting it to the end wins them the round and
 * moves the next round on to the next checkpoint, and the defenders win the round by running the
 * timer out. First to 4 - the attackers by finishing the whole route, the defenders by stopping
 * it 4 times.
 * <p>
 * Every combat phase opens with the defenders' setup time: the attackers are walled into their
 * spawn by the checkpoint's red concrete and the round's timer waits. The payload moves forward
 * while attackers alone are on it, holds while it's contested, and rolls back after
 * {@code rollback-delay-seconds} with no attacker on it. A timer that runs out with an attacker
 * on the payload goes to overtime instead. There's no Final Stand, sudden death or bonus of its
 * own - its money comes from its own round pools ({@code economy.gamemode-round-pools.payload}).
 */
public class PayloadGamemode extends Gamemode {

    public static final int ATTACKERS = 1;
    public static final int DEFENDERS = 2;

    private static final Messages.DebugCategory DEBUG = Messages.DebugCategory.PAYLOAD;
    // The defense trail floats this far over the ground it was set on
    private static final double TRAIL_HEIGHT = 0.15;
    private static final float TRAIL_PARTICLE_SIZE = 1.2f;
    private static final int LAVA_CHICKEN_SECONDS = 134;
    // half a block either side of the outline: a player standing on the particles is in
    private static final double ZONE_EDGE_TOLERANCE = 0.5;
    private static final int RESISTANCE_OVERLAP_TICKS = 2;

    private enum CartState { FORWARD, BACKWARD, CONTESTED, STOPPED }

    private final ConfigManager config;
    private final MessagesConfig messages;
    private final SuddenDeathManager suddenDeathManager;
    private final TemplateWorld template;
    private final World world;
    private final BossBar bossBar;
    private final Set<UUID> barViewers = new HashSet<>();

    private PayloadCart cart;
    private PayloadAnimation animation;
    private PayloadPath path;
    private int checkpoint = 1;
    private double distance;
    private CartState cartState = CartState.STOPPED;
    private int attackersOnCart;
    private int ticksWithoutAttackers;
    private int lastAttackerTouchTick = -1;
    private boolean approachAnnounced;

    private int setupRemaining;
    private boolean released;
    private boolean overtime;
    private int overtimeStartTick;
    private double overtimeRemaining;
    private BukkitTask songTask;
    private int nextContestedPingTick;

    private final Map<UUID, String> onCartDebug = new HashMap<>();
    private BukkitTask tickTask;
    private BukkitTask setupTask;
    private BukkitTask trailTask;
    private int ticks;

    public PayloadGamemode(GameSession session) {
        super(session, GamemodeType.PAYLOAD);
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        this.config = plugin.getConfigManager();
        this.messages = plugin.getMessagesConfig();
        this.suddenDeathManager = new SuddenDeathManager(session, this);
        this.template = session.getArenaTemplate();
        this.world = session.getGameWorld();
        this.bossBar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);

        if (template != null && world != null) {
            for (int c = 1; c <= TemplateWorld.PAYLOAD_CHECKPOINTS; c++) setBarriers(c, false);
            keepRouteLoaded();
        }
    }

    // ========= LIFECYCLE =========

    @Override
    public void onGameStart() {
        Messages.broadcast(session.getPlayers(), "gamemode-payload.game-started");
        Messages.broadcast(session.getTeamRed().getPlayers(), "gamemode-payload.buy-phase-attackers");
        Messages.broadcast(session.getTeamBlue().getPlayers(), "gamemode-payload.buy-phase-defenders");

        findCart();
        startRoute(1);
        tickTask = SchedulerUtils.runTaskTimer(this::tick, 1L, 1L);
    }

    @Override
    public void onCombatPhaseStart() {
        if (cart == null || cart.isEmpty()) findCart();
        released = false;
        overtime = false;
        ticksWithoutAttackers = 0;
        cartState = CartState.STOPPED;

        setupRemaining = config.getPayloadSetupSeconds();
        Messages.debug(DEBUG, "combat phase started at checkpoint " + checkpoint + ", setup " + setupRemaining + "s, payload "
                + (cart == null ? "NOT FOUND" : cart.getPartCount() + " parts (" + cart.getCollisionPartCount() + " collision)"));
        if (setupRemaining <= 0) {
            release();
            return;
        }

        setBarriers(checkpoint, true);
        showDefenseTrail();
        session.getSequenceManager().playUntracked(Sequences.payloadSetup());
        Messages.broadcast(session.getTeamRed().getPlayers(), "gamemode-payload.setup-started-attackers",
                "seconds", String.valueOf(setupRemaining));
        Messages.broadcast(session.getTeamBlue().getPlayers(), "gamemode-payload.setup-started-defenders",
                "seconds", String.valueOf(setupRemaining));

        int warningSeconds = config.getPhaseCountdownWarningSeconds();
        setupTask = SchedulerUtils.runTaskTimer(() -> {
            if (session.isPaused()) return;
            setupRemaining--;
            if (setupRemaining <= 0) {
                release();
            } else if (setupRemaining <= warningSeconds) {
                SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f);
                Messages.broadcast(session.getPlayers(), "gamemode-payload.setup-countdown",
                        "seconds", String.valueOf(setupRemaining));
            }
        }, 20L, 20L);
    }

    /**
     * The end of the defenders' setup time: the walls come down and the round's timer starts.
     */
    private void release() {
        cancel(setupTask);
        setupTask = null;
        hideDefenseTrail();
        setupRemaining = 0;
        released = true;
        Messages.debug(DEBUG, "attackers released at checkpoint " + checkpoint);
        setBarriers(checkpoint, false);
        Messages.broadcast(session.getPlayers(), "gamemode-payload.attackers-released");
        session.playCombatStart();
    }

    @Override
    public boolean playsOwnCombatStart() {
        return true;
    }

    /**
     * The next round's buy phase is starting: the payload goes to the start of the checkpoint
     * the attackers are on - the next one if they took the last, the same one if they didn't.
     */
    @Override
    public void onRoundEnd() {
        cancel(setupTask);
        setupTask = null;
        hideDefenseTrail();
        setBarriers(checkpoint, false);
        released = false;
        overtime = false;
        stopSong();
        hideBar();
        resetRoundResult();

        int next = Math.min(TemplateWorld.PAYLOAD_CHECKPOINTS, session.getRoundWins(ATTACKERS) + 1);
        Messages.debug(DEBUG, "round ended at checkpoint " + checkpoint + " (distance " + String.format("%.2f", distance)
                + "), wins attackers " + session.getRoundWins(ATTACKERS) + " defenders " + session.getRoundWins(DEFENDERS)
                + " - next route " + next);
        startRoute(next);
    }

    @Override
    public void onGameEnd() {
        cancel(setupTask);
        setupTask = null;
        stopSong();
        hideDefenseTrail();
        hideBar();
    }

    @Override
    public void cleanup() {
        cancel(tickTask);
        tickTask = null;
        cancel(setupTask);
        setupTask = null;
        stopSong();
        hideDefenseTrail();
        hideBar();
        if (cart != null) cart.close();
        suddenDeathManager.cleanup();
    }

    @Override
    public void onPlayerDeath(Player victim, Player killer) {
    }

    @Override
    public void onPlayerSpawn(Player player) {
    }

    @Override
    public void onPlayerRemove(Player player) {
        if (songTask != null && player.isOnline()) player.stopSound(Sound.MUSIC_DISC_LAVA_CHICKEN, SoundCategory.MASTER);
    }

    // ========= ROUND RESULT =========

    @Override
    public boolean checkGameWinner() {
        return getRecordedRoundWinner() != 0 || isRoundDraw();
    }

    @Override
    public int getWinningTeam() {
        return getRecordedRoundWinner();
    }

    @Override
    public int getLeadingTeam() {
        return 0;
    }

    @Override
    public int getCombatPhaseDuration(int round) {
        return config.getPayloadRoundDuration(round);
    }

    @Override
    public boolean holdsRoundTimer() {
        return !released || overtime;
    }

    /**
     * The timer ran out: an attacker on the payload, or on it within the last overtime touch
     * ({@code overtime.last-overtime-touch-seconds}), sends the round to overtime; otherwise the
     * defenders have stopped it.
     */
    @Override
    public boolean onRoundTimerExpired() {
        boolean onNow = cart != null && countOnCart(session.getTeamRed().getPlayers()) > 0;
        int touchTicks = config.getPayloadLastOvertimeTouchSeconds() * 20;
        boolean touchedLately = lastAttackerTouchTick >= 0 && ticks - lastAttackerTouchTick <= touchTicks;
        Messages.debug(DEBUG, "round timer ran out: attacker on the payload " + onNow + ", last attacker touch "
                + (lastAttackerTouchTick < 0 ? "never" : (ticks - lastAttackerTouchTick) + " ticks ago") + " (last overtime touch "
                + touchTicks + " ticks)");
        if (onNow || touchedLately) {
            startOvertime();
        } else {
            defendersWin();
        }
        return true;
    }

    private void startOvertime() {
        overtime = true;
        Messages.debug(DEBUG, "overtime started at distance " + String.format("%.2f", distance));
        overtimeStartTick = ticks;
        overtimeRemaining = config.getPayloadOvertimeSeconds();
        Messages.broadcast(session.getPlayers(), "gamemode-payload.overtime-started");
        startSong();
    }

    /**
     * The Lava Chicken disc, from overtime's start until the round is decided, starting over
     * {@code overtime.song.pause-seconds} after each play.
     */
    private void startSong() {
        stopSong();
        long period = (LAVA_CHICKEN_SECONDS + config.getPayloadOvertimeSongPauseSeconds()) * 20L;
        float volume = config.getPayloadOvertimeSongVolume();
        songTask = SchedulerUtils.runTaskTimer(() -> {
            SoundUtils.stopFor(session.getPlayers(), Sound.MUSIC_DISC_LAVA_CHICKEN);
            SoundUtils.playFollowing(session.getPlayers(), Sound.MUSIC_DISC_LAVA_CHICKEN, volume, 1.0f);
        }, 0L, period);
    }

    /**
     * A death cuts the song off for whoever died - it follows their old body, which the client
     * drops on respawn - so it starts over for them; the next replay puts them back in step.
     */
    public void resumeSong(Player player) {
        if (songTask == null || !player.isOnline()) return;
        SoundUtils.playFollowing(List.of(player.getUniqueId()), Sound.MUSIC_DISC_LAVA_CHICKEN,
                config.getPayloadOvertimeSongVolume(), 1.0f);
    }

    private void stopSong() {
        if (songTask == null) return;
        cancel(songTask);
        songTask = null;
        SoundUtils.stopFor(session.getPlayers(), Sound.MUSIC_DISC_LAVA_CHICKEN);
    }

    private void attackersWin() {
        stopSong();
        if (getRecordedRoundWinner() != 0) return;
        Messages.debug(DEBUG, "attackers took checkpoint " + checkpoint);
        recordRoundWin(ATTACKERS);
        Messages.broadcast(session.getPlayers(), "gamemode-payload.checkpoint-reached", "checkpoint", String.valueOf(checkpoint));
    }

    private void defendersWin() {
        stopSong();
        if (getRecordedRoundWinner() != 0) return;
        Messages.debug(DEBUG, "defenders held checkpoint " + checkpoint + " at distance " + String.format("%.2f", distance));
        recordRoundWin(DEFENDERS);
        Messages.broadcast(session.getPlayers(), "gamemode-payload.checkpoint-defended", "checkpoint", String.valueOf(checkpoint));
    }

    // ========= THE PAYLOAD =========

    private void tick() {
        if (session.isPaused()) {
            if (cart != null && !cart.isEmpty()) cart.collide(onlinePlayers());
            return;
        }
        ticks++;
        if (cart == null || cart.isEmpty()) {
            if (ticks % 20 == 0) findCart();
            if (cart == null || cart.isEmpty()) return;
        }
        PayloadProjectiles.stop(world, cart.getHitboxes(), config.getPayloadProjectileStuckSeconds() * 20L);

        if (session.getState() != GameState.COMBAT) {
            hideBar();
            return;
        }

        List<Player> online = onlinePlayers();
        if (ticks % 40 == 0 && Messages.isDebugEnabled(DEBUG)) debugStatus(online);
        if (ticks % Math.max(1, config.getPayloadDefenderZoneIntervalTicks()) == 0) tickResistanceZones();
        if (session.isRoundEnding() || getRecordedRoundWinner() != 0 || path == null || path.isEmpty()) {
            if (isDebugTick()) Messages.debug(DEBUG, "payload held: round ending " + session.isRoundEnding() + ", winner "
                    + getRecordedRoundWinner() + ", route " + (path == null ? "none" : path.isEmpty() ? "empty" : "ok"));
            stopSong();
            cart.collide(online);
            updateBar(online);
            return;
        }

        if (!released) {
            cartState = CartState.STOPPED;
            attackersOnCart = 0;
        } else {
            moveCart();
            if (overtime) tickOvertime();
            animate();
        }
        cart.collide(online);
        updateBar(online);
    }

    /**
     * The cart's animation only plays while it rolls: forwards, or backwards and slower.
     */
    private void animate() {
        if (animation == null) return;
        switch (cartState) {
            case FORWARD -> animation.tick(config.getPayloadAnimationForwardTicksPerFrame(), false);
            case BACKWARD -> animation.tick(config.getPayloadAnimationBackwardTicksPerFrame(), true);
            default -> { }
        }
    }

    private void moveCart() {
        int attackers = countOnCart(session.getTeamRed().getPlayers());
        int defenders = countOnCart(session.getTeamBlue().getPlayers());
        CartState before = cartState;
        moveCart(attackers, defenders);
        if (cartState != before) {
            Messages.debug(DEBUG, "payload " + before + " -> " + cartState + " (attackers on " + attackers + ", defenders on " + defenders
                    + ", distance " + String.format("%.2f", distance) + "/" + String.format("%.2f", path.length()) + ")");
        }
    }

    private void moveCart(int attackers, int defenders) {
        attackersOnCart = attackers;

        double before = distance;
        double speed = 0;
        if (attackers > 0) {
            ticksWithoutAttackers = 0;
            lastAttackerTouchTick = ticks;
            if (defenders > 0) {
                cartState = CartState.CONTESTED;
                if (ticks >= nextContestedPingTick) {
                    SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, config.getPayloadContestedPingVolume(), 0.5f);
                    nextContestedPingTick = ticks + config.getPayloadContestedPingIntervalSeconds() * 20;
                }
            } else {
                cartState = CartState.FORWARD;
                speed = config.getPayloadBaseSpeed()
                        * (1 + config.getPayloadExtraAttackerSpeedPercent() / 100.0 * (attackers - 1));
                distance = Math.min(path.length(), distance + speed / 20.0);
            }
        } else {
            ticksWithoutAttackers++;
            if (ticksWithoutAttackers == config.getPayloadRollbackDelaySeconds() * 20 && distance > 0) {
                Messages.debug(DEBUG, "no attacker on the payload for " + config.getPayloadRollbackDelaySeconds() + "s - rolling back from "
                        + String.format("%.2f", distance));
            }
            if (ticksWithoutAttackers >= config.getPayloadRollbackDelaySeconds() * 20 && distance > 0) {
                cartState = CartState.BACKWARD;
                speed = -config.getPayloadRollbackSpeed();
                distance = Math.max(0, distance - config.getPayloadRollbackSpeed() / 20.0);
            } else {
                cartState = CartState.STOPPED;
            }
        }

        if (!cart.isFacing(path.yawAt(before))) distance = before;

        if (isDebugTick()) {
            Messages.debug(DEBUG, "move: " + cartState + " attackers " + attackers + " defenders " + defenders + " speed "
                    + String.format("%.3f", speed) + " b/s, distance " + String.format("%.3f", before) + " -> " + String.format("%.3f", distance)
                    + " of " + String.format("%.2f", path.length()) + " (" + getProgressPercent() + "%), target " + path.positionAt(distance)
                    + " yaw " + path.yawAt(distance) + ", ticks without attackers " + ticksWithoutAttackers);
        }
        cart.moveTo(path.positionAt(distance), path.yawAt(distance), config.getPayloadTurnDegreesPerSecond() / 20.0);

        if (path.length() - distance > config.getPayloadApproachDistance()) {
            approachAnnounced = false;
        } else if (!approachAnnounced && cartState == CartState.FORWARD) {
            announceApproach();
        }
        if (distance >= path.length()) {
            cartState = CartState.STOPPED;
            attackersWin();
        }
    }

    /**
     * The payload's close to the end of the route - the checkpoint itself, never a sub point:
     * said with the countdown's ding a few times in a row, again each time it comes back after
     * rolling back out of range.
     */
    private void announceApproach() {
        approachAnnounced = true;
        Messages.debug(DEBUG, "approaching checkpoint " + checkpoint + ": " + String.format("%.2f", path.length() - distance) + " blocks left");
        Messages.broadcast(session.getPlayers(), "gamemode-payload.approaching-checkpoint");
        int interval = Math.max(1, config.getPayloadApproachDingIntervalTicks());
        float volume = config.getPayloadApproachVolume();
        for (int ding = 0; ding < config.getPayloadApproachDings(); ding++) {
            SchedulerUtils.runTaskLater(() -> SoundUtils.playTo(session.getPlayers(), Sound.BLOCK_NOTE_BLOCK_PLING, volume, 2.0f),
                    (long) ding * interval);
        }
    }

    /**
     * Overtime's clock, in real seconds: back to the current total whenever an attacker is on the
     * payload, otherwise counting down. The total starts at {@code overtime.seconds} and drops a
     * second every {@code speedup-interval-seconds} since overtime began, never below
     * {@code minimum-seconds} - and the scoreboard shows it as it is (5s, then 4s...). Hitting 0
     * gives the defenders the round.
     */
    private void tickOvertime() {
        double total = overtimeTotalSeconds();
        if (isDebugTick()) Messages.debug(DEBUG, "overtime: total " + total + "s, remaining " + String.format("%.2f", overtimeRemaining)
                + "s, attackers on " + attackersOnCart);
        if (attackersOnCart > 0) {
            overtimeRemaining = total;
            return;
        }

        overtimeRemaining = Math.min(total, overtimeRemaining - 1 / 20.0);
        if (overtimeRemaining <= 0) {
            overtimeRemaining = 0;
            defendersWin();
        }
    }

    private double overtimeTotalSeconds() {
        int interval = Math.max(1, config.getPayloadOvertimeSpeedupIntervalSeconds());
        double elapsedSeconds = Math.min(config.getPayloadOvertimeSpeedupCapSeconds(),
                (ticks - overtimeStartTick) / 20.0);
        return Math.max(config.getPayloadOvertimeMinimumSeconds(),
                config.getPayloadOvertimeSeconds() - Math.floor(elapsedSeconds / interval));
    }

    /**
     * Whether this tick's movement is logged: under payload debug, every
     * {@code debug-movement-interval-ticks}.
     */
    private boolean isDebugTick() {
        return Messages.isDebugEnabled(DEBUG) && ticks % config.getPayloadDebugMovementIntervalTicks() == 0;
    }

    private int countOnCart(Iterable<UUID> team) {
        int count = 0;
        double range = config.getPayloadPushRange();
        double fallback = config.getPayloadNoCollisionPushRadius();
        for (UUID uuid : team) {
            Player player = Bukkit.getPlayer(uuid);
            String why = player == null || !player.isOnline() ? "offline"
                    : CashClashPlayer.isPlayerDead(player) ? "out of lives"
                    : player.getGameMode() == GameMode.SPECTATOR ? "spectating"
                    : cart.isOn(player, range, fallback) ? null : "not close enough";
            if (why == null) count++;
            debugOnCart(uuid, player, why);
        }
        return count;
    }

    private void debugOnCart(UUID uuid, Player player, String whyNot) {
        String now = whyNot == null ? "on" : whyNot;
        if (now.equals(onCartDebug.put(uuid, now))) return;
        String name = player != null ? player.getName() : uuid.toString();
        String team = session.getTeamRed().getPlayers().contains(uuid) ? "attacker" : "defender";
        Messages.debug(DEBUG, team + " " + name + " counts as " + (whyNot == null ? "ON the payload" : "off the payload (" + whyNot + ")")
                + (player != null ? " - box " + player.getBoundingBox() + ", gamemode " + player.getGameMode() : ""));
    }

    /**
     * Logs (debug only) where the round's payload stands, every couple of seconds.
     */
    private void debugStatus(List<Player> online) {
        Messages.debug(DEBUG, "status: checkpoint " + checkpoint + ", released " + released + ", overtime " + overtime
                + ", state " + cartState + ", distance " + String.format("%.2f", distance) + "/" + (path == null ? "no route" : String.format("%.2f", path.length()))
                + ", attackers on " + attackersOnCart + ", ticks without attackers " + ticksWithoutAttackers
                + ", round ending " + session.isRoundEnding() + ", winner " + getRecordedRoundWinner()
                + ", payload at " + cart.getPosition() + " yaw " + cart.getYaw() + ", hitboxes " + cart.getHitboxes().size()
                + ", players in world " + online.stream().map(Player::getName).toList());
    }

    /**
     * Puts the payload at the start of {@code number}'s route, facing its start direction.
     */
    private void startRoute(int number) {
        checkpoint = number;
        distance = 0;
        ticksWithoutAttackers = 0;
        lastAttackerTouchTick = -1;
        approachAnnounced = false;
        attackersOnCart = 0;
        cartState = CartState.STOPPED;
        path = template != null ? new PayloadPath(template.getPayloadCheckpoint(number).getRoute()) : null;
        Messages.debug(DEBUG, "route " + number + " set: " + (path == null || path.isEmpty() ? "NO ROUTE"
                : String.format("%.2f", path.length()) + " blocks from " + path.positionAt(0) + " facing " + path.yawAt(0)));
        if (cart != null && path != null && !path.isEmpty()) cart.place(path.positionAt(0), path.yawAt(0));
        placeMiniShops();
    }

    private void findCart() {
        if (template == null || world == null) {
            Messages.debug(DEBUG, "can't look for the payload: template " + (template != null) + ", game world " + (world != null));
            return;
        }
        PayloadPoint origin = template.getPayloadCheckpoint(1).getStart();
        if (origin == null || origin.direction() == null) {
            Messages.debug(DEBUG, "can't look for the payload: checkpoint 1 has no start or no direction");
            return;
        }

        cart = PayloadCart.discover(world, origin.location(), origin.direction().getYaw(), PayloadCart.Settings.from(config),
                PayloadCart.Use.GAME, CashClashPlugin.getInstance().getClientMotionManager());
        if (cart.isEmpty()) {
            Messages.debug(DEBUG, "Payload: no '" + config.getPayloadPartTag() + "' parts found around checkpoint 1's start yet");
            return;
        }
        Messages.debug(DEBUG, "Payload: found " + cart.getPartCount() + " part(s), " + cart.getCollisionPartCount() + " collision");
        animation = new PayloadAnimation(cart.getModelParts(), config.getPayloadAnimationFrames());
        if (path != null && !path.isEmpty()) cart.place(path.positionAt(distance), path.yawAt(distance));
    }

    /**
     * Keeps every chunk along the route loaded for the whole game, so the payload's parts never
     * unload with a chunk nobody is standing in.
     */
    private void keepRouteLoaded() {
        int radius = (int) Math.ceil(config.getPayloadPartSearchRadius() / 16.0);
        Set<Long> done = new HashSet<>();
        for (int c = 1; c <= TemplateWorld.PAYLOAD_CHECKPOINTS; c++) {
            List<PayloadPoint> route = template.getPayloadCheckpoint(c).getRoute();
            for (int i = 0; i < route.size(); i++) {
                Vector from = route.get(i).location().toVector();
                Vector to = i + 1 < route.size() ? route.get(i + 1).location().toVector() : from;
                int steps = Math.max(1, (int) Math.ceil(from.distance(to) / 8.0));
                for (int s = 0; s <= steps; s++) {
                    Vector at = from.clone().add(to.clone().subtract(from).multiply((double) s / steps));
                    int cx = at.getBlockX() >> 4;
                    int cz = at.getBlockZ() >> 4;
                    for (int dx = -radius; dx <= radius; dx++) {
                        for (int dz = -radius; dz <= radius; dz++) {
                            long key = ((long) (cx + dx) << 32) ^ ((cz + dz) & 0xffffffffL);
                            if (done.add(key)) world.addPluginChunkTicket(cx + dx, cz + dz, CashClashPlugin.getInstance());
                        }
                    }
                }
            }
        }
        Messages.debug(DEBUG, "kept " + done.size() + " chunk(s) along the 4 routes loaded in " + world.getName() + " (radius "
                + radius + " chunk(s))");
    }

    /**
     * Draws the current checkpoint's defense trail out of the defenders' spawn - to the defenders
     * only, through the setup time - in straight lines from point to point.
     */
    private void showDefenseTrail() {
        hideDefenseTrail();
        if (template == null || world == null) return;
        List<Location> line = template.getPayloadCheckpoint(checkpoint).getDefenseTrail().getLine();
        if (line.isEmpty()) return;

        double perBlock = Math.max(0.1, config.getPayloadDefenseTrailParticlesPerBlock());
        List<Location> points = new ArrayList<>();
        for (int i = 0; i + 1 < line.size(); i++) {
            Vector from = line.get(i).toVector().add(new Vector(0, TRAIL_HEIGHT, 0));
            Vector step = line.get(i + 1).toVector().add(new Vector(0, TRAIL_HEIGHT, 0)).subtract(from);
            int count = Math.max(1, (int) Math.ceil(step.length() * perBlock));
            for (int s = 0; s <= count; s++) {
                points.add(from.clone().add(step.clone().multiply((double) s / count)).toLocation(world));
            }
        }
        Color color = TeamColor.BLUE.getParticleColor();
        trailTask = SchedulerUtils.runTaskTimer(() -> points.forEach(point ->
                ParticleUtils.spawnDustFor(session.getTeamBlue().getPlayers(), point, color, TRAIL_PARTICLE_SIZE, 1)),
                0L, Math.max(1, config.getPayloadDefenseTrailIntervalTicks()));
    }

    /**
     * Every spawn's Resistance zone, all match long: its outline drawn in light blue to everyone
     * in the game, and Resistance for the team currently spawning in it while they're inside (on
     * its lines counts), lasting just past the next check so it drops off as they step out. Whose
     * it is goes by which team's spawn spots are in the outline, not by the zone's number: a spawn
     * the attackers took over serves them from then on, and one nobody spawns in serves nobody.
     */
    private void tickResistanceZones() {
        if (template == null || world == null) return;
        List<Location> attackerSpots = attackerSpots();
        List<Location> defenderSpots = defenderSpawn().spots(template);
        for (int number = 1; number <= TemplateWorld.PAYLOAD_ZONES; number++) {
            PayloadTrail zone = template.getPayloadZone(number);
            tickResistanceZone(number, zone, attackerSpots.stream().anyMatch(spot -> isInZone(zone, spot)),
                    defenderSpots.stream().anyMatch(spot -> isInZone(zone, spot)));
        }
    }

    private boolean isInZone(PayloadTrail zone, Location at) {
        List<Location> shape = zone.getLine();
        double reach = config.getPayloadDefenderZoneVerticalReach();
        double minY = shape.stream().mapToDouble(Location::getY).min().orElse(0) - reach;
        double maxY = shape.stream().mapToDouble(Location::getY).max().orElse(0) + reach;
        return at.getY() >= minY && at.getY() <= maxY && zone.shapeContains(at.getX(), at.getZ(), ZONE_EDGE_TOLERANCE);
    }

    private void tickResistanceZone(int number, PayloadTrail zone, boolean servesAttackers, boolean servesDefenders) {
        List<Location> shape = zone.getLine();
        if (shape.size() < 3) return;

        int interval = Math.max(1, config.getPayloadDefenderZoneIntervalTicks());
        double perBlock = config.getPayloadDefenderZoneParticlesPerBlock();
        Color color = DyeColor.LIGHT_BLUE.getColor();
        for (int i = 0; perBlock > 0 && i < shape.size(); i++) {
            Vector from = shape.get(i).toVector().add(new Vector(0, TRAIL_HEIGHT, 0));
            Vector step = shape.get((i + 1) % shape.size()).toVector().add(new Vector(0, TRAIL_HEIGHT, 0)).subtract(from);
            int count = Math.max(1, (int) Math.ceil(step.length() * perBlock));
            for (int s = 0; s < count; s++) {
                ParticleUtils.spawnDustFor(session.getPlayers(), from.clone().add(step.clone().multiply((double) s / count)).toLocation(world),
                        color, TRAIL_PARTICLE_SIZE, 1);
            }
        }

        int amplifier = Math.max(0, config.getPayloadDefenderZoneResistanceLevel() - 1);
        for (Player player : onlinePlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR || !isInZone(zone, player.getLocation())) continue;
            boolean attacker = session.getTeamRed().hasPlayer(player.getUniqueId());
            if (attacker ? !servesAttackers : !servesDefenders) {
                if (isDebugTick()) Messages.debug(player, DEBUG, player.getName() + " is in Resistance zone " + number
                        + ", which isn't their team's spawn right now - no Resistance");
                continue;
            }
            CashClashPlayer.applyEffect(player, PotionEffectType.RESISTANCE, interval + RESISTANCE_OVERLAP_TICKS, amplifier);
            if (isDebugTick()) Messages.debug(player, DEBUG, player.getName() + " is in Resistance zone " + number
                    + " - Resistance " + (amplifier + 1));
        }
    }

    private void hideDefenseTrail() {
        cancel(trailTask);
        trailTask = null;
    }

    /**
     * Puts up or takes down a checkpoint's red concrete around the attackers' spawn.
     */
    private void setBarriers(int number, boolean up) {
        if (template == null || world == null) return;
        PayloadCheckpoint cp = template.getPayloadCheckpoint(number);
        int changed = 0;
        for (BlockVector pos : cp.getBarrierBlocks()) {
            Block block = world.getBlockAt(pos.getBlockX(), pos.getBlockY(), pos.getBlockZ());
            if (up && (block.getType().isAir() || !block.getType().isSolid())) {
                block.setType(Material.RED_CONCRETE, false);
                changed++;
            } else if (!up && block.getType() == Material.RED_CONCRETE) {
                block.setType(Material.AIR, false);
                changed++;
            }
        }
        if (changed > 0 || up) Messages.debug(DEBUG, "checkpoint " + number + " wall " + (up ? "up" : "down") + ": " + changed + " of "
                + cp.getBarrierBlocks().size() + " block(s) changed");
    }

    // ========= BOSS BAR =========

    private void updateBar(List<Player> online) {
        bossBar.progress((float) Math.max(0, Math.min(1, path != null ? path.progress(distance) : 0)));
        bossBar.name(Messages.parse(barTitle()));
        for (Player player : online) {
            player.showBossBar(bossBar);
            barViewers.add(player.getUniqueId());
        }
    }

    private String barTitle() {
        if (!released) return messages.getRaw("gamemode-payload.bar-resting");
        return switch (cartState) {
            case FORWARD -> {
                String arrow = messages.getRaw("gamemode-payload.bar-arrow");
                List<String> arrows = new ArrayList<>();
                for (int i = 0; i < Math.max(1, attackersOnCart); i++) arrows.add(arrow);
                yield messages.getMessage("gamemode-payload.bar-forward", "arrows", String.join(" ", arrows));
            }
            case BACKWARD -> messages.getRaw("gamemode-payload.bar-backward");
            case CONTESTED -> messages.getRaw("gamemode-payload.bar-contested");
            case STOPPED -> messages.getRaw("gamemode-payload.bar-stopped");
        };
    }

    private void hideBar() {
        for (UUID uuid : barViewers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) player.hideBossBar(bossBar);
        }
        barViewers.clear();
    }

    private List<Player> onlinePlayers() {
        List<Player> online = new ArrayList<>();
        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) online.add(player);
        }
        return online;
    }

    // ========= SPAWNS =========

    /**
     * The attackers spawn by the checkpoint they're pushing to, when it has an attackers' spawn.
     */
    @Override
    public Location getSpawnOverride(UUID playerId) {
        if (template == null || world == null) return null;
        boolean attacker = session.getTeamRed().hasPlayer(playerId);
        if (!attacker && !session.getTeamBlue().hasPlayer(playerId)) return null;

        SpawnRef ref = attacker ? attackerSpawn() : defenderSpawn();
        List<Location> spots = attacker ? attackerSpots() : ref.spots(template);
        String from = ref.color() + " spawn " + ref.number();
        if (attacker && ref.spots(template).isEmpty()) {
            from = "checkpoint " + checkpoint + "'s attackers' spawn (" + from + " has no spots)";
        }
        Player player = Bukkit.getPlayer(playerId);
        String name = player != null ? player.getName() : playerId.toString();
        if (spots.isEmpty()) {
            Messages.debug(DEBUG, (attacker ? "attacker " : "defender ") + name + " has no payload spawn at checkpoint " + checkpoint
                    + " - the normal team spawn is used");
            return null;
        }
        Location spot = LocationUtils.copyToWorld(spots.get(ThreadLocalRandom.current().nextInt(spots.size())), world);
        Messages.debug(DEBUG, (attacker ? "attacker " : "defender ") + name + " spawns at " + spot.toVector() + " from " + from
                + " (checkpoint " + checkpoint + ", " + spots.size() + " spot(s))");
        return spot;
    }

    /**
     * One of a template's numbered payload spawns, by the colour it was set up under.
     */
    private record SpawnRef(TeamColor color, int number) {
        List<Location> spots(TemplateWorld template) {
            return template.getPayloadSpawnPositions(color, number);
        }

        Location miniShop(TemplateWorld template) {
            return template.getPayloadMiniShop(color, number);
        }
    }

    /**
     * Where the attackers spawn for the current checkpoint: red's spawn 1 for the first, then
     * the spawn the defenders held at the checkpoint just taken (blue's spawn {@code checkpoint - 1})
     * - falling back to red's own spawn of that number when blue's isn't set.
     */
    private SpawnRef attackerSpawn() {
        if (checkpoint > 1 && !template.getPayloadSpawnPositions(TeamColor.BLUE, checkpoint - 1).isEmpty()) {
            return new SpawnRef(TeamColor.BLUE, checkpoint - 1);
        }
        return new SpawnRef(TeamColor.RED, checkpoint);
    }

    /**
     * The spots of {@link #attackerSpawn}, or the checkpoint's old attackers' spawn when it has none.
     */
    private List<Location> attackerSpots() {
        List<Location> spots = attackerSpawn().spots(template);
        if (!spots.isEmpty()) return spots;
        Location spawn = template.getPayloadCheckpoint(checkpoint).getAttackerSpawn();
        return spawn != null ? List.of(spawn) : List.of();
    }

    private SpawnRef defenderSpawn() {
        return new SpawnRef(TeamColor.BLUE, checkpoint);
    }

    /**
     * Each team gets the mini shop of the spawn it's in for the current checkpoint, in its own
     * colour - a blue spawn's shop turns red once the attackers have taken it over.
     */
    private void placeMiniShops() {
        if (template == null) return;
        Map<TeamColor, Location> shops = new EnumMap<>(TeamColor.class);
        Location attackers = attackerSpawn().miniShop(template);
        Location defenders = defenderSpawn().miniShop(template);
        if (attackers != null) shops.put(TeamColor.RED, attackers);
        if (defenders != null) shops.put(TeamColor.BLUE, defenders);
        Messages.debug(DEBUG, "checkpoint " + checkpoint + " mini shops: attackers " + (attackers != null ? attackers.toVector() : "none")
                + " (" + attackerSpawn() + "), defenders " + (defenders != null ? defenders.toVector() : "none") + " (" + defenderSpawn() + ")");
        CashClashPlugin.getInstance().getShopManager().setPayloadMiniShops(session, shops);
    }

    // ========= NO SUDDEN DEATH, FINAL STAND OR BONUSES =========

    @Override
    public boolean paysHeartBonuses() {
        return false;
    }

    @Override
    public void onFinalStandActivated() {
    }

    @Override
    public void prepareSuddenDeathRound() {
    }

    /**
     * Payload never enters sudden death, so it never restarts a cycle.
     */
    @Override
    public String getSuddenDeathTiedRestartMessageKey() {
        return null;
    }

    @Override
    public SuddenDeathManager getSuddenDeathManager() {
        return suddenDeathManager;
    }

    @Override
    public FinalStandManager getFinalStandManager() {
        return null;
    }

    // ========= TEXT =========

    @Override
    public String getRoundStartMessage() {
        return messages.getRaw("gamemode-payload.round-start-message");
    }

    @Override
    public String getBuyPhaseMessage() {
        return messages.getRaw("gamemode-payload.buy-phase-attackers");
    }

    @Override
    public String getObjectiveShort() {
        return messages.getRaw("gamemode-payload.objective");
    }

    // ========= PLACEHOLDERS =========

    /**
     * Whether the player is on the attacking side - red, always.
     */
    public boolean isAttacker(Player player) {
        return session.getTeamRed().hasPlayer(player.getUniqueId());
    }

    public int getCheckpoint() {
        return checkpoint;
    }

    public int getProgressPercent() {
        return path == null ? 0 : (int) Math.floor(path.progress(distance) * 100);
    }

    public boolean isOvertime() {
        return overtime;
    }

    /**
     * @return the shape players bump into where the payload is now, empty before it's found
     */
    public List<BoundingBox> getHitboxes() {
        return cart != null ? cart.getHitboxes() : List.of();
    }

    /**
     * The scoreboard's timer: the buy phase's, then the defenders' setup time, the round's
     * timer, and overtime's.
     */
    public String getTimerText() {
        if (session.getState() == GameState.COMBAT && !released) return FormatUtils.formatTime(setupRemaining);
        if (session.getState() == GameState.COMBAT && overtime) {
            return messages.getMessage("gamemode-payload.overtime-time", "seconds",
                    String.valueOf((int) Math.ceil(overtimeRemaining)));
        }
        return FormatUtils.formatTime(session.getTimeRemaining());
    }

    private static void cancel(BukkitTask task) {
        if (task != null) task.cancel();
    }
}
