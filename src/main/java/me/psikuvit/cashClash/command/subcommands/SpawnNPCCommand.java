package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.command.CommandValidation;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * Command to spawn a mannequin NPC - the arena selector, a "Coming Soon" placeholder, the list of
 * games to watch or the duels menu. Usage: /cc spawnnpc
 * [arena|coming-soon|spectate|duels|remove], the spectate and duels ones followed by an optional
 * direction and villager type.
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
            Messages.send(player, "spawnnpc.help-duels");
            Messages.send(player, "spawnnpc.help-remove");
            Messages.send(player, "spawnnpc.total-saved", "count", String.valueOf(CashClashPlugin.getInstance().getMannequinManager().getCount()));
            return true;
        }

        String subAction = args[0].toLowerCase();

        switch (subAction) {
            case "arena" -> CashClashPlugin.getInstance().getMannequinManager().createArenaMannequin(player.getLocation(), player);
            case "coming-soon" -> CashClashPlugin.getInstance().getMannequinManager().createComingSoonMannequin(player.getLocation(), player);
            case "spectate", "duels" -> {
                Location loc = player.getLocation();
                if (args.length > 1) {
                    BlockFace facing = parseFacing(args[1]);
                    if (facing == null) {
                        Messages.send(player, "spawnnpc.invalid-direction");
                        return true;
                    }
                    loc.setDirection(facing.getDirection());
                }
                Villager.Type look = args.length > 2 ? CommandValidation.parseVillagerType(args[2]) : null;
                if (args.length > 2 && look == null) {
                    Messages.send(player, "template.invalid-villager-type", "type", args[2],
                            "types", String.join(", ", CommandValidation.villagerTypes()));
                    return true;
                }
                if (subAction.equals("duels")) CashClashPlugin.getInstance().getMannequinManager().createDuelsMannequin(loc, look, player);
                else CashClashPlugin.getInstance().getMannequinManager().createSpectateMannequin(loc, look, player);
            }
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
            return List.of("arena", "coming-soon", "spectate", "duels", "remove");
        }
        if (args[0].equalsIgnoreCase("spectate") || args[0].equalsIgnoreCase("duels")) {
            if (args.length == 2) return List.of("north", "east", "south", "west");
            if (args.length == 3) return CommandValidation.villagerTypes();
        }
        return Collections.emptyList();
    }

    private static BlockFace parseFacing(String value) {
        return switch (value.toLowerCase()) {
            case "north" -> BlockFace.NORTH;
            case "east" -> BlockFace.EAST;
            case "south" -> BlockFace.SOUTH;
            case "west" -> BlockFace.WEST;
            default -> null;
        };
    }
}
