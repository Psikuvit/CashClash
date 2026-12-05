package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gamemode.impl.PayloadGamemode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * The payload as an obstacle for everything the server works out itself - line of sight,
 * projectiles, abilities that stop at walls, placed blocks. The server has nothing solid where the
 * payload is (players get its collision from their own client), so all of these go by its
 * hitboxes, the same shape players bump into.
 */
public final class PayloadObstacles {

    private PayloadObstacles() {
        throw new AssertionError("Nope.");
    }

    /**
     * @return the hitboxes of the payload in a game played in {@code world}, empty if there's none
     */
    public static List<BoundingBox> hitboxesIn(World world) {
        if (world == null) return List.of();
        for (GameSession session : CashClashPlugin.getInstance().getGameManager().getActiveSessions()) {
            if (!world.equals(session.getGameWorld())) continue;
            return session.getGamemode() instanceof PayloadGamemode payload ? payload.getHitboxes() : List.of();
        }
        return List.of();
    }

    /**
     * Whether any of the block's space is inside the payload.
     */
    public static boolean isInside(Block block) {
        BoundingBox space = BoundingBox.of(block);
        return hitboxesIn(block.getWorld()).stream().anyMatch(space::overlaps);
    }

    public static boolean overlaps(World world, BoundingBox space) {
        return hitboxesIn(world).stream().anyMatch(space::overlaps);
    }

    public static boolean isInside(Location point) {
        Vector at = point.toVector();
        return hitboxesIn(point.getWorld()).stream().anyMatch(hitbox -> hitbox.contains(at));
    }

    /**
     * Whether the payload stands between two points in the same world.
     */
    public static boolean blocksSight(Location from, Location to) {
        if (from.getWorld() == null || !from.getWorld().equals(to.getWorld())) return false;
        Vector start = from.toVector();
        Vector line = to.toVector().subtract(start);
        double distance = line.length();
        if (distance < 1e-6) return false;
        return rayTrace(hitboxesIn(from.getWorld()), start, line.normalize(), distance) != null;
    }

    /**
     * Where a ray from {@code start} first meets a hitbox within {@code maxDistance}, or null.
     * A hitbox the ray starts inside is passed over, so nothing already inside gets stuck there.
     */
    public static RayTraceResult rayTrace(List<BoundingBox> hitboxes, Vector start, Vector direction, double maxDistance) {
        RayTraceResult nearest = null;
        double nearestSq = Double.MAX_VALUE;
        for (BoundingBox hitbox : hitboxes) {
            if (hitbox.contains(start)) continue;
            RayTraceResult hit = hitbox.rayTrace(start, direction, maxDistance);
            if (hit == null) continue;
            double distanceSq = hit.getHitPosition().distanceSquared(start);
            if (distanceSq < nearestSq) {
                nearest = hit;
                nearestSq = distanceSq;
            }
        }
        return nearest;
    }
}
