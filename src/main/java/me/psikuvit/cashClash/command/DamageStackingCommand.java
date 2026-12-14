package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Standalone /damagestacking, for testing damage stacking: {@code hit} has every enemy in the
 * sender's game hit them at once, {@code hit delay} one after another in alphabetical order,
 * {@code damage-stacking.test-hit-delay-ticks} apart.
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
        Player victim = (Player) sender;
        Team team = session.getPlayerTeam(victim);
        List<Player> attackers = session.getPlayers().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(p -> !p.equals(victim) && p.getGameMode() != GameMode.SPECTATOR)
                .filter(p -> team == null || session.getPlayerTeam(p) != team)
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (attackers.isEmpty()) {
            Messages.send(sender, "damage-stacking.no-attackers");
            return true;
        }

        boolean delayed = args.length > 1;
        int delay = CashClashPlugin.getInstance().getConfigManager().getDamageStackingTestHitDelayTicks();
        for (int i = 0; i < attackers.size(); i++) {
            Player attacker = attackers.get(i);
            Runnable hit = () -> {
                if (attacker.isOnline() && victim.isOnline()) attacker.attack(victim);
            };
            if (delayed && i > 0) SchedulerUtils.runTaskLater(hit, (long) i * delay);
            else hit.run();
        }
        String delayText = delayed ? CashClashPlugin.getInstance().getMessagesConfig()
                .getMessage("damage-stacking.test-delay", "ticks", String.valueOf(delay)) : "";
        Messages.send(victim, "damage-stacking.test-started", "count", String.valueOf(attackers.size()), "delay", delayText);
        return true;
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (args.length == 1) return List.of("hit");
        if (args.length == 2 && args[0].equalsIgnoreCase("hit")) return List.of("delay");
        return List.of();
    }
}
