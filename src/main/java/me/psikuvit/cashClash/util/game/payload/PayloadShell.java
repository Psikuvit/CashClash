package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.game.payload.PayloadShape.Cube;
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
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * The payload's solid shape, as every player's own client has it: invisible happy ghasts that only
 * exist there, told to stay still - which makes a client treat them like blocks on every side, at
 * any speed. The server has nothing there, so it never argues with a player standing on the
 * payload or against it. The cubes are a {@link PayloadShape} layout's: moving straight slides
 * them all along, and a turn that changes the layout moves, resizes, adds or removes them.
 */
final class PayloadShell {

    // A happy ghast's scale stops at 1, so none is ever bigger than this - wider boxes take several
    static final double GHAST_SIZE = 4.0;
    // Where a client has moved further than 64 blocks it puts an entity there at once, instead of
    // sliding it over a few ticks
    private static final double SNAP_HEIGHT = 1000;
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
     * What one player's client has: the cubes it was sent, and where.
     */
    private record View(int loadedWorld, List<Cube> cubes, Vector position) {}

    private final ClientMotionManager clients;
    private final boolean hidden;
    private final int staysStill;
    private final List<Integer> entityIds = new ArrayList<>();
    private final Map<UUID, View> views = new HashMap<>();
    private List<Cube> cubes = List.of();
    private Vector position = new Vector();

    /**
     * @param hidden whether the ghasts are invisible
     */
    PayloadShell(World world, boolean hidden, ClientMotionManager clients) {
        this.clients = clients;
        this.hidden = hidden;
        this.staysStill = staysStillIndex(world);
        Messages.debug(DEBUG, "shell made, hidden " + hidden + ", stays-still index " + staysStill);
    }

    /**
     * @param cubes the layout's cubes, measured from {@code position}
     */
    void moveTo(Vector position, List<Cube> cubes) {
        if (cubes != this.cubes) {
            while (entityIds.size() < cubes.size()) entityIds.add(NEXT_ENTITY_ID.decrementAndGet());
            Messages.debug(DEBUG, "shell layout " + this.cubes.size() + " -> " + cubes.size() + " cubes, edges "
                    + cubes.stream().map(cube -> String.format("%.2f", cube.edge())).distinct().toList());
        }
        this.cubes = cubes;
        this.position = position.clone();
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
            for (int i = 0; i < cubes.size(); i++) addSpawn(packets, i);
            Messages.debug(DEBUG, "shell spawned for " + player.getName() + " (" + cubes.size() + " ghasts, "
                    + (view == null ? "first time" : "client loaded a new world " + view.loadedWorld() + " -> " + loadedWorld)
                    + ") at " + position + ", player at " + player.getLocation().toVector());
        } else if (view.cubes() != cubes) {
            List<Cube> had = view.cubes();
            for (int i = 0; i < cubes.size(); i++) {
                if (i >= had.size()) {
                    addSpawn(packets, i);
                    continue;
                }
                if (had.get(i).edge() != cubes.get(i).edge()) packets.add(scale(i));
                addMove(packets, i);
            }
            if (had.size() > cubes.size()) packets.add(destroy(cubes.size(), had.size()));
        } else if (!view.position().equals(position)) {
            for (int i = 0; i < cubes.size(); i++) addMove(packets, i);
        }
        views.put(player.getUniqueId(), new View(loadedWorld, cubes, position));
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
        clients.send(player, List.of(destroy(0, view.cubes().size())));
        Messages.debug(DEBUG, "shell hidden from " + player.getName() + " (" + player.getGameMode() + ", dead " + player.isDead() + ")");
    }

    void remove() {
        List<String> sent = new ArrayList<>();
        for (Map.Entry<UUID, View> entry : views.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || clients.getLoadedWorld(player) != entry.getValue().loadedWorld()) continue;
            clients.send(player, List.of(destroy(0, entry.getValue().cubes().size())));
            sent.add(player.getName());
        }
        Messages.debug(DEBUG, "shell removed: ghasts destroyed for " + sent + " (" + (views.size() - sent.size())
                + " viewer(s) offline or in another world)");
        views.clear();
    }

    private PacketWrapper<?> destroy(int from, int to) {
        return new WrapperPlayServerDestroyEntities(IntStream.range(from, to).map(entityIds::get).toArray());
    }

    private void addSpawn(List<PacketWrapper<?>> packets, int i) {
        int entityId = entityIds.get(i);
        packets.add(new WrapperPlayServerSpawnEntity(entityId, Optional.of(UUID.randomUUID()), EntityTypes.HAPPY_GHAST,
                position(i), 0f, 0f, 0f, 0, Optional.of(Vector3d.zero())));

        List<EntityData<?>> data = new ArrayList<>();
        if (hidden) data.add(new EntityData<>(SHARED_FLAGS, EntityDataTypes.BYTE, INVISIBLE));
        data.add(new EntityData<>(SILENT, EntityDataTypes.BOOLEAN, true));
        data.add(new EntityData<>(NO_GRAVITY, EntityDataTypes.BOOLEAN, true));
        data.add(new EntityData<>(MOB_FLAGS, EntityDataTypes.BYTE, NO_AI));
        data.add(new EntityData<>(staysStill, EntityDataTypes.BOOLEAN, true));
        packets.add(new WrapperPlayServerEntityMetadata(entityId, data));
        packets.add(scale(i));
    }

    private PacketWrapper<?> scale(int i) {
        return new WrapperPlayServerUpdateAttributes(entityIds.get(i), List.of(
                new WrapperPlayServerUpdateAttributes.Property(Attributes.SCALE, cubes.get(i).edge() / GHAST_SIZE, List.of())));
    }

    private void addMove(List<PacketWrapper<?>> packets, int i) {
        Vector3d to = position(i);
        packets.add(sync(entityIds.get(i), new Vector3d(to.getX(), to.getY() + SNAP_HEIGHT, to.getZ())));
        packets.add(sync(entityIds.get(i), to));
    }

    private static PacketWrapper<?> sync(int entityId, Vector3d to) {
        return new WrapperPlayServerEntityPositionSync(entityId, new EntityPositionData(to, Vector3d.zero(), 0f, 0f), false);
    }

    private Vector3d position(int i) {
        Cube cube = cubes.get(i);
        return new Vector3d(position.getX() + cube.x(), position.getY() + cube.y(), position.getZ() + cube.z());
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
