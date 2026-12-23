package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * During Rising Fury, a warden glove over every enemy the wielder can reach, seen by the
 * wielder alone. Over a target that also has a Hunter's Mark the wielder sees the two side by
 * side - the glove to the left, the "+N%" to the right - and whichever is left re-centres once
 * the other goes. The glove always stays at the same height; potions beside it move to it. Over a Protect the President buffie holder the glove, the mark and the potions
 * make one evenly spaced, centred row. Everyone else keeps seeing the shared icons centred
 * without the glove: the wielder gets their own copies to move, and the shared ones are hidden
 * from them.
 */
final class RisingFuryIcons {

    private static final long UPDATE_TICKS = 2L;

    /**
     * @param shared the target's Hunter's Mark, if any, then their buffie potions, left to right
     * @param copies the wielder's own copy of each of them
     */
    private record Icon(ItemDisplay glove, List<Display> shared, List<Display> copies) {}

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
            List<ItemDisplay> buffies = buffiesOver(target);
            List<Display> shared = new ArrayList<>();
            if (mark != null) shared.add(mark);
            shared.addAll(buffies);
            if (icon == null || !icon.shared().equals(shared)) {
                if (icon != null) remove(wielder, icon);
                icon = create(wielder, target, shared);
                shown.put(target.getUniqueId(), icon);
            }
            place(icon, target, !buffies.isEmpty());
        }

        Iterator<Map.Entry<UUID, Icon>> it = shown.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Icon> entry = it.next();
            if (inRange.contains(entry.getKey())) continue;
            remove(wielder, entry.getValue());
            it.remove();
        }
    }

    private Icon create(Player wielder, LivingEntity target, List<Display> shared) {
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

        List<Display> copies = new ArrayList<>();
        for (Display display : shared) {
            Display copy = copyOf(display);
            wielder.showEntity(plugin, copy);
            wielder.hideEntity(plugin, display);
            copies.add(copy);
        }
        return new Icon(glove, shared, copies);
    }

    private static Display copyOf(Display original) {
        Class<? extends Display> type = original instanceof TextDisplay ? TextDisplay.class : ItemDisplay.class;
        return original.getWorld().spawn(original.getLocation(), type, copy -> {
            if (copy instanceof TextDisplay text) {
                text.text(((TextDisplay) original).text());
                text.setSeeThrough(true);
                text.setShadowed(false);
            } else if (copy instanceof ItemDisplay item) {
                item.setItemStack(((ItemDisplay) original).getItemStack());
                item.setBrightness(original.getBrightness());
            }
            copy.setTransformation(original.getTransformation());
            copy.setBillboard(Display.Billboard.CENTER);
            copy.setPersistent(false);
            copy.setVisibleByDefault(false);
            copy.setTeleportDuration(1);
        });
    }

    private void place(Icon icon, LivingEntity target, boolean buffieRow) {
        float scale = (float) cfg.getWardenFuryIconScale();
        Transformation glove = icon.glove().getTransformation();
        icon.glove().setTransformation(new Transformation(glove.getTranslation(), glove.getLeftRotation(),
                new Vector3f(scale, scale, scale), glove.getRightRotation()));

        icon.glove().teleport(target.getEyeLocation().add(0, cfg.getWardenFuryIconHeight(), 0));
        List<Display> copies = icon.copies();
        for (int i = 0; i < copies.size(); i++) {
            boolean besideGlove = buffieRow && copies.get(i) instanceof ItemDisplay;
            copies.get(i).teleport(besideGlove ? icon.glove().getLocation() : icon.shared().get(i).getLocation());
        }
        if (buffieRow) {
            double spacing = cfg.getWardenFuryBuffieRowSpacing();
            double left = -copies.size() * spacing / 2.0;
            setSideOffset(icon.glove(), left);
            for (int i = 0; i < copies.size(); i++) setSideOffset(copies.get(i), left + (i + 1) * spacing);
            return;
        }
        setSideOffset(icon.glove(), copies.isEmpty() ? 0 : -cfg.getWardenFuryIconSideOffset());
        copies.forEach(mark -> setSideOffset(mark, cfg.getWardenFuryMarkSideOffset()));
    }

    private static void setSideOffset(Display display, double x) {
        Transformation t = display.getTransformation();
        display.setTransformation(new Transformation(new Vector3f((float) x, 0f, 0f),
                t.getLeftRotation(), t.getScale(), t.getRightRotation()));
    }

    private static List<ItemDisplay> buffiesOver(LivingEntity target) {
        if (!(target instanceof Player player)) return List.of();
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        return session != null && session.getGamemode() instanceof ProtectThePresidentGamemode ptp
                ? ptp.getBuffies().getOverheads(player.getUniqueId()) : List.of();
    }

    private static void remove(Player wielder, Icon icon) {
        if (icon.glove().isValid()) icon.glove().remove();
        icon.copies().forEach(copy -> {
            if (copy.isValid()) copy.remove();
        });
        if (wielder == null) return;
        icon.shared().forEach(display -> {
            if (display.isValid()) wielder.showEntity(CashClashPlugin.getInstance(), display);
        });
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
