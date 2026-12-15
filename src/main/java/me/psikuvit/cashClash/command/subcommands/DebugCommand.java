package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Turns the debug modes on and off ({@code /cc debug <mode|all> <on|off>}, {@code list}), or shows
 * a player's state ({@code /cc debug <player>}).
 */
public class DebugCommand extends AbstractArgCommand {

    public DebugCommand() {
        super("debug", List.of("d"), "cashclash.admin.debug");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        if (args.length < 1 || args[0].equalsIgnoreCase("list")) {
            sendModes(sender, cfg);
            return true;
        }

        List<Messages.DebugCategory> modes = findModes(args[0]);
        if (!modes.isEmpty()) {
            boolean enabled = !cfg.getDebugModes().containsAll(modes);
            if (args.length > 1) {
                enabled = args[1].equalsIgnoreCase("on");
                if (!enabled && !args[1].equalsIgnoreCase("off")) {
                    Messages.send(sender, "debug.mode-usage");
                    return false;
                }
            }
            cfg.setDebugModes(modes, enabled);
            Messages.send(sender, enabled ? "debug.mode-on" : "debug.mode-off", "mode", args[0].toLowerCase(Locale.ROOT));
            return true;
        }

        Player target = Bukkit.getPlayer(args[0]);
        if (target == null) {
            Messages.send(sender, "debug.player-not-found", "player", args[0]);
            return false;
        }

        UUID uuid = target.getUniqueId();
        Messages.send(sender, "debug.session-header", "player_name", target.getName());

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(target);
        if (session == null) {
            Messages.send(sender, "debug.no-session");
        } else {
            Messages.send(sender, "debug.session-id", "session_id", session.getSessionId().toString());
            Messages.send(sender, "debug.arena", "arena_number", String.valueOf(session.getArenaNumber()));
            Messages.send(sender, "debug.round", "round", String.valueOf(session.getCurrentRound()));

            CashClashPlayer ccp = session.getCashClashPlayer(uuid);
            if (ccp != null) {
                Messages.send(sender, "debug.coins", "coins", String.format("%,d", ccp.getCoins()));
                Messages.send(sender, "debug.lives", "lives", String.valueOf(ccp.getLives()));
            }

            MythicItem mythic = CashClashPlugin.getInstance().getMythicItemManager().getPlayerMythic(session, uuid);
            if (mythic != null) {
                Messages.send(sender, "debug.mythic-line", "mythic_name", mythic.getDisplayName());
            } else {
                Messages.send(sender, "stats.no-mythic");
            }
        }

        if (CashClashPlugin.getInstance().getCustomItemManager().getHandler(InvisCloakHandler.class).isInvisActive(uuid)) {
            Messages.send(sender, "debug.invis-cloak-active");
        }

        Messages.send(sender, "debug.footer");
        return true;
    }

    /**
     * The debug mode called {@code name}, every mode for "all", or none.
     */
    private List<Messages.DebugCategory> findModes(String name) {
        if (name.equalsIgnoreCase("all")) return List.of(Messages.DebugCategory.values());
        return Arrays.stream(Messages.DebugCategory.values()).filter(mode -> mode.key().equalsIgnoreCase(name)).toList();
    }

    private void sendModes(CommandSender sender, ConfigManager cfg) {
        MessagesConfig messages = CashClashPlugin.getInstance().getMessagesConfig();
        Messages.send(sender, "debug.mode-list-header");
        for (Messages.DebugCategory mode : Messages.DebugCategory.values()) {
            Messages.send(sender, cfg.isDebugEnabled(mode) ? "debug.mode-list-on" : "debug.mode-list-off",
                    "mode", mode.key(), "description", messages.getMessage("debug.modes." + mode.key()));
        }
        Messages.send(sender, "debug.mode-usage");
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, String @NotNull [] args) {
        Stream<String> options = switch (args.length) {
            case 1 -> Stream.of(Stream.of("list", "all"),
                    Arrays.stream(Messages.DebugCategory.values()).map(Messages.DebugCategory::key),
                    Bukkit.getOnlinePlayers().stream().map(Player::getName)).flatMap(names -> names);
            case 2 -> findModes(args[0]).isEmpty() ? Stream.empty() : Stream.of("on", "off");
            default -> Stream.empty();
        };
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.filter(option -> option.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }
}
