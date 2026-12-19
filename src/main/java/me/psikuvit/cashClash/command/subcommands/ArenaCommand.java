package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.Arena;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /cc arena <create|delete|list|assign|name|tp>}: the arenas games are played in, as many
 * as the server wants.
 */
public class ArenaCommand extends AbstractArgCommand {

    private static final List<String> ACTIONS = List.of("create", "delete", "list", "assign", "name", "tp");

    public ArenaCommand() {
        super("arena", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (!sender.hasPermission("cashclash.admin")) {
            Messages.send(sender, "chat.no-permission");
            return true;
        }

        if (args.length < 1) {
            Messages.send(sender, "chat.usage");
            return true;
        }

        String action = args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "create" -> arenaCreate(sender, args);
            case "delete" -> arenaDelete(sender, args);
            case "list" -> arenaList(sender);
            case "assign" -> arenaAssign(sender, args);
            case "name" -> arenaName(sender, args);
            case "tp" -> {
                if (sender instanceof Player player) arenaTp(player, args);
                else Messages.send(sender, "chat.only-players");
            }
            default -> Messages.send(sender, "chat.unknown-action");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 0) return out;
        String action = args[0].toLowerCase(Locale.ROOT);
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();

        if (args.length == 1) {
            for (String act : ACTIONS) if (act.startsWith(last)) out.add(act);
            return out;
        }

        boolean namesArena = List.of("delete", "assign", "name", "tp").contains(action);
        if (args.length == 2 && namesArena) {
            out.addAll(arenaManager.getAllArenas().values().stream()
                    .map(Arena::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(last))
                    .toList());
            return out;
        }

        if (args.length == 3 && (action.equals("assign") || action.equals("create"))) {
            out.addAll(arenaManager.getAllTemplates().keySet().stream()
                    .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(last))
                    .sorted()
                    .toList());
        }

        return out;
    }

    private void arenaCreate(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Messages.send(sender, "chat.create-usage");
            return;
        }

        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();
        String name = args[1];
        if (!checkNewName(sender, arenaManager, name, null)) return;

        String templateId = args.length >= 3 ? args[2] : null;
        if (templateId != null && arenaManager.getTemplate(templateId) == null) {
            Messages.send(sender, "chat.template-not-found", "template_id", templateId);
            return;
        }

        int number = arenaManager.createArena(name, templateId);
        Messages.send(sender, "chat.created", "arena_name", name, "arena_number", String.valueOf(number));
        if (templateId != null) {
            Messages.send(sender, "chat.assigned", "template_id", templateId, "arena_name", name);
        }
    }

    private void arenaDelete(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Messages.send(sender, "chat.delete-usage");
            return;
        }

        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();
        Arena arena = arenaManager.getArena(args[1]);
        Integer number = arena == null ? null : arenaManager.getArenaNumber(arena);
        if (number == null) {
            Messages.send(sender, "chat.not-found", "arena_id", args[1]);
            return;
        }
        if (arenaManager.isArenaInUse(number)) {
            Messages.send(sender, "chat.in-use", "arena_name", arena.getName());
            return;
        }

        arenaManager.deleteArena(number);
        Messages.send(sender, "chat.deleted", "arena_name", arena.getName());
    }

    private void arenaList(CommandSender sender) {
        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();
        Map<Integer, Arena> arenas = arenaManager.getAllArenas();
        if (arenas.isEmpty()) {
            Messages.send(sender, "chat.list-empty");
            return;
        }

        Messages.send(sender, "chat.list-header", "count", String.valueOf(arenas.size()));
        arenas.forEach((number, arena) -> Messages.send(sender, "chat.list-entry",
                "arena_number", String.valueOf(number),
                "arena_name", arena.getName(),
                "display_name", arena.getDisplayName(),
                "template_id", arena.getTemplateId() == null ? "-" : arena.getTemplateId(),
                "state", CashClashPlugin.getInstance().getMessagesConfig().getRaw(arenaManager.isArenaInUse(number) ? "chat.list-in-game"
                        : arena.isReady() ? "chat.list-ready" : "chat.list-not-ready")));
    }

    private void arenaName(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "chat.name-usage");
            return;
        }

        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();
        Arena arena = arenaManager.getArena(args[1]);
        Integer number = arena == null ? null : arenaManager.getArenaNumber(arena);
        if (number == null) {
            Messages.send(sender, "chat.not-found", "arena_id", args[1]);
            return;
        }

        String newName = args[2];
        if (!checkNewName(sender, arenaManager, newName, arena)) return;
        if (arenaManager.isArenaInUse(number)) {
            Messages.send(sender, "chat.in-use", "arena_name", arena.getName());
            return;
        }

        String oldName = arena.getName();
        arena.setName(newName);
        arenaManager.saveArena(number);
        Messages.send(sender, "chat.renamed", "old_name", oldName, "arena_name", newName);
    }

    private boolean checkNewName(CommandSender sender, ArenaManager arenaManager, String name, Arena except) {
        if (!arenaManager.isValidArenaName(name)) {
            Messages.send(sender, "chat.bad-name", "arena_name", name);
            return false;
        }
        if (arenaManager.isArenaNameTaken(name, except)) {
            Messages.send(sender, "chat.name-taken", "arena_name", name);
            return false;
        }
        return true;
    }

    private void arenaTp(Player player, String[] args) {
        if (args.length < 2) {
            Messages.send(player, "chat.tp-usage");
            return;
        }

        String id = args[1];
        Arena arena = CashClashPlugin.getInstance().getArenaManager().getArena(id);
        if (arena == null) {
            Messages.send(player, "chat.not-found", "{arena_id}", id);
            return;
        }

        TemplateWorld tplObj = CashClashPlugin.getInstance().getArenaManager().getTemplate(arena.getTemplateId());
        if (tplObj == null || tplObj.getWorld() == null) {
            Messages.send(player, "chat.no-template");
            return;
        }

        World tplWorld = tplObj.getWorld();
        Location target = tplObj.getLobbySpawn();
        if (target == null) target = tplWorld.getSpawnLocation();

        player.teleport(target);

        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp != null) {
            ccp.setRespawnProtection(0L);
        }
        Messages.send(player, "chat.teleported", "{arena_name}", arena.getDisplayName());
    }

    private void arenaAssign(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "chat.assign-usage");
            return;
        }
        String arenaId = args[1];
        String templateId = args[2];
        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();

        Arena arena = arenaManager.getArena(arenaId);
        if (arena == null) {
            Messages.send(sender, "chat.not-found", "{arena_id}", arenaId);
            return;
        }

        TemplateWorld tpl = arenaManager.getTemplate(templateId);
        if (tpl == null) {
            Messages.send(sender, "chat.template-not-found", "{template_id}", templateId);
            return;
        }

        arena.setTemplateId(templateId);
        Integer num = arenaManager.getArenaNumber(arena);
        if (num != null) arenaManager.saveArena(num);
        Messages.send(sender, "chat.assigned", "{template_id}", templateId, "{arena_name}", arena.getName());
    }
}
