package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The cart's animation: every item display part of the payload that shows one of the animation's
 * frames (an item model) steps through them together, one frame every so many ticks. Played
 * backwards while the payload rolls back, held while it's stopped.
 */
public class PayloadAnimation {

    private final List<ItemDisplay> displays = new ArrayList<>();
    private final List<NamespacedKey> frames;
    private int frame;
    private int ticks;

    public PayloadAnimation(Collection<Entity> modelParts, List<NamespacedKey> frames) {
        this.frames = List.copyOf(frames);
        for (Entity part : modelParts) {
            if (!(part instanceof ItemDisplay display)) continue;
            int shown = this.frames.indexOf(modelOf(display));
            if (shown < 0) continue;
            if (displays.isEmpty()) frame = shown;
            displays.add(display);
        }
        Messages.debug(DebugCategory.PAYLOAD,"animation: " + displays.size() + " item display part(s) showing one of " + this.frames.size() + " frames");
    }

    public boolean isEmpty() {
        return displays.isEmpty() || frames.size() < 2;
    }

    /**
     * Moves the animation along by one tick.
     *
     * @param ticksPerFrame how many ticks each frame shows for
     * @param backwards    whether to step through the frames in reverse
     */
    public void tick(int ticksPerFrame, boolean backwards) {
        if (isEmpty() || ++ticks < Math.max(1, ticksPerFrame)) return;
        ticks = 0;
        frame = Math.floorMod(frame + (backwards ? -1 : 1), frames.size());
        NamespacedKey model = frames.get(frame);
        Messages.debug(DebugCategory.PAYLOAD,"animation " + (backwards ? "back" : "forward") + " to frame "
                + frame + " (" + model + "), " + displays.stream().filter(ItemDisplay::isValid).count() + "/" + displays.size()
                + " display(s) still there");
        for (ItemDisplay display : displays) {
            if (!display.isValid()) continue;
            ItemStack item = display.getItemStack();
            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;
            meta.setItemModel(model);
            item.setItemMeta(meta);
            display.setItemStack(item);
        }
    }

    private static NamespacedKey modelOf(ItemDisplay display) {
        ItemStack item = display.getItemStack();
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasItemModel() ? meta.getItemModel() : null;
    }
}
