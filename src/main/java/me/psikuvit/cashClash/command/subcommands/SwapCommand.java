package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * {@code /cc swap <player> [player]}: moves players to the other team, keeping their gear.
 * Two players on opposite teams trade places.
 */
public class SwapCommand extends AbstractArgCommand {

    public SwapCommand() {
        super("swap", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length == 0) {
            Messages.send(sender, "swap.usage");
            return true;
        }

        List<Player> players = new ArrayList<>();
        GameSession session = null;
        for (String name : args) {
            Player player = Bukkit.getPlayerExact(name);
            if (player == null) {
                Messages.send(sender, "stats.player-not-found", "player", name);
                return true;
            }
            GameSession playerSession = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
            if (playerSession == null || (session != null && session != playerSession)) {
                Messages.send(sender, "swap.not-same-game");
                return true;
            }
            session = playerSession;
            if (!players.contains(player)) players.add(player);
        }

        GameState state = session.getState();
        if (state == GameState.WAITING || state == GameState.ENDING || !session.swapTeams(players)) {
            Messages.send(sender, "swap.failed");
            return true;
        }
        Messages.send(sender, "swap.success", "players", String.join(", ", players.stream().map(Player::getName).toList()));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length > 2) return Collections.emptyList();
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }
}
