package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import me.psikuvit.cashClash.util.Messages;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The payload's solid shape, as every player's own client has it: invisible happy ghasts that only
 * exist there, told to stay still - which makes a client treat them like blocks on every side, at
 * any speed. The server has nothing there, so it never argues with a player standing on the
 * payload or against it.
 */
final class PayloadShell {

    // A happy ghast's scale stops at 1, so none is ever bigger than this - wider boxes take several
    private static final double GHAST_SIZE = 4.0;
    // Where a client has moved further than 64 blocks it puts an entity there at once, instead of
    // sliding it over a few ticks
    private static final double SNAP_HEIGHT = 1000;
    // A second wall this far inside the first: a client walks through the side of an entity that
    // has already got into it, which a lag spike can do
    private static final double INNER_WALL_DEPTH = 0.15;
    private static final byte INVISIBLE = 0x20;
    private static final byte NO_AI = 0x01;
    private static final int SHARED_FLAGS = 0;
    private static final int SILENT = 4;
    private static final int NO_GRAVITY = 5;
    private static final int MOB_FLAGS = 15;
    private static final int DEFAULT_STAYS_STILL = 18;
    private static final String DEBUG = "PAYLOAD";

    // The server's own entity ids count up from 0
    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(-1_000_000);

    private static int staysStillIndex = -1;

    /**
     * @param part    the collision part it stands in for
     * @param offsetX how far its middle is from the part's middle, along X
     * @param offsetZ the same along Z
     * @param drop    how far its top is below the part's top
     */
    private record Cube(int entityId, int part, double edge, double offsetX, double offsetZ, double drop) {}

    private record View(int loadedWorld, int revision) {}

    private final ClientMotionManager clients;
    private final boolean hidden;
    private final int staysStill;
    private final List<Cube> cubes = new ArrayList<>();
    private final Map<UUID, View> views = new HashMap<>();
    private List<BoundingBox> boxes;
    private int revision;

    /**
     * @param boxes  the collision parts' boxes, in the order {@link #moveTo} gets them
     * @param margin how much wider than its part each one is, on every side
     * @param hidden whether the ghasts are invisible
     */
    PayloadShell(World world, List<BoundingBox> boxes, double margin, boolean hidden, ClientMotionManager clients) {
        this.clients = clients;
        this.hidden = hidden;
        this.boxes = boxes;
        this.staysStill = staysStillIndex(world);
        for (int part = 0; part < boxes.size(); part++) {
            int before = cubes.size();
            addCubes(part, boxes.get(part), margin);
            int outer = cubes.size() - before;
            addCubes(part, boxes.get(part), margin - INNER_WALL_DEPTH);
            Messages.debug(DEBUG, "shell part " + part + " box " + boxes.get(part) + ": " + outer
                    + " outer cube(s) + " + (cubes.size() - before - outer) + " inner, edges "
                    + cubes.subList(before, cubes.size()).stream().map(cube -> String.format("%.2f", cube.edge())).distinct().toList());
        }
        Messages.debug(DEBUG, "shell: " + cubes.size() + " client-only happy ghasts (ids " + (cubes.isEmpty() ? "-" : cubes.getLast().entityId()
                + ".." + cubes.getFirst().entityId()) + "), margin " + margin + ", hidden " + hidden + ", stays-still index " + staysStill);
    }

    /**
     * Fills the part's box, {@code margin} wider on every side, with cubes: one if it fits in a
     * single ghast, otherwise a row of overlapping ones along each side whose outer faces are
     * exactly the box's.
     */
    private void addCubes(int part, BoundingBox box, double margin) {
        double widthX = box.getWidthX() + margin * 2;
        double widthZ = box.getWidthZ() + margin * 2;
        double edge = Math.min(GHAST_SIZE, Math.min(widthX, widthZ));
        if (edge <= 0) return;
        List<Double> offsetsX = spread(widthX, edge);
        List<Double> offsetsZ = spread(widthZ, edge);
        for (double drop = 0; drop < box.getHeight(); drop += edge) {
            for (double offsetX : offsetsX) {
                for (double offsetZ : offsetsZ) {
                    cubes.add(new Cube(NEXT_ENTITY_ID.decrementAndGet(), part, edge, offsetX, offsetZ, drop));
                }
            }
        }
    }

    /**
     * Where the middles of the cubes covering {@code width} go, measured from its middle: as few
     * as cover it, evenly overlapping, the first and last flush with its ends.
     */
    private static List<Double> spread(double width, double edge) {
        int count = (int) Math.ceil(width / edge - 1e-9);
        if (count <= 1) return List.of(0.0);
        double step = (width - edge) / (count - 1);
        List<Double> offsets = new ArrayList<>();
        for (int i = 0; i < count; i++) offsets.add(-(width - edge) / 2 + i * step);
        return offsets;
    }

    void moveTo(List<BoundingBox> boxes) {
        if (boxes.equals(this.boxes)) return;
        this.boxes = boxes;
        revision++;
    }

