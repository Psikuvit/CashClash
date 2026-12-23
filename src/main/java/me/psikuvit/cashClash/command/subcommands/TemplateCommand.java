package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.arena.BlockRegion;
import me.psikuvit.cashClash.arena.SpawnLine;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.command.AbstractArgCommand;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class TemplateCommand extends AbstractArgCommand {

    // Each admin's two selected corners (pos1, pos2) for spawn rooms and doors
    private final Map<UUID, Location[]> selections = new HashMap<>();
    private final PayloadTemplateSetup payloadSetup = new PayloadTemplateSetup();

    private static final double VILLAGER_REMOVE_RADIUS = 3.0;

    public TemplateCommand() {
        super("template", Collections.emptyList(), "cashclash.admin");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull String[] args) {
        if (!sender.hasPermission("cashclash.admin")) {
            Messages.send(sender, "generic.permission-template-admin");
            return true;
        }

        if (args.length < 1) {
            Messages.send(sender, "template.main-usage");
            return true;
        }

        String action = args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "register" -> templateRegister(sender, args);
            case "setspawn" -> templateSetSpawn(sender, args);
            case "set" -> templateSet(sender, args);
            case "remove" -> templateRemove(sender, args);
            case "show" -> templateShow(sender, args);
            case "list" -> templateList(sender);
            case "tp" -> templateTeleport(sender, args);
            case "removevillager" -> templateRemoveVillager(sender, args);
            case "setpayload" -> payloadSetup.onCommand(sender, args);
            case "guides" -> payloadSetup.toggleGuides(sender, args.length < 2 ? null : args[1]);
            case "resetborder" -> templateResetBorder(sender, args);
            case "resetspawnlines" -> {
                if (args.length < 2) {
                    Messages.send(sender, "template.reset-spawn-lines-usage");
                    return true;
                }
                templateResetSpawnLines(sender, args[1], args.length < 3 ? null : args[2]);
            }
            // Spawn room setup is paused along with the spawn rooms
            //case "pos1" -> templateSelect(sender, 0);
            //case "pos2" -> templateSelect(sender, 1);
            //case "cleardoors" -> templateClearDoors(sender, args);
            default -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("resetspawnlines")) {
                    templateResetSpawnLines(sender, args[0], args.length < 3 ? null : args[2]);
                } else {
                    Messages.send(sender, "template.invalid-action");
                }
            }
        }

        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull String[] args) {
        if (args.length == 0) return Collections.emptyList();
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();

        if (args.length == 1) {
            for (String a : List.of("register", "setspawn", "set", "remove", "list", "tp", "show", "removevillager", "resetborder", "resetspawnlines", "setpayload", "guides")) if (a.startsWith(last)) out.add(a);
            return out;
        }

        String action = args[0].toLowerCase(Locale.ROOT);
        if (action.equals("setpayload")) return payloadSetup.onTabComplete(args);
        if (args.length == 3 && action.equals("resetspawnlines")) {
            for (String t : List.of("red", "blue")) if (t.startsWith(last)) out.add(t);
            return out;
        }
        if (args.length == 2) {
            if (List.of("setspawn", "tp", "show", "removevillager", "resetborder", "resetspawnlines", "remove", "guides").contains(action)) {
                out.addAll(CashClashPlugin.getInstance().getArenaManager().getAllTemplates().keySet().stream()
                        .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(last))
                        .toList());
            } else if (action.equals("set")) {
                out.addAll(CashClashPlugin.getInstance().getArenaManager().getAllTemplates().values().stream().map(TemplateWorld::getId)
                        .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(last)).toList());
            }
            return out;
        }

        if (args.length == 3) {
            switch (action) {
                case "register" ->
                        out.addAll(Bukkit.getWorlds().stream().map(World::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(last)).toList());
                case "set" -> {
                    for (String t : List.of("spectator", "teamred", "teamblue", "shop", "villager", "minishop", "ctf", "finalstandflag", "border", "spawnline", "spawnareanoblock", "respawning", "payloadspawn", "neutraltag"))
                        if (t.startsWith(last)) out.add(t);
                }
                case "remove" -> {
                    for (String t : List.of("payloadspawn", "neutraltag")) if (t.startsWith(last)) out.add(t);
                }
            }
            return out;
        }

        boolean payloadSpawn = (action.equals("set") || action.equals("remove")) && args[2].equalsIgnoreCase("payloadspawn");
        if (payloadSpawn && args.length >= 5 && args[3].equalsIgnoreCase("minishop")) {
            List<String> options = switch (args.length) {
                case 5 -> List.of("red", "blue");
                case 6 -> List.of("spawncount");
                case 7 -> List.of("1", "2", "3", "4", "5");
                default -> List.of();
            };
            for (String t : options) if (t.startsWith(last)) out.add(t);
            return out;
        }
        if (payloadSpawn && args.length == 4) {
            for (String t : List.of("red", "blue", "minishop")) if (t.startsWith(last)) out.add(t);
            return out;
        }

        if (args.length == 4 && action.equals("set")) {
            String type = args[2].toLowerCase(Locale.ROOT);
            switch (type) {
                case "teamred", "teamblue" -> {
                    for (String idx : List.of("1", "2", "3", "4")) if (idx.startsWith(last)) out.add(idx);
                }
                case "shop" -> {
                    for (String t : List.of("teamred", "teamblue")) if (t.startsWith(last)) out.add(t);
                }
                case "villager" -> {
                    for (String t : villagerTypes()) if (t.startsWith(last)) out.add(t);
                }
                case "ctf", "minishop", "finalstandflag", "payloadspawn" -> {
                    for (String t : List.of("red", "blue")) if (t.startsWith(last)) out.add(t);
                }
                case "border" -> {
                    for (String t : List.of("1", "2")) if (t.startsWith(last)) out.add(t);
                }
                case "spawnline" -> {
                    for (String t : List.of("start", "end")) if (t.startsWith(last)) out.add(t);
                }
                case "spawnareanoblock" -> {
                    if ("corner".startsWith(last)) out.add("corner");
                }
                case "respawning" -> {
                    if ("water".startsWith(last)) out.add("water");
                }
            }
            return out;
        }

        if (args.length == 5 && action.equals("set") && args[2].equalsIgnoreCase("shop")) {
            for (String t : List.of("1", "2", "3", "4")) if (t.startsWith(last)) out.add(t);
            return out;
        }

        if (action.equals("set") && args[2].equalsIgnoreCase("spawnareanoblock")) {
            List<String> options = switch (args.length) {
                case 5, 8 -> List.of("1", "2", "3", "4");
                case 6 -> List.of("red", "blue", "neutral");
                case 7 -> args[5].equalsIgnoreCase("neutral") ? List.of("spawncount") : List.of();
                default -> List.of();
            };
            for (String t : options) if (t.startsWith(last)) out.add(t);
            return out;
        }

        if (payloadSpawn) {
            List<String> options = switch (args.length) {
                case 5, 7 -> List.of("1", "2", "3", "4");
                case 6 -> List.of("spawncount");
                default -> List.of();
            };
            for (String t : options) if (t.startsWith(last)) out.add(t);
            return out;
        }

        if (action.equals("set") && args[2].equalsIgnoreCase("spawnline")) {
            List<String> options = switch (args.length) {
                case 5 -> List.of("1", "2");
                case 6 -> List.of("red", "blue");
                default -> List.of();
            };
            for (String t : options) if (t.startsWith(last)) out.add(t);
            return out;
        }

        return Collections.emptyList();
    }

    private static List<String> villagerTypes() {
        return Registry.VILLAGER_TYPE.stream().map(type -> type.getKey().getKey()).sorted().toList();
    }

    private void templateRegister(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "template.register-usage");
            return;
        }

        String id = args[1];
        String worldName = args[2];

        if (CashClashPlugin.getInstance().getArenaManager().getTemplate(id) != null) {
            Messages.send(sender, "template.already-exists", "template_id", id);
            return;
        }

        boolean ok = CashClashPlugin.getInstance().getArenaManager().registerTemplate(id, worldName);
        if (ok) {
            Messages.send(sender, "template.register-success", "template_id", id, "world_name", worldName);
        } else {
            Messages.send(sender, "template.register-failed");
        }
    }

    private void templateSetSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }

        if (args.length < 2) {
            Messages.send(player, "template.setspawn-usage");
            return;
        }

        String id = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(id);
        if (tpl == null) {
            Messages.send(player, "template.not-found", "template_id", id);
            return;
        }
        if (!player.getWorld().equals(tpl.getWorld())) {
            Messages.send(player, "template.player-not-in-template");
            return;
        }

        tpl.setSpawn(LocationUtils.clone(player.getLocation()));
        Messages.send(player, "template.setspawn-success", "template_id", id);
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(id);
    }

    /**
     * {@code /cc template removevillager <id>}: removes the shop or mini shop villager spot
     * within {@link #VILLAGER_REMOVE_RADIUS} blocks of the player, the nearest if several are.
     */
    private void templateRemoveVillager(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }
        if (args.length < 2) {
            Messages.send(player, "template.remove-villager-usage");
            return;
        }

        String templateId = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null || tpl.getWorld() == null) {
            Messages.send(player, "template.not-found-or-not-loaded", "template_id", templateId);
            return;
        }
        if (!player.getWorld().equals(tpl.getWorld())) {
            Messages.send(player, "template.player-not-in-template-with-id", "template_id", templateId);
            return;
        }

        Location removed = tpl.removeVillagerNear(player.getLocation(), VILLAGER_REMOVE_RADIUS);
        if (removed == null) {
            Messages.send(player, "template.remove-villager-none",
                    "radius", String.valueOf((int) VILLAGER_REMOVE_RADIUS), "template_id", templateId);
            return;
        }

        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(player, "template.remove-villager-success", "location", formatLoc(removed), "template_id", templateId);
    }

    /**
     * {@code /cc template resetborder <id>}: clears both Final Stand border corners, so the
     * border goes back to starting around the middle of the team spawns.
     */
    private void templateResetBorder(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Messages.send(sender, "template.reset-border-usage");
            return;
        }

        String templateId = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null) {
            Messages.send(sender, "template.not-found", "template_id", templateId);
            return;
        }

        tpl.setBorderCorner(1, null);
        tpl.setBorderCorner(2, null);
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(sender, "template.reset-border-success", "template_id", templateId);
    }

    private void templateTeleport(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }

        if (args.length < 2) {
            Messages.send(player, "template.tp-usage");
            return;
        }

        String id = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(id);
        if (tpl == null) {
            Messages.send(player, "template.not-found", "template_id", id);
            return;
        }

        World w = tpl.getWorld();
        if (w == null) {
            Messages.send(player, "template.world-not-loaded", "template_id", id);
            return;
        }

        Location target = tpl.getLobbySpawn();
        if (target == null) target = w.getSpawnLocation();

        Location to = LocationUtils.copyToWorld(target, w);
        player.teleport(to);
        Messages.send(player, "template.tp-success", "template_id", id);
    }

    private void templateList(CommandSender sender) {
        var templates = CashClashPlugin.getInstance().getArenaManager().getAllTemplates();
        if (templates.isEmpty()) {
            Messages.send(sender, "template.list-empty");
            return;
        }

        Messages.send(sender, "template.list-title");
        templates.forEach((id, tpl) -> {
            String worldName = "(unloaded)";
            if (tpl != null && tpl.getWorld() != null) worldName = tpl.getWorld().getName();
            String status = tpl != null && tpl.isConfigured() ? "<green>configured</green>" : "<red>incomplete</red>";
            Messages.send(sender, "template.list-item-with-status",
                    "template_id", id, "world_name", worldName, "status", status);
        });
    }

    private void templateShow(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }
        if (args.length < 2) {
            Messages.send(player, "template.show-usage");
            return;
        }

        String id = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(id);
        if (tpl == null) {
            Messages.send(player, "template.not-found", "template_id", id);
            return;
        }

        Messages.send(player, "template.show-title", "template_id", tpl.getId());
        String worldName = tpl.getWorld() != null ? tpl.getWorld().getName() : "(unloaded)";
        Messages.send(player, "template.show-world", "world_name", worldName);
        Messages.send(player, "template.show-lobby", "location", formatLoc(tpl.getLobbySpawn()));
        Messages.send(player, "template.show-spectator", "location", formatLoc(tpl.getSpectatorSpawn()));
        Messages.send(player, "template.show-shops", "shop_info", String.valueOf(tpl.getVillagersSpawnPoint().size()));

        for (int i = 0; i < 3; i++) {
            String idx = String.valueOf(i + 1);
            Messages.send(player, "template.show-team-red-spawn", "index", idx, "location", formatLoc(tpl.getTeamRedSpawn(i)));
            Messages.send(player, "template.show-team-blue-spawn", "index", idx, "location", formatLoc(tpl.getTeamBlueSpawn(i)));
        }

        Messages.send(player, "template.show-villager-type",
                "type", tpl.getVillagerType() != null ? tpl.getVillagerType().getKey().getKey() : "by biome");
        for (TeamColor team : TeamColor.values()) {
            for (int spot = 1; spot <= TemplateWorld.SHOP_SPOTS; spot++) {
                Messages.send(player, "template.show-shop-spot", "team", team.getDisplayName(),
                        "spot", String.valueOf(spot), "location", formatLoc(tpl.getShopSpawn(team, spot)));
            }
            Messages.send(player, "template.show-minishop", "team", team.getDisplayName(),
                    "location", formatLoc(tpl.getMiniShopVillager(team)));
        }

        Messages.send(player, "template.show-red-flag", "location", formatLoc(tpl.getRedFlagLoc()));
        Messages.send(player, "template.show-blue-flag", "location", formatLoc(tpl.getBlueFlagLoc()));
        for (TeamColor team : TeamColor.values()) {
            Messages.send(player, "template.show-final-stand-flag", "team", team.getDisplayName(),
                    "location", formatLoc(tpl.getFinalStandFlag(team)));
        }
        for (int corner = 1; corner <= 2; corner++) {
            Messages.send(player, "template.show-border-corner", "corner", String.valueOf(corner),
                    "location", formatLoc(tpl.getBorderCorner(corner)));
        }
        for (TeamColor team : TeamColor.values()) {
            for (int line = 1; line <= 2; line++) {
                SpawnLine spawnLine = tpl.getSpawnLine(team, line);
                Messages.send(player, "template.show-spawn-line", "team", team.getDisplayName(), "line", String.valueOf(line),
                        "start", formatLoc(spawnLine.start()), "end", formatLoc(spawnLine.end()));
            }
        }

        // Spawn rooms are paused
        //for (TeamColor team : TeamColor.values()) {
        //    BlockRegion room = tpl.getSpawnRoom(team);
        //    Messages.send(player, "template.show-spawn-room", "team", team.getDisplayName(),
        //            "region", room != null ? room.toString() : "unset",
        //            "doors", String.valueOf(tpl.getSpawnRoomDoors(team).size()));
        //}
    }

    private static TeamColor parseTeam(String arg) {
        return switch (arg.toLowerCase(Locale.ROOT)) {
            case "red", "teamred" -> TeamColor.RED;
            case "blue", "teamblue" -> TeamColor.BLUE;
            default -> null;
        };
    }

    /**
     * @return {@code arg} as a number from 1 to {@code max}, or 0 if it isn't one
     */
    private static int parseIndex(String arg, int max) {
        try {
            int index = Integer.parseInt(arg);
            return index >= 1 && index <= max ? index : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ==================== SPAWN ROOM SETUP (paused - the commands are commented out above) ====================

    /**
     * pos1/pos2: marks a corner of a spawn room or door at the block the player stands in.
     */
    private void templateSelect(CommandSender sender, int index) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }

        Location corner = player.getLocation().getBlock().getLocation();
        selections.computeIfAbsent(player.getUniqueId(), k -> new Location[2])[index] = corner;
        Messages.send(player, "template.pos-set", "index", String.valueOf(index + 1),
                "x", String.valueOf(corner.getBlockX()), "y", String.valueOf(corner.getBlockY()), "z", String.valueOf(corner.getBlockZ()));
    }

    /**
     * The player's pos1/pos2 selection as a region in the given world, or null (after telling
     * them why) when it's incomplete or in another world.
     */
    private BlockRegion selectedRegion(Player player, World world, String templateId) {
        Location[] corners = selections.get(player.getUniqueId());
        if (corners == null || corners[0] == null || corners[1] == null) {
            Messages.send(player, "template.selection-missing");
            return null;
        }
        if (!world.equals(corners[0].getWorld()) || !world.equals(corners[1].getWorld())) {
            Messages.send(player, "template.selection-wrong-world", "template_id", templateId);
            return null;
        }
        return BlockRegion.of(corners[0], corners[1]);
    }

    private void templateClearDoors(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "template.cleardoors-usage");
            return;
        }

        String templateId = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null) {
            Messages.send(sender, "template.not-found", "template_id", templateId);
            return;
        }
        TeamColor team = parseTeam(args[2]);
        if (team == null) {
            Messages.send(sender, "template.invalid-room-team");
            return;
        }

        tpl.clearSpawnRoomDoors(team);
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(sender, "template.cleardoors-success", "team", team.getDisplayName(), "template_id", templateId);
    }

    private void templateSet(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return;
        }

        if (args.length < 3) {
            Messages.send(player, "template.set-usage");
            return;
        }

        String templateId = args[1];
        String type = args[2].toLowerCase(Locale.ROOT);

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null || tpl.getWorld() == null) {
            Messages.send(player, "template.not-found-or-not-loaded", "template_id", templateId);
            return;
        }

        World tplWorld = tpl.getWorld();
        if (!player.getWorld().equals(tplWorld)) {
            Messages.send(player, "template.player-not-in-template-with-id", "template_id", templateId);
            return;
        }

        Location stored = LocationUtils.copyToWorld(player.getLocation(), tplWorld);

        switch (type) {
            case "spectator" -> {
                tpl.setSpectatorSpawn(stored);
                Messages.send(player, "template.set-spectator-success", "template_id", templateId);
            }
            case "shop" -> {
                if (args.length < 4) {
                    Messages.send(player, "template.set-shop-usage");
                    return;
                }
                TeamColor team = switch (args[3].toLowerCase(Locale.ROOT)) {
                    case "teamred" -> TeamColor.RED;
                    case "teamblue" -> TeamColor.BLUE;
                    default -> null;
                };
                if (team == null) {
                    Messages.send(player, "template.invalid-shop-team");
                    return;
                }
                int spot = args.length < 5 ? 1 : switch (args[4]) {
                    case "1" -> 1;
                    case "2" -> 2;
                    case "3" -> 3;
                    case "4" -> 4;
                    default -> 0;
                };
                if (spot == 0) {
                    Messages.send(player, "template.set-shop-usage");
                    return;
                }
                tpl.setShopSpawn(team, spot, stored);
                Messages.send(player, "template.set-shop-spot-success", "team", team.getDisplayName(),
                        "spot", String.valueOf(spot), "template_id", templateId);
            }
            case "ctf" -> {
                if (args.length < 4) {
                    Messages.send(player, "template.set-ctf-usage");
                    return;
                }
                String team = args[3].toLowerCase(Locale.ROOT);

                if ("red".equals(team)) {
                    tpl.setRedFlagLoc(stored);
                    Messages.send(player, "template.set-ctf-red-success", "template_id", templateId);
                } else if ("blue".equals(team)) {
                    tpl.setBlueFlagLoc(stored);
                    Messages.send(player, "template.set-ctf-blue-success", "template_id", templateId);
                } else {
                    Messages.send(player, "template.invalid-ctf-team");
                    return;
                }
            }
            case "teamred", "teamblue" -> {
                if (args.length < 4) {
                    Messages.send(player, "template.set-spawn-index-usage", "spawn_type", type);
                    return;
                }
                int idx;
                try {
                    idx = Integer.parseInt(args[3]);
                } catch (NumberFormatException ex) {
                    Messages.send(player, "generic.invalid-index");
                    return;
                }

                if (idx < 1 || idx > 4) {
                    Messages.send(player, "generic.invalid-index");
                    return;
                }
                if ("teamred".equals(type)) tpl.setTeamRedSpawn(idx - 1, stored);
                else tpl.setTeamBlueSpawn(idx - 1, stored);
                Messages.send(player, "template.set-success",
                        "spawn_type", type, "index", String.valueOf(idx), "template_id", templateId);
            }
            case "villager" -> {
                if (args.length >= 4) {
                    Villager.Type villagerType = Registry.VILLAGER_TYPE.stream()
                            .filter(t -> t.getKey().getKey().equalsIgnoreCase(args[3])).findFirst().orElse(null);
                    if (villagerType == null) {
                        Messages.send(player, "template.invalid-villager-type", "type", args[3], "types", String.join(", ", villagerTypes()));
                        return;
                    }
                    tpl.setVillagerType(villagerType);
                    Messages.send(player, "template.set-villager-type-success", "type", villagerType.getKey().getKey(), "template_id", templateId);
                }
                // With a type, only a map without a villager gets one: changing the type isn't adding another
                if (args.length < 4 || tpl.getVillagersSpawnPoint().isEmpty()) {
                    tpl.addVillagerSpawnPoint(stored);
                    Messages.send(player, "template.set-villager-success", "template_id", templateId);
                }
            }
            case "neutraltag" -> {
                tpl.addNeutralTag(stored);
                Messages.send(player, "template.set-neutral-tag-success", "template_id", templateId,
                        "count", String.valueOf(tpl.getNeutralTags().size()));
            }
            case "minishop" -> {
                TeamColor team = args.length < 4 ? null : parseTeam(args[3]);
                if (team == null) {
                    Messages.send(player, "template.set-minishop-usage");
                    return;
                }
                tpl.setMiniShopVillager(team, stored);
                Messages.send(player, "template.set-minishop-success", "team", team.getDisplayName(), "template_id", templateId);
            }
            case "border" -> {
                int corner = args.length < 4 ? 0 : switch (args[3]) {
                    case "1" -> 1;
                    case "2" -> 2;
                    default -> 0;
                };
                if (corner == 0) {
                    Messages.send(player, "template.set-border-usage");
                    return;
                }
                tpl.setBorderCorner(corner, stored);
                Messages.send(player, "template.set-border-success", "corner", String.valueOf(corner), "template_id", templateId);
            }
            case "finalstandflag" -> {
                TeamColor team = args.length < 4 ? null : parseTeam(args[3]);
                if (team == null) {
                    Messages.send(player, "template.set-final-stand-flag-usage");
                    return;
                }
                tpl.setFinalStandFlag(team, stored);
                Messages.send(player, "template.set-final-stand-flag-success", "team", team.getDisplayName(), "template_id", templateId);
            }
            case "spawnline" -> {
                if (!setSpawnLineEnd(player, tpl, args)) return;
            }
            case "respawning" -> {
                ItemStack bucket = new ItemStack(Material.WATER_BUCKET);
                ItemMeta meta = bucket.getItemMeta();
                meta.displayName(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getMessage("template.respawning-water-item")));
                meta.getPersistentDataContainer().set(Keys.RESPAWNING_WATER, PersistentDataType.BYTE, (byte) 1);
                bucket.setItemMeta(meta);
                player.getInventory().addItem(bucket);
                Messages.send(player, "template.respawning-water-given", "template_id", templateId);
                return;
            }
            case "spawnareanoblock" -> {
                if (args.length >= 6 && args[5].equalsIgnoreCase("neutral")) {
                    setNeutralNoBlockCorner(player, tpl, templateId, args);
                    return;
                }
                int corner = args.length < 6 || !args[3].equalsIgnoreCase("corner") ? 0 : parseIndex(args[4], 4);
                TeamColor team = args.length < 6 ? null : parseTeam(args[5]);
                if (corner == 0 || team == null) {
                    Messages.send(player, "template.set-no-block-area-usage");
                    return;
                }
                tpl.setNoBlockCorner(team, corner, LocationUtils.copyToWorld(player.getLocation().getBlock().getLocation(), tpl.getWorld()));
                Messages.send(player, tpl.getNoBlockArea(team) != null ? "template.set-no-block-area-complete" : "template.set-no-block-area-success",
                        "corner", String.valueOf(corner), "team", team.getDisplayName(), "template_id", templateId);
            }
            case "payloadspawn" -> {
                if (args.length >= 4 && args[3].equalsIgnoreCase("minishop")) {
                    TeamColor team = args.length < 7 ? null : parseTeam(args[4]);
                    int spawn = args.length < 7 ? 0 : parseIndex(args[6], TemplateWorld.PAYLOAD_MINI_SHOP_SPAWNS);
                    if (team == null || spawn == 0 || !args[5].equalsIgnoreCase("spawncount")) {
                        Messages.send(player, "template.set-payload-minishop-usage");
                        return;
                    }
                    tpl.setPayloadMiniShop(team, spawn, stored);
                    Messages.send(player, "template.set-payload-minishop-success", "team", team.getDisplayName(),
                            "spawn", String.valueOf(spawn), "template_id", templateId);
                    break;
                }
                TeamColor team = args.length < 7 ? null : parseTeam(args[3]);
                int position = args.length < 7 ? 0 : parseIndex(args[4], TemplateWorld.PAYLOAD_SPAWN_POSITIONS);
                int spawn = args.length < 7 ? 0 : parseIndex(args[6], TemplateWorld.PAYLOAD_SPAWNS);
                if (team == null || position == 0 || spawn == 0 || !args[5].equalsIgnoreCase("spawncount")) {
                    Messages.send(player, "template.set-payload-spawn-usage");
                    return;
                }
                tpl.setPayloadSpawn(team, spawn, position, stored);
                Messages.send(player, "template.set-payload-spawn-success", "team", team.getDisplayName(),
                        "position", String.valueOf(position), "spawn", String.valueOf(spawn), "template_id", templateId);
            }
            // Spawn rooms are paused
            //case "spawnroom", "door" -> {
            //    TeamColor team = args.length < 4 ? null : parseTeam(args[3]);
            //    if (team == null) {
            //        Messages.send(player, type.equals("door") ? "template.set-door-usage" : "template.set-room-usage");
            //        return;
            //    }
            //    BlockRegion region = selectedRegion(player, tplWorld, templateId);
            //    if (region == null) return;
            //
            //    if (type.equals("spawnroom")) {
            //        tpl.setSpawnRoom(team, region);
            //        Messages.send(player, "template.set-room-success", "team", team.getDisplayName(),
            //                "template_id", templateId, "region", region.toString());
            //    } else {
            //        tpl.addSpawnRoomDoor(team, region);
            //        Messages.send(player, "template.set-door-success", "team", team.getDisplayName(),
            //                "template_id", templateId, "region", region.toString(),
            //                "count", String.valueOf(tpl.getSpawnRoomDoors(team).size()));
            //    }
            //}
            default -> Messages.send(player, "template.invalid-spawn-type", "spawn_type", type);
        }

        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
    }

    /**
     * {@code remove <id> payloadspawn <red|blue> <spot 1-4> spawncount <spawn 1-4>} takes one player
     * spot off a payload spawn; {@code remove <id> payloadspawn minishop <red|blue> spawncount <1-5>}
     * takes away that spawn's mini shop villager.
     */
    private void templateRemove(CommandSender sender, String[] args) {
        if (args.length < 3 || !(args[2].equalsIgnoreCase("payloadspawn") || args[2].equalsIgnoreCase("neutraltag"))) {
            Messages.send(sender, "template.remove-usage");
            return;
        }
        String templateId = args[1];
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null) {
            Messages.send(sender, "template.not-found", "template_id", templateId);
            return;
        }

        if (args[2].equalsIgnoreCase("neutraltag")) {
            if (!(sender instanceof Player player)) {
                Messages.send(sender, "command.only-players");
                return;
            }
            if (!tpl.removeNeutralTagNear(player.getLocation(), VILLAGER_REMOVE_RADIUS)) {
                Messages.send(sender, "template.remove-payload-nothing");
                return;
            }
            CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
            Messages.send(sender, "template.remove-neutral-tag-success", "template_id", templateId);
            return;
        }

        if (args.length >= 4 && args[3].equalsIgnoreCase("minishop")) {
            TeamColor team = args.length < 7 ? null : parseTeam(args[4]);
            int spawn = args.length < 7 ? 0 : parseIndex(args[6], TemplateWorld.PAYLOAD_MINI_SHOP_SPAWNS);
            if (team == null || spawn == 0 || !args[5].equalsIgnoreCase("spawncount")) {
                Messages.send(sender, "template.remove-usage");
                return;
            }
            if (tpl.getPayloadMiniShop(team, spawn) == null) {
                Messages.send(sender, "template.remove-payload-nothing");
                return;
            }
            tpl.setPayloadMiniShop(team, spawn, null);
            CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
            Messages.send(sender, "template.remove-payload-minishop-success", "team", team.getDisplayName(),
                    "spawn", String.valueOf(spawn), "template_id", templateId);
            return;
        }

        TeamColor team = args.length < 7 ? null : parseTeam(args[3]);
        int position = args.length < 7 ? 0 : parseIndex(args[4], TemplateWorld.PAYLOAD_SPAWN_POSITIONS);
        int spawn = args.length < 7 ? 0 : parseIndex(args[6], TemplateWorld.PAYLOAD_SPAWNS);
        if (team == null || position == 0 || spawn == 0 || !args[5].equalsIgnoreCase("spawncount")) {
            Messages.send(sender, "template.remove-usage");
            return;
        }
        if (tpl.getPayloadSpawn(team, spawn, position) == null) {
            Messages.send(sender, "template.remove-payload-nothing");
            return;
        }
        tpl.setPayloadSpawn(team, spawn, position, null);
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(sender, "template.remove-payload-spawn-success", "team", team.getDisplayName(),
                "position", String.valueOf(position), "spawn", String.valueOf(spawn), "template_id", templateId);
    }

    /**
     * {@code set <id> spawnline <start|end> <1|2> <red|blue>}: puts one end of one of the
     * team's spawn lines on the block the player stands in.
     *
     * @return false (after telling them why) if the arguments don't name a line end
     */
    /**
     * {@code set <id> spawnareanoblock corner <1-4> neutral spawncount <n>} (or "spawn count"):
     * a corner of a no-block area tied to a spawn number rather than a team - it's cleared
     * whoever spawns there.
     */
    private void setNeutralNoBlockCorner(Player player, TemplateWorld tpl, String templateId, String[] args) {
        List<String> rest = new ArrayList<>(List.of(args).subList(6, args.length));
        if (rest.size() >= 2 && rest.get(0).equalsIgnoreCase("spawn") && rest.get(1).equalsIgnoreCase("count")) {
            rest.subList(0, 2).clear();
            rest.addFirst("spawncount");
        }
        int corner = args[3].equalsIgnoreCase("corner") ? parseIndex(args[4], 4) : 0;
        int spawn = rest.size() >= 2 && rest.get(0).equalsIgnoreCase("spawncount")
                ? parseIndex(rest.get(1), TemplateWorld.NEUTRAL_NO_BLOCK_AREAS) : 0;
        if (corner == 0 || spawn == 0) {
            Messages.send(player, "template.set-neutral-no-block-area-usage");
            return;
        }
        tpl.setNeutralNoBlockCorner(spawn, corner, LocationUtils.copyToWorld(player.getLocation().getBlock().getLocation(), tpl.getWorld()));
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(player, tpl.getNeutralNoBlockArea(spawn) != null ? "template.set-neutral-no-block-area-complete"
                        : "template.set-neutral-no-block-area-success",
                "corner", String.valueOf(corner), "spawn", String.valueOf(spawn), "template_id", templateId);
    }

    private boolean setSpawnLineEnd(Player player, TemplateWorld tpl, String[] args) {
        String end = args.length < 4 ? "" : args[3].toLowerCase(Locale.ROOT);
        int line = args.length < 5 ? 0 : switch (args[4]) {
            case "1" -> 1;
            case "2" -> 2;
            default -> 0;
        };
        TeamColor team = args.length < 6 ? null : parseTeam(args[5]);
        if (!(end.equals("start") || end.equals("end")) || line == 0 || team == null) {
            Messages.send(player, "template.set-spawn-line-usage");
            return false;
        }

        Location block = LocationUtils.copyToWorld(player.getLocation().getBlock().getLocation(), tpl.getWorld());
        SpawnLine current = tpl.getSpawnLine(team, line);
        SpawnLine updated = end.equals("start") ? current.withStart(block) : current.withEnd(block);
        tpl.setSpawnLine(team, line, updated);

        Messages.send(player, updated.isComplete() ? "template.set-spawn-line-complete" : "template.set-spawn-line-success",
                "end", end, "line", String.valueOf(line), "team", team.getDisplayName(), "template_id", tpl.getId());
        return true;
    }

    /**
     * {@code resetspawnlines <id> <red|blue>} (or {@code <id> resetspawnlines <red|blue>}):
     * clears both of the team's spawn lines, to draw them again.
     */
    private void templateResetSpawnLines(CommandSender sender, String templateId, String teamArg) {
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null) {
            Messages.send(sender, "template.not-found", "template_id", templateId);
            return;
        }
        TeamColor team = teamArg != null ? parseTeam(teamArg) : null;
        if (team == null) {
            Messages.send(sender, "template.reset-spawn-lines-usage");
            return;
        }

        tpl.clearSpawnLines(team);
        CashClashPlugin.getInstance().getArenaManager().saveTemplate(templateId);
        Messages.send(sender, "template.reset-spawn-lines-success", "team", team.getDisplayName(), "template_id", templateId);
    }

    private String formatLoc(Location l) {
        if (l == null) return "unset";
        String w = l.getWorld() != null ? l.getWorld().getName() : "(null)";
        return w + " [x=" + Math.round(l.getX()) + ", y=" + Math.round(l.getY()) + ", z=" + Math.round(l.getZ()) + "]";
    }
}
