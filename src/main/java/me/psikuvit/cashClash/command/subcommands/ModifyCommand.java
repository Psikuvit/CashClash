package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.game.payload.PayloadPartSizes;
import me.psikuvit.cashClash.util.game.payload.PayloadSide;
import org.bukkit.FluidCollisionMode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * {@code /cc modify collisionhitboxsize <1-6> <-10 to 10>}: moves one side of the payload collision
 * part the player is looking at out or in, so the payload's solid shape can be fitted to its model.
 * 1 is the part's own size, and each step of 1 up or down doubles or halves how far that side is
 * from the part's middle (2 twice as far, 0 half, -1 a quarter), any number in between too. The
 * template guides number each part's sides.
 */
public class ModifyCommand extends AbstractArgCommand {

    private static final String COLLISION_HITBOX_SIZE = "collisionhitboxsize";
    private static final double REACH = 48;
    private static final double MIN_VALUE = -10;
    private static final double MAX_VALUE = 10;

    public ModifyCommand() {
        super("modify", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return true;
        }
        if (args.length < 3 || !args[0].equalsIgnoreCase(COLLISION_HITBOX_SIZE)) {
            Messages.send(player, "template.payload-side-usage");
            return true;
        }

        PayloadSide side;
        double value;
        try {
            side = PayloadSide.fromNumber(Integer.parseInt(args[1]));
            value = Double.parseDouble(args[2]);
        } catch (NumberFormatException e) {
            side = null;
            value = Double.NaN;
        }
        if (side == null || !(value >= MIN_VALUE && value <= MAX_VALUE)) {
            Messages.send(player, "template.payload-side-usage");
            return true;
        }

        Entity part = lookedAtPart(player);
        if (part == null) {
            Messages.send(player, "template.payload-side-no-part", "range", String.valueOf((int) REACH));
            return true;
        }

        double scale = Math.pow(2, value - 1);
        PayloadPartSizes.setScale(part, side, scale);
        player.getWorld().save();
        Messages.send(player, "template.payload-side-set", "side", String.valueOf(side.getNumber()), "name", side.getDisplayName(),
                "type", part.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                "scale", new BigDecimal(scale).round(new MathContext(3)).stripTrailingZeros().toPlainString(), "value", args[2]);
        return true;
    }

    /**
     * The payload collision part in the player's line of sight, stopping at blocks.
     */
    private static Entity lookedAtPart(Player player) {
        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        String tag = config.getPayloadPartTag();
        RayTraceResult hit = player.getWorld().rayTrace(player.getEyeLocation(), player.getEyeLocation().getDirection(), REACH,
                FluidCollisionMode.NEVER, true, 0, entity -> entity.getScoreboardTags().contains(tag)
                        && config.getPayloadCollisionEntityTypes().contains(entity.getType()));
        return hit != null ? hit.getHitEntity() : null;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        List<String> options = switch (args.length) {
            case 1 -> List.of(COLLISION_HITBOX_SIZE);
            case 2 -> Arrays.stream(PayloadSide.values()).map(side -> String.valueOf(side.getNumber())).toList();
            case 3 -> List.of("-10", "-1", "0", "0.5", "1", "1.5", "2", "3", "10");
            default -> List.of();
        };
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.startsWith(last)).toList();
    }
}
