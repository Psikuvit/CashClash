package me.psikuvit.cashClash.manager.items.armor;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.manager.items.custom.OrbOfGravitationHandler;

import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.HudSegment;
import me.psikuvit.cashClash.manager.items.mythic.WardenGlovesHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dragon Set - fully-charged melee hits charge Dragon Scales (up to the configured max).
 * Sneaking while looking at a target consumes one scale to Dragon Rush:
 * - teammate: a repositioning dash that leaves both players briefly invincible
 * - enemy: next melee hit deals bonus damage
 * Killing with the set grants Strength for a few seconds.
 * With all scales charged, sneaking launches Dragon Outrage: the player is sent ~5 blocks into
 * the air, falls back down, and the storm releases on impact - no fall damage from the landing.
 */
public class DragonSetHandler extends ArmorSetHandler {

    /** Minimum gap between two Dragon Rush reminder playbacks for the same player. */
    private static final long RUSH_INDICATOR_INTERVAL_MS = 5_000L;
    // Ticks after a Dragon Outrage launch before standing on the ground counts as landing (the
    // launch tick itself still reads on-ground), and how long after landing its fall is still forgiven
    private static final int OUTRAGE_LIFTOFF_TICKS = 3;
    private static final long OUTRAGE_FALL_GRACE_MS = 1_000L;

    private final Set<UUID> sneakReady = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> dragonScales; // Player -> charged scales (max 3)
    private final Map<UUID, Integer> dragonHitCount; // Player -> fully-charged melee hits toward next scale
    private final Map<UUID, Long> dragonRushDamageBuff; // Player -> expiry of +25% rush damage buff
    private final Set<UUID> dragonRushInvincible; // Players invincible from a teammate Dragon Rush
    private final Set<UUID> dragonRushIndicators; // Players with an active Dragon Rush reminder
    private final Map<UUID, Long> nextRushIndicatorAt; // Player -> earliest epoch millis the reminder may replay
    private final Set<UUID> dragonOutrageIndicators; // Players with an active Dragon Outrage reminder
    private final Set<UUID> dragonOutrageActive; // Players mid Dragon Outrage flight (launch -> landing)
    private final Map<UUID, Long> outrageLandedAt = new ConcurrentHashMap<>(); // Player -> when their last Outrage landed

    public DragonSetHandler(CustomArmorManager manager) {
        super(manager);
        this.dragonScales = new ConcurrentHashMap<>();
        this.dragonHitCount = new ConcurrentHashMap<>();
        this.dragonRushDamageBuff = new ConcurrentHashMap<>();
        this.dragonRushInvincible = ConcurrentHashMap.newKeySet();
        this.dragonRushIndicators = ConcurrentHashMap.newKeySet();
        this.nextRushIndicatorAt = new ConcurrentHashMap<>();
        this.dragonOutrageIndicators = ConcurrentHashMap.newKeySet();
        this.dragonOutrageActive = ConcurrentHashMap.newKeySet();
    }

    public boolean hasDragonSet(Player player) {
        boolean hasChest = false, hasBoots = false, hasHelmet = false;
        for (CustomArmorItem ca : getEquippedCustomArmor(player)) {
            if (ca == CustomArmorItem.DRAGON_CHESTPLATE) hasChest = true;
            if (ca == CustomArmorItem.DRAGON_BOOTS) hasBoots = true;
            if (ca == CustomArmorItem.DRAGON_HELMET) hasHelmet = true;
        }
        return hasChest && hasBoots && hasHelmet;
    }

    public int getDragonScales(Player player) {
        return dragonScales.getOrDefault(player.getUniqueId(), 0);
    }

    /**
     * Drops a player's charged scales and the hits counted toward the next one.
     */
    public void resetCharges(UUID uuid) {
        dragonScales.remove(uuid);
        dragonHitCount.remove(uuid);
    }

    public int getMaxDragonScales() {
        return cfg.getDragonMaxScales();
    }