    /**
     * Brings a player's client up to date, and shifts them by {@code shift} (null for not at all)
     * in the same moment, so the payload never moves into someone it's pushing along.
     */
    void update(Player player, Vector shift) {
        List<PacketWrapper<?>> packets = new ArrayList<>();
        if (shift != null) packets.add(clients.shift(player, shift));

        View view = views.get(player.getUniqueId());
        int loadedWorld = clients.getLoadedWorld(player);
        if (view == null || view.loadedWorld() != loadedWorld) {
            cubes.forEach(cube -> addSpawn(packets, cube));
            Messages.debug(DEBUG, "shell spawned for " + player.getName() + " (" + cubes.size() + " ghasts, "
                    + (view == null ? "first time" : "client loaded a new world " + view.loadedWorld() + " -> " + loadedWorld)
                    + ") at boxes " + boxes + ", player at " + player.getLocation().toVector());
        } else if (view.revision() != revision) {
            cubes.forEach(cube -> addMove(packets, cube));
        }
        views.put(player.getUniqueId(), new View(loadedWorld, revision));
        clients.send(player, packets);
    }

    /**
     * Takes the shell away from one player's client. Spectators see invisible entities as
     * see-through ghasts, which hid the cart from dead players - and nothing is solid to them anyway.
     * {@link #update} gives it back.
     */
    void hideFrom(Player player) {
        View view = views.remove(player.getUniqueId());
        if (view == null || clients.getLoadedWorld(player) != view.loadedWorld()) return;
        clients.send(player, List.of(new WrapperPlayServerDestroyEntities(cubes.stream().mapToInt(Cube::entityId).toArray())));
        Messages.debug(DEBUG, "shell hidden from " + player.getName() + " (" + player.getGameMode() + ", dead " + player.isDead() + ")");
    }

    void remove() {
        int[] ids = cubes.stream().mapToInt(Cube::entityId).toArray();
        List<String> sent = new ArrayList<>();
        for (Map.Entry<UUID, View> entry : views.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || clients.getLoadedWorld(player) != entry.getValue().loadedWorld()) continue;
            clients.send(player, List.of(new WrapperPlayServerDestroyEntities(ids)));
            sent.add(player.getName());
        }
        Messages.debug(DEBUG, "shell removed: " + ids.length + " ghasts destroyed for " + sent + " (" + (views.size() - sent.size())
                + " viewer(s) offline or in another world)");
        views.clear();
    }

    private void addSpawn(List<PacketWrapper<?>> packets, Cube cube) {
        packets.add(new WrapperPlayServerSpawnEntity(cube.entityId(), Optional.of(UUID.randomUUID()), EntityTypes.HAPPY_GHAST,
                position(cube), 0f, 0f, 0f, 0, Optional.of(Vector3d.zero())));

        List<EntityData<?>> data = new ArrayList<>();
        if (hidden) data.add(new EntityData<>(SHARED_FLAGS, EntityDataTypes.BYTE, INVISIBLE));
        data.add(new EntityData<>(SILENT, EntityDataTypes.BOOLEAN, true));
        data.add(new EntityData<>(NO_GRAVITY, EntityDataTypes.BOOLEAN, true));
        data.add(new EntityData<>(MOB_FLAGS, EntityDataTypes.BYTE, NO_AI));
        data.add(new EntityData<>(staysStill, EntityDataTypes.BOOLEAN, true));
        packets.add(new WrapperPlayServerEntityMetadata(cube.entityId(), data));
        packets.add(new WrapperPlayServerUpdateAttributes(cube.entityId(), List.of(
                new WrapperPlayServerUpdateAttributes.Property(Attributes.SCALE, cube.edge() / GHAST_SIZE, List.of()))));
    }

    private void addMove(List<PacketWrapper<?>> packets, Cube cube) {
        Vector3d to = position(cube);
        packets.add(sync(cube, new Vector3d(to.getX(), to.getY() + SNAP_HEIGHT, to.getZ())));
        packets.add(sync(cube, to));
    }

    private static PacketWrapper<?> sync(Cube cube, Vector3d to) {
        return new WrapperPlayServerEntityPositionSync(cube.entityId(), new EntityPositionData(to, Vector3d.zero(), 0f, 0f), false);
    }

    private Vector3d position(Cube cube) {
        BoundingBox box = boxes.get(cube.part());
        return new Vector3d(box.getCenterX() + cube.offsetX(), box.getMaxY() - cube.drop() - cube.edge(),
                box.getCenterZ() + cube.offsetZ());
    }

    /**
     * Where a happy ghast's "stays still" flag is in its entity data. It moves between Minecraft
     * versions, so it's read off the server's own happy ghast.
     */
    private static int staysStillIndex(World world) {
        if (staysStillIndex >= 0) return staysStillIndex;
        try {
            HappyGhast ghast = world.createEntity(world.getSpawnLocation(), HappyGhast.class);
            Object handle = ghast.getClass().getMethod("getHandle").invoke(ghast);
            Field field = handle.getClass().getDeclaredField("STAYS_STILL");
            field.setAccessible(true);
            Object accessor = field.get(null);
            staysStillIndex = (int) accessor.getClass().getMethod("id").invoke(accessor);
        } catch (ReflectiveOperationException | RuntimeException e) {
            staysStillIndex = DEFAULT_STAYS_STILL;
            Messages.debug("GAME", "Couldn't look up the happy ghast's stays-still flag, using " + staysStillIndex + ": " + e);
        }
        return staysStillIndex;
    }
}
