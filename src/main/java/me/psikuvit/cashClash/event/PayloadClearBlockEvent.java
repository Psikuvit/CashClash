package me.psikuvit.cashClash.event;

import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Fired just before the payload clears a block out of its path (set to air without physics), so
 * whatever keeps track of that block - a placed fluid's source, say - can let go of it too. The
 * block breaks with {@link #getBreakSound()}, its own by default; a listener can swap it for the
 * sound of the item the block stands for, or silence it.
 */
public class PayloadClearBlockEvent extends Event {

    private static final HandlerList handlers = new HandlerList();
    private final Block block;
    private Sound breakSound;
    private float volume;
    private float pitch;

    public PayloadClearBlockEvent(Block block, @Nullable Sound breakSound, float volume, float pitch) {
        this.block = block;
        this.breakSound = breakSound;
        this.volume = volume;
        this.pitch = pitch;
    }

    public static HandlerList getHandlerList() {
        return handlers;
    }

    public Block getBlock() {
        return block;
    }

    public @Nullable Sound getBreakSound() {
        return breakSound;
    }

    public float getVolume() {
        return volume;
    }

    public float getPitch() {
        return pitch;
    }

    /**
     * Breaks the block with this sound instead, at a block break's usual volume and pitch; null
     * breaks it silently.
     */
    public void setBreakSound(@Nullable Sound breakSound) {
        this.breakSound = breakSound;
        this.volume = 1.0f;
        this.pitch = 0.8f;
    }

    @Override
    public @NonNull HandlerList getHandlers() {
        return handlers;
    }
}
