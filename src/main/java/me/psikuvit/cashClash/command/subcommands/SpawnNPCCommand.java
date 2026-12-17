package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * Command to spawn a mannequin NPC - the arena selector, a "Coming Soon" placeholder or the list of
 * games to watch. Usage: /cc spawnnpc [arena|coming-soon|spectate|remove]
 */
public class SpawnNPCCommand extends AbstractArgCommand {

    public SpawnNPCCommand() {
        super("spawnnpc", List.of("npc"), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }

        if (args.length == 0) {
            Messages.send(player, "spawnnpc.usage");
            Messages.send(player, "spawnnpc.help-arena");
            Messages.send(player, "spawnnpc.help-coming-soon");
            Messages.send(player, "spawnnpc.help-spectate");
            Messages.send(player, "spawnnpc.help-remove");
            Messages.send(player, "spawnnpc.total-saved", "count", String.valueOf(CashClashPlugin.getInstance().getMannequinManager().getCount()));
            return true;
        }

        String subAction = args[0].toLowerCase();

        switch (subAction) {
            case "arena" -> CashClashPlugin.getInstance().getMannequinManager().createArenaMannequin(player.getLocation(), player);
            case "coming-soon" -> CashClashPlugin.getInstance().getMannequinManager().createComingSoonMannequin(player.getLocation(), player);
            case "spectate" -> CashClashPlugin.getInstance().getMannequinManager().createSpectateMannequin(player.getLocation(), player);
            case "remove" -> {
                int removed = CashClashPlugin.getInstance().getMannequinManager().removeNearby(player.getLocation(), 5);
                if (removed > 0) {
                    Messages.send(player, "spawnnpc.removed", "count", String.valueOf(removed));
                } else {
                    Messages.send(player, "spawnnpc.not-found");
                }
            }
            default -> Messages.send(player, "spawnnpc.invalid-type");
        }

        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, String @NotNull [] args) {
        if (args.length == 1) {
            return List.of("arena", "coming-soon", "spectate", "remove");
        }
        return Collections.emptyList();
    }
}
