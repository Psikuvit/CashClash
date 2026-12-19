package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AbstractWindCharge;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Stops projectiles at the payload as if it were a solid block: the server has nothing there, so
 * every tick, before projectiles move, each one about to fly into a hitbox is stopped where it
 * meets it. The hit is announced like any other ({@link ProjectileHitEvent}, with no block or
 * entity), so whatever goes off on impact - a BlazeBite Magma Storm, a Wind Bow gust, a Profit
 * Vortex, an Orb of Gravitation - goes off there too.
 */
public final class PayloadProjectiles {

    // How far short of the payload's face a stopped projectile is left, so it's never inside it
    private static final double STOP_SHORT = 0.05;
    // How far an entity can be off a projectile's path and still be hit first, like vanilla's
    private static final double ENTITY_HIT_MARGIN = 0.3;
    private static final double PLAYER_HALF_WIDTH = 0.3;
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double SLOWEST = 1e-3;

    private PayloadProjectiles() {
        throw new AssertionError("Nope.");
    }

    /**
     * @param stuckTicks how long an arrow stays stuck in the payload before it goes
     */
    public static void stop(World world, List<BoundingBox> hitboxes, long stuckTicks) {
        if (hitboxes.isEmpty()) return;
        for (Projectile projectile : world.getEntitiesByClass(Projectile.class)) {
            if (!projectile.isValid() || projectile instanceof FishHook || hasHit(projectile)) continue;
            if (projectile instanceof AbstractArrow arrow && arrow.isInBlock()) continue;

            Vector velocity = projectile.getVelocity();
            double speed = velocity.length();
            if (speed < SLOWEST) continue;
            Vector start = projectile.getLocation().toVector();
            Vector direction = velocity.clone().multiply(1 / speed);

            RayTraceResult hit = PayloadObstacles.rayTrace(hitboxes, start, direction, speed);
            if (hit == null || somethingElseFirst(projectile, start, direction, hit)) continue;
            land(projectile, hit, direction, stuckTicks);
        }
    }

    /**
     * Whether a block or an entity is in the way before the payload - the projectile hits that
     * this tick as it always would.
     */
    private static boolean somethingElseFirst(Projectile projectile, Vector start, Vector direction, RayTraceResult hit) {
        World world = projectile.getWorld();
        double distance = hit.getHitPosition().distance(start);
        Location from = start.toLocation(world);
        if (world.rayTraceBlocks(from, direction, distance, FluidCollisionMode.NEVER, true) != null) return true;

        Entity shooter = projectile.getShooter() instanceof Entity entity ? entity : null;
        return world.rayTraceEntities(from, direction, distance, ENTITY_HIT_MARGIN, e -> e instanceof LivingEntity
                && !e.equals(shooter) && !AbilityTargets.isSpectator(e) && !e.isDead()) != null;
    }

    private static boolean hasHit(Projectile projectile) {
        return projectile.getPersistentDataContainer().has(Keys.PAYLOAD_HIT, PersistentDataType.BYTE);
    }

    private static void land(Projectile projectile, RayTraceResult hit, Vector direction, long stuckTicks) {
        Location loc = projectile.getLocation();
        Vector at = hit.getHitPosition().subtract(direction.clone().multiply(STOP_SHORT));
        Messages.debug(DebugCategory.PAYLOAD,"projectile " + projectile.getType() + " from "
                + (projectile.getShooter() instanceof Player shooter ? shooter.getName() : String.valueOf(projectile.getShooter()))
                + " stopped at the payload's " + hit.getHitBlockFace() + " face at " + at + " (was at " + loc.toVector()
                + ", speed " + String.format("%.3f", projectile.getVelocity().length()) + ")");
        projectile.teleport(new Location(loc.getWorld(), at.getX(), at.getY(), at.getZ(), loc.getYaw(), loc.getPitch()));
        projectile.getPersistentDataContainer().set(Keys.PAYLOAD_HIT, PersistentDataType.BYTE, (byte) 1);

        ProjectileHitEvent event = new ProjectileHitEvent(projectile, null, null, hit.getHitBlockFace());
        Bukkit.getPluginManager().callEvent(event);
        if (!projectile.isValid()) return;

        switch (projectile) {
            case Trident trident -> {
                trident.setVelocity(new Vector());
                trident.setHasDealtDamage(true);
            }
            case AbstractArrow arrow -> {
                arrow.setVelocity(new Vector());
                arrow.setGravity(false);
                arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                SoundUtils.playAt(arrow.getLocation(), Sound.ENTITY_ARROW_HIT, 1.0f, 1.0f);
                SchedulerUtils.runTaskLater(arrow::remove, stuckTicks);
            }
            case AbstractWindCharge windCharge -> windCharge.explode();
            case EnderPearl pearl -> {
                if (pearl.getShooter() instanceof Player player) player.teleport(besideFace(at, hit.getHitBlockFace(), player));
                pearl.remove();
            }
            default -> projectile.remove();
        }
    }

    /**
     * Where a player landing on the payload's face at {@code at} stands, just clear of it.
     */
    private static Location besideFace(Vector at, BlockFace face, Player player) {
        Vector spot = at.clone();
        if (face != null) {
            switch (face) {
                case UP -> { }
                case DOWN -> spot.setY(spot.getY() - PLAYER_HEIGHT);
                default -> spot.add(face.getDirection().multiply(PLAYER_HALF_WIDTH + STOP_SHORT));
            }
        }
        Location loc = player.getLocation();
        return new Location(loc.getWorld(), spot.getX(), spot.getY(), spot.getZ(), loc.getYaw(), loc.getPitch());
    }
}
