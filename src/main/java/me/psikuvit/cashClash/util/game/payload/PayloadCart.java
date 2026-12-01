package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.player.TeleportConfirmManager;
import me.psikuvit.cashClash.util.Keys;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The payload as a rigid body: every entity built into it in the template (scoreboard tag
 * {@code part-tag}), moved as one. Each part keeps the offset and turn it was built with relative
 * to checkpoint 1's start, so the plugin only ever works out one position and one direction per
 * tick and puts every part there - the model and the collision can't drift apart.
 * <p>
 * Collision parts (the {@code collision-entity-types}, e.g. happy ghasts) are made invisible (while
 * {@code collision-invisible} is on) and give the payload its solid shape; every other part (item displays, armor stands) is only the
 * model. Entity hitboxes never rotate, so a collision part's box only moves - turning the payload
 * slides its boxes round to their new spots instead of spinning them.
 */
public class PayloadCart {

    private static final double OVERLAP_EPSILON = 0.01;

    private record Part(Entity entity, Vector offset, float yawOffset, float pitch, boolean collision) {}

    /**
     * How the payload's parts are found and treated, from {@code gamemodes.payload} in config.yml.
     *
     * @param hideCollision        whether a game makes the collision parts invisible
     * @param clearBlocks          whether a game deletes the blocks and liquids the collision moves into
     * @param clearMargin          how far (blocks) a block may reach into the collision before it's
     *                             deleted, so the floor it rides on is never dug out
     * @param confirmTimeoutTicks  how long a player's unconfirmed teleport holds back their next shift
     */
    public record Settings(String tag, double searchRadius, Set<EntityType> collisionTypes, int displayTeleportTicks,
                           boolean hideCollision, boolean clearBlocks, double clearMargin, int confirmTimeoutTicks) {

        public static Settings from(ConfigManager config) {
            return new Settings(config.getPayloadPartTag(), config.getPayloadPartSearchRadius(),
                    config.getPayloadCollisionEntityTypes(), config.getPayloadDisplayTeleportTicks(),
                    config.isPayloadCollisionInvisible(), config.isPayloadClearingBlocks(),
                    config.getPayloadClearBlocksMargin(), config.getPayloadTeleportConfirmTimeoutTicks());
        }
    }

    private final World world;
    private final Vector origin;
    private final float originYaw;
    private final List<Part> parts;
    private final Settings settings;
    private final boolean forGame;
    private final TeleportConfirmManager teleports;
    private final Map<UUID, Vector> owed = new HashMap<>();
    private Vector position;
    private float yaw;

    private PayloadCart(World world, Vector origin, float originYaw, List<Part> parts, Settings settings, boolean forGame,
                        TeleportConfirmManager teleports) {
        this.world = world;
        this.origin = origin;
        this.originYaw = originYaw;
        this.parts = parts;
        this.settings = settings;
        this.forGame = forGame;
        this.teleports = teleports;
        this.position = origin.clone();
        this.yaw = originYaw;
    }

