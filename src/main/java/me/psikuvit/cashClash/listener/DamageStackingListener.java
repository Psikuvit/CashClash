package me.psikuvit.cashClash.listener;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Bukkit;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityKnockbackByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Damage stacking between players in a game (config.yml {@code damage-stacking}): every
 * attacker has their own i-frames, and hits landing close together share out their damage - the
 * biggest hit of the first tick in full, every other hit in the window at a reduced rate and
 * without knockback.
 */
public class DamageStackingListener implements Listener {

    private static final int DEBUG_EXCHANGE_GAP_TICKS = 40;

    private static final class Window {
        final int startTick;
        UUID topAttacker;
        String topName;
        double topDamage;
        int topPing;
        int hits;

        Window(int startTick) {
            this.startTick = startTick;
        }
    }

    private record Swing(UUID attacker, int tick) {}

    private final GameManager gameManager;
    private final ConfigManager configManager;
    private final Map<UUID, Window> windows = new HashMap<>();
    private final Map<UUID, Map<UUID, Integer>> lastHitTicks = new HashMap<>();
    private final Map<UUID, UUID> lastAttacker = new HashMap<>();
    private final Map<UUID, Swing> swings = new HashMap<>();
    private final Map<UUID, Integer> noKnockbackTick = new HashMap<>();
    private final Map<UUID, int[]> debugLines = new HashMap<>();

    public DamageStackingListener(GameManager gameManager, ConfigManager configManager) {
        this.gameManager = gameManager;
        this.configManager = configManager;
    }

    private boolean applies(Player victim) {
        return configManager.isDamageStackingEnabled() && gameManager.getPlayerSession(victim) != null;
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    // ==================== PER-ATTACKER I-FRAMES ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PrePlayerAttackEntityEvent event) {
        if (!(event.getAttacked() instanceof Player victim) || !event.willAttack()) return;
        letThrough(victim, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!(event.getHitEntity() instanceof Player victim) || !(event.getEntity().getShooter() instanceof Player shooter)) return;
        letThrough(victim, shooter);
    }

