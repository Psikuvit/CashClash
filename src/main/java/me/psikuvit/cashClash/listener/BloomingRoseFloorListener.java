package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.EnumSet;
import java.util.Set;

/**
 * The Blooming Rose's health floor, on what a hit really takes off: after armor and after damage
 * stacking, so its victim goes down to the floor exactly. Registered after
 * {@link DamageStackingListener} and before {@link DamageListener}, so it runs after the stacking
 * and before the totems' lethal checks at the same priority.
 */
public class BloomingRoseFloorListener implements Listener {

    private static final Set<EntityDamageEvent.DamageCause> UNTOUCHED = EnumSet.of(EntityDamageEvent.DamageCause.VOID,
            EntityDamageEvent.DamageCause.KILL, EntityDamageEvent.DamageCause.SUICIDE);

    private final CustomItemManager customItemManager;

    public BloomingRoseFloorListener(CustomItemManager customItemManager) {
        this.customItemManager = customItemManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRoseFloor(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || UNTOUCHED.contains(event.getCause())) return;
        double floor = customItemManager.getHandler(BloomingRoseHandler.class).getBloomingRoseMinHealth(player);
        if (floor <= 0) return;
        double room = Math.max(0, player.getHealth() - floor);
        for (int i = 0; i < 20 && event.getFinalDamage() > room + 1e-4; i++) {
            event.setDamage(room <= 0 ? 0 : event.getDamage() * room / event.getFinalDamage());
        }
    }
}
