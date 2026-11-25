package me.psikuvit.cashClash.event;

import org.bukkit.block.Block;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jspecify.annotations.NonNull;

/**
 * Fired just before the payload clears a block out of its path (set to air without physics), so
 * whatever keeps track of that block - a placed fluid's source, say - can let go of it too.
 */
public class PayloadClearBlockEvent extends Event {

    private static final HandlerList handlers = new HandlerList();
    private final Block block;

    public PayloadClearBlockEvent(Block block) {
        this.block = block;
    }

    public static HandlerList getHandlerList() {
        return handlers;
    }

    public Block getBlock() {
        return block;
    }

    @Override
    public @NonNull HandlerList getHandlers() {
        return handlers;
    }
}
