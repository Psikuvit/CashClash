package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.manager.Shutdownable;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Knows which players haven't confirmed their latest teleport yet. Until a client confirms, the
 * server ignores every movement it sends, and after a second it puts the player back where that
 * teleport left them - so code that shifts a player every tick (the payload carrying or pushing
 * them) must wait for the last shift's confirmation, or the player is frozen in place.
 */
public class TeleportConfirmManager implements PacketListener, Listener, Shutdownable {

    private final Map<UUID, Integer> lastSentIds;
    private final Map<UUID, Integer> awaitingSince;
    private final PacketListenerCommon packetListener;

    public TeleportConfirmManager() {
        this.lastSentIds = new ConcurrentHashMap<>();
        this.awaitingSince = new ConcurrentHashMap<>();
        this.packetListener = PacketEvents.getAPI().getEventManager().registerListener(this, PacketListenerPriority.MONITOR);
    }

    @Override
    public void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        lastSentIds.clear();
        awaitingSince.clear();
    }

    /**
     * Notes that the player was just teleported, before the packet has even gone out.
     */
    public void markTeleported(Player player) {
        awaitingSince.put(player.getUniqueId(), Bukkit.getCurrentTick());
    }

    /**
     * Whether the player still has a teleport to confirm. One that's gone unconfirmed for
     * {@code timeoutTicks} counts as done, so a lost confirmation can't block them for good.
     */
    public boolean isAwaiting(Player player, int timeoutTicks) {
        Integer since = awaitingSince.get(player.getUniqueId());
        if (since == null) return false;
        if (Bukkit.getCurrentTick() - since <= timeoutTicks) return true;
        awaitingSince.remove(player.getUniqueId());
        return false;
    }

    /**
     * Runs on the netty threads - no Bukkit calls here.
     */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.PLAYER_POSITION_AND_LOOK || event.isCancelled()) return;
        UUID uuid = event.getUser().getUUID();
        lastSentIds.put(uuid, new WrapperPlayServerPlayerPositionAndLook(event).getTeleportId());
    }

    /**
     * Runs on the netty threads - no Bukkit calls here.
     */
    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.TELEPORT_CONFIRM) return;
        UUID uuid = event.getUser().getUUID();
        Integer sent = lastSentIds.get(uuid);
        if (sent != null && sent == new WrapperPlayClientTeleportConfirm(event).getTeleportId()) awaitingSince.remove(uuid);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastSentIds.remove(event.getPlayer().getUniqueId());
        awaitingSince.remove(event.getPlayer().getUniqueId());
    }
}
