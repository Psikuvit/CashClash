package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.rank.Rank;
import me.psikuvit.cashClash.rank.RankManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The operator commands for the builder rank: {@code /builder <player>} gives it and
 * {@code /remove builder <player>} takes it away.
 */
public class BuilderCommand extends Command {

    private static final String PERMISSION = "cashclash.admin";

    private final boolean remove;

    public BuilderCommand(boolean remove) {
        super(remove ? "remove" : "builder");
        this.remove = remove;
        setDescription(remove ? "Take the builder rank away" : "Give someone the builder rank");
        setUsage(remove ? "/<command> builder <player>" : "/<command> <player>");
        setPermission(PERMISSION);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) {
            Messages.send(sender, "command.no-permission");
            return true;
        }
        if (remove ? args.length < 2 || !args[0].equalsIgnoreCase("builder") : args.length < 1) {
            Messages.send(sender, remove ? "builder.remove-usage" : "builder.usage");
            return true;
        }

        String typed = remove ? args[1] : args[0];
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(typed);
        if (target == null) {
            Messages.send(sender, "ranks.player-unknown", "player", typed);
            return true;
        }
        String name = target.getName() != null ? target.getName() : typed;

        RankManager rankManager = CashClashPlugin.getInstance().getRankManager();
        Rank current = rankManager.getRank(target);
        if (remove ? current != Rank.BUILDER : current == Rank.BUILDER) {
            Messages.send(sender, remove ? "builder.not-builder" : "builder.already", "player", name);
            return true;
        }
        if (!remove && current != null) {
            Messages.send(sender, "builder.has-rank", "player", name, "rank", current.getDisplayName());
            return true;
        }

        if (!rankManager.setRank(target, remove ? null : Rank.BUILDER)) {
            Messages.send(sender, "ranks.save-failed", "player", name);
            return true;
        }
        Messages.send(sender, remove ? "builder.removed" : "builder.given", "player", name);
        Player online = target.getPlayer();
        if (online != null) Messages.send(online, remove ? "builder.removed-you" : "builder.given-you");
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (remove && args.length == 1) return List.of("builder");
        if (args.length == (remove ? 2 : 1)) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        return List.of();
    }
}
