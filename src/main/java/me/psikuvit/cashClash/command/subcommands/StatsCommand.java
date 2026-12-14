package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class StatsCommand extends AbstractArgCommand {
    public StatsCommand() {
        super("stats", Collections.emptyList(), null);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                Messages.send(sender, "stats.only-players-no-args");
                return true;
            }

            PlayerData data = CashClashPlugin.getInstance().getPlayerDataManager().getData(player.getUniqueId());
            Messages.send(player, "stats.title");
            sendStats(player, data);
            return true;
        }

        if (args.length == 1 && !args[0].equalsIgnoreCase("reset")) {
            OfflinePlayer target = Bukkit.getPlayerExact(args[0]);
            if (target == null) target = Bukkit.getOfflinePlayerIfCached(args[0]);
            if (target == null || (!target.isOnline() && !target.hasPlayedBefore())) {
                Messages.send(sender, "stats.player-not-found", "player", args[0]);
                return true;
            }

            Optional<PlayerData> data = CashClashPlugin.getInstance().getPlayerDataManager().readData(target.getUniqueId());
            if (data.isEmpty()) {
                Messages.send(sender, "stats.player-not-found", "player", args[0]);
                return true;
            }
            String name = target.getName() != null ? target.getName() : args[0];
            Messages.send(sender, "stats.title-other", "player", name);
            sendStats(sender, data.get());
            return true;
        }

        // Admin actions: /cc stats reset <player>
        if (args.length >= 2 && args[0].equalsIgnoreCase("reset")) {
            if (!sender.hasPermission("cashclash.admin")) {
                Messages.send(sender, "generic.permission-reset-stats");
                return true;
            }

            Player target = Bukkit.getPlayer(args[1]);
            if (target == null) {
                Messages.send(sender, "stats.reset-target-not-found", "player", args[1]);
                return true;
            }

            UUID tid = target.getUniqueId();
            PlayerData data = CashClashPlugin.getInstance().getPlayerDataManager().getData(tid);
            data.setKills(0);
            data.setDeaths(0);
            data.setWins(0);
            data.setTotalCoinsInvested(0L);

            Messages.send(sender, "stats.reset-success", "player_name", target.getName());

            return true;
        }

        Messages.send(sender, "stats.invalid-args");
        return true;
    }

    private static void sendStats(CommandSender to, PlayerData data) {
        Messages.send(to, "stats.wins", "wins", String.valueOf(data.getWins()));
        Messages.send(to, "stats.kills", "kills", String.valueOf(data.getKills()));
        Messages.send(to, "stats.deaths", "deaths", String.valueOf(data.getDeaths()));
        Messages.send(to, "stats.total-invested", "invested", String.valueOf(data.getTotalCoinsInvested()));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        List<String> out = new ArrayList<>();

        if (args.length == 1) {
            String token = args[0].toLowerCase();
            if ("reset".startsWith(token) && sender.hasPermission("cashclash.admin")) {
                out.add("reset");
            }
            Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(n -> n.toLowerCase().startsWith(token)).forEach(out::add);

            return out;
        }

        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("reset")) {
                String token = args[1].toLowerCase();
                out.addAll(
                    Bukkit.getOnlinePlayers()
                        .stream()
                        .map(Player::getName)
                        .filter(n -> n.toLowerCase().startsWith(token))
                        .toList()
                );
            }

            return out;
        }

        return out;
    }
}
