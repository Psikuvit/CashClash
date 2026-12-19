package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.event.PayloadClearBlockEvent;
import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.SoundGroup;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The payload as a rigid body: every entity built into it in the template (scoreboard tag
 * {@code part-tag}), moved as one. Each part keeps the offset and turn it was built with relative
 * to checkpoint 1's start, so the plugin only ever works out one position and one direction per
 * tick and puts every part there - the model and the collision can't drift apart.
 * <p>
 * Collision parts (the {@code collision-entity-types}, e.g. happy ghasts) give the payload its
 * solid shape; every other part (item displays, armor stands) is only the model. The built entities
 * are never what players bump into: a game takes them out, players get the {@link PayloadShell} -
 * solid to their own client, like a block, and not there at all for the server - and projectiles,
 * line of sight and placed blocks go by {@link #getHitboxes}. Hitboxes never rotate, so the solid
 * shape is turned as one piece and rebuilt out of boxes in even steps ({@link PayloadShape}).
 */
public class PayloadCart {

    private static final double OVERLAP_EPSILON = 0.01;
    private static final double GROUND_FRICTION = 0.546;
    private static final double AIR_FRICTION = 0.91;
    private static final double SMALLEST_PUSH = 0.0001;
    // How high above the payload a jumping rider is still carried along
    private static final double RIDE_HEIGHT = 4.0;
    // Getting this far into the solid shape for this long only happens when a client lagged through
    // it. Less than that is leaning on the shell's inner wall
    private static final double INSIDE_DEPTH = 0.2;
    private static final int INSIDE_TICKS = 3;
    // How far into a side a player may already be for it to still push them along
    private static final double SIDE_SLACK = 0.35;
    // Closer than this to a side moving towards them, a player is shifted instead of pushed
    private static final double TOUCHING = 0.02;
    private static final double CLEARANCE = 0.05;
    // The shell's sizes are float-rounded on the client: overlapping by less is standing against it
    private static final double WALL_NOISE = 1.0E-4;
    private static final double MILLIS_PER_TICK = 50.0;
    private static final int MOST_TICKS_BEHIND = 20;
    private static final DebugCategory DEBUG = DebugCategory.PAYLOAD;

    /**
     * What the payload's parts are found for.
     */
    public enum Use {
        /** A game: the parts are taken over, collision parts swapped for what projectiles hit. */
        GAME,
        /** A template preview: copies of the parts move, the built ones stay where they are. */
        PREVIEW,
        /** Only to look at: nothing is touched, and nothing moves. */
        INSPECT
    }

    /**
     * @param entity what's moved along with the payload, or null for nothing
     */
    private record Part(Entity entity, Vector offset, float yawOffset, float pitch, BoundingBox box, boolean collision) {}

    /**
     * How the payload's parts are found and treated, from {@code gamemodes.payload} in config.yml.
     *
     * @param hideCollision  whether the solid shape is invisible
     * @param clearBlocks    whether a game deletes the blocks and liquids the collision moves into
     * @param clearMargin    how far (blocks) a block may reach into the collision before it's
     *                       deleted, so the floor it rides on is never dug out
     * @param riderTolerance how far (blocks) a player's feet may be from the top of a collision
     *                       part and still count as standing on it
     * @param hitboxMargin   how much (blocks) wider than a collision part the solid shape is, each side
     * @param collisionStep  how long (blocks) each step of the solid shape is along a side that's
     *                       turned away from the world's lines
     * @param pushAhead      how close (blocks) to a side that's moving towards them a player is
     *                       pushed along by it
     * @param debugInterval  under debug, how often (ticks) movement is logged
     */
    public record Settings(String tag, double searchRadius, Set<EntityType> collisionTypes, int displayTeleportTicks,
                           boolean hideCollision, boolean clearBlocks, double clearMargin,
                           double riderTolerance, double hitboxMargin, double collisionStep, double pushAhead,
                           int debugInterval) {

        public static Settings from(ConfigManager config) {
            return new Settings(config.getPayloadPartTag(), config.getPayloadPartSearchRadius(),
                    config.getPayloadCollisionEntityTypes(), config.getPayloadDisplayTeleportTicks(),
                    config.isPayloadCollisionInvisible(), config.isPayloadClearingBlocks(),
                    config.getPayloadClearBlocksMargin(), config.getPayloadRiderHeightTolerance(),
                    config.getPayloadHitboxMargin(), config.getPayloadCollisionStep(), config.getPayloadPushAhead(),
                    config.getPayloadDebugMovementIntervalTicks());
        }
    }

    private final World world;
    private final Vector origin;
    private final float originYaw;
    private final List<Part> parts;
    private final List<Entity> builtParts;
    private final Settings settings;
    private final Use use;
    private final ClientMotionManager clients;
    private final Map<UUID, Vector> carrySpeeds = new HashMap<>();
    private final Map<UUID, Deque<Vector>> recentCarries = new HashMap<>();
    private final Map<UUID, Vector> lastFeet = new HashMap<>();
    private final Map<UUID, Integer> ticksInside = new HashMap<>();
    private final Map<UUID, String> rideStates = new HashMap<>();
    private final Set<Entity> reportedGone = new HashSet<>();
    private int debugTicks;
    private final PayloadShape shape;
    private PayloadShell shell;
    private PayloadShape.Layout lastLayout;
    private List<BoundingBox> lastHitboxes = List.of();
    private Vector lastPosition;
    private float lastTurn;
    private Vector position;
    private float yaw;
    // While the payload turns, whoever is on top keeps the shape it had when the turn began - the
    // shape changing under them every tick bounced them up and down
    private PayloadShape.Layout turnLayout;
    private Vector turnPosition;

    private PayloadCart(World world, Vector origin, float originYaw, List<Part> parts, List<Entity> builtParts,
                        Settings settings, Use use, ClientMotionManager clients) {
        this.world = world;
        this.origin = origin;
        this.originYaw = originYaw;
        this.parts = parts;
        this.builtParts = builtParts;
        this.settings = settings;
        this.use = use;
        this.clients = clients;
        this.position = origin.clone();
        this.yaw = originYaw;
        this.lastPosition = origin.clone();
        this.shape = new PayloadShape(parts.stream().filter(Part::collision).map(part -> new PayloadShape.Part(part.offset().getX(),
                part.offset().getY(), part.offset().getZ(), part.box())).toList(),
                settings.hitboxMargin(), settings.collisionStep());
    }

    /**
     * Finds the payload's parts around where it was built.
     *
     * @param origin     checkpoint 1's start - what the parts' offsets are measured from
     * @param originYaw  the direction checkpoint 1 starts in, the one the payload was built facing
     */
    public static PayloadCart discover(World world, Location origin, float originYaw, Settings settings, Use use,
                                       ClientMotionManager clients) {
        Location center = origin.clone();
        center.setWorld(world);
        double radius = settings.searchRadius();
        boolean debug = use != Use.INSPECT;
        if (debug) Messages.debug(DEBUG, use + " looking for '" + settings.tag() + "' parts in world " + world.getName() + " within "
                + radius + " of " + fmt(center.toVector()) + " facing " + originYaw + ", collision types " + settings.collisionTypes()
                + ", loaded chunks before " + world.getLoadedChunks().length);
        if (use != Use.INSPECT) loadChunksAround(world, center, radius);
        List<Part> parts = new ArrayList<>();
        List<Entity> builtParts = new ArrayList<>();
        Collection<Entity> found = world.getNearbyEntities(center, radius, radius, radius,
                e -> e.getScoreboardTags().contains(settings.tag()) && !(e instanceof Player));
        if (debug) debugTaggedOutside(world, center, radius, settings.tag(), found);
        for (Entity entity : found) {
            boolean collision = settings.collisionTypes().contains(entity.getType());
            Location loc = entity.getLocation();
            BoundingBox box = PayloadPartSizes.localBox(entity);
            String built = debug ? entity.getUniqueId() + " valid " + entity.isValid() + " persistent " + entity.isPersistent()
                    + " vehicle " + (entity.getVehicle() != null) + " passengers " + entity.getPassengers().size() : "";

            Entity moved = switch (use) {
                case GAME -> collision ? removeBuilt(entity) : takeOver(entity);
                case PREVIEW -> collision ? null : copy(entity, settings.tag());
                case INSPECT -> null;
            };
            if (use == Use.PREVIEW) builtParts.add(entity);
            if (moved instanceof Display display) display.setTeleportDuration(settings.displayTeleportTicks());
            parts.add(new Part(moved, loc.toVector().subtract(center.toVector()), loc.getYaw() - originYaw, loc.getPitch(),
                    box, collision));
            if (debug) Messages.debug(DEBUG, use + " part " + entity.getType() + " at " + fmt(loc.toVector()) + " offset "
                    + fmt(loc.toVector().subtract(center.toVector())) + " yaw " + loc.getYaw() + " pitch " + loc.getPitch()
                    + " box " + box + (collision ? " (collision)" : " (model)") + " [" + built + "] -> "
                    + (moved == null ? (use == Use.GAME ? "removed, built entity valid now " + entity.isValid() : "not moved")
                    : moved == entity ? "taken over" : "copied as " + moved.getUniqueId() + " valid " + moved.isValid()));
        }
        PayloadCart cart = new PayloadCart(world, center.toVector(), originYaw, parts, builtParts, settings, use, clients);
        if (debug) Messages.debug(DEBUG, use + " payload found around " + fmt(center.toVector()) + " facing " + originYaw + ": "
                + parts.size() + " parts, " + parts.stream().filter(Part::collision).count() + " collision, collision boxes " + cart.getCollisionBoxes() + ", loaded chunks after "
                + world.getLoadedChunks().length);
        return cart;
    }

    /**
     * Logs (debug only) every entity with the part tag that's in the world but out of the search
     * radius - a part built too far out is left behind as a real entity.
     */
    private static void debugTaggedOutside(World world, Location center, double radius, String tag, Collection<Entity> found) {
        List<String> outside = new ArrayList<>();
        for (Entity entity : world.getEntities()) {
            if (!entity.getScoreboardTags().contains(tag) || found.contains(entity)) continue;
            outside.add(entity.getType() + "@" + fmt(entity.getLocation().toVector()) + " (" + String.format("%.2f",
                    entity.getLocation().distance(center)) + " away)");
        }
        Messages.debug(DEBUG, "tagged entities in loaded chunks: " + found.size() + " within the radius, " + outside.size()
                + " outside it" + (outside.isEmpty() ? "" : ": " + outside) + " (search radius " + radius + ")");
    }


    private static Entity takeOver(Entity entity) {
        freeze(entity);
        entity.getPersistentDataContainer().set(Keys.PAYLOAD_PART, PersistentDataType.BYTE, (byte) 1);
        return entity;
    }

    private static Entity copy(Entity built, String tag) {
        Entity copy = built.copy(built.getLocation());
        PayloadGuide.mark(copy);
        copy.removeScoreboardTag(tag);
        return copy;
    }

    /**
     * A game has nothing standing in for a collision part: a happy ghast turns solid for the
     * server as soon as someone stands on one, and the server then refuses the movement of
     * everyone touching it. Players get the {@link PayloadShell}, and projectiles are stopped
     * by {@link PayloadProjectiles}.
     */
    private static Entity removeBuilt(Entity built) {
        built.remove();
        return null;
    }

    /**
     * Loads every chunk the parts can be in first - a game's world copy may not have loaded them
     * yet, and a part left behind stays a real happy ghast players get stuck on.
     */
    private static void loadChunksAround(World world, Location center, double radius) {
        int minX = (int) Math.floor(center.getX() - radius) >> 4;
        int maxX = (int) Math.floor(center.getX() + radius) >> 4;
        int minZ = (int) Math.floor(center.getZ() - radius) >> 4;
        int maxZ = (int) Math.floor(center.getZ() + radius) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                world.getChunkAt(x, z).getEntities();
            }
        }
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

    /**
     * @return the model's entities - every part that isn't collision, as moved with the payload
     */
    public List<Entity> getModelParts() {
        return parts.stream().filter(part -> !part.collision()).map(Part::entity).filter(Objects::nonNull).toList();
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
     * a new round's start. Nobody rides along.
     */
    public void place(Vector position, float yaw) {
        Vector from = this.position.clone();
        this.position = position.clone();
        this.yaw = yaw;
        turnLayout = null;
        turnPosition = null;
        apply();
        settle();
        lastHitboxes = List.of();
        lastLayout = null;
        Messages.debug(DEBUG, use + " payload placed at " + fmt(position) + " yaw " + yaw + " (from " + fmt(from) + "), hitboxes "
                + getHitboxes());
    }

    /**
     * Whether this tick's movement is logged: under debug, every {@code debug-movement-interval-ticks}.
     */
    private boolean isDebugTick() {
        return debugTicks % settings.debugInterval() == 0 && Messages.isDebugEnabled(DEBUG);
    }

    /**
     * Moves the payload to {@code position} and turns it towards {@code targetYaw} by at most
     * {@code maxTurnDegrees}, so a new direction is reached over a few ticks rather than snapped to.
     * {@link #collide} then takes the players on it and against it along.
     */
    public void moveTo(Vector position, float targetYaw, double maxTurnDegrees) {
        float difference = wrap(targetYaw - yaw);
        float turn = (float) Math.max(-maxTurnDegrees, Math.min(maxTurnDegrees, difference));
        if (position.equals(this.position) && turn == 0) return;
        if (turn != 0 && turnLayout == null) {
            turnLayout = layoutAt(yaw);
            turnPosition = this.position.clone();
            Messages.debug(DEBUG, use + " payload turning from yaw " + yaw + " to " + targetYaw + " - whoever is on top keeps the shape it has now");
        }

        Vector step = position.clone().subtract(this.position);
        this.position = position.clone();
        this.yaw = Math.abs(difference) <= maxTurnDegrees ? wrap(targetYaw) : wrap(yaw + turn);
        if (isFacing(targetYaw) && turnLayout != null) {
            Messages.debug(DEBUG, use + " payload done turning, facing " + yaw + " - whoever is on top gets the turned shape");
            turnLayout = null;
            turnPosition = null;
        }
        apply();
        if (isDebugTick()) Messages.debug(DEBUG, use + " payload moved to " + fmt(position) + " by " + fmt(step) + " ("
                + String.format("%.4f", step.length()) + " blocks), yaw " + yaw + " target " + targetYaw + " turned " + turn
                + " of max " + String.format("%.2f", maxTurnDegrees));
    }

    /**
     * Whether the payload already faces {@code yaw} - it only moves along its route once it does,
     * so a turn happens in place.
     */
    public boolean isFacing(float yaw) {
        return wrap(yaw - this.yaw) == 0;
    }

    /**
     * Takes the payload's solid shape away from everyone's client, and ends a preview: the copies
     * go and the built parts show again.
     */
    public void close() {
        Messages.debug(DEBUG, use + " payload closed at " + fmt(position) + " yaw " + yaw + ", shell " + (shell != null ? "removed" : "none")
                + (use == Use.PREVIEW ? ", " + parts.stream().map(Part::entity).filter(Objects::nonNull).count() + " copies removed, "
                + builtParts.size() + " built parts shown again" : ""));
        if (shell != null) shell.remove();
        shell = null;
        if (use != Use.PREVIEW) return;

        parts.stream().map(Part::entity).filter(Objects::nonNull).forEach(Entity::remove);
        for (Player player : Bukkit.getOnlinePlayers()) {
            builtParts.forEach(entity -> player.showEntity(CashClashPlugin.getInstance(), entity));
        }
    }

    private void apply() {
        float turn = yaw - originYaw;
        for (Part part : parts) {
            Entity entity = part.entity();
            if (entity == null) continue;
            if (!entity.isValid()) {
                if (reportedGone.add(entity)) Messages.debug(DEBUG, use + " model part " + entity.getType() + " " + entity.getUniqueId()
                        + " is gone (dead " + entity.isDead() + ", chunk loaded " + entity.getLocation().isChunkLoaded()
                        + ") - it no longer moves with the payload");
                continue;
            }
            Vector at = position.clone().add(rotate(part.offset(), turn));
            boolean moved = entity.teleport(new Location(world, at.getX(), at.getY(), at.getZ(), wrap(yaw + part.yawOffset()), part.pitch()),
                    TeleportFlag.EntityState.RETAIN_PASSENGERS);
            if (!moved) Messages.debug(DEBUG, use + " model part " + entity.getType() + " " + entity.getUniqueId() + " refused its teleport to "
                    + fmt(at) + ", still at " + fmt(entity.getLocation().toVector()));
        }
        if (use == Use.GAME && settings.clearBlocks()) clearBlocksInside();
    }

    private void settle() {
        lastPosition = position.clone();
        lastTurn = yaw - originYaw;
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
                        if (block.getType().isAir()) continue;
                        Messages.debug(DEBUG, "payload at " + fmt(position) + " cleared " + block.getType() + " at " + x + "," + y + "," + z);
                        PayloadClearBlockEvent event = clearEvent(block);
                        Bukkit.getPluginManager().callEvent(event);
                        block.setType(Material.AIR, false);
                        if (event.getBreakSound() != null) {
                            world.playSound(block.getLocation().add(0.5, 0.5, 0.5), event.getBreakSound(), SoundCategory.BLOCKS,
                                    event.getVolume(), event.getPitch());
                        }
                    }
                }
            }
        }
    }

    /**
     * A cleared block breaks with its own sound, as a player breaking it would hear. A fluid has
     * none of its own: a source sounds like it's scooped up, and the rest of it is silent.
     */
    private static PayloadClearBlockEvent clearEvent(Block block) {
        if (block.getBlockData() instanceof Levelled fluid && (block.getType() == Material.WATER || block.getType() == Material.LAVA)) {
            Sound scoop = fluid.getLevel() != 0 ? null : block.getType() == Material.LAVA ? Sound.ITEM_BUCKET_FILL_LAVA : Sound.ITEM_BUCKET_FILL;
            return new PayloadClearBlockEvent(block, scoop, 1.0f, 1.0f);
        }
        SoundGroup group = block.getBlockData().getSoundGroup();
        return new PayloadClearBlockEvent(block, group.getBreakSound(), (group.getVolume() + 1) / 2, group.getPitch() * 0.8f);
    }

    /**
     * @return the collision parts' boxes where the payload is now
     */
    public List<BoundingBox> getCollisionBoxes() {
        return collisionBoxesAt(position, yaw);
    }

    /**
     * Each collision part's own box turned with the payload, as the smallest upright box around
     * it, at where the part's offset turned by the payload's turn puts it - what blocks are
     * cleared out of.
     */
    private List<BoundingBox> collisionBoxesAt(Vector position, float yaw) {
        float turn = yaw - originYaw;
        List<BoundingBox> boxes = new ArrayList<>();
        for (Part part : parts) {
            if (!part.collision()) continue;
            Vector at = position.clone().add(rotate(part.offset(), turn));
            BoundingBox box = part.box();
            BoundingBox turned = BoundingBox.of(rotate(box.getMin(), turn), rotate(box.getMin(), turn));
            turned.union(rotate(new Vector(box.getMaxX(), box.getMaxY(), box.getMinZ()), turn));
            turned.union(rotate(new Vector(box.getMinX(), box.getMaxY(), box.getMaxZ()), turn));
            turned.union(rotate(box.getMax(), turn));
            boxes.add(turned.shift(at));
        }
        return boxes;
    }

    /**
     * @return what players bump into: the collision parts {@code hitbox-margin} wider on every
     * side, turned as one shape and filled with boxes
     */
    public List<BoundingBox> getHitboxes() {
        return getHitboxesAt(position, yaw);
    }

    /**
     * @return the {@link #getHitboxes hitboxes} the payload would have somewhere else
     */
    public List<BoundingBox> getHitboxesAt(Vector position, float yaw) {
        return layoutAt(yaw).boxes().stream().map(box -> box.clone().shift(position)).toList();
    }

    private PayloadShape.Layout layoutAt(float yaw) {
        return shape.at(wrap(yaw - originYaw));
    }

    /**
     * Whether a player counts as on the payload: touching or standing on a collision part, or
     * within {@code range} blocks of one. A payload with no collision parts uses
     * {@code fallbackRadius} around its position instead.
     */
    public boolean isOn(Player player, double range, double fallbackRadius) {
        if (!isActive(player)) return false;

        List<BoundingBox> hitboxes = getHitboxes();
        if (hitboxes.isEmpty()) return player.getLocation().toVector().distance(position) <= fallbackRadius;

        BoundingBox playerBox = player.getBoundingBox();
        for (BoundingBox hitbox : hitboxes) {
            if (hitbox.clone().expand(range).overlaps(playerBox)) return true;
        }
        return false;
    }

    /**
     * Keeps the payload solid for everyone around it and takes them along with whatever it has
     * moved since the last time, run every tick. The collision itself is each client's own
     * ({@link PayloadShell}); all that's left to do here is what a client can't work out alone:
     * carrying whoever stands on top, and pushing along whoever it's moving into.
     */
    public void collide(Collection<Player> players) {
        debugTicks++;
        PayloadShape.Layout layout = layoutAt(yaw);
        List<BoundingBox> hitboxes = getHitboxes();
        boolean reshaped = lastLayout != null && layout != lastLayout;
        if (reshaped) Messages.debug(DEBUG, use + " shape turned: " + lastHitboxes.size() + " -> " + hitboxes.size()
                + " hitboxes, " + layout.cubes().size() + " cubes, players overlapping it are moved out");
        List<BoundingBox> before = layout == lastLayout ? lastHitboxes : hitboxes;
        if (shell == null && !hitboxes.isEmpty()) {
            shell = new PayloadShell(world, settings.hideCollision(), clients);
            Messages.debug(DEBUG, use + " shell made for " + hitboxes.size() + " hitboxes: " + hitboxes);
        }
        if (shell == null) {
            if (isDebugTick()) Messages.debug(DEBUG, use + " no shell - the payload has no collision parts, nobody is carried or pushed");
            return;
        }

        boolean debug = isDebugTick();
        if (debug) Messages.debug(DEBUG, use + " tick: payload at " + fmt(position) + " yaw " + yaw + ", moved "
                + fmt(position.clone().subtract(lastPosition)) + " turned " + wrap(yaw - originYaw - lastTurn) + " since last tick, "
                + players.size() + " player(s) given");
        List<BoundingBox> turnHitboxes = turnLayout == null ? null
                : turnLayout.boxes().stream().map(box -> box.clone().shift(turnPosition)).toList();
        Set<UUID> present = new HashSet<>();
        for (Player player : players) {
            if (!player.getWorld().equals(world)) {
                if (debug) Messages.debug(DEBUG, "  " + player.getName() + " skipped: in world " + player.getWorld().getName());
                continue;
            }
            present.add(player.getUniqueId());
            builtParts.forEach(entity -> player.hideEntity(CashClashPlugin.getInstance(), entity));
            boolean active = isActive(player);
            if (active && turnHitboxes != null && isAbove(predictedBox(player), turnHitboxes)) {
                shell.update(player, takeAlong(player, turnHitboxes, turnHitboxes, false, true), turnPosition, turnLayout.cubes());
            } else if (active) {
                shell.update(player, takeAlong(player, before, hitboxes, reshaped, false), position, layout.cubes());
            } else {
                if (debug) Messages.debug(DEBUG, "  " + player.getName() + " not collided: gamemode " + player.getGameMode()
                        + ", dead " + player.isDead());
                shell.hideFrom(player);
            }
            lastFeet.put(player.getUniqueId(), player.getLocation().toVector());
        }
        rideStates.keySet().retainAll(present);
        carrySpeeds.keySet().retainAll(present);
        recentCarries.keySet().retainAll(present);
        lastFeet.keySet().retainAll(present);
        ticksInside.keySet().retainAll(present);
        lastHitboxes = hitboxes;
        lastLayout = layout;
        settle();
    }

    /**
     * Where a player's client has them: where the server last saw them, plus what it has moved
     * them by since that the server hasn't heard about yet.
     */
    private BoundingBox predictedBox(Player player) {
        return player.getBoundingBox().shift(clients.getPendingShift(player)).shift(pendingCarry(player));
    }

    /**
     * @param still whether the player is on top of a turning payload, keeping the shape it had
     *              when the turn began - nothing carries them then
     * @return how far to shift the player as the payload moves, or null for not at all
     */
    private Vector takeAlong(Player player, List<BoundingBox> before, List<BoundingBox> hitboxes, boolean reshaped, boolean still) {
        BoundingBox seenBox = player.getBoundingBox().shift(clients.getPendingShift(player));
        BoundingBox playerBox = seenBox.clone().shift(pendingCarry(player));
        boolean inWall = isInWall(playerBox, hitboxes);
        boolean standing = !inWall && isStandingOn(playerBox, hitboxes);
        boolean riding = standing || !inWall && isJumpingOn(player, playerBox, hitboxes);
        if (riding || isAbove(playerBox, hitboxes)) clients.resetFloating(player);

        Vector shift = null;
        Vector along = pushedAlong(player, playerBox, seenBox, before, hitboxes);
        if (along == null && riding) {
            along = still ? new Vector() : carriedBy(playerBox);
            if (standing && along.getY() > 0) shift = new Vector(0, along.getY(), 0);
        } else if (along != null && isWalkingAgainst(player, along)) {
            shift = along;
            along = null;
        } else if (along != null && isTouching(playerBox, hitboxes)) {
            shift = along.clone().normalize().multiply(CLEARANCE);
        }
        if (along == null) {
            Vector out = wayOutOfWall(player, shift != null ? playerBox.clone().shift(shift) : playerBox, hitboxes);
            if (out != null) {
                Messages.debug(DEBUG, player.getName() + " was inside the payload's side" + (reshaped ? " as it turned" : "")
                        + ", moved out by " + fmt(out));
                shift = shift != null ? shift.add(out) : out;
            }
        }

        if (along != null) {
            carry(player, along, standing || player.isOnGround());
        } else {
            carrySpeeds.remove(player.getUniqueId());
        }
        rememberCarry(player, along);
        logRideState(player, playerBox, hitboxes, standing, riding, along, shift);

        Vector out = wayOutOfLag(player, shift != null ? playerBox.clone().shift(shift) : playerBox, hitboxes);
        if (out != null) Messages.debug(DEBUG, player.getName() + " was inside the payload, shifted out by " + fmt(out));
        if (isDebugTick()) logMovement(player, playerBox, hitboxes, standing, riding, along, shift, out);
        if (out == null) return shift;
        return shift != null ? shift.add(out) : out;
    }

    /**
     * Logs (debug only, every {@code debug-movement-interval-ticks}) one player's movement next to
     * the payload: where they are, what they press, how close they are to each side and the top,
     * and what the payload does to them this tick.
     */
    private void logMovement(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes, boolean standing, boolean riding,
                             Vector along, Vector shift, Vector out) {
        Vector feet = new Vector(playerBox.getCenterX(), playerBox.getMinY(), playerBox.getCenterZ());
        Vector last = lastFeet.get(player.getUniqueId());
        Input input = player.getCurrentInput();
        String keys = (input.isForward() ? "W" : "") + (input.isLeft() ? "A" : "") + (input.isBackward() ? "S" : "")
                + (input.isRight() ? "D" : "") + (input.isJump() ? "+jump" : "") + (input.isSneak() ? "+sneak" : "")
                + (input.isSprint() ? "+sprint" : "");
        BoundingBox nearest = hitboxes.stream().min(Comparator.comparingDouble(hitbox -> gap(playerBox, hitbox))).orElse(null);
        Messages.debug(DEBUG, "  " + player.getName() + " feet " + fmt(feet) + " (server " + fmt(player.getLocation().toVector())
                + ") moved " + (last != null ? fmt(player.getLocation().toVector().subtract(last)) : "?") + " vel "
                + fmt(player.getVelocity()) + " yaw " + String.format("%.1f", player.getYaw()) + " keys [" + keys + "] onGround "
                + player.isOnGround() + " flying " + player.isFlying() + " ping " + player.getPing() + "ms"
                + " | standing " + standing + " riding " + riding + " above " + isAbove(playerBox, hitboxes)
                + " touching " + isTouching(playerBox, hitboxes) + " ticks inside " + ticksInside.getOrDefault(player.getUniqueId(), 0)
                + (nearest == null ? "" : " | nearest hitbox " + nearest + " gap " + String.format("%.3f", gap(playerBox, nearest))
                + " feet-top " + String.format("%.3f", playerBox.getMinY() - nearest.getMaxY()))
                + " | push " + fmt(along) + " shift " + fmt(shift) + " out " + fmt(out) + " carry left "
                + fmt(carrySpeeds.get(player.getUniqueId())) + " pending shift " + fmt(clients.getPendingShift(player))
                + " pending carry " + fmt(pendingCarry(player)));
    }

    /**
     * How far apart two boxes are, 0 when they touch or overlap.
     */
    private static double gap(BoundingBox a, BoundingBox b) {
        double x = Math.max(0, Math.max(b.getMinX() - a.getMaxX(), a.getMinX() - b.getMaxX()));
        double y = Math.max(0, Math.max(b.getMinY() - a.getMaxY(), a.getMinY() - b.getMaxY()));
        double z = Math.max(0, Math.max(b.getMinZ() - a.getMaxZ(), a.getMinZ() - b.getMaxZ()));
        return Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * Logs (debug only) whenever a player's relation to the payload changes: standing on it,
     * jumping over it, being pushed by a side, or nothing - with how far their feet are from the
     * nearest top they're over.
     */
    private void logRideState(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes, boolean standing,
                              boolean riding, Vector along, Vector shift) {
        String state = standing ? "standing on" : riding ? "jumping over" : along != null ? "pushed by" : shift != null ? "shifted by" : "off";
        if (state.equals(rideStates.put(player.getUniqueId(), state))) return;

        double feet = playerBox.getMinY();
        String nearestTop = hitboxes.stream().filter(hitbox -> isOver(playerBox, hitbox))
                .map(hitbox -> String.format("%.3f (gap %.3f)", hitbox.getMaxY(), feet - hitbox.getMaxY()))
                .findFirst().orElse("not over any hitbox");
        Messages.debug(DEBUG, player.getName() + " is now " + state + " the payload: feet " + fmt(new Vector(playerBox.getCenterX(), feet,
                playerBox.getCenterZ())) + ", top " + nearestTop + ", tolerance " + settings.riderTolerance()
                + ", server pos " + fmt(player.getLocation().toVector()) + ", onGround " + player.isOnGround()
                + ", ping " + player.getPing() + "ms, pending shift " + fmt(clients.getPendingShift(player))
                + ", pending carry " + fmt(pendingCarry(player)) + ", payload at " + fmt(position) + " yaw " + yaw);
    }

    private static String fmt(Vector vector) {
        if (vector == null) return "-";
        return String.format("%.3f,%.3f,%.3f", vector.getX(), vector.getY(), vector.getZ());
    }

    private static boolean isOver(BoundingBox playerBox, BoundingBox hitbox) {
        return playerBox.getMaxX() > hitbox.getMinX() && playerBox.getMinX() < hitbox.getMaxX()
                && playerBox.getMaxZ() > hitbox.getMinZ() && playerBox.getMinZ() < hitbox.getMaxZ();
    }

    private boolean isStandingOn(BoundingBox playerBox, List<BoundingBox> hitboxes) {
        return hitboxes.stream().anyMatch(hitbox -> isOver(playerBox, hitbox)
                && Math.abs(playerBox.getMinY() - hitbox.getMaxY()) <= settings.riderTolerance());
    }

    /**
     * Whether a player is anywhere over the payload's top, up to a jump above it - the server has
     * nothing solid there, so it would take them for flying.
     */
    private boolean isAbove(BoundingBox playerBox, List<BoundingBox> hitboxes) {
        return hitboxes.stream().anyMatch(hitbox -> isOver(playerBox, hitbox)
                && playerBox.getMinY() >= hitbox.getMaxY() - settings.riderTolerance()
                && playerBox.getMinY() < hitbox.getMaxY() + RIDE_HEIGHT);
    }

    /**
     * Whether someone the payload was carrying is in a jump over it - they keep moving with it, as
     * they would on anything else that moves.
     */
    private boolean isJumpingOn(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes) {
        if (!carrySpeeds.containsKey(player.getUniqueId())) return false;
        return hitboxes.stream().anyMatch(hitbox -> isOver(playerBox, hitbox)
                && playerBox.getMinY() > hitbox.getMaxY() && playerBox.getMinY() < hitbox.getMaxY() + RIDE_HEIGHT);
    }

    /**
     * How far the payload's last move takes whoever stands where this player does, its turn included.
     */
    private Vector carriedBy(BoundingBox playerBox) {
        Vector feet = new Vector(playerBox.getCenterX(), playerBox.getMinY(), playerBox.getCenterZ());
        Vector local = rotate(feet.clone().subtract(lastPosition), -lastTurn);
        return position.clone().add(rotate(local, yaw - originYaw)).subtract(feet);
    }

    /**
     * How far a carried player has already been moved that the server hasn't heard about yet.
     */
    private Vector pendingCarry(Player player) {
        Vector pending = new Vector();
        Deque<Vector> recent = recentCarries.get(player.getUniqueId());
        if (recent != null) recent.stream().limit(ticksBehind(player)).forEach(pending::add);
        return pending;
    }

    private void rememberCarry(Player player, Vector by) {
        Deque<Vector> recent = recentCarries.computeIfAbsent(player.getUniqueId(), k -> new ArrayDeque<>());
        recent.addFirst(by != null ? new Vector(by.getX(), 0, by.getZ()) : new Vector());
        while (recent.size() > MOST_TICKS_BEHIND) recent.removeLast();
    }

    private static int ticksBehind(Player player) {
        return (int) Math.round(player.getPing() / MILLIS_PER_TICK);
    }

    private static boolean isTouching(BoundingBox playerBox, List<BoundingBox> hitboxes) {
        BoundingBox reach = playerBox.clone().expand(TOUCHING, 0, TOUCHING);
        return hitboxes.stream().anyMatch(reach::overlaps);
    }

    private static boolean isWalkingAgainst(Player player, Vector push) {
        Input input = player.getCurrentInput();
        int forward = (input.isForward() ? 1 : 0) - (input.isBackward() ? 1 : 0);
        int left = (input.isLeft() ? 1 : 0) - (input.isRight() ? 1 : 0);
        double yaw = Math.toRadians(player.getYaw());
        double x = -Math.sin(yaw) * forward + Math.cos(yaw) * left;
        double z = Math.cos(yaw) * forward + Math.sin(yaw) * left;
        return x * push.getX() + z * push.getZ() < 0;
    }

    /**
     * Gives a player the speed that moves them {@code by} this tick. Their client slows them down by
     * friction every tick, so what's still left of the last push counts towards this one.
     */
    private void carry(Player player, Vector by, boolean onGround) {
        Vector left = carrySpeeds.getOrDefault(player.getUniqueId(), new Vector());
        Vector push = new Vector(by.getX() - left.getX(), 0, by.getZ() - left.getZ());
        if (push.length() > SMALLEST_PUSH) clients.push(player, push);

        double friction = onGround ? GROUND_FRICTION : AIR_FRICTION;
        carrySpeeds.put(player.getUniqueId(), new Vector(by.getX() * friction, 0, by.getZ() * friction));
    }

    /**
     * How far the sides moving towards a player push them along: exactly as far as those sides
     * moved, so there's nothing to bounce off. Someone counts as ahead of a side where the server
     * last saw them ({@code seenBox}) or where their client already is ({@code playerBox}) - the
     * push itself moves the latter away a tick early, and going by it alone pushed every other tick.
     */
    private Vector pushedAlong(Player player, BoundingBox playerBox, BoundingBox seenBox, List<BoundingBox> before,
                               List<BoundingBox> hitboxes) {
        double pushX = 0;
        double pushZ = 0;
        for (int i = 0; i < hitboxes.size(); i++) {
            BoundingBox from = before.get(i);
            BoundingBox to = hitboxes.get(i);
            if (playerBox.getMinY() >= to.getMaxY() - OVERLAP_EPSILON || playerBox.getMaxY() <= to.getMinY()) continue;
            Vector moved = to.getCenter().subtract(from.getCenter());

            boolean inLineX = playerBox.getMaxZ() > to.getMinZ() + TOUCHING && playerBox.getMinZ() < to.getMaxZ() - TOUCHING;
            if (inLineX && isOuterFace(before, i, playerBox, true, moved.getX())
                    && (isAheadX(from, playerBox, moved, player) || isAheadX(from, seenBox, moved, player))) {
                pushX = Math.abs(moved.getX()) > Math.abs(pushX) ? moved.getX() : pushX;
            }
            boolean inLineZ = playerBox.getMaxX() > to.getMinX() + TOUCHING && playerBox.getMinX() < to.getMaxX() - TOUCHING;
            if (inLineZ && isOuterFace(before, i, playerBox, false, moved.getZ())
                    && (isAheadZ(from, playerBox, moved, player) || isAheadZ(from, seenBox, moved, player))) {
                pushZ = Math.abs(moved.getZ()) > Math.abs(pushZ) ? moved.getZ() : pushZ;
            }
        }
        if (pushX == 0 && pushZ == 0) return null;

        Vector push = new Vector(pushX, 0, pushZ);
        if (isClear(player, playerBox.clone().shift(push))) return push;
        Messages.debug(DEBUG, player.getName() + " would be pushed by " + fmt(push) + " but a block is in the way - left where they are");
        return null;
    }

    private boolean isAheadX(BoundingBox from, BoundingBox box, Vector moved, Player player) {
        return isAhead(moved.getX(), box.getMinX() - from.getMaxX(), from.getMinX() - box.getMaxX(), reach(player, 1, 0, moved.getX()));
    }

    private boolean isAheadZ(BoundingBox from, BoundingBox box, Vector moved, Player player) {
        return isAhead(moved.getZ(), box.getMinZ() - from.getMaxZ(), from.getMinZ() - box.getMaxZ(), reach(player, 0, 1, moved.getZ()));
    }

    /**
     * Whether the side of hitbox {@code i} that's moving ({@code moved} along X or Z) is the
     * payload's outside where the player is, not a face buried in a neighbouring hitbox -
     * overlapping parts have those all through the payload, and one near a player standing
     * against the payload's side dragged them along with it.
     */
    private static boolean isOuterFace(List<BoundingBox> boxes, int i, BoundingBox playerBox, boolean alongX, double moved) {
        if (moved == 0) return false;
        BoundingBox box = boxes.get(i);
        double y = clamp(playerBox.getCenterY(), box.getMinY() + OVERLAP_EPSILON, box.getMaxY() - OVERLAP_EPSILON);
        double x;
        double z;
        if (alongX) {
            x = moved > 0 ? box.getMaxX() + OVERLAP_EPSILON : box.getMinX() - OVERLAP_EPSILON;
            z = clamp(playerBox.getCenterZ(), box.getMinZ() + OVERLAP_EPSILON, box.getMaxZ() - OVERLAP_EPSILON);
        } else {
            x = clamp(playerBox.getCenterX(), box.getMinX() + OVERLAP_EPSILON, box.getMaxX() - OVERLAP_EPSILON);
            z = moved > 0 ? box.getMaxZ() + OVERLAP_EPSILON : box.getMinZ() - OVERLAP_EPSILON;
        }
        for (int j = 0; j < boxes.size(); j++) {
            if (j != i && boxes.get(j).contains(x, y, z)) return false;
        }
        return true;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean isAhead(double moved, double gapUp, double gapDown, double reach) {
        if (moved == 0) return false;
        double gap = moved > 0 ? gapUp : gapDown;
        return gap > -SIDE_SLACK && gap < reach;
    }

    /**
     * How far off a side can be from a player and still be about to touch them: the server sees
     * them a moment late, so it's further for someone running at it.
     */
    private double reach(Player player, int x, int z, double moved) {
        Vector last = lastFeet.get(player.getUniqueId());
        if (last == null) return settings.pushAhead();
        Vector speed = player.getLocation().toVector().subtract(last);
        double closing = -(speed.getX() * x + speed.getZ() * z) * Math.signum(moved);
        return settings.pushAhead() + Math.max(0, closing) * (ticksBehind(player) + 2);
    }

    /**
     * The way out for someone who's really inside the payload - their client lagged through its
     * side, or it was put down on top of them. Null for everyone else.
     */
    private Vector wayOutOfLag(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes) {
        List<BoundingBox> around = hitboxes.stream()
                .filter(hitbox -> hitbox.clone().expand(-INSIDE_DEPTH).overlaps(playerBox)).toList();
        if (around.isEmpty()) {
            ticksInside.remove(player.getUniqueId());
            return null;
        }
        int inside = ticksInside.merge(player.getUniqueId(), 1, Integer::sum);
        Messages.debug(DEBUG, player.getName() + " is " + INSIDE_DEPTH + "+ into the payload, tick " + inside + " of " + INSIDE_TICKS
                + ": box " + playerBox + ", in " + around);
        if (inside < INSIDE_TICKS) return null;

        Vector way = wayOut(player, playerBox, hitboxes, true, 0);
        if (way != null) {
            ticksInside.remove(player.getUniqueId());
        } else {
            Messages.debug(DEBUG, player.getName() + " is stuck inside the payload with no clear way out");
        }
        return way;
    }

    /**
     * The way out for a player who's a little way into the payload's side - the turning shape came
     * down on them, or their client got in before the shell's inner wall stopped it. In there the
     * client crawls, climbs the shell's inner ledges, and counts as standing on a lower part
     * inside a taller one's side. Null for everyone else.
     */
    private Vector wayOutOfWall(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes) {
        if (!isInWall(playerBox, hitboxes)) return null;
        return wayOut(player, playerBox, hitboxes, false, settings.riderTolerance());
    }

    /**
     * Whether a player's body is in the payload's side. Feet within {@code rider-height-tolerance}
     * of a top are on it, not in it.
     */
    private boolean isInWall(BoundingBox playerBox, List<BoundingBox> hitboxes) {
        BoundingBox body = raiseFeet(playerBox, settings.riderTolerance());
        return hitboxes.stream().anyMatch(hitbox -> hitbox.clone().expand(-WALL_NOISE, 0, -WALL_NOISE).overlaps(body));
    }

    private static BoundingBox raiseFeet(BoundingBox box, double by) {
        return box.clone().expand(0, -by, 0, 0, 0, 0);
    }

    /**
     * The shortest move that takes a player past one of the payload's sides into the open, or
     * null for none. {@code feetSlack} lets their feet end up that far below a top.
     */
    private Vector wayOut(Player player, BoundingBox playerBox, List<BoundingBox> hitboxes, boolean upward, double feetSlack) {
        List<Vector> ways = new ArrayList<>();
        for (BoundingBox hitbox : hitboxes) {
            ways.add(new Vector(hitbox.getMaxX() - playerBox.getMinX() + OVERLAP_EPSILON, 0, 0));
            ways.add(new Vector(hitbox.getMinX() - playerBox.getMaxX() - OVERLAP_EPSILON, 0, 0));
            ways.add(new Vector(0, 0, hitbox.getMaxZ() - playerBox.getMinZ() + OVERLAP_EPSILON));
            ways.add(new Vector(0, 0, hitbox.getMinZ() - playerBox.getMaxZ() - OVERLAP_EPSILON));
            if (upward) ways.add(new Vector(0, hitbox.getMaxY() - playerBox.getMinY() + OVERLAP_EPSILON, 0));
        }
        ways.sort(Comparator.comparingDouble(Vector::lengthSquared));

        for (Vector way : ways) {
            BoundingBox outside = playerBox.clone().shift(way);
            BoundingBox body = raiseFeet(outside, feetSlack);
            if (hitboxes.stream().noneMatch(body::overlaps) && isClear(player, outside)) return way;
        }
        return null;
    }

    private boolean isActive(Player player) {
        return player.getWorld().equals(world) && player.getGameMode() != GameMode.SPECTATOR && !player.isDead();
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
