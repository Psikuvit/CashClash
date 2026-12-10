package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * {@code /cc pause} and {@code /cc unpause}: freezes the game the sender is in and stops its
 * timers, or lets it carry on.
 */
public class PauseCommand extends AbstractArgCommand {

    private final boolean pause;

    public PauseCommand(boolean pause) {
        super(pause ? "pause" : "unpause", List.of(), "cashclash.admin");
        this.pause = pause;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session == null) {
            Messages.send(sender, "generic.not-in-game");
            return true;
        }

        if (pause && !session.pause()) {
            Messages.send(sender, session.isPaused() ? "admin.pause-already" : "admin.pause-not-running");
        } else if (!pause && !session.unpause()) {
            Messages.send(sender, "admin.unpause-not-paused");
        }
        return true;
    }
}
