package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.manager.lobby.QueueManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * {@code /cc payload}: the queue's next game is Payload, on one of the payload maps.
 */
public class PayloadCommand extends AbstractArgCommand {

    public PayloadCommand() {
        super("payload", List.of(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        QueueManager queueManager = CashClashPlugin.getInstance().getQueueManager();
        if (!queueManager.hasReadyArenaFor(GamemodeType.PAYLOAD)) {
            Messages.send(sender, "admin.payload-no-map");
            return true;
        }

        queueManager.setNextGamemode(GamemodeType.PAYLOAD);
        Messages.send(sender, "admin.next-gamemode-set", "gamemode", GamemodeType.PAYLOAD.getDisplayName());
        return true;
    }
}
