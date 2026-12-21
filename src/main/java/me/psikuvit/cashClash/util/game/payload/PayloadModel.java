package me.psikuvit.cashClash.util.game.payload;

import org.bukkit.NamespacedKey;

import java.util.List;

/**
 * A payload look a template can pick ({@code gamemodes.payload.models.<name>}): the item models
 * its animated display parts step through, and how many ticks each frame shows for while it rolls
 * forward and back. One frame is a model that doesn't animate.
 */
public record PayloadModel(String name, List<NamespacedKey> frames, int forwardTicksPerFrame, int backwardTicksPerFrame) {

    public PayloadModel {
        frames = List.copyOf(frames);
    }
}
