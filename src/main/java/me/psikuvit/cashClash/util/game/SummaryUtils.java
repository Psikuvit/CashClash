package me.psikuvit.cashClash.util.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.game.round.RoundData;
import me.psikuvit.cashClash.gamemode.impl.DuelGamemode;
import me.psikuvit.cashClash.util.ChatCenterUtils;
import me.psikuvit.cashClash.util.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The stats block in chat after every round, and the match one it links to once the game is over.
 */
public final class SummaryUtils {

    /**
     * In place of a winning team: the round was cut short (an admin stopped the game, or a team
     * left), so its summary has no result line.
     */
    public static final int NO_RESULT = -1;

    private SummaryUtils() {
        throw new AssertionError("Nope.");
    }

    /**
     * Sends every player their own stats of the round that just ended.
     *
     * @param winningTeam the team that won it, 0 for a draw or {@link #NO_RESULT}
     * @param matchOver   whether that ended the game, which links to the match summary in place of the key
     */
    public static void sendRoundSummaries(GameSession session, int winningTeam, boolean matchOver) {
        RoundData round = session.getCurrentRoundData();
        if (round == null) return;

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            Team team = session.getPlayerTeam(uuid);
            if (player == null || team == null) continue;

            List<Component> lines = header("summary.round-title", team, winningTeam);
            lines.add(statsLine(List.of(round), uuid));
            lines.add(matchOver ? clickable("summary.show-match", matchSummary(session, team))
                    : clickable("summary.show-key", List.of(message("summary.key"))));
            send(player, close(lines));
        }
    }

    /**
     * Built while the game still exists: the link is clicked after it's gone.
     */
    private static List<Component> matchSummary(GameSession session, Team team) {
        int winner = Integer.compare(session.getRoundWins(1), session.getRoundWins(2));
        List<Component> lines = header("summary.match-title", team, winner == 0 ? 0 : winner > 0 ? 1 : 2);
        for (UUID uuid : team.getPlayers()) {
            lines.add(statsLine(session.getPlayedRounds(), uuid));
        }
        Team enemy = session.getOpposingTeam(team);
        if (enemy != null) {
            lines.add(Component.empty());
            lines.add(message("summary.team", "team", enemy.getColoredName()));
            for (UUID uuid : enemy.getPlayers()) {
                lines.add(statsLine(session.getPlayedRounds(), uuid));
            }
        }
        lines.add(Component.empty());
        lines.add(clickable("summary.show-key", List.of(message("summary.key"))));
        return close(lines);
    }

    /**
     * A duel's stats, sent to everyone still in it as it ends: each player's damage and kills,
     * their own team first.
     *
     * @param winningTeam 0 for a draw or {@link #NO_RESULT}
     */
    public static void sendDuelSummary(GameSession session, int winningTeam) {
        RoundData round = session.getCurrentRoundData();
        if (round == null || !(session.getGamemode() instanceof DuelGamemode duel)) return;

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            Team team = session.getPlayerTeam(uuid);
            if (player == null || team == null) continue;

            List<Component> lines = header("summary.duel-title", team, winningTeam);
            addDuelists(lines, duel, round, team);
            Team enemy = session.getOpposingTeam(team);
            lines.add(Component.empty());
            lines.add(message("summary.team", "team", enemy.getColoredName()));
            addDuelists(lines, duel, round, enemy);
            lines.add(Component.empty());
            lines.add(clickable("summary.show-key", List.of(message("summary.duel-key"))));
            send(player, close(lines));
        }
    }

    private static void addDuelists(List<Component> lines, DuelGamemode duel, RoundData round, Team team) {
        duel.getFighters().forEach((uuid, teamNumber) -> {
            if (teamNumber != team.getTeamNumber()) return;
            String name = Bukkit.getOfflinePlayer(uuid).getName();
            lines.add(message("summary.duel-stats",
                    "player_name", name == null ? "?" : name,
                    "damage", String.format("%,d", Math.round(round.getDamage(uuid))),
                    "kills", String.valueOf(round.getKills(uuid))));
        });
    }

    private static List<Component> header(String titleKey, Team team, int winningTeam) {
        String result = winningTeam == 0 ? "summary.draw"
                : winningTeam == team.getTeamNumber() ? "summary.won" : "summary.lost";
        List<Component> lines = new ArrayList<>();
        lines.add(message("summary.line"));
        lines.add(message(titleKey));
        lines.add(Component.empty());
        lines.add(message("summary.team", "team", team.getColoredName()));
        lines.add(Component.empty());
        if (winningTeam != NO_RESULT) lines.add(message(result));
        return lines;
    }

    private static List<Component> close(List<Component> lines) {
        lines.add(Component.empty());
        lines.add(message("summary.line"));
        return lines;
    }

    private static Component statsLine(List<RoundData> rounds, UUID uuid) {
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return message("summary.stats",
                "player_name", name == null ? "?" : name,
                "damage", String.format("%,d", Math.round(rounds.stream().mapToDouble(r -> r.getDamage(uuid)).sum())),
                "kills", String.valueOf(rounds.stream().mapToInt(r -> r.getKills(uuid)).sum()),
                "assists", String.valueOf(rounds.stream().mapToInt(r -> r.getAssists(uuid)).sum()),
                "deaths", String.valueOf(rounds.stream().mapToInt(r -> r.getDeaths(uuid)).sum()));
    }

    private static Component clickable(String key, List<Component> shown) {
        Duration lifetime = Duration.ofMinutes(CashClashPlugin.getInstance().getConfigManager().getSummaryLinkMinutes());
        ClickCallback.Options options = ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES).lifetime(lifetime).build();
        return message(key).clickEvent(ClickEvent.callback(audience -> shown.forEach(audience::sendMessage), options));
    }

    private static Component message(String key, String... args) {
        return ChatCenterUtils.center(Messages.parse(
                CashClashPlugin.getInstance().getMessagesConfig().getMessage(key, args)));
    }

    private static void send(Player player, List<Component> lines) {
        lines.forEach(player::sendMessage);
    }
}
