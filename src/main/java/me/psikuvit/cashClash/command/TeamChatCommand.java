package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.chat.ChatChannel;
import me.psikuvit.cashClash.chat.ChatManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;

/**
 * Standalone /tc command - turns team chat on or off, in a game only.
 */
public class TeamChatCommand extends Command {

    public TeamChatCommand() {
        super("tc");
        setDescription("Turn team chat on or off");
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
        if (plugin.getGameManager().getPlayerSession(player) == null) {
            Messages.send(player, "chat.not-in-game-message");
            return true;
        }

        ChatManager chatManager = plugin.getChatManager();
        boolean on = chatManager.getPlayerChannel(player) != ChatChannel.TEAM;
        chatManager.setPlayerChannel(player, on ? ChatChannel.TEAM : ChatChannel.GLOBAL);
        Messages.send(player, on ? "chat.team-chat-on" : "chat.team-chat-off");
        return true;
    }
}
