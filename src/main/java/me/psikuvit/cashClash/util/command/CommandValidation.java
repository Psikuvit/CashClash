package me.psikuvit.cashClash.util.command;

import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;

import java.util.List;

/**
 * Common command validation helpers to eliminate duplicate Player checks
 * across command subcommand classes.
 */
public class CommandValidation {
    private CommandValidation() {
        throw new AssertionError("Utility class - do not instantiate");
    }

    /**
     * Validate that the command sender is a Player.
     * Sends error message and returns false if validation fails.
     */
    public static boolean validatePlayer(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Messages.send(sender, "command.only-players");
            return false;
        }
        return true;
    }

    /**
     * Get the Player from CommandSender, or null if not a Player.
     * Sends error message if validation fails.
     */
    public static Player getPlayerOrNull(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return null;
        }
        return player;
    }

    /**
     * Every biome look a villager can have, by its Minecraft name.
     */
    public static List<String> villagerTypes() {
        return Registry.VILLAGER_TYPE.stream().map(type -> type.getKey().getKey()).sorted().toList();
    }

    /**
     * The villager type of that name, or null if there's none.
     */
    public static Villager.Type parseVillagerType(String name) {
        return Registry.VILLAGER_TYPE.stream().filter(type -> type.getKey().getKey().equalsIgnoreCase(name)).findFirst().orElse(null);
    }
}