    /**
     * Finds the payload's parts around where it was built.
     *
     * @param origin     checkpoint 1's start - what the parts' offsets are measured from
     * @param originYaw  the direction checkpoint 1 starts in, the one the payload was built facing
     * @param forGame    true to take the parts over for a game: AI, sound and damage off, collision
     *                   parts invisible when set to be, every part marked {@link Keys#PAYLOAD_PART},
     *                   and blocks in its way deleted. A template preview leaves the map alone.
     */
    public static PayloadCart discover(World world, Location origin, float originYaw, Settings settings, boolean forGame,
                                       TeleportConfirmManager teleports) {
        Location center = origin.clone();
        center.setWorld(world);
        double radius = settings.searchRadius();
        List<Part> parts = new ArrayList<>();
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius,
                e -> e.getScoreboardTags().contains(settings.tag()) && !(e instanceof Player))) {
            boolean collision = settings.collisionTypes().contains(entity.getType());
            Location loc = entity.getLocation();
            Vector offset = loc.toVector().subtract(center.toVector());
            parts.add(new Part(entity, offset, loc.getYaw() - originYaw, loc.getPitch(), collision));

            if (entity instanceof Display display) display.setTeleportDuration(settings.displayTeleportTicks());
            if (forGame) takeOver(entity, collision && settings.hideCollision());
        }
        return new PayloadCart(world, center.toVector(), originYaw, parts, settings, forGame, teleports);
    }

    private static void takeOver(Entity entity, boolean hide) {
        freeze(entity);
        entity.setInvisible(hide);
        entity.getPersistentDataContainer().set(Keys.PAYLOAD_PART, PersistentDataType.BYTE, (byte) 1);
    }

    /**
     * Keeps a payload part exactly where it was built: no AI, no gravity, no sound, no damage,
     * never despawning. A happy ghast left with its AI floats off its spot in the template.
     */
    public static void freeze(Entity entity) {
        entity.setSilent(true);
        entity.setInvulnerable(true);
        entity.setGravity(false);
        entity.setPersistent(true);
        entity.setVelocity(new Vector());
        if (entity instanceof Mob mob) mob.setAI(false);
        if (entity instanceof LivingEntity living) living.setRemoveWhenFarAway(false);
    }

    public boolean isEmpty() {
        return parts.isEmpty();
    }

    public int getPartCount() {
        return parts.size();
    }

    public int getCollisionPartCount() {
        return (int) parts.stream().filter(Part::collision).count();
    }

    public Vector getPosition() {
        return position.clone();
    }

    public float getYaw() {
        return yaw;
    }

    /**
     * Puts the payload straight at {@code position} facing {@code yaw}, with no turn in between -
     * a new round's start.
     */
    public void place(Vector position, float yaw) {
        this.position = position.clone();
        this.yaw = yaw;
        apply();
    }

    /**
     * Moves the payload to {@code position} and turns it towards {@code targetYaw} by at most
     * {@code maxTurnDegrees}, so a new direction is reached over a few ticks rather than snapped to.
     * Players standing on top of it ride along, and anyone it moves into is pushed out.
     *
     * @param riderTolerance how far (blocks) a player's feet may be from the top of a collision
     *                       part and still count as standing on it
     * @return whether it moved or turned at all
     */
    public boolean moveTo(Vector position, float targetYaw, double maxTurnDegrees, Collection<Player> players,
                          double riderTolerance) {
        float difference = wrap(targetYaw - yaw);
        float turn = (float) Math.max(-maxTurnDegrees, Math.min(maxTurnDegrees, difference));
        if (position.equals(this.position) && turn == 0) return false;

        List<Player> riders = players.stream().filter(p -> isStandingOn(p, riderTolerance)).toList();
        Vector oldPosition = this.position;
        float oldTurn = yaw - originYaw;
        this.position = position.clone();
        this.yaw = wrap(yaw + turn);
        apply();

        float newTurn = yaw - originYaw;
        for (Player rider : riders) {
            Vector feet = feet(rider);
            Vector local = rotate(feet.clone().subtract(oldPosition), -oldTurn);
            Vector carried = this.position.clone().add(rotate(local, newTurn));
            owe(rider, carried.subtract(feet));
        }
        pushOut(players, OVERLAP_EPSILON);
        return true;
    }

    /**
     * Puts every part back where it was built - the template's own payload after a preview.
     */
    public void returnToOrigin() {
        place(origin, originYaw);
    }

    private void apply() {
        float turn = yaw - originYaw;
        for (Part part : parts) {
            Entity entity = part.entity();
            if (!entity.isValid()) continue;
            Vector at = position.clone().add(rotate(part.offset(), turn));
            entity.teleport(new Location(world, at.getX(), at.getY(), at.getZ(), wrap(yaw + part.yawOffset()), part.pitch()),
                    TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
        if (forGame && settings.clearBlocks()) clearBlocksInside();
    }

    /**
     * Deletes every block and liquid reaching more than {@code clear-blocks-margin} into a
     * collision part, so the payload never sits in a wall or a pool. The payload keeps moving
     * either way - this only clears the map out of its path.
     */
    private void clearBlocksInside() {
        for (BoundingBox box : getCollisionBoxes()) {
            BoundingBox inner = box.clone().expand(-settings.clearMargin());
            for (int x = (int) Math.floor(inner.getMinX()); x <= (int) Math.floor(inner.getMaxX()); x++) {
                for (int y = (int) Math.floor(inner.getMinY()); y <= (int) Math.floor(inner.getMaxY()); y++) {
                    for (int z = (int) Math.floor(inner.getMinZ()); z <= (int) Math.floor(inner.getMaxZ()); z++) {
                        Block block = world.getBlockAt(x, y, z);
                        if (!block.getType().isAir()) block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    /**
     * @return the collision parts' current hitboxes
     */
    public List<BoundingBox> getCollisionBoxes() {
        List<BoundingBox> boxes = new ArrayList<>();
        for (Part part : parts) {
            if (part.collision() && part.entity().isValid()) boxes.add(part.entity().getBoundingBox());
        }
        return boxes;
    }

    /**
     * Whether a player counts as on the payload: touching or standing on a collision part, or
     * within {@code range} blocks of one. A payload with no collision parts uses
     * {@code fallbackRadius} around its position instead.
     */
    public boolean isOn(Player player, double range, double fallbackRadius) {
        if (!isActive(player)) return false;

        List<BoundingBox> boxes = getCollisionBoxes();
        if (boxes.isEmpty()) return player.getLocation().toVector().distance(position) <= fallbackRadius;

        BoundingBox playerBox = box(player);
        for (BoundingBox box : boxes) {
            if (box.clone().expand(range).overlaps(playerBox)) return true;
        }
        return false;
    }

    /**
     * Whether a player is standing on top of a collision part: over it, feet within
     * {@code tolerance} blocks of its top. Checked every move, so a player who jumps or walks
     * off stops being carried at once.
     */
    private boolean isStandingOn(Player player, double tolerance) {
        if (!isActive(player)) return false;
        BoundingBox playerBox = box(player);
        for (BoundingBox box : getCollisionBoxes()) {
            boolean over = playerBox.getMaxX() > box.getMinX() && playerBox.getMinX() < box.getMaxX()
                    && playerBox.getMaxZ() > box.getMinZ() && playerBox.getMinZ() < box.getMaxZ();
            if (over && Math.abs(playerBox.getMinY() - box.getMaxY()) <= tolerance) return true;
        }
        return false;
    }

    /**
     * Moves anyone more than {@code minDepth} blocks inside the payload back out of it, by the
     * shortest way out that isn't into a block: out a side, or up onto it. Vanilla never pushes a
     * player out of an entity's hitbox, so without this the payload would slide over players and
     * leave them inside it.
     */
    public void pushOut(Collection<Player> players, double minDepth) {
        List<BoundingBox> boxes = getCollisionBoxes();
        for (Player player : players) {
            if (!isActive(player)) continue;
            for (BoundingBox box : boxes) {
                BoundingBox inner = box.clone().expand(-minDepth);
                BoundingBox playerBox = box(player);
                if (!inner.overlaps(playerBox)) continue;

                Vector way = shortestWayOut(player, box, playerBox);
                if (way != null) owe(player, way);
            }
        }
        flush(players);
    }

    /**
     * Where a player's feet are once the shifts they're still owed have gone through.
     */
    private Vector feet(Player player) {
        Vector feet = player.getLocation().toVector();
        Vector debt = owed.get(player.getUniqueId());
        return debt != null ? feet.add(debt) : feet;
    }

    private BoundingBox box(Player player) {
        Vector debt = owed.get(player.getUniqueId());
        BoundingBox box = player.getBoundingBox();
        return debt != null ? box.shift(debt) : box;
    }

    private void owe(Player player, Vector offset) {
        owed.merge(player.getUniqueId(), offset.clone(), Vector::add);
    }

    /**
     * Sends each player the shifts they're owed, as one relative teleport - but only once their
     * last one is confirmed. Until a client confirms a teleport the server ignores its movement
     * and, a second later, snaps it back, so a teleport every tick froze players in front of and
     * on top of the payload. Shifts made meanwhile add up and go out together.
     * <p>
     * Every part of the teleport is relative: an absolute position would put the player back where
     * the server last heard they were, a tick or two behind, and that snap made the camera jitter.
     */
    private void flush(Collection<Player> players) {
        if (owed.isEmpty()) return;
        Set<UUID> present = new HashSet<>();
        for (Player player : players) {
            present.add(player.getUniqueId());
            Vector debt = owed.get(player.getUniqueId());
            if (debt == null) continue;
            if (!isActive(player) || debt.lengthSquared() == 0) {
                owed.remove(player.getUniqueId());
                continue;
            }
            if (teleports != null && teleports.isAwaiting(player, settings.confirmTimeoutTicks())) continue;

            owed.remove(player.getUniqueId());
            boolean sent = player.teleport(player.getLocation().add(debt),
                    TeleportFlag.Relative.X, TeleportFlag.Relative.Y, TeleportFlag.Relative.Z,
                    TeleportFlag.Relative.YAW, TeleportFlag.Relative.PITCH,
                    TeleportFlag.Relative.VELOCITY_X, TeleportFlag.Relative.VELOCITY_Y, TeleportFlag.Relative.VELOCITY_Z,
                    TeleportFlag.Relative.VELOCITY_ROTATION, TeleportFlag.EntityState.RETAIN_OPEN_INVENTORY);
            if (sent && teleports != null) teleports.markTeleported(player);
        }
        owed.keySet().retainAll(present);
    }

    private boolean isActive(Player player) {
        return player.getWorld().equals(world) && player.getGameMode() != GameMode.SPECTATOR && !player.isDead();
    }

    private Vector shortestWayOut(Player player, BoundingBox box, BoundingBox playerBox) {
        List<Vector> ways = new ArrayList<>(List.of(
                new Vector(box.getMaxX() - playerBox.getMinX() + OVERLAP_EPSILON, 0, 0),
                new Vector(box.getMinX() - playerBox.getMaxX() - OVERLAP_EPSILON, 0, 0),
                new Vector(0, 0, box.getMaxZ() - playerBox.getMinZ() + OVERLAP_EPSILON),
                new Vector(0, 0, box.getMinZ() - playerBox.getMaxZ() - OVERLAP_EPSILON),
                new Vector(0, box.getMaxY() - playerBox.getMinY() + OVERLAP_EPSILON, 0)));
        ways.sort(Comparator.comparingDouble(Vector::lengthSquared));

        for (Vector way : ways) {
            if (isClear(player, playerBox.clone().shift(way))) return way;
        }
        return null;
    }

    private boolean isClear(Player player, BoundingBox box) {
        for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++) {
            for (int y = (int) Math.floor(box.getMinY()); y <= (int) Math.floor(box.getMaxY()); y++) {
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    Block block = player.getWorld().getBlockAt(x, y, z);
                    for (BoundingBox shape : block.getCollisionShape().getBoundingBoxes()) {
                        if (shape.shift(x, y, z).overlaps(box)) return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Turns a template-space offset by {@code degrees} the way Minecraft's yaw turns (positive is
     * from south towards west).
     */
    private static Vector rotate(Vector offset, float degrees) {
        double radians = Math.toRadians(degrees);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return new Vector(offset.getX() * cos - offset.getZ() * sin, offset.getY(), offset.getX() * sin + offset.getZ() * cos);
    }

    private static float wrap(float degrees) {
        float wrapped = degrees % 360f;
        if (wrapped >= 180f) wrapped -= 360f;
        if (wrapped < -180f) wrapped += 360f;
        return wrapped;
    }
}
