package me.psikuvit.cashClash.listener;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.items.weapon.SoulKatanaHandler;
import me.psikuvit.cashClash.manager.items.weapon.WeaponItemManager;
import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityKnockbackByEntityEvent;
import org.bukkit.event.entity.EntityKnockbackEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Damage stacking between players in a game (config.yml {@code damage-stacking}): every
 * attacker has their own i-frames, and hits landing close together share out their damage - the
 * biggest hit of the first tick in full, every other hit in the window at a reduced rate. True
 * damage always lands in full, and takes the first spot when nothing else has.
 * <p>
 * Vanilla's i-frames are switched off for players in a game while this is on: inside them the
 * server drops a hit before any event, or only deals what it has over the last one, so ability
 * damage, true damage and poison never got here with their real figures. This keeps them itself,
 * one set per attacker and one for everything no player dealt.
 */
public class DamageStackingListener implements Listener {

    private static final int DEBUG_EXCHANGE_GAP_TICKS = 40;
    private static final int VANILLA_NO_DAMAGE_TICKS = 20;
    private static final int I_FRAME_TICKS = VANILLA_NO_DAMAGE_TICKS / 2;
    private static final Set<EntityDamageEvent.DamageCause> UNTOUCHED = EnumSet.of(EntityDamageEvent.DamageCause.VOID,
            EntityDamageEvent.DamageCause.KILL, EntityDamageEvent.DamageCause.SUICIDE, EntityDamageEvent.DamageCause.WORLD_BORDER);

    private static final class Window {
        final int startTick;
        UUID topAttacker;
        String topName;
        double topDamage;
        int topPing;
        boolean trueDamage;
        int hits;

        Window(int startTick) {
            this.startTick = startTick;
        }
    }

    private record Swing(UUID attacker, int tick) {}

    private record OwnHit(double damage, int tick) {}

    /**
     * @param attacker the player behind it, or null for poison, fire, a fall...
     * @param source   whose i-frames it belongs to
     * @param damage   before any modifier, what vanilla's i-frames go by
     * @param share    how much of it is left inside the source's own i-frames
     * @param attack   a sword swing, sweep or shot, as opposed to an ability's damage
     * @param velocity the victim's, before it landed
     */
    private record Hit(Player attacker, Object source, double damage, double share, boolean attack, boolean trueDamage,
                       boolean zoneTick, Vector velocity) {}

    private final GameManager gameManager;
    private final ConfigManager configManager;
    private final MythicItemManager mythicManager;
    private final WeaponItemManager weaponItemManager;
    private final ClientMotionManager clientMotionManager;
    private final Map<UUID, Window> windows = new HashMap<>();
    private final Map<UUID, Map<Object, OwnHit>> ownHits = new HashMap<>();
    private final Map<EntityDamageEvent, Hit> landing = new IdentityHashMap<>();
    private final Map<UUID, Swing> swings = new HashMap<>();
    private final Map<UUID, Integer> noKnockbackTick = new HashMap<>();
    private final Map<UUID, int[]> debugLines = new HashMap<>();
    private final Map<UUID, Integer> borderHits = new HashMap<>();

    public DamageStackingListener(GameManager gameManager, ConfigManager configManager, MythicItemManager mythicManager,
                                  WeaponItemManager weaponItemManager, ClientMotionManager clientMotionManager) {
        this.gameManager = gameManager;
        this.configManager = configManager;
        this.mythicManager = mythicManager;
        this.weaponItemManager = weaponItemManager;
        this.clientMotionManager = clientMotionManager;
        SchedulerUtils.runTaskTimer(() -> Bukkit.getOnlinePlayers().forEach(this::switchVanillaIFrames), 1L, 1L);
    }

    private boolean applies(Player victim) {
        return configManager.isDamageStackingEnabled() && gameManager.getPlayerSession(victim) != null;
    }

    private void switchVanillaIFrames(Player player) {
        boolean off = applies(player);
        int wanted = off ? 0 : VANILLA_NO_DAMAGE_TICKS;
        if (player.getMaximumNoDamageTicks() != wanted) player.setMaximumNoDamageTicks(wanted);
        if (off && player.getNoDamageTicks() > 0) player.setNoDamageTicks(0);
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    // ==================== PER-ATTACKER I-FRAMES ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PrePlayerAttackEntityEvent event) {
        if (!event.willAttack()) return;
        swings.put(event.getAttacked().getUniqueId(), new Swing(event.getPlayer().getUniqueId(), Bukkit.getCurrentTick()));
    }

