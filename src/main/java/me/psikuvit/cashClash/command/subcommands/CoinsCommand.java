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
import org.jspecify.annotations.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class CoinsCommand extends AbstractArgCommand {

    public CoinsCommand() {
        super("coins", Collections.emptyList(), "cashclash.admin");
    }

    /**
     * {@code /cc coins <amount>} gives the sender coins, {@code /cc coins <player> <amount>} gives
     * them to that player.
     */
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NonNull @NotNull String[] args) {
        Player target;
        String amountArg;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[0]);
            amountArg = args[1];
            if (target == null) {
                Messages.send(sender, "stats.player-not-found", "player", args[0]);
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
            amountArg = args.length == 1 ? args[0] : "";
        } else {
            Messages.send(sender, "command.only-players");
            return true;
        }

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(target);
        if (session == null || session.getCashClashPlayer(target.getUniqueId()) == null) {
            Messages.send(sender, "generic.player-not-in-game");
            return true;
        }

        if (session.getState() == GameState.WAITING) {
            Messages.send(sender, "generic.game-started");
            return true;
        }

        long amount;
        try {
            amount = Long.parseLong(amountArg);
        } catch (NumberFormatException e) {
            Messages.send(sender, "generic.invalid-amount-number");
            return true;
        }

        session.getCashClashPlayer(target.getUniqueId()).addCoinsSilently(amount);
        Messages.send(sender, "admin-tools.coins-given", "amount", String.format("%,d", amount), "player", target.getName());
        if (target != sender) {
            Messages.send(target, "admin-tools.coins-received", "amount", String.format("%,d", amount));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length != 1) return Collections.emptyList();
        String token = args[0].toLowerCase(Locale.ROOT);
        return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(token)).toList();
    }
}
