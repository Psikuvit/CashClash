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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The payload's look and animation: every item display part showing a frame of any configured
 * {@link PayloadModel} switches to the template's model, and they all step through its frames
 * together, one frame every so many ticks. Played backwards while the payload rolls back, held
 * while it's stopped.
 */
public class PayloadAnimation {

    private final List<ItemDisplay> displays = new ArrayList<>();
    private final PayloadModel model;
    private int frame;
    private int ticks;

    /**
     * @param modelParts the payload's parts that aren't collision
     * @param model      the template's model
     * @param allModels  every configured model, so a part built showing another one is found too
     */
    public PayloadAnimation(Collection<Entity> modelParts, PayloadModel model, Collection<PayloadModel> allModels) {
        this.model = model;
        Set<NamespacedKey> known = new HashSet<>(model.frames());
        allModels.forEach(other -> known.addAll(other.frames()));
        for (Entity part : modelParts) {
            if (!(part instanceof ItemDisplay display) || !known.contains(modelOf(display))) continue;
            int shown = model.frames().indexOf(modelOf(display));
            if (displays.isEmpty()) frame = Math.max(0, shown);
            displays.add(display);
        }
        if (!model.frames().isEmpty()) show(model.frames().get(frame));
        Messages.debug(DebugCategory.PAYLOAD, "animation: " + displays.size() + " item display part(s) showing model "
                + model.name() + " (" + model.frames().size() + " frames)");
    }

    public boolean isEmpty() {
        return displays.isEmpty() || model.frames().size() < 2;
    }

    /**
     * Moves the animation along by one tick, at the model's pace for the way it's going.
     *
     * @param backwards whether to step through the frames in reverse
     */
    public void tick(boolean backwards) {
        int ticksPerFrame = backwards ? model.backwardTicksPerFrame() : model.forwardTicksPerFrame();
        if (isEmpty() || ++ticks < Math.max(1, ticksPerFrame)) return;
        ticks = 0;
        frame = Math.floorMod(frame + (backwards ? -1 : 1), model.frames().size());
        NamespacedKey shown = model.frames().get(frame);
        Messages.debug(DebugCategory.PAYLOAD, "animation " + (backwards ? "back" : "forward") + " to frame "
                + frame + " (" + shown + "), " + displays.stream().filter(ItemDisplay::isValid).count() + "/" + displays.size()
                + " display(s) still there");
        show(shown);
    }

    /**
     * How many display parts show the model.
     */
    public int getDisplayCount() {
        return displays.size();
    }

    private void show(NamespacedKey itemModel) {
        for (ItemDisplay display : displays) {
            if (!display.isValid() || itemModel.equals(modelOf(display))) continue;
            ItemStack item = display.getItemStack();
            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;
            meta.setItemModel(itemModel);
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
