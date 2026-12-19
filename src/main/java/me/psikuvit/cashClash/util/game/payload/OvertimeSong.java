package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Payload's overtime song, played to each player from a client-only, empty item display riding
 * them. A sound tied to a player's own body ends when a respawn replaces that body; one tied to
 * the speaker keeps going, and a respawned player just gets the speaker back on them.
 */
public final class OvertimeSong {

    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(-2_000_000);

    private final ClientMotionManager clients;
    private final Map<UUID, Integer> speakers = new HashMap<>();

    public OvertimeSong(ClientMotionManager clients) {
        this.clients = clients;
    }

    /**
     * Plays the song from the start to each player, putting a speaker on anyone without one.
     */
    public void play(List<Player> players, float volume) {
        for (Player player : players) {
            player.stopSound(Sound.MUSIC_DISC_LAVA_CHICKEN);
            Integer speaker = speakers.get(player.getUniqueId());
            if (speaker == null) {
                speaker = NEXT_ENTITY_ID.getAndDecrement();
                speakers.put(player.getUniqueId(), speaker);
                Location at = player.getLocation();
                clients.send(player, List.of(
                        new WrapperPlayServerSpawnEntity(speaker, Optional.of(UUID.randomUUID()), EntityTypes.ITEM_DISPLAY,
                                new Vector3d(at.getX(), at.getY(), at.getZ()), 0f, 0f, 0f, 0, Optional.of(Vector3d.zero())),
                        mount(player, speaker)));
            }
            clients.send(player, List.of(new WrapperPlayServerEntitySoundEffect(Sounds.MUSIC_DISC_LAVA_CHICKEN,
                    SoundCategory.MASTER, speaker, volume, 1.0f)));
        }
    }

    /**
     * Puts the speaker back on a player whose body was replaced (a respawn): the song carries on
     * where it was.
     */
    public void remount(Player player) {
        Integer speaker = speakers.get(player.getUniqueId());
        if (speaker != null) clients.send(player, List.of(mount(player, speaker)));
    }

    /**
     * Stops it for a player leaving the game; they get a new speaker at the next play.
     */
    public void forget(Player player) {
        Integer speaker = speakers.remove(player.getUniqueId());
        if (speaker == null || !player.isOnline()) return;
        player.stopSound(Sound.MUSIC_DISC_LAVA_CHICKEN);
        clients.send(player, List.of(new WrapperPlayServerDestroyEntities(speaker)));
    }

    /**
     * Stops the song and takes the speaker away for each player who has one.
     */
    public void stop(List<Player> players) {
        for (Player player : players) {
            Integer speaker = speakers.remove(player.getUniqueId());
            if (speaker == null) continue;
            player.stopSound(Sound.MUSIC_DISC_LAVA_CHICKEN);
            clients.send(player, List.of(new WrapperPlayServerDestroyEntities(speaker)));
        }
        speakers.clear();
    }

    private static PacketWrapper<?> mount(Player player, int speaker) {
        return new WrapperPlayServerSetPassengers(player.getEntityId(), new int[]{speaker});
    }
}
