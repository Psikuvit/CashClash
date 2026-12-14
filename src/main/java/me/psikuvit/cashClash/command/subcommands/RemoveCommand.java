package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * {@code /cc remove huntersmarktext}: removes every Hunter's Mark "+N%" text within
 * {@code admin-tools.hunters-mark-text-radius} blocks - anywhere, game, hub or practice range.
 */
public class RemoveCommand extends AbstractArgCommand {

    public RemoveCommand() {
        super("remove", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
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
        if (args.length == 1 && "huntersmarktext".startsWith(args[0].toLowerCase())) return List.of("huntersmarktext");
        return Collections.emptyList();
    }
}
