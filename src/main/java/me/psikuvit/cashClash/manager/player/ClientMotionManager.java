package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.protocol.util.WeightedList;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerExplosion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Moves players through their own client instead of teleporting them: a shift or a push is sent
 * straight to the client, on top of whatever it's doing, so the camera, jumps and knockback carry
 * on. A server teleport can't do that - until the client confirms it, the server ignores all of
 * the player's movement.
 */
public class ClientMotionManager implements PacketListener, Listener, Shutdownable {

    // The server's own teleport ids count up from 0, so none of them can be confirmed by mistake
    private static final int LAST_SHIFT_ID = -1_000_000;
    private static final int SHIFT_TIMEOUT_TICKS = 40;
    // Far enough off for the packet's particle and sound to never be noticed
    private static final double EFFECT_HEIGHT = 10_000;
    // How far the held speed drifts before its packet goes out: a tick or so of drag and gravity
    private static final double HELD_DRIFT = 0.05;
    private static final double HELD_FALL_DRIFT = 0.2;
    private static final RelativeFlag EVERYTHING = RelativeFlag.X.or(RelativeFlag.Y).or(RelativeFlag.Z)
            .or(RelativeFlag.YAW).or(RelativeFlag.PITCH)
            .or(RelativeFlag.DELTA_X).or(RelativeFlag.DELTA_Y).or(RelativeFlag.DELTA_Z);
    private static final RelativeFlag KEEP_VERTICAL_SPEED = RelativeFlag.X.or(RelativeFlag.Y).or(RelativeFlag.Z)
            .or(RelativeFlag.YAW).or(RelativeFlag.PITCH).or(RelativeFlag.DELTA_Y);

    private static final class Shift {
        private final Vector offset;
        private final int sentAt;
        private volatile int confirmedAt = Integer.MAX_VALUE;

        private Shift(Vector offset, int sentAt) {
            this.offset = offset;
            this.sentAt = sentAt;
        }
    }

    private record HeldVelocity(Vector velocity, int entityId, int tick) {}

    private final Map<UUID, Map<Integer, Shift>> shifts;
    private final Map<UUID, Integer> worldsLoaded;
    private final Map<UUID, HeldVelocity> heldVelocities;
    private final AtomicInteger nextShiftId;
    private final AtomicInteger nextWorld;
    private final PacketListenerCommon packetListener;
    private Field connectionField;
    private Field floatingTicksField;
    private boolean floatingUnavailable;

    public ClientMotionManager() {
        this.shifts = new ConcurrentHashMap<>();
        this.worldsLoaded = new ConcurrentHashMap<>();
        this.heldVelocities = new ConcurrentHashMap<>();
        this.nextShiftId = new AtomicInteger(LAST_SHIFT_ID);
        this.nextWorld = new AtomicInteger();
        this.packetListener = PacketEvents.getAPI().getEventManager().registerListener(this, PacketListenerPriority.LOWEST);
    }

