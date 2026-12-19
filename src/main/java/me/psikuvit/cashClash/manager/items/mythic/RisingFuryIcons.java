package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * During Rising Fury, a warden glove over every enemy the wielder can reach, seen by the
 * wielder alone. Over a target that also has a Hunter's Mark the wielder sees the two side by
 * side - the glove to the left, the "+N%" to the right - and whichever is left re-centres once
 * the other goes. Everyone else keeps seeing the mark's own text in the middle: the wielder gets
 * their own copy of it to move, and the shared one is hidden from them.
 */
final class RisingFuryIcons {

    private static final long UPDATE_TICKS = 2L;

    private record Icon(ItemDisplay glove, TextDisplay markCopy, TextDisplay hiddenMark) {}

    private final ItemsConfig cfg;
    private final Map<UUID, Map<UUID, Icon>> icons = new HashMap<>();
    private final Map<UUID, BukkitTask> tasks = new HashMap<>();

    RisingFuryIcons(ItemsConfig cfg) {
        this.cfg = cfg;
    }

    void start(Player wielder) {
        stop(wielder);
        tasks.put(wielder.getUniqueId(), SchedulerUtils.runTaskTimer(() -> update(wielder), 0L, UPDATE_TICKS));
    }

    void stop(Player wielder) {
        BukkitTask task = tasks.remove(wielder.getUniqueId());
        if (task != null) task.cancel();
        Map<UUID, Icon> shown = icons.remove(wielder.getUniqueId());
        if (shown != null) shown.values().forEach(icon -> remove(wielder, icon));
    }

    boolean isShownOver(UUID target) {
        for (Map<UUID, Icon> shown : icons.values()) {
            if (shown.containsKey(target)) return true;
        }
        return false;
    }

    void stopAll() {
        tasks.values().forEach(BukkitTask::cancel);
        tasks.clear();
        icons.forEach((wielderId, shown) -> {
            Player wielder = Bukkit.getPlayer(wielderId);
            shown.values().forEach(icon -> remove(wielder, icon));
        });
        icons.clear();
    }

    private void update(Player wielder) {
        if (!wielder.isOnline()) {
            stop(wielder);
            return;
        }
        Map<UUID, Icon> shown = icons.computeIfAbsent(wielder.getUniqueId(), k -> new HashMap<>());
        double reach = reach(wielder);
        Location eye = wielder.getEyeLocation();
        Set<UUID> inRange = new HashSet<>();
        HuntersMarkHandler marks = CashClashPlugin.getInstance().getCustomItemManager().getHandler(HuntersMarkHandler.class);

        for (LivingEntity target : AbilityTargets.enemiesNear(wielder, eye, reach + 2, reach + 2, reach + 2)) {
            if (distanceToBox(eye.toVector(), target.getBoundingBox()) > reach) continue;
            inRange.add(target.getUniqueId());

            Icon icon = shown.get(target.getUniqueId());
            TextDisplay mark = marks.getMarkText(target.getUniqueId());
            if (icon == null || icon.hiddenMark() != mark) {
                if (icon != null) remove(wielder, icon);
                icon = create(wielder, target, mark);
                shown.put(target.getUniqueId(), icon);
            }
            place(icon, target, mark);
        }

        Iterator<Map.Entry<UUID, Icon>> it = shown.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Icon> entry = it.next();
            if (inRange.contains(entry.getKey())) continue;
            remove(wielder, entry.getValue());
            it.remove();
        }
    }

    private Icon create(Player wielder, LivingEntity target, TextDisplay mark) {
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        Location at = target.getEyeLocation();
        ItemDisplay glove = at.getWorld().spawn(at, ItemDisplay.class, display -> {
            ItemStack item = new ItemStack(MythicItem.WARDEN_GLOVES.getMaterial());
            CustomModelDataMapper.applyCustomModel(item, MythicItem.WARDEN_GLOVES);
            display.setItemStack(item);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setPersistent(false);
            display.setVisibleByDefault(false);
            display.setTeleportDuration(1);
        });
        wielder.showEntity(plugin, glove);

        TextDisplay copy = null;
        if (mark != null) {
            copy = at.getWorld().spawn(mark.getLocation(), TextDisplay.class, display -> {
                display.text(mark.text());
                display.setBillboard(Display.Billboard.CENTER);
                display.setSeeThrough(true);
                display.setShadowed(false);
                display.setPersistent(false);
                display.setVisibleByDefault(false);
                display.setTeleportDuration(1);
            });
            wielder.showEntity(plugin, copy);
            wielder.hideEntity(plugin, mark);
        }
        return new Icon(glove, copy, mark);
    }

    private void place(Icon icon, LivingEntity target, TextDisplay mark) {
        boolean sideBySide = icon.markCopy() != null;
        float scale = (float) cfg.getWardenFuryIconScale();
        icon.glove().teleport(target.getEyeLocation().add(0, cfg.getWardenFuryIconHeight(), 0));
        Transformation glove = icon.glove().getTransformation();
        icon.glove().setTransformation(new Transformation(
                new Vector3f(sideBySide ? (float) -cfg.getWardenFuryIconSideOffset() : 0f, 0f, 0f),
                glove.getLeftRotation(), new Vector3f(scale, scale, scale), glove.getRightRotation()));

        if (!sideBySide) return;
        icon.markCopy().teleport(mark.getLocation());
        Transformation text = icon.markCopy().getTransformation();
        icon.markCopy().setTransformation(new Transformation(
                new Vector3f((float) cfg.getWardenFuryMarkSideOffset(), 0f, 0f),
                text.getLeftRotation(), text.getScale(), text.getRightRotation()));
    }

    private static void remove(Player wielder, Icon icon) {
        if (icon.glove().isValid()) icon.glove().remove();
        if (icon.markCopy() != null && icon.markCopy().isValid()) icon.markCopy().remove();
        if (wielder != null && icon.hiddenMark() != null && icon.hiddenMark().isValid()) {
            wielder.showEntity(CashClashPlugin.getInstance(), icon.hiddenMark());
        }
    }

    private static double reach(Player player) {
        AttributeInstance range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        return range != null ? range.getValue() : 3.0;
    }

    private static double distanceToBox(Vector point, BoundingBox box) {
        double dx = Math.max(Math.max(box.getMinX() - point.getX(), 0), point.getX() - box.getMaxX());
        double dy = Math.max(Math.max(box.getMinY() - point.getY(), 0), point.getY() - box.getMaxY());
        double dz = Math.max(Math.max(box.getMinZ() - point.getZ(), 0), point.getZ() - box.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
