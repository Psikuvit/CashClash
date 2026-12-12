package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.manager.lobby.LaunchPadManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;

/**
 * /cc launchpressureplate - makes the pressure plate looked at a launch pad throwing players the
 * way the sender is facing, or turns it back into a plain plate.
 */
public class LaunchPressurePlateCommand extends AbstractArgCommand {

    private static final int REACH_BLOCKS = 6;

    public LaunchPressurePlateCommand() {
        super("launchpressureplate", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }

        Block plate = player.getTargetBlockExact(REACH_BLOCKS);
        if (!LaunchPadManager.isPressurePlate(plate)) {
            Messages.send(player, "admin.launch-pad-not-plate");
            return true;
        }

        boolean added = CashClashPlugin.getInstance().getLaunchPadManager().toggle(plate, player.getLocation().getYaw());
        Messages.send(player, added ? "admin.launch-pad-added" : "admin.launch-pad-removed");
        return true;
    }
}
