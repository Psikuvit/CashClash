package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Messages;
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
    private static final RelativeFlag EVERYTHING = RelativeFlag.X.or(RelativeFlag.Y).or(RelativeFlag.Z)
            .or(RelativeFlag.YAW).or(RelativeFlag.PITCH)
            .or(RelativeFlag.DELTA_X).or(RelativeFlag.DELTA_Y).or(RelativeFlag.DELTA_Z);

    private static final class Shift {
        private final Vector offset;
        private final int sentAt;
        private volatile int confirmedAt = Integer.MAX_VALUE;

        private Shift(Vector offset, int sentAt) {
            this.offset = offset;
            this.sentAt = sentAt;
        }
    }

    private final Map<UUID, Map<Integer, Shift>> shifts;
    private final Map<UUID, Integer> worldsLoaded;
    private final AtomicInteger nextShiftId;
    private final AtomicInteger nextWorld;
    private final PacketListenerCommon packetListener;
    private Field connectionField;
    private Field floatingTicksField;
    private boolean floatingUnavailable;

    public ClientMotionManager() {
        this.shifts = new ConcurrentHashMap<>();
        this.worldsLoaded = new ConcurrentHashMap<>();
        this.nextShiftId = new AtomicInteger(LAST_SHIFT_ID);
        this.nextWorld = new AtomicInteger();
        this.packetListener = PacketEvents.getAPI().getEventManager().registerListener(this, PacketListenerPriority.LOWEST);
    }

    @Override
    public void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        shifts.clear();
        worldsLoaded.clear();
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
            Messages.debug(Messages.DebugCategory.SYSTEM,"Can't reset the server's flying check - players riding the payload need allow-flight: " + e);
        }
    }

    /**
     * Runs on the netty threads - no Bukkit calls here.
     */
    @Override
    public void onPacketSend(PacketSendEvent event) {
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
    }
}
