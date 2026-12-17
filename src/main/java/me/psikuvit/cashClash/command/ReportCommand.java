package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.gui.ReportGUI;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Standalone /report &lt;player&gt;, for everyone: opens the report menu. The player can have left
 * already, as long as the server still knows their name.
 */
public class ReportCommand extends Command {

    public ReportCommand() {
        super("report");
        setDescription("Report a player");
        setUsage("/<command> <player>");
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }
        if (args.length < 1) {
            Messages.send(player, "report.usage");
            return true;
        }

        OfflinePlayer reported = Bukkit.getPlayerExact(args[0]);
        if (reported == null) reported = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (reported == null) {
            Messages.send(player, "report.unknown-player", "player", args[0].replaceAll("\\W", ""));
            return true;
        }
        if (reported.getUniqueId().equals(player.getUniqueId())) {
            Messages.send(player, "report.yourself");
            return true;
        }
        if (CashClashPlugin.getInstance().getReportManager().refuseOnCooldown(player)) return true;

        ReportGUI.open(player, reported);
        return true;
    }
}