    /**
     * The charged scales, and - until they're all charged - the fully-charged hits counted
     * toward the next one.
     */
    @Override
    public List<HudSegment> hudSegments(Player player) {
        if (!hasDragonSet(player)) return List.of();

        int scales = getDragonScales(player);
        int maxScales = cfg.getDragonMaxScales();
        List<HudSegment> segments = new ArrayList<>();
        segments.add(new HudSegment(hudText("dragon-scales",
                "scales", String.valueOf(scales), "max", String.valueOf(maxScales)), false));
        if (scales < maxScales) {
            segments.add(new HudSegment(hudText("dragon-hits",
                    "hits", String.valueOf(dragonHitCount.getOrDefault(player.getUniqueId(), 0)),
                    "max", String.valueOf(cfg.getDragonHitsForScale())), false));
        }
        return segments;
    }

    private void setDragonScales(Player player, int amount) {
        dragonScales.put(player.getUniqueId(), Math.min(cfg.getDragonMaxScales(), amount));
        if (amount >= cfg.getDragonMaxScales()) {
            startDragonOutrageIndicator(player);
        }
    }

    public boolean consumeDragonScale(Player player) {
        if (getDragonScales(player) <= 0) {
            return false;
        }
        setDragonScales(player, getDragonScales(player) - 1);
        return true;
    }

    /**
     * Charge a Dragon Scale on fully-charged hits: melee, and - while {@code bow-hits-count} is on
     * - ranged ones ({@link #countsAsRangedHit}).
     *
     * @param damager what dealt the hit: the player for melee, or their arrow or thrown trident
     */
    public void handleDragonHit(Player player, Entity damager) {
        if (!hasDragonSet(player)) return;
        boolean counts = damager instanceof AbstractArrow projectile ? countsAsRangedHit(projectile) : damager.equals(player) && isFullyChargedMelee(player);
        if (!counts) return;
        if (getDragonScales(player) >= cfg.getDragonMaxScales()) return;

        int hits = dragonHitCount.getOrDefault(player.getUniqueId(), 0) + 1;
        Messages.debug(player, DebugCategory.ARMOR, "Dragon hit " + hits + " of " + cfg.getDragonHitsForScale() + " by "
                + damager.getType() + ", " + getDragonScales(player) + " scale(s) charged");
        if (hits >= cfg.getDragonHitsForScale()) {
            setDragonScales(player, getDragonScales(player) + 1);
            dragonHitCount.put(player.getUniqueId(), 0);
            SoundUtils.play(player, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.6f, 1.6f);
            Messages.send(player, "armor.dragon-scale-charged", "scales", String.valueOf(getDragonScales(player)));
        } else {
            dragonHitCount.put(player.getUniqueId(), hits);
        }

        startDragonRushIndicator(player);
    }

    /**
     * Whether a projectile hit counts toward a scale while {@code bow-hits-count} is on: a bow
     * arrow drawn to {@code combat.fully-charged-threshold}, and every bolt from a crossbow,
     * plain or mythic, and every thrown trident - neither fires before it's fully charged. A
     * Bullseye storm's burst arrows never count, and a thrown trident counts once per throw.
     */
    private boolean countsAsRangedHit(AbstractArrow projectile) {
        if (!cfg.isDragonBowHitsEnabled()) return false;

        PersistentDataContainer pdc = projectile.getPersistentDataContainer();
        if (projectile instanceof Trident) {
            if (pdc.has(Keys.DRAGON_SCALE_HIT, PersistentDataType.BYTE)) return false;
            pdc.set(Keys.DRAGON_SCALE_HIT, PersistentDataType.BYTE, (byte) 1);
            return true;
        }
        if (pdc.has(Keys.BULLSEYE_STORM_SOURCE, PersistentDataType.STRING)) return false;

        ItemStack weapon = projectile.getWeapon();
        if (weapon == null) return false;
        return weapon.getType() == Material.CROSSBOW
                || weapon.getType() == Material.BOW && pdc.has(Keys.FULLY_CHARGED_ARROW, PersistentDataType.BYTE);
    }

