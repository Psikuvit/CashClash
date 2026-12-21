package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.command.BuilderCommand;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@code /cc remove huntersmarktext}: removes every Hunter's Mark "+N%" text within
 * {@code admin-tools.hunters-mark-text-radius} blocks - anywhere, game, hub or practice range.
 * {@code /cc remove builder <player>} takes the builder rank away, like {@code /remove builder}.
 */
public class RemoveCommand extends AbstractArgCommand {

    public RemoveCommand() {
        super("remove", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("builder")) {
            return new BuilderCommand(true).execute(sender, "remove", args);
        }
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("huntersmarktext")) {
            Messages.send(sender, "admin-tools.remove-usage");
            return true;
        }

        double radius = CashClashPlugin.getInstance().getConfigManager().getHuntersMarkTextRemoveRadius();
        int removed = 0;
        for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
            if (!HuntersMarkHandler.isMarkText(entity)) continue;
            entity.remove();
            removed++;
        }
        Messages.send(sender, "admin-tools.hunters-mark-text-removed", "count", String.valueOf(removed));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length == 1) {
            return Stream.of("huntersmarktext", "builder").filter(option -> option.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("builder")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return Collections.emptyList();
    }
}
