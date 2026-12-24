package me.psikuvit.cashClash.sequence;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.config.SequencesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DuelMode;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Concrete {@link Sequence} factories for each scripted game moment. Callers drive
 * locking/blindness via {@link SequenceManager#play}; the sequences here only handle
 * timing and title content.
 */
public final class Sequences {

    private static final SequencesConfig MSG = CashClashPlugin.getInstance().getSequencesConfig();

    private Sequences() {
        throw new AssertionError("Nope.");
    }

    private static Title.Times suddenDeathTimes() {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        return Title.Times.times(
                Duration.ofMillis(cfg.getSuddenDeathTitleFadeInMs()),
                Duration.ofMillis(cfg.getSuddenDeathTitleStayMs()),
                Duration.ofMillis(cfg.getSuddenDeathTitleFadeOutMs()));
    }

    private static Title.Times victoryTimes() {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        return Title.Times.times(
                Duration.ofMillis(cfg.getVictoryTitleFadeInMs()),
                Duration.ofMillis(cfg.getVictoryTitleStayMs()),
                Duration.ofMillis(cfg.getVictoryTitleFadeOutMs()));
    }

    /**
     * Round 1 start: blind and freeze all players, the map's name and "Map selected!" with a
     * level-up sound after the SUDDEN DEATH title's wait (and timed like it), "Selecting Gamemode...", a 5-second
     * countdown, then reveal the chosen gamemode and its objective. Payload counts down its own
     * {@code reveal-countdown-seconds}, then reveals the sides: "Determining sides...", a
     * countdown, and "Attackers" / "Defenders" to each team.
     */
    public static Sequence roundStart(Gamemode gamemode, String mapName) {
        String gamemodeName = gamemode.getType().getDisplayName();
        String objective = gamemode.getObjectiveShort();
        String subtitleKey = "round-start." + subtitleKeySuffixFor(gamemode.getType());

        var cfg = CashClashPlugin.getInstance().getConfigManager();
        double revealHoldSeconds = cfg.getRoundStartRevealHoldSeconds();
        boolean payload = gamemode.getType() == GamemodeType.PAYLOAD;
        int countdownSeconds = payload ? cfg.getPayloadRevealCountdownSeconds() : 5;

        var titleCfg = CashClashPlugin.getInstance().getConfigManager();
        long mapTitleTicks = (titleCfg.getSuddenDeathTitleFadeInMs() + titleCfg.getSuddenDeathTitleStayMs()) / 50L;
        Sequence sequence = Sequence.create()
                .run(s -> SequenceEffects.applyBlindness(s.getPlayers()))
                .waitSeconds(titleCfg.getSuddenDeathPreAnnouncementHoldSeconds())
                .run(s -> {
                    SequenceEffects.showTitle(s.getPlayers(),
                            component(MSG.getMessage("round-start.map-title", "map", mapName)),
                            component(MSG.getRaw("round-start.map-subtitle")), suddenDeathTimes());
                    SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                })
                .pause(mapTitleTicks)
                .pause(40)
                .run(s -> SequenceEffects.showTitle(s.getPlayers(),
                        component(MSG.getRaw("round-start.selecting")), Component.empty()))
                .waitSeconds(revealHoldSeconds)
                .countdown(countdownSeconds, count -> s -> SequenceEffects.showTitle(s.getPlayers(),
                        Component.text(count), Component.empty()))
                .then(20L, s -> {
                    if (payload) {
                        Component title = component(MSG.getRaw("round-start.selected-title-payload"));
                        SequenceEffects.showTitle(s.getTeamRed().getPlayers(), title,
                                component(MSG.getRaw("round-start.selected-subtitle-payload-attackers")));
                        SequenceEffects.showTitle(s.getTeamBlue().getPlayers(), title,
                                component(MSG.getRaw("round-start.selected-subtitle-payload-defenders")));
                    } else {
                        SequenceEffects.showTitle(s.getPlayers(),
                                component(MSG.getMessage("round-start.selected-title", "gamemode", gamemodeName)),
                                component(MSG.getMessage(subtitleKey, "objective", objective)));
                    }
                    SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                })
                .waitSeconds(revealHoldSeconds);

        if (payload) {
            sequence = sequence
                    .run(s -> {
                        SequenceEffects.applyBlindness(s.getPlayers());
                        SequenceEffects.showTitle(s.getPlayers(),
                                component(MSG.getRaw("payload.determining-sides")), Component.empty());
                    })
                    .waitSeconds(revealHoldSeconds)
                    .countdown(cfg.getPayloadSidesCountdownSeconds(), count -> s -> SequenceEffects.showTitle(s.getPlayers(),
                            Component.text(count), Component.empty()))
                    .then(20L, s -> {
                        SequenceEffects.showTitle(s.getTeamRed().getPlayers(),
                                component(MSG.getRaw("payload.side-attackers")), Component.empty());
                        SequenceEffects.showTitle(s.getTeamBlue().getPlayers(),
                                component(MSG.getRaw("payload.side-defenders")), Component.empty());
                        SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                    })
                    .waitSeconds(revealHoldSeconds);
        }
        return sequence.run(Sequences::clearLock);
    }

    /**
     * Payload's setup time starting: "PREPARE YOUR DEFENSES" to the defenders, "WAIT TO ATTACK"
     * to the attackers, and a bell.
     */
    public static Sequence payloadSetup() {
        return Sequence.create()
                .run(s -> {
                    SequenceEffects.showTitle(s.getTeamBlue().getPlayers(),
                            component(MSG.getRaw("payload.setup-title-defenders")), Component.empty());
                    SequenceEffects.showTitle(s.getTeamRed().getPlayers(),
                            component(MSG.getRaw("payload.setup-title-attackers")), Component.empty());
                    SoundUtils.playTo(s.getPlayers(), Sound.BLOCK_BELL_USE, 1.0f, 1.0f);
                });
    }

    /**
     * Protect the President buy-phase reveal: blind + freeze all players, "Selecting
     * President...", a countdown (5s in round 1, 3s after by default), then reveal each team's
     * own president to only that team.
     */
    public static Sequence presidentReveal(ProtectThePresidentGamemode ptp, int round) {
        // "Selecting President..." holds for as long as the reveal title does afterward, rather
        // than being visible for only ~1s before the countdown overwrites it.
        double revealHoldSeconds = CashClashPlugin.getInstance().getConfigManager().getPresidentRevealHoldSeconds();
        int countdownSeconds = CashClashPlugin.getInstance().getConfigManager().getPTPRevealCountdownSeconds(round);

        return Sequence.create()
                .run(s -> SequenceEffects.applyBlindness(s.getPlayers()))
                .pause(40)
                .run(s -> SequenceEffects.showTitle(s.getPlayers(),
                        component(MSG.getRaw("president.selecting")), Component.empty()))
                .waitSeconds(revealHoldSeconds)
                .countdown(countdownSeconds, count -> s -> SequenceEffects.showTitle(s.getPlayers(),
                        Component.text(count), Component.empty()))
                .then(20L, s -> {
                    revealPresidentToTeam(s.getTeamRed(), ptp.getPresident(1));
                    revealPresidentToTeam(s.getTeamBlue(), ptp.getPresident(2));
                })
                .waitSeconds(revealHoldSeconds)
                .run(Sequences::clearLock);
    }

    private static void revealPresidentToTeam(Team team, UUID presidentUuid) {
        Component title = component(MSG.getMessage("president.selected-title",
                "player_name", presidentName(presidentUuid)));
        Component subtitle = component(MSG.getRaw("president.selected-subtitle"));
        SequenceEffects.showTitle(team.getPlayers(), title, subtitle);
        SoundUtils.playTo(team.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
    }

    private static String presidentName(UUID uuid) {
        if (uuid == null) return "Unknown";
        Player p = Bukkit.getPlayer(uuid);
        return p != null ? p.getName() : "Unknown";
    }

    /**
     * Combat start, every round: "ROUND N" with "Fight!" under it.
     */
    public static Sequence combatStart(int round) {
        return Sequence.create()
                .run(s -> SequenceEffects.showTitle(s.getPlayers(),
                        component(MSG.getMessage("combat-start.title", "round", round)),
                        component(MSG.getRaw("combat-start.subtitle"))));
    }

    /**
     * Round end: freeze input (no blindness), hold the win/loss result on screen for the
     * remainder of the 5-second window, then clear.
     */
    public static Sequence roundEnd(int winningTeam) {
        return Sequence.create()
                .run(s -> {
                    if (winningTeam != 1 && winningTeam != 2) {
                        SequenceEffects.showTitle(s.getPlayers(),
                                component(MSG.getRaw("round-end.draw-title")), Component.empty());
                        SoundUtils.playTo(s.getPlayers(), Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 1.0f);
                        return;
                    }

                    Team winner = winningTeam == 1 ? s.getTeamRed() : s.getTeamBlue();
                    Team loser = s.getOpposingTeam(winner);
                    SequenceEffects.showTitle(winner.getPlayers(),
                            component(MSG.getRaw("round-end.round-won-title")), Component.empty());
                    SequenceEffects.showTitle(loser.getPlayers(),
                            component(MSG.getRaw("round-end.round-lost-title")), Component.empty());
                    SoundUtils.playTo(s.getPlayers(), Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 1.0f);
                })
                .waitSeconds(CashClashPlugin.getInstance().getConfigManager().getRoundEndResultHoldSeconds())
                .run(s -> SequenceEffects.clearTitle(s.getPlayers()));
    }

    /**
     * Sudden death: blind and freeze everyone, show the red title for its configured fade-in and
     * stay, then clear it all - the same shape as the other buy-phase reveals.
     */
    public static Sequence suddenDeath() {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        long titleTicks = (cfg.getSuddenDeathTitleFadeInMs() + cfg.getSuddenDeathTitleStayMs()) / 50L;
        return Sequence.create()
                .run(s -> SequenceEffects.applyBlindness(s.getPlayers()))
                .waitSeconds(cfg.getSuddenDeathPreAnnouncementHoldSeconds())
                .run(s -> {
                    SequenceEffects.showTitle(s.getPlayers(),
                            component(MSG.getRaw("sudden-death.title")),
                            Component.empty(),
                            suddenDeathTimes());
                    SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                })
                .pause(titleTicks)
                .run(Sequences::clearLock);
    }

    /**
     * Game victory: freeze input (no blindness), hold the win/loss result for 10s, clear
     * it, then hold another 10s before the caller performs the deferred teleport/cleanup.
     */
    public static Sequence gameVictory(Team winner) {
        double resultHoldSeconds = CashClashPlugin.getInstance().getConfigManager().getVictoryResultHoldSeconds();

        return Sequence.create()
                .run(s -> {
                    Team loser = s.getOpposingTeam(winner);
                    Title.Times victoryTimes = victoryTimes();
                    SequenceEffects.showTitle(winner.getPlayers(),
                            component(MSG.getRaw("victory.win-title")), Component.empty(), victoryTimes);
                    SequenceEffects.showTitle(loser.getPlayers(),
                            component(MSG.getRaw("victory.lose-title")), Component.empty(), victoryTimes);
                    SoundUtils.playTo(s.getPlayers(), Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 1.0f);
                })
                .waitSeconds(resultHoldSeconds)
                .run(s -> SequenceEffects.clearTitle(s.getPlayers()))
                .waitSeconds(resultHoldSeconds);
    }

    /**
     * A shop duel's reveal, the same shape as the map title and {@link #suddenDeath}: blind and
     * freeze everyone, then the duel's name with "Gear up and fight" under it.
     */
    public static Sequence duelReveal(DuelMode mode) {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        return Sequence.create()
                .run(s -> SequenceEffects.applyBlindness(s.getPlayers()))
                .waitSeconds(cfg.getSuddenDeathPreAnnouncementHoldSeconds())
                .run(s -> {
                    SequenceEffects.showTitle(s.getPlayers(),
                            component(MSG.getMessage("duel.reveal-title", "duel", mode.getDisplayName())),
                            component(MSG.getRaw("duel.reveal-subtitle")), suddenDeathTimes());
                    SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                })
                .pause((cfg.getSuddenDeathTitleFadeInMs() + cfg.getSuddenDeathTitleStayMs()) / 50L)
                .run(Sequences::clearLock);
    }

    /**
     * A kit duel's countdown at the spawns: chat lines and note block pings, no title.
     */
    public static Sequence duelCountdown() {
        return Sequence.create()
                .countdown(CashClashPlugin.getInstance().getConfigManager().getDuelCountdownSeconds(),
                        count -> s -> Messages.broadcast(s.getPlayers(), "duels.countdown", "seconds", String.valueOf(count)))
                .pause(20L);
    }

    /**
     * A shop duel's fight starting: "DUEL!" with "Fight!" under it.
     */
    public static Sequence duelStart() {
        return Sequence.create()
                .run(s -> SequenceEffects.showTitle(s.getPlayers(),
                        component(MSG.getRaw("duel.start-title")), component(MSG.getRaw("duel.start-subtitle"))));
    }

    /**
     * A duel's ending: the result on screen and repeating fireworks, until both the fireworks and
     * {@code duels.over-seconds} are over.
     *
     * @param winningTeam 0 for a draw
     */
    public static Sequence duelOver(int winningTeam) {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        double interval = cfg.getDuelFireworkIntervalSeconds();
        double lasting = cfg.getDuelFireworkSeconds();
        int fireworks = interval > 0 ? (int) Math.floor(lasting / interval) : 0;

        Sequence sequence = Sequence.create().run(s -> {
            for (Team team : List.of(s.getTeamRed(), s.getTeamBlue())) {
                String key = winningTeam == 0 ? "round-end.draw-title"
                        : team.getTeamNumber() == winningTeam ? "victory.win-title" : "victory.lose-title";
                SequenceEffects.showTitle(team.getPlayers(), component(MSG.getRaw(key)), Component.empty(), victoryTimes());
            }
        });
        for (int i = 0; i < fireworks; i++) {
            sequence.run(s -> SoundUtils.playTo(s.getPlayers(), Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, cfg.getDuelFireworkVolume(), 1.0f))
                    .waitSeconds(interval);
        }
        return sequence.waitSeconds(Math.max(0, cfg.getDuelOverSeconds() - fireworks * interval))
                .run(s -> SequenceEffects.clearTitle(s.getPlayers()));
    }

    private static String subtitleKeySuffixFor(GamemodeType type) {
        return switch (type) {
            case CAPTURE_THE_FLAG -> "selected-subtitle-ctf";
            case PROTECT_THE_PRESIDENT -> "selected-subtitle-ptp";
            case KILL_CONFIRM -> "selected-subtitle-kc";
            case PAYLOAD -> "selected-subtitle-payload-attackers";
            case DUEL -> throw new IllegalArgumentException("Duels don't reveal a gamemode");
        };
    }

    private static void clearLock(GameSession session) {
        SequenceEffects.clearBlindness(session.getPlayers());
        SequenceEffects.clearTitle(session.getPlayers());
    }

    private static Component component(String miniMessage) {
        return Messages.parse(miniMessage);
    }
}