    /**
     * LOWEST, so a hit its attacker's own i-frames stop never sets off anything else: inside them
     * only what a hit has over the last one counts, as in vanilla. True damage gets through, and
     * a taunting Alchemist has none against the hits redirected to them.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHitStart(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.WORLD_BORDER) {
            if (event.getEntity() instanceof Player victim && gameManager.getPlayerSession(victim) != null) dealBorderDamage(event, victim);
            return;
        }
        if (!(event.getEntity() instanceof Player victim) || UNTOUCHED.contains(event.getCause())
                || gameManager.getPlayerSession(victim) == null) return;
        UUID victimId = victim.getUniqueId();
        Entity damager = event instanceof EntityDamageByEntityEvent byEntity ? byEntity.getDamager() : null;
        Player attacker = attackerOf(damager);
        if (victim.equals(attacker)) attacker = null;

        boolean trueDamage = attacker != null && (mythicManager.isTakingTrueDamage(victimId)
                || weaponItemManager.getHandler(SoulKatanaHandler.class).isPhantomSliceDamage(attacker.getUniqueId()));
        Object source = attacker != null ? attacker.getUniqueId()
                : damager != null ? damager.getUniqueId()
                : event.getCause() == EntityDamageEvent.DamageCause.CUSTOM ? event.getCause() : "environment";

        double share = 1;
        if (configManager.isDamageStackingEnabled() && !trueDamage
                && !mythicManager.getHandler(AlchemistWandHandler.class).isRedirecting(victimId)) {
            OwnHit own = ownHits.getOrDefault(victimId, Map.of()).get(source);
            if (own != null && Bukkit.getCurrentTick() - own.tick() < I_FRAME_TICKS) {
                if (event.getDamage() <= own.damage()) {
                    Messages.debug(victim, DebugCategory.COMBAT, "Hit by " + (attacker != null ? attacker.getName() : source)
                            + " (" + event.getCause() + ", " + format(event.getDamage()) + ") ignored - inside their own i-frames from a "
                            + format(own.damage()) + " hit");
                    takeSwing(victimId, attacker);
                    event.setCancelled(true);
                    return;
                }
                share = (event.getDamage() - own.damage()) / event.getDamage();
            }
        }
        boolean attack = attacker != null && (takeSwing(victimId, attacker) || damager instanceof Projectile
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK);
        landing.put(event, new Hit(attacker, source, event.getDamage(), share, attack, trueDamage,
                mythicManager.isTakingTrueDamageTick(victimId), victim.getVelocity()));
    }

    /**
     * Whether a hit is the one an attacker's swing just made. A swing makes one, so an ability
     * going off in the same tick isn't mistaken for it.
     */
    private boolean takeSwing(UUID victimId, Player attacker) {
        Swing swing = swings.get(victimId);
        if (swing == null || attacker == null || swing.tick() != Bukkit.getCurrentTick()
                || !swing.attacker().equals(attacker.getUniqueId())) return false;
        swings.remove(victimId);
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHitLanded(EntityDamageEvent event) {
        Hit hit = landing.remove(event);
        if (hit == null || !(event.getEntity() instanceof Player victim)) return;
        Messages.debug(victim, DebugCategory.COMBAT, (hit.attacker() != null ? "Hit by " + hit.attacker().getName() : "Damaged")
                + " (" + event.getCause() + (hit.trueDamage() ? ", true damage" : "") + "): started at " + format(hit.damage())
                + (event.isCancelled() ? ", cancelled" : ", dealt " + format(dealt(event)) + " at " + format(victim.getHealth()) + " health"));
        if (event.isCancelled()) return;
        UUID victimId = victim.getUniqueId();

        if (!hit.zoneTick()) {
            int tick = Bukkit.getCurrentTick();
            Map<Object, OwnHit> own = ownHits.computeIfAbsent(victimId, k -> new HashMap<>());
            own.values().removeIf(old -> tick - old.tick() >= I_FRAME_TICKS);
            // Vanilla doesn't start the i-frames over for a hit that came through them
            own.merge(hit.source(), new OwnHit(hit.damage(), tick),
                    (old, now) -> new OwnHit(Math.max(old.damage(), now.damage()), old.tick()));
        }

        if (hit.attacker() != null && !hit.attack() && !hit.zoneTick() && dealt(event) > 0
                && event.getCause() != EntityDamageEvent.DamageCause.THORNS) {
            SoundUtils.playAt(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.0f);
        }
    }

    // ==================== STACKING ====================

    /**
     * HIGHEST, so every modifier {@code DamageListener} adds at HIGH - and any invincibility
     * zeroing the hit - is in when the hit is weighed. Registered before it, so its own HIGHEST
     * lethal checks (the totems) see the stacked damage.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStackedHit(EntityDamageEvent event) {
        Hit hit = landing.get(event);
        if (hit == null || !(event.getEntity() instanceof Player victim) || !configManager.isDamageStackingEnabled()) return;
        UUID victimId = victim.getUniqueId();
        Player attacker = hit.attacker();
        noKnockbackTick.remove(victimId);
        if (attacker == null) clientMotionManager.holdVelocity(victim, hit.velocity());

        if (hit.share() < 1) scaleDealt(event, hit.share());
        double before = dealt(event);
        if (event.getCause() == EntityDamageEvent.DamageCause.THORNS || before <= 0) return;

        int tick = Bukkit.getCurrentTick();
        Window window = windows.get(victimId);
        boolean open = window != null && tick - window.startTick < configManager.getDamageStackingWindowTicks();
        double firstPercent = configManager.getDamageStackingFirstHitPercent();
        double stackedPercent = mythicManager.getHandler(AlchemistWandHandler.class).isTaunting(victimId)
                ? configManager.getDamageStackingTauntStackedHitPercent() : configManager.getDamageStackingStackedHitPercent();

        if (attacker == null) {
            String cause = event.getCause().name().toLowerCase().replace('_', ' ');
            if (!open) {
                debug(victim, null, "damage-stacking.debug-ignored", "victim", victim.getName(), "cause", cause);
                return;
            }
            scaleDealt(event, stackedPercent / 100.0);
            debug(victim, null, "damage-stacking.debug-over-time", "victim", victim.getName(), "cause", cause,
                    "percent", format(stackedPercent), "before", format(before), "after", format(dealt(event)));
            return;
        }

        if (hit.trueDamage()) {
            if (!open && !hit.zoneTick()) {
                window = openWindow(victimId, tick);
                takeTop(window, attacker, before);
                window.trueDamage = true;
                window.hits++;
            }
            debug(victim, attacker, "damage-stacking.debug-true-hit", "attacker", attacker.getName(), "damage", format(before));
            return;
        }
        if (!open) window = openWindow(victimId, tick);
        window.hits++;

        if (window.topAttacker == null) {
            takeTop(window, attacker, before);
            scaleDealt(event, firstPercent / 100.0);
            debugFirst(victim, attacker, firstPercent, event);
            return;
        }

        if (hit.share() < 1 && !window.trueDamage && attacker.getUniqueId().equals(window.topAttacker)) {
            if (hit.attack()) keepKnockback(victim, hit);
            if (tick == window.startTick) window.topDamage += before;
            scaleDealt(event, firstPercent / 100.0);
            debugFirst(victim, attacker, firstPercent, event);
            return;
        }

        if (tick == window.startTick && !window.trueDamage && beatsTop(window, attacker, before)) {
            double refund = window.topDamage * (firstPercent - stackedPercent) / 100.0;
            if (refund > 0) CashClashPlayer.setHealth(victim, victim.getHealth() + refund);
            debug(victim, attacker, "damage-stacking.debug-took-over", "attacker", attacker.getName(),
                    "previous", window.topName, "percent", format(stackedPercent), "refund", format(refund));
            takeTop(window, attacker, before);
            scaleDealt(event, firstPercent / 100.0);
            debugFirst(victim, attacker, firstPercent, event);
            return;
        }

        scaleDealt(event, stackedPercent / 100.0);
        if (hit.attack()) keepKnockback(victim, hit);
        debug(victim, attacker, "damage-stacking.debug-stacked", "attacker", attacker.getName(),
                "place", ordinal(window.hits), "percent", format(stackedPercent),
                "before", format(before), "after", format(dealt(event)));
    }

    private Window openWindow(UUID victimId, int tick) {
        Window window = new Window(tick);
        windows.put(victimId, window);
        return window;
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
     * Vanilla's border hurts every tick its victim has no i-frames, for more the further out they
     * are, so 20 blocks out was an instant death. In a game it deals the configured damage at the
     * configured pace instead, wherever outside they are and whatever they wear, never stacked.
     */
    private void dealBorderDamage(EntityDamageEvent event, Player victim) {
        int tick = Bukkit.getCurrentTick();
        Integer last = borderHits.get(victim.getUniqueId());
        if (last != null && tick - last < configManager.getPTPBorderDamageIntervalTicks()) {
            event.setCancelled(true);
            return;
        }
        borderHits.put(victim.getUniqueId(), tick);
        event.setDamage(configManager.getPTPBorderDamage());
        for (EntityDamageEvent.DamageModifier modifier : List.of(EntityDamageEvent.DamageModifier.MAGIC, EntityDamageEvent.DamageModifier.RESISTANCE)) {
            if (event.isApplicable(modifier)) event.setDamage(modifier, 0);
        }
        Messages.debug(victim, DebugCategory.COMBAT, "Outside the border: " + format(dealt(event)) + " damage");
    }

    /**
     * What a hit takes off a player, golden hearts included.
     */
    private static double dealt(EntityDamageEvent event) {
        return event.getFinalDamage() - (event.isApplicable(EntityDamageEvent.DamageModifier.ABSORPTION)
                ? event.getDamage(EntityDamageEvent.DamageModifier.ABSORPTION) : 0);
    }

    /**
     * Scales what a hit deals, after armor and all, by {@code factor}. Armor doesn't reduce in
     * proportion to the damage, so the raw damage is nudged until the final figure lands.
     */
    private static void scaleDealt(EntityDamageEvent event, double factor) {
        if (Math.abs(factor - 1.0) < 1e-6) return;
        double target = dealt(event) * factor;
        for (int i = 0; i < 20 && dealt(event) > 0 && Math.abs(dealt(event) - target) > 1e-4; i++) {
            event.setDamage(event.getDamage() * target / dealt(event));
        }
    }

    // ==================== KNOCKBACK ====================

    /**
     * The victim keeps whatever speed they have: a hit's own knockback (there can be two, the hit's
     * and a sprint's) is refused and the server's idea of their speed isn't sent.
     */
    private void keepKnockback(Player victim, Hit hit) {
        noKnockbackTick.put(victim.getUniqueId(), Bukkit.getCurrentTick());
        clientMotionManager.holdVelocity(victim, hit.velocity());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStackedKnockback(EntityKnockbackByEntityEvent event) {
        Integer tick = noKnockbackTick.get(event.getEntity().getUniqueId());
        if (tick != null && tick == Bukkit.getCurrentTick()) event.setCancelled(true);
    }

    /**
     * Damage redirected to a taunting Alchemist and an Electric Eel's chain hits. A redirected
     * arrow's knockback has no entity behind it, hence the broader event.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageOnlyKnockback(EntityKnockbackEvent event) {
        if (mythicManager.isTakingDamageOnly(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        windows.remove(id);
        ownHits.remove(id);
        swings.remove(id);
        noKnockbackTick.remove(id);
        debugLines.remove(id);
        borderHits.remove(id);
    }

    // ==================== DEBUG CHAT ====================

    private void debugFirst(Player victim, Player attacker, double percent, EntityDamageEvent event) {
        debug(victim, attacker, "damage-stacking.debug-first", "attacker", attacker.getName(),
                "percent", format(percent), "damage", format(dealt(event)));
    }

    private void debug(Player victim, Player attacker, String key, String... placeholders) {
        Messages.debug(victim, DebugCategory.COMBAT, "Stacking: " + key.substring(key.indexOf("debug-") + 6)
                + " - " + String.join(" ", placeholders));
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
        return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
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
