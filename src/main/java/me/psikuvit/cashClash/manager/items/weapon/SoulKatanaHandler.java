package me.psikuvit.cashClash.manager.items.weapon;

import me.psikuvit.cashClash.manager.items.armor.DeathmaulerSetHandler;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.HealingMarkUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Soul Katana - Phantom Slice: shift + right-click launches the player into a dash
 * that resolves on landing. Every enemy within the forward cone takes flat ability
 * damage (armor/effects zeroed through the transient phantom-slice flag) plus a
 * healing-reduction debuff shown by a rotating soul mark. Also hooks the Deathmauler
 * soul-burst and the Dragon-scale armor counters on a strike.
 */
public class SoulKatanaHandler extends WeaponItemHandler {

    private final Set<UUID> phantomSliceDamageActive;
    private final Map<UUID, Boolean> soulKatanaDashing;
    private final Map<UUID, Boolean> soulKatanaLeftGround;
    private final Map<UUID, Location> soulKatanaLastLocations;
    private final Map<UUID, BukkitTask> soulKatanaTrailTasks;

    public SoulKatanaHandler(WeaponItemManager manager) {
        super(manager);
        this.phantomSliceDamageActive = new HashSet<>();
        this.soulKatanaDashing = new HashMap<>();
        this.soulKatanaLeftGround = new HashMap<>();
        this.soulKatanaLastLocations = new HashMap<>();
        this.soulKatanaTrailTasks = new HashMap<>();
    }

    /**
     * Right-click Phantom Slice: launches the player into a dash. The strike does not
     * resolve on a timer - it lands once the player leaves the ground and touches back down
     * (see {@link #handleSoulKatanaLand(Player)}).
     */
    public void usePhantomSlice(Player player) {
        UUID uuid = player.getUniqueId();
        if (isDashing(uuid) || cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.SOUL_KATANA_PHANTOM_SLICE)) {
            return;
        }

        double leap = cfg.getSoulKatanaLeapDistance();
        Vector dir = player.getLocation().getDirection().normalize();
        player.setVelocity(dir.multiply(leap * 0.2).setY(0.4));

        Messages.send(player, "customitem.soul-katana-slice");
        SoundUtils.play(player, Sound.ENTITY_PHANTOM_FLAP, 1.0f, 1.5f);

