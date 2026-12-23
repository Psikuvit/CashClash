package me.psikuvit.cashClash.command.subcommands;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.PayloadCheckpoint;
import me.psikuvit.cashClash.arena.PayloadDirection;
import me.psikuvit.cashClash.arena.PayloadPoint;
import me.psikuvit.cashClash.arena.PayloadTrail;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.payload.PayloadAnimation;
import me.psikuvit.cashClash.util.game.payload.PayloadCart;
import me.psikuvit.cashClash.util.game.payload.PayloadGuide;
import me.psikuvit.cashClash.util.game.payload.PayloadModel;
import me.psikuvit.cashClash.util.game.payload.PayloadPath;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BlockVector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * {@code /cc template setpayload ...}: sets a template up for Payload.
 * <ul>
 *     <li>{@code <templateId> map} - makes it a payload map (only Payload plays on it), or back</li>
 *     <li>{@code start checkpoint <1-4> <direction> <templateId>} - the checkpoint's start</li>
 *     <li>{@code addpoint <1-20> checkpoint <1-4> <direction> <templateId>} - a sub point</li>
 *     <li>{@code removepoint <1-20> checkpoint <1-4> <templateId>}</li>
 *     <li>{@code end checkpoint <1-4> <templateId>} - the checkpoint's end (no direction)</li>
 *     <li>{@code start|end defensetrail spawncount <1-4> <templateId>} and
 *         {@code addpoint|removepoint defensetrail spawncount <1-4> <1-20> <templateId>} - the
 *         trail shown to the defenders out of that spawn during setup time</li>
 *     <li>{@code set attackersspawn <templateId> <1-4>} - the attackers' spawn for that checkpoint,
 *         and the red concrete that walls them in there during setup</li>
 *     <li>{@code clearbarriers checkpoint <1-4> <templateId>}</li>
 *     <li>{@code tagparts|untagparts <templateId> <radius>} - tags the entities around the player
 *         as payload parts and freezes them where they are (or untags them)</li>
 *     <li>{@code preview <templateId> <1-4>} / {@code previewstop} - drives the template's payload
 *         along a checkpoint and back</li>
 *     <li>{@code guides <templateId>} - shows or hides the lines and labels drawn in the template</li>
 *     <li>{@code show <templateId>} - what's set and what's still missing</li>
 *     <li>{@code model <templateId> <model>} - the payload model the map shows
 *         ({@code gamemodes.payload.models})</li>
 * </ul>
 * Every point is stood on: the player's spot, centred on its block.
 */
public class PayloadTemplateSetup {

    private static final List<String> ACTIONS = List.of("start", "addpoint", "removepoint", "end", "set",
            "clearbarriers", "tagparts", "untagparts", "preview", "previewstop", "guides", "show",
            "removestart", "removeend", "remove", "model");
    private static final List<String> DIRECTIONS = Arrays.stream(PayloadDirection.values())
            .map(d -> d.name().toLowerCase(Locale.ROOT)).toList();
    private static final int BARRIER_STACK = 64;

    private final Map<UUID, Preview> previews = new HashMap<>();

    private record Preview(World world, PayloadCart cart, BukkitTask task) {}