    /**
     * The teammate or enemy a Dragon Rush (or its reminder) is aimed at - the same look-at check
     * Blink Swap uses, with its own {@code rush-hitbox-size} - or null.
     */
    private LivingEntity rushTarget(Player player) {
        return AbilityTargets.lookedAt(player, cfg.getDragonRushRange(), cfg.getDragonRushHitboxSize(),
                entity -> AbilityTargets.isAlly(player, entity) || AbilityTargets.isEnemy(player, entity));
    }

    /**
     * Dragon Rush: consume a scale to dash to a target in line of sight.
     */
    public void onDragonRush(Player player) {
        if (!hasDragonSet(player) || player.getGameMode() == GameMode.SPECTATOR) return;

        UUID id = player.getUniqueId();

        LivingEntity rushTarget = rushTarget(player);
        Messages.debug(player, DebugCategory.ARMOR, "Dragon Rush at " + (rushTarget != null ? rushTarget.getName() : "nobody")
                + " with " + getDragonScales(player) + " scale(s)");
        if (rushTarget == null) {
            failDragonRush(player);
            return;
        }
        boolean teammate = AbilityTargets.isAlly(player, rushTarget);

        if (!consumeDragonScale(player)) {
            Messages.send(player, "armor.dragon-need-scale");
            return;
        }

        dragonRushIndicators.remove(id);

        Messages.send(player, "armor.dragon-scale-used", "scales", String.valueOf(getDragonScales(player)));

        Location destination = rushTarget.getLocation();
        Vector direction = destination.toVector().subtract(player.getLocation().toVector()).normalize();

        player.setFlying(false);
        player.setAllowFlight(false);
        CashClashPlugin.getInstance().getCustomItemManager().getHandler(OrbOfGravitationHandler.class).releaseOnTeleport(player, rushTarget);

        if (teammate) {
            // Teammate rush: land just short of the target, both players briefly invincible
            Location startLocation = player.getLocation().clone();
            destination.subtract(direction.multiply(1.5));
            ParticleUtils.dragonRushCircle(startLocation, Color.fromRGB(200, 150, 255), 1.2f);
            player.teleport(destination);
            ParticleUtils.dragonRushCircle(destination, Color.fromRGB(200, 150, 255), 1.2f);
            SoundUtils.play(player, Sound.ENTITY_ENDERMAN_TELEPORT, 2.5f, 1.5f);

            grantRushInvincibility(player, rushTarget);
        } else {
            // Enemy rush: teleport onto the target and empower the next melee hit
            ParticleUtils.dragonRushCircle(player.getLocation(), Color.fromRGB(140, 0, 255), 1.5f);
            player.teleport(destination);
            ParticleUtils.dragonRushCircle(destination, Color.fromRGB(140, 0, 255), 1.5f);
            SoundUtils.play(player, Sound.ENTITY_ENDERMAN_TELEPORT, 2.0f, 0.1f);

            dragonRushDamageBuff.put(player.getUniqueId(), System.currentTimeMillis() + (cfg.getDragonRushBuffSeconds() * 1000L));
            Messages.send(player, "armor.dragon-rush-empowered");
        }
    }

    /**
     * Makes both ends of a teammate rush briefly untouchable, then tells them when it lapses. A
     * practice-range piglin teammate is made invulnerable directly - only players go through the
     * damage listener's invincibility checks.
     */
    private void grantRushInvincibility(Player player, LivingEntity teammate) {
        int seconds = cfg.getDragonRushTeammateInvincibilitySeconds();

        dragonRushInvincible.add(player.getUniqueId());
        dragonRushInvincible.add(teammate.getUniqueId());
        if (!(teammate instanceof Player)) teammate.setInvulnerable(true);

        Messages.send(player, "armor.dragon-rush-invincibility", "seconds", String.valueOf(seconds));
        if (teammate instanceof Player teammatePlayer) {
            Messages.send(teammatePlayer, "armor.dragon-rush-invincibility", "seconds", String.valueOf(seconds));
        }

        SchedulerUtils.runTaskLater(() -> {
            dragonRushInvincible.remove(player.getUniqueId());
            dragonRushInvincible.remove(teammate.getUniqueId());
            Messages.send(player, "armor.dragon-rush-invincibility-ended");
            if (teammate instanceof Player teammatePlayer) {
                Messages.send(teammatePlayer, "armor.dragon-rush-invincibility-ended");
            } else {
                teammate.setInvulnerable(false);
            }
        }, seconds * 20L);
    }

