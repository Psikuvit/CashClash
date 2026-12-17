package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Standalone /spectatematch &lt;player&gt;, for everyone: watches the game that player is in.
 */
public class SpectateMatchCommand extends Command {

    public SpectateMatchCommand() {
        super("spectatematch");
        setDescription("Watch the game a player is in");
        setUsage("/<command> <player>");
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }
        if (args.length < 1) {
            Messages.send(player, "spectate.usage");
            return true;
        }

        CashClashPlugin plugin = CashClashPlugin.getInstance();
        Player target = Bukkit.getPlayerExact(args[0]);
        GameSession session = target == null ? null : plugin.getGameManager().getPlayerSession(target);
        if (session == null) {
            Messages.send(player, "spectate.not-playing", "player", args[0].replaceAll("\\W", ""));
            return true;
        }
        plugin.getSpectatorManager().watch(player, session);
        return true;
    }
}
