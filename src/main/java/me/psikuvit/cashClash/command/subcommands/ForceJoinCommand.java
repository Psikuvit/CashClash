package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * /cc forcejoin &lt;player&gt; &lt;red|blue&gt; - puts a player into a running game mid-match, from
 * the hub, the queue, the practice range or spectator mode. The game is the one the sender is in
 * (playing or spectating), or the only one running.
 */
public class ForceJoinCommand extends AbstractArgCommand {

    public ForceJoinCommand() {
        super("forcejoin", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String @NotNull [] args) {
        if (args.length < 2) {
            Messages.send(sender, "forcejoin.usage");
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            Messages.send(sender, "forcejoin.player-not-found", "player", args[0]);
            return true;
        }
        int teamNumber = switch (args[1].toLowerCase(Locale.ROOT)) {
            case "red" -> 1;
            case "blue" -> 2;
            default -> 0;
        };
        if (teamNumber == 0) {
            Messages.send(sender, "forcejoin.usage");
            return true;
        }

        CashClashPlugin plugin = CashClashPlugin.getInstance();
        GameManager gameManager = plugin.getGameManager();
        if (gameManager.getPlayerSession(target) != null) {
            Messages.send(sender, "forcejoin.already-in-game", "player", target.getName());
            return true;
        }

        GameSession session = findSession(sender, gameManager);
        if (session == null) {
            Messages.send(sender, "forcejoin.no-game");
            return true;
        }

        plugin.getQueueManager().remove(target);
        plugin.getDuelManager().leave(target);
        plugin.getPracticeRangeManager().remove(target);
        if (!session.forceJoin(target, teamNumber)) {
            Messages.send(sender, "forcejoin.no-game");
            return true;
        }

        String team = teamNumber == 1 ? "Red" : "Blue";
        Messages.send(sender, "forcejoin.success", "player", target.getName(), "team", team);
        Messages.send(target, "forcejoin.joined", "team", team);
        Messages.broadcast(session.getPlayers(), "forcejoin.broadcast", "player", target.getName(), "team", team);
        return true;
    }

    private static GameSession findSession(CommandSender sender, GameManager gameManager) {
        List<GameSession> sessions = gameManager.getActiveSessions().stream().filter(session -> !session.isDuel()).toList();
        if (sender instanceof Player player) {
            for (GameSession session : sessions) {
                if (player.getWorld().equals(session.getGameWorld())) return session;
            }
        }
        return sessions.size() == 1 ? sessions.getFirst() : null;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(last)).toList();
        }
        if (args.length == 2) return Stream.of("red", "blue").filter(s -> s.startsWith(last)).toList();
        return Collections.emptyList();
    }
}
