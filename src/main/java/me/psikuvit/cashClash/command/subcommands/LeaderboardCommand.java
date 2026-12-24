package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.manager.lobby.LeaderboardDisplayManager;
import me.psikuvit.cashClash.manager.player.LeaderboardManager;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.command.CommandValidation;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Displays cached leaderboards (wins, playtime, coins earned).
 * Usage: /cc leaderboard [wins|playtime|coins]
 */
public class LeaderboardCommand extends AbstractArgCommand {

    private static final double REMOVE_RADIUS = 5;

    public LeaderboardCommand() {
        super("leaderboard", Collections.emptyList(), null);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        LeaderboardManager.LeaderboardType type = null;
        if (args.length >= 1 && (args[0].equalsIgnoreCase("place") || args[0].equalsIgnoreCase("remove")) && sender.hasPermission("cashclash.admin")) {
            editDisplays(sender, args);
            return true;
        }
        if (args.length >= 1) {
            type = LeaderboardManager.LeaderboardType.fromString(args[0]);
            if (type == null) {
                Messages.send(sender, "leaderboard.usage");
                return true;
            }
        }

        if (type == null) {
            Messages.send(sender, "leaderboard.header-all");
            for (LeaderboardManager.LeaderboardType each : LeaderboardManager.LeaderboardType.values()) {
                Messages.send(sender, "leaderboard.header", "board", each.getConfigKey());
                showBoard(sender, each);
            }
        } else {
            Messages.send(sender, "leaderboard.header", "board", type.getConfigKey());
            showBoard(sender, type);
        }

        return true;
    }

    /**
     * {@code place <board>} puts a floating board where the player stands, {@code remove} takes
     * the ones near them away.
     */
    private void editDisplays(CommandSender sender, String[] args) {
        Player player = CommandValidation.getPlayerOrNull(sender);
        if (player == null) return;
        LeaderboardDisplayManager displays = CashClashPlugin.getInstance().getLeaderboardDisplayManager();
        if (args[0].equalsIgnoreCase("remove")) {
            Messages.send(player, "leaderboard.removed", "count", String.valueOf(displays.removeNear(player.getLocation(), REMOVE_RADIUS)));
            return;
        }
        LeaderboardManager.LeaderboardType type = args.length < 2 ? null : LeaderboardManager.LeaderboardType.fromString(args[1]);
        if (type == null) {
            Messages.send(player, "leaderboard.place-usage");
            return;
        }
        displays.place(type, player.getLocation());
        Messages.send(player, "leaderboard.placed", "board", type.getConfigKey());
    }

    private void showBoard(CommandSender sender, LeaderboardManager.LeaderboardType type) {
        List<PlayerData> board = CashClashPlugin.getInstance().getLeaderboardManager().getBoard(type);
        if (board.isEmpty()) {
            Messages.send(sender, "leaderboard.empty", "board", type.getConfigKey());
            return;
        }

        for (int i = 0; i < board.size(); i++) {
            PlayerData data = board.get(i);
            Messages.send(sender, "leaderboard.entry",
                    "rank", String.valueOf(i + 1),
                    "player_name", LeaderboardManager.nameOf(data),
                    "value", type.format(data));
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        boolean admin = sender.hasPermission("cashclash.admin");
        if (args.length > 2 || args.length == 2 && !(admin && args[0].equalsIgnoreCase("place"))) return Collections.emptyList();
        String token = args[args.length - 1].toLowerCase(Locale.ROOT);
        Stream<String> boards = Arrays.stream(LeaderboardManager.LeaderboardType.values()).map(LeaderboardManager.LeaderboardType::getConfigKey);
        if (admin && args.length == 1) boards = Stream.concat(boards, Stream.of("place", "remove"));
        return boards.filter(s -> s.startsWith(token)).toList();
    }
}
