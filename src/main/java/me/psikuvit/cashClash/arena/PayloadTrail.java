package me.psikuvit.cashClash.arena;

import me.psikuvit.cashClash.util.LocationUtils;
import org.bukkit.Location;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A line of points drawn on a payload map: a start, up to {@link PayloadCheckpoint#MAX_SUB_POINTS}
 * numbered points in between and an end, joined in that order by straight lines.
 */
public class PayloadTrail {

    private Location start;
    private final Map<Integer, Location> points = new TreeMap<>();
    private Location end;

    public Location getStart() {
        return LocationUtils.clone(start);
    }

    public void setStart(Location start) {
        this.start = LocationUtils.clone(start);
    }

    /**
     * @return the numbered points in number order
     */
    public Map<Integer, Location> getPoints() {
        Map<Integer, Location> copy = new TreeMap<>();
        points.forEach((number, point) -> copy.put(number, LocationUtils.clone(point)));
        return copy;
    }

    public void setPoint(int number, Location point) {
        if (point == null) points.remove(number);
        else points.put(number, LocationUtils.clone(point));
    }

    public Location getEnd() {
        return LocationUtils.clone(end);
    }

    public void setEnd(Location end) {
        this.end = LocationUtils.clone(end);
    }

    public boolean isComplete() {
        return start != null && end != null;
    }

    /**
     * @return start, every point by number, then the end - empty unless both ends are set
     */
    public List<Location> getLine() {
        if (!isComplete()) return List.of();
        List<Location> line = new ArrayList<>();
        line.add(getStart());
        line.addAll(getPoints().values());
        line.add(getEnd());
        return line;
    }

    /**
     * Whether a spot is inside the closed shape start - points - end - start, on the ground plane,
     * or within {@code edgeTolerance} of one of its lines (standing on the outline counts).
     */
    public boolean shapeContains(double x, double z, double edgeTolerance) {
        List<Location> shape = getLine();
        if (shape.size() < 3) return false;

        boolean inside = false;
        for (int i = 0, j = shape.size() - 1; i < shape.size(); j = i++) {
            double xi = shape.get(i).getX(), zi = shape.get(i).getZ();
            double xj = shape.get(j).getX(), zj = shape.get(j).getZ();
            if (distanceToSegment(x, z, xi, zi, xj, zj) <= edgeTolerance) return true;
            if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) inside = !inside;
        }
        return inside;
    }

    private static double distanceToSegment(double px, double pz, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        double t = lengthSquared == 0 ? 0 : Math.clamp(((px - ax) * dx + (pz - az) * dz) / lengthSquared, 0, 1);
        return Math.hypot(px - (ax + t * dx), pz - (az + t * dz));
    }
}
