package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.util.Messages;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * {@code /gmc}, {@code /gms} and {@code /gmsp}: switch your own game mode. Ops and builders.
 */
public class GamemodeShortcutCommand extends Command {

    private static final String PERMISSION = "cashclash.gamemode";

    private final GameMode mode;

    public GamemodeShortcutCommand(String name, GameMode mode) {
        super(name);
        this.mode = mode;
        setDescription("Switch to " + mode.name().toLowerCase() + " mode");
        setUsage("/<command>");
        setPermission(PERMISSION);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) {
            Messages.send(sender, "command.no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }
        player.setGameMode(mode);
        Messages.send(player, "builder.gamemode-set", "mode", mode.name().toLowerCase());
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        return List.of();
    }
}
