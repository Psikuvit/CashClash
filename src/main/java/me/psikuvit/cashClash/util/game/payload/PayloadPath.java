package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.arena.PayloadPoint;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * One checkpoint's route as a line the payload rides along, measured in blocks from its start.
 * The payload faces the direction of the stretch it's on, so going back past a sub point turns it
 * back to the stretch before.
 */
public final class PayloadPath {

    private final List<Vector> points;
    private final List<Float> yaws;
    private final double[] distances;

    /**
     * @param route the checkpoint's route, start first and end last (see
     *              {@code PayloadCheckpoint#getRoute})
     */
    public PayloadPath(List<PayloadPoint> route) {
        this.points = new ArrayList<>();
        this.yaws = new ArrayList<>();
        for (PayloadPoint point : route) {
            points.add(point.location().toVector());
            yaws.add(point.direction() != null ? point.direction().getYaw() : yaws.isEmpty() ? 0f : yaws.getLast());
        }

        this.distances = new double[points.size()];
        for (int i = 1; i < points.size(); i++) {
            distances[i] = distances[i - 1] + points.get(i).distance(points.get(i - 1));
        }
    }

    public boolean isEmpty() {
        return points.isEmpty();
    }

    /**
     * @return the route's length in blocks
     */
    public double length() {
        return distances.length == 0 ? 0 : distances[distances.length - 1];
    }

    /**
     * @return the point {@code distance} blocks along the route, clamped to its ends
     */
    public Vector positionAt(double distance) {
        if (points.size() == 1) return points.getFirst().clone();

        int segment = segmentAt(distance);
        double segmentLength = distances[segment + 1] - distances[segment];
        double t = segmentLength <= 0 ? 0 : (clamp(distance) - distances[segment]) / segmentLength;
        Vector from = points.get(segment);
        Vector to = points.get(segment + 1);
        return from.clone().add(to.clone().subtract(from).multiply(t));
    }

    /**
     * @return the way the payload faces {@code distance} blocks along the route: the direction of
     *         the point that starts the stretch it's on
     */
    public float yawAt(double distance) {
        if (points.size() == 1) return yaws.getFirst();
        return yaws.get(segmentAt(distance));
    }

    /**
     * @return 0 at the start of the route, 1 at its end
     */
    public double progress(double distance) {
        double length = length();
        return length <= 0 ? 1 : clamp(distance) / length;
    }

    private int segmentAt(double distance) {
        double d = clamp(distance);
        for (int i = distances.length - 2; i >= 0; i--) {
            if (d >= distances[i]) return i;
        }
        return 0;
    }

    private double clamp(double distance) {
        return Math.max(0, Math.min(length(), distance));
    }
}