    /**
     * Whether a player is currently invincible from a teammate Dragon Rush.
     */
    public boolean isDragonRushInvincible(UUID uuid) {
        return dragonRushInvincible.contains(uuid);
    }

    /**
     * Failed Dragon Rush: just a quiet sound - no cooldown, so the player can re-aim and try
     * again straight away.
     */
    private void failDragonRush(Player player) {
        SoundUtils.play(player, Sound.ENTITY_ENDERMAN_TELEPORT, 0.4f, 0.4f);
    }

    /**
     * Apply the empowered Dragon Rush strike if the damage buff is active.
     */
    public void onDragonRushHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;

        UUID uuid = player.getUniqueId();
        if (!dragonRushDamageBuff.containsKey(uuid)) return;

        long expireTime = dragonRushDamageBuff.get(uuid);
        if (System.currentTimeMillis() > expireTime) {
            dragonRushDamageBuff.remove(uuid);
            return;
        }

        event.setDamage(event.getDamage() * (1.0 + cfg.getDragonRushDamagePercent()));
        Messages.send(player, "armor.dragon-rush-empowered-strike");
        dragonRushDamageBuff.remove(uuid);
    }

    /**
     * Show periodic reminders (purple target ring) while the player has scales and is
     * aiming at a valid rush target. Rate-limited to one playback every
     * {@link #RUSH_INDICATOR_INTERVAL_MS} - every landed hit calls in here, so without the
     * throttle a fast attacker retriggers the reminder almost continuously.
     */
    public void startDragonRushIndicator(Player player) {
        UUID uuid = player.getUniqueId();
        if (dragonRushIndicators.contains(uuid)) {
            return;
        }

        long now = System.currentTimeMillis();
        Long nextAllowed = nextRushIndicatorAt.get(uuid);
        if (nextAllowed != null && now < nextAllowed) {
            return;
        }
        nextRushIndicatorAt.put(uuid, now + RUSH_INDICATOR_INTERVAL_MS);

        dragonRushIndicators.add(uuid);

        for (int i = 0; i < 3; i++) {
            long delay = i * 100L;
            SchedulerUtils.runTaskLater(() -> {
                if (!player.isOnline()
                        || !hasDragonSet(player)
                        || getDragonScales(player) <= 0
                        || getDragonScales(player) >= cfg.getDragonMaxScales()) {
                    dragonRushIndicators.remove(uuid);
                    return;
                }
                LivingEntity target = rushTarget(player);
                if (target != null) showDragonRushIndicator(player, target);
            }, delay);
        }

        SchedulerUtils.runTaskLater(() -> dragonRushIndicators.remove(uuid), 300L);
    }

    /**
     * Draw a purple circle under the rush target and play a heartbeat sound.
     */
    public void showDragonRushIndicator(Player player, LivingEntity target) {
        Location center = target.getLocation().clone().add(0, 0.1, 0);
        for (int i = 0; i < 12; i++) {
            double angle = 2 * Math.PI * i / 12;
            double x = Math.cos(angle) * 1.2;
            double z = Math.sin(angle) * 1.2;
            ParticleUtils.spawnDust(center.clone().add(x, 0.9, z), Color.fromRGB(140, 0, 255), 0.8f, 1);
        }
        SoundUtils.play(player, Sound.ENTITY_WARDEN_HEARTBEAT, 0.5f, 0.7f);
    }

    /**
     * Show a dark-purple ring around the player when all scales are charged and
     * Dragon Outrage is available.
     */
    public void startDragonOutrageIndicator(Player player) {
        UUID uuid = player.getUniqueId();
        if (dragonOutrageIndicators.contains(uuid)) {
            return;
        }
        dragonOutrageIndicators.add(uuid);

        for (int i = 0; i < 3; i++) {
            long delay = i * 100L;
            SchedulerUtils.runTaskLater(() -> {
                if (!player.isOnline()
                        || !hasDragonSet(player)
                        || getDragonScales(player) < cfg.getDragonMaxScales()) {
                    dragonOutrageIndicators.remove(uuid);
                    return;
                }
                Location center = player.getLocation().clone().add(0, 0.9, 0);
                for (int j = 0; j < 16; j++) {
                    double angle = 2 * Math.PI * j / 16;
                    double x = Math.cos(angle);
                    double z = Math.sin(angle);
                    ParticleUtils.spawnDust(center.clone().add(x, 0, z), Color.fromRGB(80, 0, 120), 1.2f, 1);
                }
                SoundUtils.play(player, Sound.ENTITY_WARDEN_HEARTBEAT, 0.5f, 0.6f);
            }, delay);
        }

        SchedulerUtils.runTaskLater(() -> dragonOutrageIndicators.remove(uuid), 300L);
    }

    /**
     * Whether Dragon Rush/Outrage is currently blocked by another exclusive ability - same
     * cross-ability guards {@link BunnyShoesHandler} checks before activating.
     */
    /** Sneak-start marks a Dragon activation as pending; it only fires on release, like Bunny Shoes. */
    public void markSneakReady(UUID id) {
        sneakReady.add(id);
    }

    /** Consumes the pending sneak; false if another ability cancelled it (or it never started). */
    public boolean consumeSneakReady(UUID id) {
        return sneakReady.remove(id);
    }

    public void cancelPendingSneak(UUID id) {
        sneakReady.remove(id);
    }

    public boolean isBlockedByOtherAbility(UUID id) {
        if (manager.isMythicShiftLocked(id)) return true;
        if (CashClashPlugin.getInstance().getMythicItemManager().getHandler(AlchemistWandHandler.class).isTaunting(id)) return true;
        return CashClashPlugin.getInstance().getMythicItemManager().getHandler(WardenGlovesHandler.class).isRisingFuryActive(id);
    }

    /**
     * Dragon Outrage: with all scales charged, sneak to launch ~5 blocks into the air. The
     * storm releases on landing (see {@link #onDragonOutrageLanding}), which also cancels the
     * fall damage from that landing.
     */
    public void startDragonOutrage(Player player) {
        if (!hasDragonSet(player) || player.getGameMode() == GameMode.SPECTATOR) return;
        if (getDragonScales(player) < cfg.getDragonMaxScales()) return;

        UUID uuid = player.getUniqueId();
        if (dragonOutrageActive.contains(uuid)) return;

        setDragonScales(player, 0);
        dragonOutrageIndicators.remove(uuid);
        dragonOutrageActive.add(uuid);
        Messages.debug(player, DebugCategory.ARMOR, "Dragon Outrage launched");

        Messages.send(player, "armor.dragon-outrage-activated");
        SoundUtils.play(player, Sound.ENTITY_WITHER_AMBIENT, 1.0f, 1.0f);

        // Send the player ~5 blocks up; gravity brings them back down naturally
        player.setVelocity(new Vector(0, 1.2, 0));
        watchOutrageLanding(player);
    }

    /**
     * Releases the storm the moment a Dragon Outrage flight touches down, whatever the landing -
     * going by fall damage alone, a hit that knocked the player onto a ledge too low to hurt
     * them threw the scales away for nothing. Knockback can't change the flight either
     * ({@link #isInDragonOutrage}).
     */
    private void watchOutrageLanding(Player player) {
        UUID uuid = player.getUniqueId();
        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int ticks;

            @Override
            public void run() {
                if (!dragonOutrageActive.contains(uuid)) {
                    cancel();
                    return;
                }
                if (!player.isOnline() || player.isDead()) {
                    dragonOutrageActive.remove(uuid);
                    cancel();
                    return;
                }
                if (isStuck(player)) {
                    cancelOutrage(player);
                    cancel();
                    return;
                }
                if (++ticks > OUTRAGE_LIFTOFF_TICKS && player.isOnGround()) {
                    land(player);
                    cancel();
                }
            }
        }, 1L, 1L);
    }

    /**
     * Ends a Dragon Outrage flight without its storm: pulled by a Flamebringer pull or an Orb of
     * Gravitation, or stuck in a web, water or lava. The scales stay spent.
     */
    public void cancelOutrage(LivingEntity entity) {
        if (!(entity instanceof Player player) || !dragonOutrageActive.remove(player.getUniqueId())) return;
        Messages.debug(player, DebugCategory.ARMOR, "Dragon Outrage stopped without its storm - pulled or stuck");
        Messages.send(player, "armor.dragon-outrage-stopped");
        SoundUtils.play(player, Sound.ENTITY_RAVAGER_STUNNED, 1.0f, 1.0f);
    }

    private static boolean isStuck(Player player) {
        if (player.isInWater() || player.isInLava()) return true;
        return player.getLocation().getBlock().getType() == Material.COBWEB
                || player.getEyeLocation().getBlock().getType() == Material.COBWEB;
    }

    /**
     * Whether a player is mid Dragon Outrage flight, where knockback doesn't move them.
     */
    public boolean isInDragonOutrage(UUID uuid) {
        return dragonOutrageActive.contains(uuid);
    }

    /**
     * Cancel fall damage and release the storm when a player lands from Dragon Outrage. The
     * landing watcher may have released it a moment earlier - the fall damage is cancelled then
     * too.
     */
    public void onDragonOutrageLanding(EntityDamageEvent event, Player player) {
        UUID uuid = player.getUniqueId();
        if (dragonOutrageActive.contains(uuid)) {
            event.setCancelled(true);
            land(player);
        } else if (outrageLandedAt.getOrDefault(uuid, 0L) > System.currentTimeMillis() - OUTRAGE_FALL_GRACE_MS) {
            event.setCancelled(true);
        }
    }

    private void land(Player player) {
        UUID uuid = player.getUniqueId();
        if (!dragonOutrageActive.remove(uuid)) return;
        outrageLandedAt.put(uuid, System.currentTimeMillis());
        Messages.debug(player, DebugCategory.ARMOR, "Dragon Outrage landed - storm released");
        dragonOutrageExplosion(player, player.getLocation());
    }

    /**
     * Massive landing explosion for Dragon Outrage: expanding sphere, ground shockwave,
     * and damage to enemies within a 5x3x5 box.
     */
    public void dragonOutrageExplosion(Player player, Location location) {
        World world = location.getWorld();
        if (world == null) return;

        SoundUtils.playAt(location, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.7f);
        SoundUtils.playAt(location, Sound.ENTITY_ENDER_DRAGON_GROWL, 3.0f, 0.8f);
        SoundUtils.playAt(location, Sound.ENTITY_WITHER_BREAK_BLOCK, 1.5f, 0.8f);

        Color purple = Color.fromRGB(140, 60, 220);
        Color black = Color.fromRGB(20, 0, 30);

        double density = cfg.getDragonOutrageParticleDensity();
        int spherePoints = (int) Math.round(40 * density);
        int ringPoints = (int) Math.round(40 * density);
        int columnPoints = (int) Math.round(15 * density);
        BukkitTask explosionTask = SchedulerUtils.runTaskTimer(() -> {
            // Expanding purple/black sphere
            for (int i = 0; i < spherePoints; i++) {
                double x = (Math.random() - 0.5) * 8;
                double y = Math.random() * 5;
                double z = (Math.random() - 0.5) * 8;
                Location particle = location.clone().add(x, y, z);
                ParticleUtils.spawnDust(particle, purple, 2.0f, 1, 0.05);
                ParticleUtils.spawnDust(particle, black, 2.5f, 1);
            }

            // Ground shockwave ring
            for (int i = 0; i < ringPoints; i++) {
                double angle = Math.PI * 2 * i / ringPoints;
                double x = Math.cos(angle) * 3.5;
                double z = Math.sin(angle) * 3.5;
                ParticleUtils.spawnDust(location.clone().add(x, 0.1, z), purple, 2.0f, 1);
            }

            // Vertical energy column
            for (int i = 0; i < columnPoints; i++) {
                double y = Math.random() * 4;
                ParticleUtils.spawnDust(location.clone().add(0, y, 0), black, 2.5f, 1);
            }
        }, 0L, 1L);

        SchedulerUtils.runTaskLater(() -> {
            if (explosionTask != null) {
                explosionTask.cancel();
            }
        }, 10L);

        for (Entity entity : world.getNearbyEntities(location, 5, 3, 5)) {
            if (!(entity instanceof LivingEntity target) || !AbilityTargets.isEnemy(player, target)) continue;

            manager.damageWith(player, EquipmentSlot.CHEST, target, cfg.getDragonOutrageDamage());

            Vector knockback = target.getLocation()
                    .toVector()
                    .subtract(location.toVector())
                    .normalize()
                    .multiply(1.5);
            knockback.setY(0.6);
            target.setVelocity(knockback);
        }
    }

    /**
     * Dragon kill effect: Strength + a swirling Dragon Fury veil.
     */
    public void onPlayerKillDragon(Player killer) {
        grantKillStrength(killer, cfg.getDragonKillStrengthDuration() * 20);
    }

    /**
     * An assist on a kill grants the kill's Strength for {@code assist-strength-duration-percent}
     * (half) of its duration.
     */
    public void onPlayerAssistDragon(Player assister) {
        grantKillStrength(assister, (int) Math.round(cfg.getDragonKillStrengthDuration() * 20 * cfg.getDragonAssistStrengthPercent() / 100.0));
    }

    private void grantKillStrength(Player killer, int durationTicks) {
        if (!hasDragonSet(killer) || durationTicks <= 0) return;

        CashClashPlayer.applyEffect(killer, PotionEffectType.STRENGTH, durationTicks, cfg.getDragonKillStrengthLevel());
        SoundUtils.play(killer, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.4f, 1.6f);

        Color purple = Color.fromRGB(160, 40, 255);
        for (int tick = 0; tick < 10; tick++) {
            final int currentTick = tick;
            SchedulerUtils.runTaskLater(() -> {
                if (!killer.isOnline()) return;
                double progress = currentTick / 9.0;
                double y = progress * 1.8;
                for (int i = 0; i < 12; i++) {
                    double angle = (Math.PI * 2 * i / 12.0) + (progress * Math.PI * 6);
                    double x = Math.cos(angle) * 0.45;
                    double z = Math.sin(angle) * 0.45;
                    Location particleLoc = killer.getLocation().clone().add(x, y, z);
                    ParticleUtils.dragonFuryVeil(particleLoc, purple);
                }
            }, tick);
        }

        Messages.send(killer, "armor.dragon-kill-buff");
    }

    @Override
    public void cleanup() {
        sneakReady.clear();
        dragonScales.clear();
        dragonHitCount.clear();
        dragonRushDamageBuff.clear();
        dragonRushInvincible.clear();
        dragonRushIndicators.clear();
        nextRushIndicatorAt.clear();
        dragonOutrageIndicators.clear();
        dragonOutrageActive.clear();
        outrageLandedAt.clear();
    }

    @Override
    public void resetRoundTracking() {
        dragonScales.clear();
        dragonHitCount.clear();
        dragonRushDamageBuff.clear();
        dragonRushInvincible.clear();
        dragonRushIndicators.clear();
        nextRushIndicatorAt.clear();
        dragonOutrageIndicators.clear();
        dragonOutrageActive.clear();
        outrageLandedAt.clear();
    }
}
