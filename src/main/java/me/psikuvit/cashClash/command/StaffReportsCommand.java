package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.manager.player.ReportManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The two operator commands for reports: {@code /see reports} shows the latest ones and
 * {@code /hide reports} turns their chat messages off, or back on.
 */
public class StaffReportsCommand extends Command {

    private static final String PERMISSION = "cashclash.admin";

    private final boolean hide;

    public StaffReportsCommand(boolean hide) {
        super(hide ? "hide" : "see");
        this.hide = hide;
        setDescription(hide ? "Hide or unhide player reports" : "See the latest player reports");
        setUsage("/<command> reports");
        setPermission(PERMISSION);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) {
            Messages.send(sender, "command.no-permission");
            return true;
        }
        if (args.length < 1 || !args[0].equalsIgnoreCase("reports")) {
            Messages.send(sender, "report.staff-usage", "command", getName());
            return true;
        }

        ReportManager reportManager = CashClashPlugin.getInstance().getReportManager();
        if (!hide) reportManager.showLatest(sender);
        else if (sender instanceof Player player) reportManager.toggleHidden(player);
        else Messages.send(sender, "command.only-players");
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        return args.length == 1 && sender.hasPermission(PERMISSION) ? List.of("reports") : List.of();
    }
}
