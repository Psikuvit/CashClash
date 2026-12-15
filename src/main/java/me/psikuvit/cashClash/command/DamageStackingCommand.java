package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Standalone /damagestacking, for testing damage stacking: {@code hit} has everyone in the
 * sender's game hit the enemy they're looking at, all at once; {@code hit delay} one after another
 * in alphabetical order, {@code damage-stacking.test-hit-delay-ticks} apart.
 */
public class DamageStackingCommand extends Command {

    private static final String PERMISSION = "cashclash.admin";

    public DamageStackingCommand() {
        super("damagestacking");
        setDescription("Test damage stacking");
        setUsage("/<command> hit [delay]");
        setPermission(PERMISSION);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) {
            Messages.send(sender, "command.no-permission");
            return true;
        }
        if (args.length < 1 || !args[0].equalsIgnoreCase("hit") || (args.length > 1 && !args[1].equalsIgnoreCase("delay"))) {
            Messages.send(sender, "damage-stacking.usage");
            return true;
        }
        GameSession session = sender instanceof Player player ? CashClashPlugin.getInstance().getGameManager().getPlayerSession(player) : null;
        if (session == null) {
            Messages.send(sender, "damage-stacking.not-in-game");
            return true;
        }
        List<Player> hitters = session.getPlayers().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(p -> !AbilityTargets.isSpectator(p))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();

        int delay = args.length > 1 ? CashClashPlugin.getInstance().getConfigManager().getDamageStackingTestHitDelayTicks() : 0;
        for (int i = 0; i < hitters.size(); i++) {
            Player hitter = hitters.get(i);
            if (delay > 0 && i > 0) SchedulerUtils.runTaskLater(() -> hit(sender, hitter), (long) i * delay);
            else hit(sender, hitter);
        }
        return true;
    }

    private static void hit(CommandSender sender, Player hitter) {
        if (!hitter.isOnline()) return;
        AttributeInstance reach = hitter.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        LivingEntity target = AbilityTargets.lookedAt(hitter, reach != null ? reach.getValue() : 3.0, 1.0,
                entity -> AbilityTargets.isEnemy(hitter, entity));
        if (target == null) {
            Messages.send(sender, "damage-stacking.test-no-target", "player", hitter.getName());
            return;
        }
        Messages.send(sender, "damage-stacking.test-hit", "player", hitter.getName(), "target", target.getName());
        hitter.swingMainHand();
        hitter.attack(target);
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (args.length == 1) return List.of("hit");
        if (args.length == 2 && args[0].equalsIgnoreCase("hit")) return List.of("delay");
        return List.of();
    }
}