    @Override
    public void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        shifts.clear();
        worldsLoaded.clear();
        heldVelocities.clear();
    }

    /**
     * Sends packets the client plays out together, in the same tick.
     */
    public void send(Player player, List<PacketWrapper<?>> packets) {
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user == null || packets.isEmpty()) return;
        if (packets.size() > 1) user.writePacket(new WrapperPlayServerBundle());
        packets.forEach(user::writePacket);
        if (packets.size() > 1) user.writePacket(new WrapperPlayServerBundle());
        user.flushPackets();
    }

    /**
     * A packet that moves a player by {@code offset} from wherever their client has them, keeping
     * their view and speed. It counts as {@link #getPendingShift pending} until they've moved.
     */
    public PacketWrapper<?> shift(Player player, Vector offset) {
        int id = nextShiftId.decrementAndGet();
        shifts.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>())
                .put(id, new Shift(offset.clone(), Bukkit.getCurrentTick()));
        return new WrapperPlayServerPlayerPositionAndLook(id, new Vector3d(offset.getX(), offset.getY(), offset.getZ()),
                Vector3d.zero(), 0f, 0f, EVERYTHING);
    }

    /**
     * Sets the horizontal speed a player's client has them at, leaving their vertical speed
     * (jumps, falls) and everything else to the client.
     */
    public void setHorizontalSpeed(Player player, double x, double z) {
        send(player, List.of(new WrapperPlayServerPlayerPositionAndLook(nextShiftId.decrementAndGet(), Vector3d.zero(),
                new Vector3d(x, 0, z), 0f, 0f, KEEP_VERTICAL_SPEED)));
    }

    /**
     * How far the player has been shifted that the position the server has for them doesn't show yet.
     */
    public Vector getPendingShift(Player player) {
        Vector pending = new Vector();
        Map<Integer, Shift> own = shifts.get(player.getUniqueId());
        if (own == null) return pending;

        int now = Bukkit.getCurrentTick();
        own.values().removeIf(shift -> now > shift.confirmedAt || now - shift.sentAt > SHIFT_TIMEOUT_TICKS);
        own.values().forEach(shift -> pending.add(shift.offset));
        return pending;
    }

    /**
     * Adds to the speed a player's client has them at. Unlike {@link Player#setVelocity} it leaves
     * the rest of their movement alone.
     */
    public void push(Player player, Vector velocity) {
        Vector3d center = new Vector3d(player.getX(), player.getY() + EFFECT_HEIGHT, player.getZ());
        send(player, List.of(new WrapperPlayServerExplosion(center, 0f, 0,
                new Vector3d(velocity.getX(), velocity.getY(), velocity.getZ()),
                new Particle<>(ParticleTypes.POOF), Sounds.INTENTIONALLY_EMPTY, new WeightedList<>())));
    }

    /**
     * Lets a player's client carry on with the speed it has through damage that isn't meant to move
     * them. Any damage makes the server send the victim its own idea of their speed, and that stays
     * near nothing for a player, so it stops a knockback still carrying them. Cancelling the
     * velocity event only delays that, so the packet itself is dropped - this tick's, and only
     * while nothing else has changed the speed.
     *
     * @param velocity the speed the server had for them before the damage
     */
    public void holdVelocity(Player player, Vector velocity) {
        heldVelocities.put(player.getUniqueId(), new HeldVelocity(velocity.clone(), player.getEntityId(), Bukkit.getCurrentTick()));
    }

    /**
     * Which world the player's client has loaded, as a number that changes every time it loads one
     * (joining, switching worlds, respawning) - the client forgets every client-only entity then.
     */
    public int getLoadedWorld(Player player) {
        return worldsLoaded.getOrDefault(player.getUniqueId(), 0);
    }

    /**
     * Starts the server's "flying is not enabled" count over, for a player standing on something
     * only their client has.
     */
    public void resetFloating(Player player) {
        if (floatingUnavailable) return;
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            if (connectionField == null) connectionField = handle.getClass().getField("connection");
            Object connection = connectionField.get(handle);
            if (floatingTicksField == null) {
                Field field = connection.getClass().getDeclaredField("aboveGroundTickCount");
                field.setAccessible(true);
                floatingTicksField = field;
            }
            floatingTicksField.setInt(connection, 0);
        } catch (ReflectiveOperationException | RuntimeException e) {
            floatingUnavailable = true;
            Messages.debug(DebugCategory.SYSTEM,"Can't reset the server's flying check - players riding the payload need allow-flight: " + e);
        }
    }

    /**
     * Runs on the netty threads - no Bukkit calls here but the current tick.
     */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_VELOCITY) {
            HeldVelocity held = event.getUser().getUUID() == null ? null : heldVelocities.get(event.getUser().getUUID());
            if (held == null || Bukkit.getCurrentTick() - held.tick() > 1) return;
            WrapperPlayServerEntityVelocity packet = new WrapperPlayServerEntityVelocity(event);
            Vector3d sent = packet.getVelocity();
            double fell = held.velocity().getY() - sent.getY();
            if (packet.getEntityId() == held.entityId() && Math.abs(sent.getX() - held.velocity().getX()) < HELD_DRIFT
                    && Math.abs(sent.getZ() - held.velocity().getZ()) < HELD_DRIFT && fell > -HELD_DRIFT && fell < HELD_FALL_DRIFT) {
                event.setCancelled(true);
            }
            return;
        }
        if (event.getPacketType() != PacketType.Play.Server.RESPAWN && event.getPacketType() != PacketType.Play.Server.JOIN_GAME) return;
        UUID uuid = event.getUser().getUUID();
        if (uuid != null) worldsLoaded.put(uuid, nextWorld.incrementAndGet());
    }

    /**
     * Runs on the netty threads - no Bukkit calls here but the current tick.
     */
    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.TELEPORT_CONFIRM) return;
        int id = new WrapperPlayClientTeleportConfirm(event).getTeleportId();
        if (id >= LAST_SHIFT_ID) return;

        event.setCancelled(true);
        Map<Integer, Shift> own = shifts.get(event.getUser().getUUID());
        Shift shift = own != null ? own.get(id) : null;
        if (shift != null) shift.confirmedAt = Bukkit.getCurrentTick() + 1;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        shifts.remove(event.getPlayer().getUniqueId());
        worldsLoaded.remove(event.getPlayer().getUniqueId());
        heldVelocities.remove(event.getPlayer().getUniqueId());
    }
}
