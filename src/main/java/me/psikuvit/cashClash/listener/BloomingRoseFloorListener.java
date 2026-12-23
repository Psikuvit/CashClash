package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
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
    private static final double OVERSHOOT = 0.001;

    private final CustomItemManager customItemManager;
    private final MythicItemManager mythicManager;

    public BloomingRoseFloorListener(CustomItemManager customItemManager, MythicItemManager mythicManager) {
        this.customItemManager = customItemManager;
        this.mythicManager = mythicManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRoseFloor(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || UNTOUCHED.contains(event.getCause())) return;
        double floor = customItemManager.getHandler(BloomingRoseHandler.class).getBloomingRoseMinHealth(player);
        if (floor <= 0) return;
        double room = player.getHealth() - floor;
        if (room <= 0) {
            event.setDamage(0);
            return;
        }
        // The client rounds health up to the next half heart, so a hair over the floor shows as one more
        room += OVERSHOOT;
        if (event.getFinalDamage() <= room) return;
        // Armor blocks more of a smaller hit, so one step lands short of the floor
        for (int i = 0; i < 20 && Math.abs(event.getFinalDamage() - room) > 1e-4; i++) {
            event.setDamage(event.getDamage() * room / event.getFinalDamage());
        }
        // Regeneration keeps lifting them off the floor between hits, so one the floor cut short counts too
        mythicManager.getHandler(AlchemistWandHandler.class).onInvincibleRedirectedHit(player);
    }
}
