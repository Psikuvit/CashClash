package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;

/**
 * Standalone /leave command - walks out of the player's game exactly as disconnecting would
 * (the last enemy to hit them gets the kill, their payouts wait for them, their spot is kept for
 * /rejoin), then puts them in the hub. A duel can't be rejoined: leaving it is for good. Also
 * leaves the duel queue.
 */
public class LeaveCommand extends Command {

    public LeaveCommand() {
        super("leave");
        setDescription("Leave your Cash Clash game");
        setUsage("/<command>");
        setPermission("cashclash.use");
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull @NonNull String @NonNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }

        CashClashPlugin plugin = CashClashPlugin.getInstance();
        GameSession session = plugin.getGameManager().getPlayerSession(player);
        if (session == null) {
            if (plugin.getSpectatorManager().stop(player, "spectate.stopped") || plugin.getDuelManager().leave(player)) return true;
            Messages.send(player, "rejoin.not-in-game");
            return true;
        }

        plugin.getMythicItemManager().cleanupOnQuit(player);
        boolean kept = plugin.getRejoinManager().leaveGame(player, session, false);

        plugin.getLobbyManager().sendToLobby(player);
        if (kept) {
            Messages.send(player, "rejoin.left-game",
                    "timeout_seconds", String.valueOf(plugin.getConfigManager().getRejoinTimeoutSeconds()));
        } else {
            Messages.send(player, session.isDuel() ? "duels.left" : "rejoin.left-game-for-good");
        }
        return true;
    }
}
