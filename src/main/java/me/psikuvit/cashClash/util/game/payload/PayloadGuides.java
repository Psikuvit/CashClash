package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.arena.PayloadCheckpoint;
import me.psikuvit.cashClash.arena.PayloadPoint;
import me.psikuvit.cashClash.arena.PayloadTrail;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.TeamColor;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything drawn in a template to set it up by, worked out from what's set so far: every map's
 * spawns, shops, flags and other spots, and for a payload map each
 * checkpoint's route in its own colour with its points, directions and the room the payload takes
 * up at both ends, the spawns, and the spawn walls.
 */
public final class PayloadGuides {

    private static final List<Material> CHECKPOINT_COLORS = List.of(Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE,
            Material.LIGHT_BLUE_CONCRETE, Material.MAGENTA_CONCRETE);
    private static final double ROUTE_HEIGHT = 0.1;
    // Checkpoints meet at the same spot, so each one's lines lie a little higher than the last's
    private static final double CHECKPOINT_STEP = 0.03;
    private static final double ROUTE_WIDTH = 0.2;
    private static final double THIN = 0.05;
    private static final double LONGEST_LINE = 16;
    private static final double ARROW_LENGTH = 1.4;
    // Long enough to reach out from under the payload
    private static final double START_ARROW_LENGTH = 4.0;
    private static final double ARROW_HEAD = 0.5;
    private static final double ARROW_WIDTH = 0.2;
    private static final double PAD_SIZE = 0.8;
    private static final double PAD_ARROW = 0.9;
    private static final double PAD_ARROW_HEAD = 0.25;
    private static final double PAD_ARROW_WIDTH = 0.08;
    private static final double START_LABEL_HEIGHT = 4.2;
    private static final double END_LABEL_HEIGHT = 3.2;
    private static final double LABEL_HEIGHT = 1.6;
    private static final double SPOT_LABEL_HEIGHT = 0.4;
    private static final double ATTACKERS_LABEL_HEIGHT = 2.6;
    private static final double SIDE_NUMBER_OUT = 0.3;

    private final MessagesConfig messages;
    private final Set<PayloadGuide> guides = new LinkedHashSet<>();

    private PayloadGuides(MessagesConfig messages) {
        this.messages = messages;
    }