        soulKatanaDashing.put(uuid, true);
        soulKatanaLeftGround.put(uuid, false);
        startSoulKatanaDashTrail(player);
    }

    /**
     * Called from MoveListener while a player is dashing: tracks leaving the ground and resolves
     * the Phantom Slice strike on landing - every enemy within the strike reach in the forward
     * cone takes flat ability damage (armor/effects zeroed via {@link #isPhantomSliceDamage(UUID)})
     * plus the healing-reduction debuff.
     */
    public void handleSoulKatanaLand(Player player) {
        UUID id = player.getUniqueId();
        if (!soulKatanaDashing.containsKey(id)) return;

        if (!player.isOnGround()) {
            soulKatanaLeftGround.put(id, true);
            return;
        }
        if (!soulKatanaLeftGround.getOrDefault(id, false)) return;

        double reach = cfg.getSoulKatanaStrikeRadius();
        int debuffDuration = cfg.getSoulKatanaHealingReductionDurationSeconds();
        double healingMultiplier = 1.0 - cfg.getSoulKatanaHealingReductionPercent() / 100.0;

        Vector playerDirection = player.getLocation().getDirection().normalize();
        for (LivingEntity target : AbilityTargets.enemiesNear(player, player.getLocation(), reach, reach, reach)) {
            Vector delta = target.getLocation().toVector().subtract(player.getLocation().toVector());
            if (delta.lengthSquared() <= 0.0001) continue;
            Vector directionToTarget = delta.normalize();
            double dot = playerDirection.dot(directionToTarget);
            if (player.getLocation().distance(target.getLocation()) > reach || dot <= 0.3) continue;

            dealPhantomSliceDamage(target, player);
            armorManager.getHandler(DeathmaulerSetHandler.class).tryDeathmaulerSoulBurst(player, target);
            armorManager.getHandler(DragonSetHandler.class).handleDragonHit(player, player);
            SoundUtils.playAt(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.0f);

            if (target instanceof Player victim) {
                CashClashPlayer.reduceHealing(victim, healingMultiplier, debuffDuration);
                startSoulKatanaHealingMark(victim);
            }
        }

        // Forward arc burst marking the end of the dash
        Location center = player.getLocation();
        Vector facing = player.getLocation().getDirection().normalize();
        for (double angle = -90; angle <= 90; angle += 9) {
            Vector particleDirection = facing.clone().rotateAroundY(Math.toRadians(angle));
            Location particleLocation = center.clone().add(0, 1.8, 0).add(particleDirection.multiply(2.9));
            ParticleUtils.spawnDust(particleLocation, Color.fromRGB(120, 220, 255), 1.5f, 5, 0.12);
            ParticleUtils.spawnDust(particleLocation, Color.fromRGB(30, 120, 255), 1.3f, 3, 0.08);
        }
        SoundUtils.playAt(player.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 2.5f);

        endSoulKatanaDash(player);
    }

    /**
     * Direct damage call still fires a real EntityDamageByEntityEvent for kill attribution;
     * the transient flag lets DamageListener zero this hit's armor/effect modifiers. I-frames
     * don't stop it.
     */
    private void dealPhantomSliceDamage(LivingEntity target, Player attacker) {
        double damage = cfg.getSoulKatanaStrikeDamage();
        target.setNoDamageTicks(0);
        phantomSliceDamageActive.add(attacker.getUniqueId());
        try {
            target.damage(damage, attacker);
        } finally {
            phantomSliceDamageActive.remove(attacker.getUniqueId());
        }
    }

    /**
     * Dust + end-rod trail behind the dashing player, self-cancelling when the dash ends.
     */
    private void startSoulKatanaDashTrail(Player player) {
        UUID id = player.getUniqueId();
        soulKatanaLastLocations.put(id, player.getLocation().clone());
        BukkitTask task = SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int ticksOnGround;

            @Override
            public void run() {
                // A dash that never got off the ground has no landing to end it
                if (player.isOnGround() && !soulKatanaLeftGround.getOrDefault(id, false)
                        && ++ticksOnGround > cfg.getSoulKatanaTakeoffTicks()) {
                    endSoulKatanaDash(player);
                    return;
                }
                if (!player.isOnline() || !soulKatanaDashing.containsKey(id)) {
                    cancel();
                    soulKatanaTrailTasks.remove(id);
                    soulKatanaLastLocations.remove(id);
                    return;
                }
                if (isStuck(player)) {
                    interruptDash(player);
                    return;
                }
                Location last = soulKatanaLastLocations.get(id);
                Location current = player.getLocation().clone();
                if (last != null) {
                    Vector delta = current.toVector().subtract(last.toVector());
                    if (delta.lengthSquared() > 0.0001) {
                        // particles trail behind the movement
                        Location particleLoc = last.clone().add(0, 1, 0).subtract(delta.normalize().multiply(0.5));
                        ParticleUtils.spawnDust(particleLoc, Color.fromRGB(120, 220, 255), 1.3f, 8, 0.15);
                        ParticleUtils.spawn(Particle.END_ROD, particleLoc, 3, 0.1);
                    }
                }
                soulKatanaLastLocations.put(id, current);
            }
        }, 0L, 1L);
        soulKatanaTrailTasks.put(id, task);
    }

    /**
     * Rotating soul mark over a marked target's head, shown for as long as the healing-reduction
     * debuff lasts - see {@link HealingMarkUtils}.
     */
    private void startSoulKatanaHealingMark(Player target) {
        Messages.send(target, "customitem.soul-katana-healing-reduced", "percent", String.valueOf(cfg.getSoulKatanaHealingReductionPercent()));
        Messages.debug(target, DebugCategory.EFFECTS,"Soul Katana mark: " + cfg.getSoulKatanaHealingMarkParticleCount() + " sculk soul(s) per point");
        HealingMarkUtils.show(target, Particle.SCULK_SOUL, cfg.getSoulKatanaHealingMarkSpread(),
                cfg.getSoulKatanaHealingMarkParticleCount(), Sound.BLOCK_SCULK_SENSOR_CLICKING, "customitem.soul-katana-healing-restored");
    }

    /**
     * Ends a Phantom Slice dash without its strike - on death or a teleport (the void, the
     * practice range's knock-out), so it doesn't land wherever the player turns up next. The
     * cooldown starts here, however the dash ended.
     */
    public void endSoulKatanaDash(Player player) {
        UUID id = player.getUniqueId();
        if (soulKatanaDashing.remove(id) != null) {
            cooldownManager.setCooldownSeconds(id, CooldownManager.Keys.SOUL_KATANA_PHANTOM_SLICE, cfg.getSoulKatanaCooldownSeconds());
            player.setCooldown(Keys.SOUL_KATANA_COOLDOWN_GROUP, cfg.getSoulKatanaCooldownSeconds() * 20);
        }
        soulKatanaLeftGround.remove(id);
        BukkitTask task = soulKatanaTrailTasks.remove(id);
        if (task != null) task.cancel();
        soulKatanaLastLocations.remove(id);
    }

    public boolean isDashing(UUID id) {
        return soulKatanaDashing.containsKey(id);
    }

    /**
     * Stops a Phantom Slice dash dead, without its strike: water, lava or a web, an Orb of
     * Gravitation or Flamebringer pull, Carl's axe throw or a Goblin Spear charge caught them.
     */
    public void interruptDash(LivingEntity entity) {
        if (!(entity instanceof Player player) || !isDashing(player.getUniqueId())) return;
        endSoulKatanaDash(player);
        player.setVelocity(new Vector(0, Math.min(0, player.getVelocity().getY()), 0));
        Messages.send(player, "customitem.soul-katana-dash-stopped");
        SoundUtils.play(player, Sound.ENTITY_PHANTOM_HURT, 1.0f, 0.8f);
        Messages.debug(player, DebugCategory.ITEMS,"Soul Katana dash interrupted");
    }

    private static boolean isStuck(Player player) {
        if (player.isInWater() || player.isInLava()) return true;
        return player.getLocation().getBlock().getType() == Material.COBWEB
                || player.getEyeLocation().getBlock().getType() == Material.COBWEB;
    }

    /**
     * @return true while the player's Phantom Slice strike damage is being applied (transient)
     */
    public boolean isPhantomSliceDamage(UUID attackerUuid) {
        return phantomSliceDamageActive.contains(attackerUuid);
    }

    @Override
    public void cleanup() {
        soulKatanaTrailTasks.values().forEach(BukkitTask::cancel);
        soulKatanaTrailTasks.clear();
        HealingMarkUtils.clearAll();
        soulKatanaDashing.clear();
        soulKatanaLeftGround.clear();
        soulKatanaLastLocations.clear();

        phantomSliceDamageActive.clear();
    }
}
