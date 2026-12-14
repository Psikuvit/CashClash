package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * {@code /cc playersnotinqueue}: everyone online who isn't queued, players in a game marked as such.
 */
public class PlayersNotInQueueCommand extends AbstractArgCommand {

    public PlayersNotInQueueCommand() {
        super("playersnotinqueue", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        List<String> names = Bukkit.getOnlinePlayers().stream()
                .filter(p -> !plugin.getQueueManager().isQueued(p))
                .map(p -> plugin.getGameManager().getPlayerSession(p) != null
                        ? plugin.getMessagesConfig().getMessage("admin-tools.not-in-queue-in-game", "player", p.getName())
                        : p.getName())
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();

        if (names.isEmpty()) {
            Messages.send(sender, "admin-tools.not-in-queue-none");
            return true;
        }
        Messages.send(sender, "admin-tools.not-in-queue", "count", String.valueOf(names.size()),
                "players", String.join("<gray>, </gray>", names));
        return true;
    }
}