    /**
     * @param payload the template's payload as it was built, or null if there's none yet
     */
    public static Set<PayloadGuide> of(TemplateWorld template, PayloadCart payload, MessagesConfig messages) {
        PayloadGuides guides = new PayloadGuides(messages);
        for (int number = 1; number <= TemplateWorld.PAYLOAD_CHECKPOINTS; number++) {
            guides.addCheckpoint(number, template.getPayloadCheckpoint(number), payload);
        }
        for (int zone = 1; zone <= TemplateWorld.PAYLOAD_ZONES; zone++) {
            guides.addResistanceZone(String.valueOf(zone), template.getPayloadZone(zone));
        }
        for (TeamColor team : TeamColor.values()) {
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
                guides.addSpawn(template, team, spawn);
            }
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_MINI_SHOP_SPAWNS; spawn++) {
                guides.addMiniShop(template, team, spawn);
            }
        }
        if (payload != null) payload.getCollisionBoxes().forEach(guides::addSideNumbers);
        guides.addMapSpots(template);
        return guides.guides;
    }

    /**
     * The spots any map has, payload or not.
     */
    private void addMapSpots(TemplateWorld template) {
        addMapSpot(template.getLobbySpawn(), Material.WHITE_CONCRETE, "map-lobby");
        addMapSpot(template.getSpectatorSpawn(), Material.WHITE_CONCRETE, "map-spectator");
        template.getVillagersSpawnPoint().forEach(at -> addMapSpot(at, Material.LIME_CONCRETE, "map-shop-villager"));
        List<Location> tags = template.getNeutralTags();
        for (int i = 0; i < tags.size(); i++) {
            addMapSpot(tags.get(i), Material.YELLOW_CONCRETE, "map-neutral-tag", "spot", String.valueOf(i + 1));
        }
        for (int corner = 1; corner <= 2; corner++) {
            addMapSpot(template.getBorderCorner(corner), Material.MAGENTA_CONCRETE, "map-border", "spot", String.valueOf(corner));
        }
        for (TeamColor team : TeamColor.values()) {
            for (int spot = 1; spot <= TemplateWorld.SHOP_SPOTS; spot++) {
                addTeamSpot(team == TeamColor.RED ? template.getTeamRedSpawn(spot - 1) : template.getTeamBlueSpawn(spot - 1), team, "map-spawn", spot);
                addTeamSpot(template.getShopSpawn(team, spot), team, "map-shop-spot", spot);
            }
            addTeamSpot(template.getMiniShopVillager(team), team, "map-mini-shop", 1);
            addTeamSpot(team == TeamColor.RED ? template.getRedFlagLoc() : template.getBlueFlagLoc(), team, "map-flag", 1);
            addTeamSpot(template.getFinalStandFlag(team), team, "map-final-stand-flag", 1);
        }
    }

    private void addTeamSpot(Location at, TeamColor team, String key, int spot) {
        addMapSpot(at, team == TeamColor.RED ? Material.RED_CONCRETE : Material.BLUE_CONCRETE, key,
                "team", team.getDisplayName(), "team_color", team.getMiniMessageColor(), "spot", String.valueOf(spot));
    }

    private void addMapSpot(Location at, Material color, String key, String... placeholders) {
        if (at == null) return;
        addPad(at, color);
        addLabel(at, LABEL_HEIGHT, key, placeholders);
    }

    /**
     * Each side of a collision part, numbered as {@code /cc modify collisionhitboxsize} takes it,
     * just outside its middle.
     */
    private void addSideNumbers(BoundingBox part) {
        Vector middle = part.getCenter();
        for (PayloadSide side : PayloadSide.values()) {
            Vector at = switch (side) {
                case TOP -> middle.clone().setY(part.getMaxY() + SIDE_NUMBER_OUT);
                case BOTTOM -> middle.clone().setY(part.getMinY() - SIDE_NUMBER_OUT);
                case NORTH -> middle.clone().setZ(part.getMinZ() - SIDE_NUMBER_OUT);
                case EAST -> middle.clone().setX(part.getMaxX() + SIDE_NUMBER_OUT);
                case SOUTH -> middle.clone().setZ(part.getMaxZ() + SIDE_NUMBER_OUT);
                case WEST -> middle.clone().setX(part.getMinX() - SIDE_NUMBER_OUT);
            };
            guides.add(new PayloadGuide.Label(at, text("collision-side", "side", String.valueOf(side.getNumber()))));
        }
    }

    private void addCheckpoint(int number, PayloadCheckpoint checkpoint, PayloadCart payload) {
        Material color = CHECKPOINT_COLORS.get((number - 1) % CHECKPOINT_COLORS.size());
        double height = ROUTE_HEIGHT + number * CHECKPOINT_STEP;
        String id = String.valueOf(number);

        PayloadPoint start = checkpoint.getStart();
        if (start != null) {
            addPoint(start, START_ARROW_LENGTH, color, height);
            addLabel(start.location(), START_LABEL_HEIGHT, "start", "checkpoint", id, "direction", direction(start));
            if (start.direction() != null) addFootprint(payload, start.location(), start.direction().getYaw(), color, height);
        }
        for (Map.Entry<Integer, PayloadPoint> point : checkpoint.getSubPoints().entrySet()) {
            addPoint(point.getValue(), ARROW_LENGTH, color, height);
            addLabel(point.getValue().location(), LABEL_HEIGHT, "sub-point", "checkpoint", id,
                    "point", String.valueOf(point.getKey()), "direction", direction(point.getValue()));
        }
        if (checkpoint.getEnd() != null) addLabel(checkpoint.getEnd(), END_LABEL_HEIGHT, "end", "checkpoint", id);

        List<PayloadPoint> route = checkpoint.getRoute();
        for (int i = 1; i < route.size(); i++) {
            addLine(above(route.get(i - 1).location(), height), above(route.get(i).location(), height), color, ROUTE_WIDTH, THIN);
        }
        if (!route.isEmpty() && route.getLast().direction() != null) {
            addFootprint(payload, checkpoint.getEnd(), route.getLast().direction().getYaw(), color, height);
        }

        Location spawn = checkpoint.getAttackerSpawn();
        if (spawn != null) {
            addPad(spawn, Material.RED_CONCRETE);
            addLabel(spawn, ATTACKERS_LABEL_HEIGHT, "attackers-spawn", "checkpoint", id);
        }
        addWall(id, checkpoint.getBarrierBlocks());
        addDefenseTrail(id, checkpoint.getDefenseTrail());
    }

    private void addResistanceZone(String spawn, PayloadTrail zone) {
        if (zone.getStart() != null) addLabel(zone.getStart(), LABEL_HEIGHT, "spawn-zone-start", "spawn", spawn);
        zone.getPoints().forEach((number, point) ->
                addLabel(point, SPOT_LABEL_HEIGHT, "zone-point", "spawn", spawn, "point", String.valueOf(number)));
        if (zone.getEnd() != null) addLabel(zone.getEnd(), LABEL_HEIGHT, "resistance-zone-end", "spawn", spawn);
        List<Location> shape = zone.getLine();
        for (int i = 0; i < shape.size(); i++) {
            Location next = shape.get((i + 1) % shape.size());
            addLine(above(shape.get(i), THIN), above(next, THIN), Material.CYAN_CONCRETE, ROUTE_WIDTH, THIN);
        }
    }

    private void addDefenseTrail(String spawn, PayloadTrail trail) {
        if (trail.getStart() != null) addLabel(trail.getStart(), LABEL_HEIGHT, "trail-start", "spawn", spawn);
        trail.getPoints().forEach((number, point) ->
                addLabel(point, SPOT_LABEL_HEIGHT, "trail-point", "spawn", spawn, "point", String.valueOf(number)));
        if (trail.getEnd() != null) addLabel(trail.getEnd(), LABEL_HEIGHT, "trail-end", "spawn", spawn);
        List<Location> line = trail.getLine();
        for (int i = 1; i < line.size(); i++) {
            addLine(above(line.get(i - 1), THIN), above(line.get(i), THIN), Material.LIGHT_BLUE_CONCRETE, ROUTE_WIDTH, THIN);
        }
    }

    private void addMiniShop(TemplateWorld template, TeamColor team, int spawn) {
        Location at = template.getPayloadMiniShop(team, spawn);
        if (at == null) return;
        addPad(at, Material.LIME_CONCRETE);
        addLabel(at, ATTACKERS_LABEL_HEIGHT, "mini-shop", "team", team.getDisplayName(), "spawn", String.valueOf(spawn));
    }

    private static String direction(PayloadPoint point) {
        return point.direction() != null ? point.direction().getDisplayName() : "-";
    }

    private void addPoint(PayloadPoint point, double arrowLength, Material color, double height) {
        if (point.direction() == null) return;
        addArrow(above(point.location(), height + THIN), point.direction().getYaw(), arrowLength, ARROW_HEAD, ARROW_WIDTH, color);
    }

    private void addArrow(Vector from, float yaw, double length, double head, double width, Material color) {
        Vector tip = from.clone().add(facing(yaw).multiply(length));
        guides.add(new PayloadGuide.Line(from, tip, color, width, THIN));
        for (float side : new float[]{135f, -135f}) {
            guides.add(new PayloadGuide.Line(tip, tip.clone().add(facing(yaw + side).multiply(head)), color, width, THIN));
        }
    }

    /**
     * The room the payload takes up standing at a point, drawn on the ground.
     */
    private void addFootprint(PayloadCart payload, Location at, float yaw, Material color, double height) {
        if (payload == null) return;
        List<BoundingBox> hitboxes = payload.getHitboxesAt(at.toVector(), yaw);
        double floor = hitboxes.stream().mapToDouble(BoundingBox::getMinY).min().orElse(0);
        for (BoxEdges.Edge edge : BoxEdges.of(hitboxes)) {
            if (edge.from().getY() > floor || edge.to().getY() > floor) continue;
            addLine(edge.from().setY(at.getY() + height), edge.to().setY(at.getY() + height), color, THIN, THIN);
        }
    }

    private void addSpawn(TemplateWorld template, TeamColor team, int spawn) {
        boolean named = false;
        for (int spot = 1; spot <= TemplateWorld.PAYLOAD_SPAWN_POSITIONS; spot++) {
            Location at = template.getPayloadSpawn(team, spawn, spot);
            if (at == null) continue;
            addPad(at, team == TeamColor.RED ? Material.RED_CONCRETE : Material.BLUE_CONCRETE);
            addLabel(at, SPOT_LABEL_HEIGHT, "spawn-spot", "spot", String.valueOf(spot));
            if (named) continue;
            String key = team == TeamColor.RED ? "red-spawn" : "blue-spawn";
            addLabel(at, LABEL_HEIGHT, key, "spawn", String.valueOf(spawn), "use", spawnUse(template, team, spawn));
            named = true;
        }
    }

    /**
     * @return which checkpoints a spawn is used at, and who by
     */
    private String spawnUse(TemplateWorld template, TeamColor team, int spawn) {
        String key;
        if (team == TeamColor.BLUE) {
            key = spawn < TemplateWorld.PAYLOAD_CHECKPOINTS ? "spawn-use-both" : "spawn-use-defenders";
        } else {
            boolean replaced = spawn > 1 && !template.getPayloadSpawnPositions(TeamColor.BLUE, spawn - 1).isEmpty();
            key = replaced ? "spawn-use-none" : "spawn-use-attackers";
        }
        return messages.getMessage("template.payload-guides." + key, "checkpoint", String.valueOf(spawn),
                "next", String.valueOf(spawn + 1));
    }

    private void addPad(Location at, Material color) {
        Vector center = above(at, THIN);
        Vector half = new Vector(PAD_SIZE / 2, 0, 0);
        guides.add(new PayloadGuide.Line(center.clone().subtract(half), center.clone().add(half), color, PAD_SIZE, THIN));
        addArrow(above(at, THIN * 2), at.getYaw(), PAD_ARROW, PAD_ARROW_HEAD, PAD_ARROW_WIDTH, Material.WHITE_CONCRETE);
    }

    private void addWall(String checkpoint, Set<BlockVector> blocks) {
        if (blocks.isEmpty()) return;
        BoundingBox box = null;
        for (BlockVector block : blocks) {
            BoundingBox own = new BoundingBox(block.getX(), block.getY(), block.getZ(), block.getX() + 1, block.getY() + 1, block.getZ() + 1);
            box = box == null ? own : box.union(own);
        }
        box.expand(THIN);
        for (BoxEdges.Edge edge : BoxEdges.of(List.of(box))) {
            addLine(edge.from(), edge.to(), Material.RED_CONCRETE, THIN, THIN);
        }
        Vector top = box.getCenter().setY(box.getMaxY() + 0.5);
        guides.add(new PayloadGuide.Label(top, text("wall", "checkpoint", checkpoint, "blocks", String.valueOf(blocks.size()))));
    }

    private void addLine(Vector from, Vector to, Material color, double width, double height) {
        int pieces = Math.max(1, (int) Math.ceil(from.distance(to) / LONGEST_LINE));
        Vector piece = to.clone().subtract(from).multiply(1.0 / pieces);
        for (int i = 0; i < pieces; i++) {
            Vector start = from.clone().add(piece.clone().multiply(i));
            guides.add(new PayloadGuide.Line(start, start.clone().add(piece), color, width, height));
        }
    }

    private Component text(String key, String... placeholders) {
        return Messages.parse(messages.getMessage("template.payload-guides." + key, placeholders));
    }

    private static Vector above(Location at, double height) {
        return at.toVector().add(new Vector(0, height, 0));
    }

    private static Vector facing(float yaw) {
        double radians = Math.toRadians(yaw);
        return new Vector(-Math.sin(radians), 0, Math.cos(radians));
    }

    private void addLabel(Location at, double height, String key, String... placeholders) {
        guides.add(new PayloadGuide.Label(above(at, height), text(key, placeholders)));
    }
}
