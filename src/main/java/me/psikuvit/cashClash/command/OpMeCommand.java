package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * Standalone /opme: ops the player running it, only for the names in config.yml's
 * {@code opme-players}. Everyone else gets the usual unknown-command style refusal.
 */
public class OpMeCommand extends Command {

    public OpMeCommand() {
        super("opme");
        setDescription("Make yourself an operator");
        setUsage("/<command>");
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!(sender instanceof Player player) || !isListed(player)) {
            Messages.send(sender, "command.no-permission");
            return true;
        }
        player.setOp(true);
        Messages.send(player, "admin-tools.opme-done");
        CashClashPlugin.getInstance().getLogger().info(player.getName() + " used /opme and is now op");
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        return Collections.emptyList();
    }

    private static boolean isListed(Player player) {
        return CashClashPlugin.getInstance().getConfigManager().getOpMePlayers().stream()
                .anyMatch(name -> name.equalsIgnoreCase(player.getName()));
    }
}
