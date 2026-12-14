package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * {@code /cc reset attackersspawn <templateId>}: takes every attackers' spawn red concrete block
 * out of a payload map.
 */
public class ResetCommand extends AbstractArgCommand {

    public ResetCommand() {
        super("reset", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length < 2 || !args[0].equalsIgnoreCase("attackersspawn")) {
            Messages.send(sender, "template.reset-usage");
            return true;
        }
        PayloadTemplateSetup.resetAttackersSpawns(sender, args[1]);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        if (args.length == 1) return "attackersspawn".startsWith(last) ? List.of("attackersspawn") : List.of();
        if (args.length == 2) {
            return CashClashPlugin.getInstance().getArenaManager().getAllTemplates().keySet().stream()
                    .filter(id -> id.toLowerCase().startsWith(last)).toList();
        }
        return Collections.emptyList();
    }
}