    /**
     * @param args the template command's arguments, {@code setpayload} first
     */
    public void onCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Messages.send(sender, "template.payload-usage");
            return;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(action) && args.length >= 3 && args[2].equalsIgnoreCase("map")) {
            toggleMap(sender, args[1]);
            return;
        }

        if (Arrays.stream(args).anyMatch(a -> a.equalsIgnoreCase("defendersspawn"))) {
            editResistanceZone(sender, joinSpawnCount(args), action);
            return;
        }

        if (args.length >= 3 && args[2].equalsIgnoreCase("defensetrail")
                && List.of("start", "addpoint", "removepoint", "end").contains(action)) {
            editDefenseTrail(sender, args, action);
            return;
        }

        switch (action) {
            case "start" -> setStart(sender, args);
            case "addpoint" -> addPoint(sender, args);
            case "removepoint" -> removePoint(sender, args);
            case "end" -> setEnd(sender, args);
            case "set" -> setAttackersSpawn(sender, args);
            case "clearbarriers" -> clearBarriers(sender, args);
            case "tagparts" -> tagParts(sender, args, true);
            case "untagparts" -> tagParts(sender, args, false);
            case "preview" -> startPreview(sender, args);
            case "previewstop" -> stopPreview(sender);
            case "guides" -> toggleGuides(sender, args);
            case "show" -> show(sender, args);
            case "model" -> setModel(sender, args);
            default -> Messages.send(sender, "template.payload-usage");
        }
    }

    public List<String> onTabComplete(String[] args) {
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> templates = new ArrayList<>(CashClashPlugin.getInstance().getArenaManager().getAllTemplates().keySet());
        List<String> checkpoints = IntStream.rangeClosed(1, TemplateWorld.PAYLOAD_CHECKPOINTS).mapToObj(String::valueOf).toList();
        List<String> subPoints = IntStream.rangeClosed(1, PayloadCheckpoint.MAX_SUB_POINTS).mapToObj(String::valueOf).toList();

        List<String> options = List.of();
        int zoneAt = Arrays.asList(args).subList(0, args.length - 1).stream().map(a -> a.toLowerCase(Locale.ROOT)).toList().indexOf("defendersspawn");
        if (args.length == 2) {
            options = new ArrayList<>(ACTIONS);
            options.addAll(templates);
        } else if (zoneAt >= 0) {
            int after = args.length - 1 - zoneAt;
            List<String> spawns = IntStream.rangeClosed(1, TemplateWorld.PAYLOAD_ZONES).mapToObj(String::valueOf).toList();
            options = after == 1 ? List.of("spawncount") : after == 2 ? spawns : after == 3 ? templates : List.of();
        } else if (args.length == 3 && List.of("removestart", "removeend").contains(args[1].toLowerCase(Locale.ROOT))) {
            options = List.of("defendersspawn");
        } else if (args[1].equalsIgnoreCase("remove")) {
            List<String> zonePoints = IntStream.rangeClosed(1, TemplateWorld.MAX_ZONE_POINTS).mapToObj(String::valueOf).toList();
            options = args.length == 3 ? List.of("addpoint") : args.length == 4 ? zonePoints : args.length == 5 ? List.of("defendersspawn") : List.of();
        } else if (args.length > 3 && args[2].equalsIgnoreCase("defensetrail")) {
            boolean numbered = args[1].equalsIgnoreCase("addpoint") || args[1].equalsIgnoreCase("removepoint");
            int i = args.length;
            List<String> spawns = IntStream.rangeClosed(1, TemplateWorld.PAYLOAD_SPAWNS).mapToObj(String::valueOf).toList();
            options = i == 4 ? List.of("spawncount") : i == 5 ? spawns
                    : numbered && i == 6 ? subPoints : i == (numbered ? 7 : 6) ? templates : List.of();
        } else {
            String action = args[1].toLowerCase(Locale.ROOT);
            int i = args.length;
            List<String> pointsOrTrail = new ArrayList<>(subPoints);
            pointsOrTrail.add("defensetrail");
            options = switch (action) {
                case "start" -> i == 3 ? List.of("checkpoint", "defensetrail", "defendersspawn") : i == 4 ? checkpoints : i == 5 ? DIRECTIONS : i == 6 ? templates : List.of();
                case "addpoint" -> i == 3 ? pointsOrTrail : i == 4 ? List.of("checkpoint", "defendersspawn") : i == 5 ? checkpoints
                        : i == 6 ? DIRECTIONS : i == 7 ? templates : List.of();
                case "removepoint" -> i == 3 ? pointsOrTrail : i == 4 ? List.of("checkpoint") : i == 5 ? checkpoints
                        : i == 6 ? templates : List.of();
                case "end" -> i == 3 ? List.of("checkpoint", "defensetrail", "defendersspawn") : i == 4 ? checkpoints : i == 5 ? templates : List.of();
                case "clearbarriers" -> i == 3 ? List.of("checkpoint") : i == 4 ? checkpoints : i == 5 ? templates : List.of();
                case "set" -> i == 3 ? List.of("attackersspawn") : i == 4 ? templates : i == 5 ? checkpoints : List.of();
                case "tagparts", "untagparts" -> i == 3 ? templates : i == 4 ? List.of("8", "16") : List.of();
                case "preview" -> i == 3 ? templates : i == 4 ? checkpoints : List.of();
                case "guides", "show" -> i == 3 ? templates : List.of();
                case "model" -> i == 3 ? templates
                        : i == 4 ? new ArrayList<>(CashClashPlugin.getInstance().getConfigManager().getPayloadModels().keySet()) : List.of();
                default -> i == 3 ? List.of("map") : List.of();
            };
        }
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }

    // ==================== MAP ====================

    private void toggleMap(CommandSender sender, String templateId) {
        TemplateWorld tpl = template(sender, templateId);
        if (tpl == null) return;

        tpl.setPayloadMap(!tpl.isPayloadMap());
        save(templateId);
        Messages.send(sender, tpl.isPayloadMap() ? "template.payload-map-on" : "template.payload-map-off", "template_id", templateId);
    }

    // ==================== ROUTE ====================

    private void setStart(CommandSender sender, String[] args) {
        if (args.length < 6 || !args[2].equalsIgnoreCase("checkpoint")) {
            Messages.send(sender, "template.payload-start-usage");
            return;
        }
        Integer checkpoint = checkpoint(sender, args[3]);
        PayloadDirection direction = direction(sender, args[4]);
        if (checkpoint == null || direction == null) return;
        Player player = playerIn(sender, args[5]);
        if (player == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(args[5]);
        tpl.getPayloadCheckpoint(checkpoint).setStart(new PayloadPoint(standingSpot(player), direction));
        save(args[5]);
        Messages.send(player, "template.payload-start-set", "checkpoint", String.valueOf(checkpoint),
                "direction", direction.getDisplayName(), "template_id", args[5]);
    }

    private void addPoint(CommandSender sender, String[] args) {
        if (args.length < 7 || !args[3].equalsIgnoreCase("checkpoint")) {
            Messages.send(sender, "template.payload-addpoint-usage");
            return;
        }
        Integer number = subPoint(sender, args[2]);
        Integer checkpoint = checkpoint(sender, args[4]);
        PayloadDirection direction = direction(sender, args[5]);
        if (number == null || checkpoint == null || direction == null) return;
        Player player = playerIn(sender, args[6]);
        if (player == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(args[6]);
        tpl.getPayloadCheckpoint(checkpoint).setSubPoint(number, new PayloadPoint(standingSpot(player), direction));
        save(args[6]);
        Messages.send(player, "template.payload-point-set", "point", String.valueOf(number),
                "checkpoint", String.valueOf(checkpoint), "direction", direction.getDisplayName(), "template_id", args[6]);
    }

    private void removePoint(CommandSender sender, String[] args) {
        if (args.length < 6 || !args[3].equalsIgnoreCase("checkpoint")) {
            Messages.send(sender, "template.payload-removepoint-usage");
            return;
        }
        Integer number = subPoint(sender, args[2]);
        Integer checkpoint = checkpoint(sender, args[4]);
        if (number == null || checkpoint == null) return;
        TemplateWorld tpl = template(sender, args[5]);
        if (tpl == null) return;

        tpl.getPayloadCheckpoint(checkpoint).setSubPoint(number, null);
        save(args[5]);
        Messages.send(sender, "template.payload-point-removed", "point", String.valueOf(number),
                "checkpoint", String.valueOf(checkpoint), "template_id", args[5]);
    }

    private void setEnd(CommandSender sender, String[] args) {
        if (args.length < 5 || !args[2].equalsIgnoreCase("checkpoint")) {
            Messages.send(sender, "template.payload-end-usage");
            return;
        }
        Integer checkpoint = checkpoint(sender, args[3]);
        if (checkpoint == null) return;
        Player player = playerIn(sender, args[4]);
        if (player == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(args[4]);
        tpl.getPayloadCheckpoint(checkpoint).setEnd(standingSpot(player));
        save(args[4]);
        Messages.send(player, "template.payload-end-set", "checkpoint", String.valueOf(checkpoint), "template_id", args[4]);
    }

    // ==================== DEFENSE TRAIL ====================

    /**
     * {@code start|end defensetrail spawncount <1-4> <templateId>} and
     * {@code addpoint|removepoint defensetrail spawncount <1-4> <1-20> <templateId>}: the trail shown
     * to the defenders out of their spawn of that number during setup time. Points are stood on.
     */
    private void editDefenseTrail(CommandSender sender, String[] args, String action) {
        boolean numbered = action.equals("addpoint") || action.equals("removepoint");
        int length = numbered ? 7 : 6;
        if (args.length < length || !args[3].equalsIgnoreCase("spawncount")) {
            Messages.send(sender, "template.payload-trail-usage");
            return;
        }
        Integer spawn = spawn(sender, args[4]);
        Integer point = numbered ? subPoint(sender, args[5]) : Integer.valueOf(0);
        if (spawn == null || point == null) return;
        String templateId = args[length - 1];

        PayloadTrail trail;
        String key;
        if (action.equals("removepoint")) {
            TemplateWorld tpl = template(sender, templateId);
            if (tpl == null) return;
            trail = tpl.getPayloadCheckpoint(spawn).getDefenseTrail();
            trail.setPoint(point, null);
            key = "template.payload-trail-point-removed";
        } else {
            Player player = playerIn(sender, templateId);
            if (player == null) return;
            trail = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId).getPayloadCheckpoint(spawn).getDefenseTrail();
            Location spot = standingSpot(player);
            switch (action) {
                case "start" -> trail.setStart(spot);
                case "end" -> trail.setEnd(spot);
                default -> trail.setPoint(point, spot);
            }
            key = "template.payload-trail-" + action + "-set";
        }
        save(templateId);
        Messages.send(sender, key, "spawn", String.valueOf(spawn), "point", String.valueOf(point), "template_id", templateId);
    }

    // ==================== RESISTANCE ZONES ====================

    /**
     * "spawn count" written as two words becomes the one {@code spawncount}.
     */
    private static String[] joinSpawnCount(String[] args) {
        List<String> joined = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("spawn") && i + 1 < args.length && args[i + 1].equalsIgnoreCase("count")) {
                joined.add("spawncount");
                i++;
            } else {
                joined.add(args[i]);
            }
        }
        return joined.toArray(String[]::new);
    }

    /**
     * The outline around a spawn that gives the team spawning there Resistance inside it:
     * {@code start|end|removestart|removeend defendersspawn spawncount <1-5> <templateId>},
     * {@code addpoint <1-40> defendersspawn spawncount <1-5> <templateId>} and
     * {@code remove addpoint <1-40> defendersspawn spawncount <1-5> <templateId>}.
     */
    private void editResistanceZone(CommandSender sender, String[] args, String action) {
        boolean remove = action.equals("remove") || action.equals("removepoint");
        String what = action.equals("remove") && args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : action;
        if (action.equals("removepoint")) what = "addpoint";
        boolean numbered = what.equals("addpoint");
        int at = action.equals("remove") ? 3 : 2;
        int numberAt = numbered ? at : -1;
        int keyword = numbered ? at + 1 : at;

        if (args.length < keyword + 4 || !args[keyword].equalsIgnoreCase("defendersspawn")
                || !args[keyword + 1].equalsIgnoreCase("spawncount")
                || !List.of("start", "addpoint", "end", "removestart", "removeend").contains(what)) {
            Messages.send(sender, "template.payload-resistance-zone-usage");
            return;
        }
        Integer spawn = parseInRange(args[keyword + 2], TemplateWorld.PAYLOAD_ZONES);
        if (spawn == null) {
            Messages.send(sender, "template.payload-invalid-zone", "max", String.valueOf(TemplateWorld.PAYLOAD_ZONES));
            return;
        }
        Integer point = numbered ? parseInRange(args[numberAt], TemplateWorld.MAX_ZONE_POINTS) : Integer.valueOf(0);
        if (point == null) {
            Messages.send(sender, "template.payload-invalid-point", "max", String.valueOf(TemplateWorld.MAX_ZONE_POINTS));
            return;
        }
        String templateId = args[keyword + 3];

        String key;
        if (remove || what.startsWith("remove")) {
            TemplateWorld tpl = template(sender, templateId);
            if (tpl == null) return;
            PayloadTrail zone = tpl.getPayloadZone(spawn);
            switch (what) {
                case "removestart" -> zone.setStart(null);
                case "removeend" -> zone.setEnd(null);
                default -> zone.setPoint(point, null);
            }
            key = "template.payload-zone-" + (what.equals("addpoint") ? "point" : what.substring("remove".length())) + "-removed";
        } else {
            Player player = playerIn(sender, templateId);
            if (player == null) return;
            PayloadTrail zone = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId).getPayloadZone(spawn);
            Location spot = standingSpot(player);
            switch (what) {
                case "start" -> zone.setStart(spot);
                case "end" -> zone.setEnd(spot);
                default -> zone.setPoint(point, spot);
            }
            key = "template.payload-zone-" + what + "-set";
        }
        save(templateId);
        Messages.send(sender, key, "spawn", String.valueOf(spawn), "point", String.valueOf(point), "template_id", templateId);
    }

    /**
     * {@code /cc reset attackersspawn <templateId>}: every checkpoint's red concrete wall comes out
     * of the template, and none of it is remembered any more.
     */
    public static void resetAttackersSpawns(CommandSender sender, String templateId) {
        TemplateWorld tpl = template(sender, templateId);
        if (tpl == null) return;

        int count = 0;
        World world = tpl.getWorld();
        for (int number = 1; number <= TemplateWorld.PAYLOAD_CHECKPOINTS; number++) {
            PayloadCheckpoint cp = tpl.getPayloadCheckpoint(number);
            for (BlockVector b : cp.getBarrierBlocks()) {
                count++;
                if (world == null) continue;
                Block block = world.getBlockAt(b.getBlockX(), b.getBlockY(), b.getBlockZ());
                if (block.getType() == Material.RED_CONCRETE) block.setType(Material.AIR);
            }
            cp.clearBarrierBlocks();
        }
        save(templateId);
        Messages.send(sender, world != null ? "template.payload-attackers-spawns-reset" : "template.payload-attackers-spawns-reset-unloaded",
                "count", String.valueOf(count), "template_id", templateId);
    }

    // ==================== ATTACKERS' SPAWN ====================

    private void setAttackersSpawn(CommandSender sender, String[] args) {
        if (args.length < 5 || !args[2].equalsIgnoreCase("attackersspawn")) {
            Messages.send(sender, "template.payload-attackers-spawn-usage");
            return;
        }
        Integer checkpoint = checkpoint(sender, args[4]);
        if (checkpoint == null) return;
        Player player = playerIn(sender, args[3]);
        if (player == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(args[3]);
        Location spawn = player.getLocation().clone();
        spawn.setWorld(tpl.getWorld());
        tpl.getPayloadCheckpoint(checkpoint).setAttackerSpawn(spawn);
        save(args[3]);

        player.getInventory().addItem(barrierItem(checkpoint));
        Messages.send(player, "template.payload-attackers-spawn-set", "checkpoint", String.valueOf(checkpoint), "template_id", args[3]);
    }

    /**
     * The red concrete that walls the attackers in at a checkpoint's spawn: every block placed
     * with it in the template is saved as that checkpoint's, and the stack never runs out.
     */
    public static ItemStack barrierItem(int checkpoint) {
        ItemStack item = new ItemStack(Material.RED_CONCRETE, BARRIER_STACK);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getMessage(
                "template.payload-barrier-item", "checkpoint", String.valueOf(checkpoint))));
        meta.getPersistentDataContainer().set(Keys.PAYLOAD_BARRIER, PersistentDataType.INTEGER, checkpoint);
        item.setItemMeta(meta);
        return item;
    }

    private void clearBarriers(CommandSender sender, String[] args) {
        if (args.length < 5 || !args[2].equalsIgnoreCase("checkpoint")) {
            Messages.send(sender, "template.payload-clear-barriers-usage");
            return;
        }
        Integer checkpoint = checkpoint(sender, args[3]);
        if (checkpoint == null) return;
        TemplateWorld tpl = template(sender, args[4]);
        if (tpl == null) return;

        PayloadCheckpoint cp = tpl.getPayloadCheckpoint(checkpoint);
        int count = cp.getBarrierBlocks().size();
        World world = tpl.getWorld();
        if (world != null) {
            cp.getBarrierBlocks().forEach(b -> {
                if (world.getBlockAt(b.getBlockX(), b.getBlockY(), b.getBlockZ()).getType() == Material.RED_CONCRETE) {
                    world.getBlockAt(b.getBlockX(), b.getBlockY(), b.getBlockZ()).setType(Material.AIR);
                }
            });
        }
        cp.clearBarrierBlocks();
        save(args[4]);
        Messages.send(sender, "template.payload-barriers-cleared", "count", String.valueOf(count),
                "checkpoint", String.valueOf(checkpoint), "template_id", args[4]);
    }

    // ==================== PARTS ====================

    private void tagParts(CommandSender sender, String[] args, boolean tag) {
        if (args.length < 4) {
            Messages.send(sender, "template.payload-tagparts-usage");
            return;
        }
        Player player = playerIn(sender, args[2]);
        if (player == null) return;
        double radius;
        try {
            radius = Double.parseDouble(args[3]);
        } catch (NumberFormatException e) {
            Messages.send(player, "template.payload-tagparts-usage");
            return;
        }

        String partTag = CashClashPlugin.getInstance().getConfigManager().getPayloadPartTag();
        int count = 0;
        for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
            if (entity instanceof Player || PayloadGuide.isGuide(entity)) continue;
            boolean changed = tag ? entity.addScoreboardTag(partTag) : entity.removeScoreboardTag(partTag);
            if (tag) PayloadCart.freeze(entity);
            if (changed) count++;
        }
        player.getWorld().save();
        Messages.send(player, tag ? "template.payload-parts-tagged" : "template.payload-parts-untagged",
                "count", String.valueOf(count), "tag", partTag);
    }

    // ==================== PREVIEW ====================

    private void startPreview(CommandSender sender, String[] args) {
        if (args.length < 4) {
            Messages.send(sender, "template.payload-preview-usage");
            return;
        }
        Player player = playerIn(sender, args[2]);
        if (player == null) return;
        Integer checkpoint = checkpoint(player, args[3]);
        if (checkpoint == null) return;

        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(args[2]);
        PayloadPoint origin = tpl.getPayloadCheckpoint(1).getStart();
        PayloadCheckpoint cp = tpl.getPayloadCheckpoint(checkpoint);
        if (origin == null || origin.direction() == null || !cp.isComplete()) {
            Messages.send(player, "template.payload-preview-incomplete", "checkpoint", String.valueOf(checkpoint));
            return;
        }

        finishPreview(player.getUniqueId());
        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        PayloadCart cart = PayloadCart.discover(tpl.getWorld(), origin.location(), origin.direction().getYaw(),
                PayloadCart.Settings.from(config), PayloadCart.Use.PREVIEW, CashClashPlugin.getInstance().getClientMotionManager());
        if (cart.isEmpty()) {
            Messages.send(player, "template.payload-no-parts", "tag", config.getPayloadPartTag());
            return;
        }

        PayloadPath path = new PayloadPath(cp.getRoute());
        cart.place(path.positionAt(0), path.yawAt(0));
        double step = config.getPayloadBaseSpeed(tpl.getId()) / 20.0;
        double turn = config.getPayloadTurnDegreesPerSecond() / 20.0;
        double[] distance = {0};
        UUID uuid = player.getUniqueId();
        PayloadAnimation animation = new PayloadAnimation(cart.getModelParts(), config.getPayloadModel(tpl.getPayloadModel()),
                config.getPayloadModels().values());

        BukkitTask task = SchedulerUtils.runTaskTimer(() -> {
            if (cart.isFacing(path.yawAt(distance[0]))) distance[0] = Math.min(path.length(), distance[0] + step);
            List<Player> players = tpl.getWorld().getPlayers();
            cart.moveTo(path.positionAt(distance[0]), path.yawAt(distance[0]), turn);
            animation.tick(false);
            cart.collide(players);
            if (distance[0] >= path.length()) finishPreview(uuid);
        }, 1L, 1L);
        previews.put(uuid, new Preview(tpl.getWorld(), cart, task));
        CashClashPlugin.getInstance().getPayloadGuideManager().followPreview(tpl.getWorld(), cart);
        Messages.send(player, "template.payload-preview-started", "checkpoint", String.valueOf(checkpoint),
                "parts", String.valueOf(cart.getPartCount()), "collision", String.valueOf(cart.getCollisionPartCount()));
    }

    private void finishPreview(UUID uuid) {
        Preview preview = previews.remove(uuid);
        if (preview == null) return;
        preview.task().cancel();
        preview.cart().close();
        CashClashPlugin.getInstance().getPayloadGuideManager().endPreview(preview.world(), preview.cart());
    }

    private void stopPreview(CommandSender sender) {
        if (!(sender instanceof Player player)) return;
        if (!previews.containsKey(player.getUniqueId())) return;
        finishPreview(player.getUniqueId());
        Messages.send(player, "template.payload-preview-stopped");
    }

    // ==================== MODEL ====================

    private void setModel(CommandSender sender, String[] args) {
        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        Map<String, PayloadModel> models = config.getPayloadModels();
        String names = String.join(", ", models.keySet());
        if (args.length < 4) {
            Messages.send(sender, "template.payload-model-usage", "models", names);
            return;
        }
        TemplateWorld tpl = template(sender, args[2]);
        if (tpl == null) return;
        PayloadModel model = models.get(args[3].toLowerCase(Locale.ROOT));
        if (model == null) {
            Messages.send(sender, "template.payload-model-unknown", "model", args[3], "models", names);
            return;
        }

        tpl.setPayloadModel(model.name());
        save(args[2]);
        Messages.send(sender, "template.payload-model-set", "template_id", args[2], "model", model.name(),
                "parts", String.valueOf(showModelInTemplate(tpl, model, models.values())));
    }

    /**
     * Switches the template's own built display parts to the model right away (and saves the world,
     * which games are copied from), so it looks in the template the way it will in a game.
     *
     * @return how many display parts show it, 0 when the template isn't loaded
     */
    private static int showModelInTemplate(TemplateWorld tpl, PayloadModel model, Collection<PayloadModel> allModels) {
        World world = tpl.getWorld();
        PayloadPoint origin = tpl.getPayloadCheckpoint(1).getStart();
        if (world == null || origin == null) return 0;
        ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
        Location center = origin.location().clone();
        center.setWorld(world);
        double radius = config.getPayloadPartSearchRadius();
        String partTag = config.getPayloadPartTag();
        Collection<Entity> parts = world.getNearbyEntities(center, radius, radius, radius,
                entity -> entity.getScoreboardTags().contains(partTag));
        int shown = new PayloadAnimation(parts, model, allModels).getDisplayCount();
        if (shown > 0) world.save();
        return shown;
    }

    // ==================== SHOW ====================

    private void toggleGuides(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "template.payload-guides-usage");
            return;
        }
        if (template(sender, args[2]) == null) return;
        boolean showing = CashClashPlugin.getInstance().getPayloadGuideManager().toggle(args[2]);
        Messages.send(sender, showing ? "template.payload-guides-on" : "template.payload-guides-off", "template_id", args[2]);
    }

    private void show(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Messages.send(sender, "template.payload-show-usage");
            return;
        }
        TemplateWorld tpl = template(sender, args[2]);
        if (tpl == null) return;

        Messages.send(sender, "template.payload-show-title", "template_id", args[2],
                "map", tpl.isPayloadMap() ? "yes" : "no");
        Messages.send(sender, "template.payload-status-model", "model",
                CashClashPlugin.getInstance().getConfigManager().getPayloadModel(tpl.getPayloadModel()).name());
        List<String> missing = new ArrayList<>();
        if (!tpl.isPayloadMap()) missing.add("map");
        for (int c = 1; c <= TemplateWorld.PAYLOAD_CHECKPOINTS; c++) {
            PayloadCheckpoint cp = tpl.getPayloadCheckpoint(c);
            PayloadPoint start = cp.getStart();
            Messages.send(sender, "template.payload-status-checkpoint", "mark", mark(cp.isComplete()), "checkpoint", String.valueOf(c),
                    "start", start != null ? formatLoc(start.location()) + " " + start.direction().getDisplayName() : formatLoc(null),
                    "points", String.valueOf(cp.getSubPoints().size()),
                    "end", formatLoc(cp.getEnd()),
                    "barriers", String.valueOf(cp.getBarrierBlocks().size()));
            if (start == null) missing.add("start-" + c);
            if (cp.getEnd() == null) missing.add("end-" + c);
        }

        boolean spawns = !tpl.getPayloadSpawnPositions(TeamColor.RED, 1).isEmpty();
        for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
            spawns &= !tpl.getPayloadSpawnPositions(TeamColor.BLUE, spawn).isEmpty();
        }
        if (!spawns) missing.add("spawns");
        Messages.send(sender, "template.payload-status-spawns", "mark", mark(spawns), "red", spawnSummary(tpl, TeamColor.RED),
                "blue", spawnSummary(tpl, TeamColor.BLUE));

        PayloadPoint origin = tpl.getPayloadCheckpoint(1).getStart();
        if (tpl.getWorld() != null && origin != null && origin.direction() != null) {
            ConfigManager config = CashClashPlugin.getInstance().getConfigManager();
            PayloadCart cart = PayloadCart.discover(tpl.getWorld(), origin.location(), origin.direction().getYaw(),
                    PayloadCart.Settings.from(config), PayloadCart.Use.INSPECT, null);
            boolean solid = cart.getCollisionPartCount() > 0;
            Messages.send(sender, "template.payload-status-parts", "mark", mark(solid), "parts", String.valueOf(cart.getPartCount()),
                    "collision", String.valueOf(cart.getCollisionPartCount()));
            if (!solid) missing.add("parts");
        }

        if (missing.isEmpty()) Messages.send(sender, "template.payload-show-complete");
        for (String item : missing) {
            String[] parts = item.split("-");
            Messages.send(sender, "template.payload-missing-" + parts[0], "template_id", args[2],
                    "checkpoint", parts.length > 1 ? parts[1] : "");
        }
    }

    private static String mark(boolean done) {
        return CashClashPlugin.getInstance().getMessagesConfig().getRaw(done ? "template.payload-mark-done" : "template.payload-mark-missing");
    }

    /**
     * How many player spots each of a team's payload spawns has, e.g. "1: 4, 2: 4, 3: 0, 4: 0".
     */
    private static String spawnSummary(TemplateWorld tpl, TeamColor team) {
        return IntStream.rangeClosed(1, TemplateWorld.PAYLOAD_SPAWNS)
                .mapToObj(spawn -> spawn + ": " + tpl.getPayloadSpawnPositions(team, spawn).size())
                .collect(Collectors.joining(", "));
    }

    // ==================== HELPERS ====================

    private static TemplateWorld template(CommandSender sender, String templateId) {
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null) Messages.send(sender, "template.not-found", "template_id", templateId);
        return tpl;
    }

    /**
     * The sender as a player standing in the template's world, or null after saying why not.
     */
    private static Player playerIn(CommandSender sender, String templateId) {
        if (!(sender instanceof Player player)) {
            Messages.send(sender, "command.only-players");
            return null;
        }
        TemplateWorld tpl = CashClashPlugin.getInstance().getArenaManager().getTemplate(templateId);
        if (tpl == null || tpl.getWorld() == null) {
            Messages.send(player, "template.not-found-or-not-loaded", "template_id", templateId);
            return null;
        }
        if (!player.getWorld().equals(tpl.getWorld())) {
            Messages.send(player, "template.player-not-in-template-with-id", "template_id", templateId);
            return null;
        }
        return player;
    }

    private static Integer checkpoint(CommandSender sender, String arg) {
        Integer number = parseInRange(arg, TemplateWorld.PAYLOAD_CHECKPOINTS);
        if (number == null) Messages.send(sender, "template.payload-invalid-checkpoint");
        return number;
    }

    private static Integer spawn(CommandSender sender, String arg) {
        Integer number = parseInRange(arg, TemplateWorld.PAYLOAD_SPAWNS);
        if (number == null) Messages.send(sender, "template.payload-invalid-spawn");
        return number;
    }

    private static Integer subPoint(CommandSender sender, String arg) {
        Integer number = parseInRange(arg, PayloadCheckpoint.MAX_SUB_POINTS);
        if (number == null) Messages.send(sender, "template.payload-invalid-point", "max", String.valueOf(PayloadCheckpoint.MAX_SUB_POINTS));
        return number;
    }

    private static PayloadDirection direction(CommandSender sender, String arg) {
        PayloadDirection direction = PayloadDirection.parse(arg);
        if (direction == null) Messages.send(sender, "template.payload-invalid-direction");
        return direction;
    }

    private static Integer parseInRange(String arg, int max) {
        try {
            int number = Integer.parseInt(arg);
            return number >= 1 && number <= max ? number : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Where the player stands, centred on their block so points lined up by eye line up exactly.
     */
    private static Location standingSpot(Player player) {
        Location loc = player.getLocation();
        return new Location(loc.getWorld(), loc.getBlockX() + 0.5, loc.getY(), loc.getBlockZ() + 0.5);
    }

    private static void save(String templateId) {
        ArenaManager arenaManager = CashClashPlugin.getInstance().getArenaManager();
        arenaManager.saveTemplate(templateId);
    }

    private static String formatLoc(Location l) {
        if (l == null) return "unset";
        return "[" + Math.round(l.getX()) + ", " + Math.round(l.getY()) + ", " + Math.round(l.getZ()) + "]";
    }
}