    /**
     * Vanilla's i-frames belong to whoever hit last. A different attacker whose own i-frames on
     * the victim are over gets through them; the same attacker (or one still in their own) is
     * left to vanilla.
     */
    private void letThrough(Player victim, Player attacker) {
        if (attacker.equals(victim) || !applies(victim)) return;
        int tick = Bukkit.getCurrentTick();
        swings.put(victim.getUniqueId(), new Swing(attacker.getUniqueId(), tick));

        int iFrames = victim.getMaximumNoDamageTicks() / 2;
        if (victim.getNoDamageTicks() <= iFrames) return;
        if (attacker.getUniqueId().equals(lastAttacker.get(victim.getUniqueId()))) return;
        Integer own = lastHitTicks.getOrDefault(victim.getUniqueId(), Map.of()).get(attacker.getUniqueId());
        if (own != null && tick - own < iFrames) return;

        victim.setNoDamageTicks(0);
        Messages.debug(victim, Messages.DebugCategory.COMBAT, "Damage stacking: " + attacker.getName() + " got through another attacker's i-frames");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHitLanded(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        lastAttacker.put(victim.getUniqueId(), attacker.getUniqueId());
        lastHitTicks.computeIfAbsent(victim.getUniqueId(), k -> new HashMap<>()).put(attacker.getUniqueId(), Bukkit.getCurrentTick());
    }

    // ==================== STACKING ====================

    /**
     * HIGHEST, so every modifier {@code DamageListener} adds at HIGH - and any invincibility
     * zeroing the hit - is in when the hit is weighed. Registered before it, so its own HIGHEST
     * lethal checks (the totems) see the stacked damage.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStackedHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || !applies(victim)) return;
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        UUID victimId = victim.getUniqueId();
        noKnockbackTick.remove(victimId);

        double before = event.getFinalDamage();
        if (event.getDamageSource().getDamageType() == DamageType.INDIRECT_MAGIC) {
            debug(victim, attacker, "damage-stacking.debug-true-damage", "attacker", attacker.getName(), "damage", format(before));
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.THORNS || before <= 0) return;

        int tick = Bukkit.getCurrentTick();
        Window window = windows.get(victimId);
        if (window == null || tick - window.startTick >= configManager.getDamageStackingWindowTicks()) {
            window = new Window(tick);
            windows.put(victimId, window);
        }
        window.hits++;

        double firstPercent = configManager.getDamageStackingFirstHitPercent();
        double stackedPercent = configManager.getDamageStackingStackedHitPercent();

        if (window.topAttacker == null) {
            takeTop(window, attacker, before);
            scaleFinalDamage(event, firstPercent / 100.0);
            debug(victim, attacker, "damage-stacking.debug-first", "attacker", attacker.getName(),
                    "percent", format(firstPercent), "damage", format(event.getFinalDamage()));
            return;
        }

        if (tick == window.startTick && beatsTop(window, attacker, before)) {
            double refund = window.topDamage * (firstPercent - stackedPercent) / 100.0;
            if (refund > 0) CashClashPlayer.setHealth(victim, victim.getHealth() + refund);
            debug(victim, attacker, "damage-stacking.debug-took-over", "attacker", attacker.getName(),
                    "previous", window.topName, "percent", format(stackedPercent), "refund", format(refund));
            takeTop(window, attacker, before);
            scaleFinalDamage(event, firstPercent / 100.0);
            debug(victim, attacker, "damage-stacking.debug-first", "attacker", attacker.getName(),
                    "percent", format(firstPercent), "damage", format(event.getFinalDamage()));
            return;
        }

        scaleFinalDamage(event, stackedPercent / 100.0);
        if (isRealAttack(event, victimId, attacker, tick)) noKnockbackTick.put(victimId, tick);
        debug(victim, attacker, "damage-stacking.debug-stacked", "attacker", attacker.getName(),
                "place", ordinal(window.hits), "percent", format(stackedPercent),
                "before", format(before), "after", format(event.getFinalDamage()));
    }

    private static void takeTop(Window window, Player attacker, double damage) {
        window.topAttacker = attacker.getUniqueId();
        window.topName = attacker.getName();
        window.topDamage = damage;
        window.topPing = attacker.getPing();
    }

    /**
     * Whether a hit in the window's first tick out-hits the one dealt in full so far: more
     * damage, or the same damage from a lower ping, or the same ping on a coin flip.
     */
    private static boolean beatsTop(Window window, Player attacker, double damage) {
        if (Math.abs(damage - window.topDamage) > 1e-6) return damage > window.topDamage;
        int ping = attacker.getPing();
        if (ping != window.topPing) return ping < window.topPing;
        return ThreadLocalRandom.current().nextBoolean();
    }

    /**
     * A sword swing, sweep or shot - not an ability's damage, which keeps its knockback.
     */
    private boolean isRealAttack(EntityDamageByEntityEvent event, UUID victimId, Player attacker, int tick) {
        if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return true;
        Swing swing = swings.get(victimId);
        return swing != null && swing.tick() == tick && swing.attacker().equals(attacker.getUniqueId());
    }

    /**
     * Scales the hit's final damage, armor and all, by {@code factor}. Armor doesn't reduce in
     * proportion to the damage, so the raw damage is nudged until the final figure lands.
     */
    private static void scaleFinalDamage(EntityDamageByEntityEvent event, double factor) {
        if (Math.abs(factor - 1.0) < 1e-6) return;
        double target = event.getFinalDamage() * factor;
        for (int i = 0; i < 4 && event.getFinalDamage() > 0; i++) {
            double ratio = target / event.getFinalDamage();
            if (Math.abs(ratio - 1.0) < 1e-3) return;
            event.setDamage(event.getDamage() * ratio);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStackedKnockback(EntityKnockbackByEntityEvent event) {
        Integer tick = noKnockbackTick.remove(event.getEntity().getUniqueId());
        if (tick != null && tick == Bukkit.getCurrentTick()) event.setCancelled(true);
    }

    /**
     * Damage over time and everything else no player dealt directly is left alone - only
     * reported in the debug chat.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onIgnoredDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent || !(event.getEntity() instanceof Player victim)) return;
        if (!configManager.isDamageStackingDebugChat() || !applies(victim)) return;
        debug(victim, null, "damage-stacking.debug-ignored", "victim", victim.getName(),
                "cause", event.getCause().name().toLowerCase().replace('_', ' '));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        windows.remove(id);
        lastHitTicks.remove(id);
        lastAttacker.remove(id);
        swings.remove(id);
        noKnockbackTick.remove(id);
        debugLines.remove(id);
    }

    // ==================== DEBUG CHAT ====================

    private void debug(Player victim, Player attacker, String key, String... placeholders) {
        if (!configManager.isDamageStackingDebugChat()) return;
        int tick = Bukkit.getCurrentTick();
        int[] line = debugLines.computeIfAbsent(victim.getUniqueId(), k -> new int[]{0, tick});
        if (tick - line[1] > DEBUG_EXCHANGE_GAP_TICKS) line[0] = 0;
        line[0]++;
        line[1] = tick;

        String[] all = new String[placeholders.length + 2];
        all[0] = "n";
        all[1] = String.valueOf(line[0]);
        System.arraycopy(placeholders, 0, all, 2, placeholders.length);
        Messages.send(victim, key, all);
        if (attacker != null && !attacker.equals(victim)) Messages.send(attacker, key, all);
    }

    private static String format(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.format("%.2f", value);
    }

    private static String ordinal(int place) {
        int mod100 = place % 100;
        String suffix = mod100 >= 11 && mod100 <= 13 ? "th" : switch (place % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
        return place + suffix;
    }
}
