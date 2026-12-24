package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.LeaveResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;

public class LeaveCommand extends AbstractArgCommand {
    public LeaveCommand() {
        super("leave", Collections.emptyList(), null);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }

        var session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session != null) {
            session.removePlayer(player);
            CashClashPlugin.getInstance().getGameManager().removePlayerFromSession(player);

            CashClashPlugin.getInstance().getLobbyManager().sendToLobby(player);
            Messages.send(player, "gamestate.left-game");
            return true;
        }
        if (CashClashPlugin.getInstance().getSpectatorManager().stop(player, "spectate.stopped")
                || CashClashPlugin.getInstance().getDuelManager().leave(player)) {
            return true;
        }
        if (CashClashPlugin.getInstance().getQueueManager().leave(player) != LeaveResult.NOT_QUEUED) {
            return true;
        }
        if (CashClashPlugin.getInstance().getPracticeRangeManager().leave(player)) {
            Messages.send(player, "practice.left");
            return true;
        }
        Messages.send(player, "generic.player-not-in-game");
        return true;
    }
}

