package me.psikuvit.cashClash.util.game.payload;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;
import java.util.stream.DoubleStream;

/**
 * Works out the edges of the one solid shape several boxes make together, without the lines where
 * they run into each other.
 */
final class BoxEdges {

    private static final double SAME = 0.001;

    record Edge(Vector from, Vector to) {}

    private BoxEdges() {
        throw new AssertionError("Nope.");
    }

    static List<Edge> of(List<BoundingBox> boxes) {
        double[][] cuts = {
                cuts(boxes, BoundingBox::getMinX, BoundingBox::getMaxX),
                cuts(boxes, BoundingBox::getMinY, BoundingBox::getMaxY),
                cuts(boxes, BoundingBox::getMinZ, BoundingBox::getMaxZ)};
        List<Edge> edges = new ArrayList<>();
        for (int axis = 0; axis < 3; axis++) {
            for (int a = 0; a < cuts[(axis + 1) % 3].length; a++) {
                for (int b = 0; b < cuts[(axis + 2) % 3].length; b++) {
                    addEdges(edges, boxes, cuts, axis, a, b);
                }
            }
        }
        return edges;
    }

    private static void addEdges(List<Edge> edges, List<BoundingBox> boxes, double[][] cuts, int axis, int a, int b) {
        int start = -1;
        for (int i = 0; i < cuts[axis].length; i++) {
            boolean edge = i < cuts[axis].length - 1 && isEdge(boxes, cuts, axis, i, a, b);
            if (edge && start < 0) start = i;
            if (!edge && start >= 0) {
                edges.add(new Edge(corner(cuts, axis, start, a, b), corner(cuts, axis, i, a, b)));
                start = -1;
            }
        }
    }

    /**
     * A line is an edge of the shape unless the four spaces around it are all the same, or it lies
     * flat in one of the shape's sides.
     */
    private static boolean isEdge(List<BoundingBox> boxes, double[][] cuts, int axis, int i, int a, int b) {
        boolean[] filled = new boolean[4];
        int count = 0;
        for (int side = 0; side < 4; side++) {
            filled[side] = isFilled(boxes, cuts, axis, i, a - side / 2, b - side % 2);
            if (filled[side]) count++;
        }
        return count == 1 || count == 3 || count == 2 && filled[0] == filled[3];
    }

    private static boolean isFilled(List<BoundingBox> boxes, double[][] cuts, int axis, int i, int a, int b) {
        double[] u = cuts[(axis + 1) % 3];
        double[] v = cuts[(axis + 2) % 3];
        if (a < 0 || b < 0 || a >= u.length - 1 || b >= v.length - 1) return false;
        Vector middle = vector(axis, (cuts[axis][i] + cuts[axis][i + 1]) / 2, (u[a] + u[a + 1]) / 2, (v[b] + v[b + 1]) / 2);
        return boxes.stream().anyMatch(box -> box.contains(middle));
    }

    private static Vector corner(double[][] cuts, int axis, int i, int a, int b) {
        return vector(axis, cuts[axis][i], cuts[(axis + 1) % 3][a], cuts[(axis + 2) % 3][b]);
    }

    private static Vector vector(int axis, double along, double u, double v) {
        return switch (axis) {
            case 0 -> new Vector(along, u, v);
            case 1 -> new Vector(v, along, u);
            default -> new Vector(u, v, along);
        };
    }

    private static double[] cuts(List<BoundingBox> boxes, ToDoubleFunction<BoundingBox> min, ToDoubleFunction<BoundingBox> max) {
        List<Double> cuts = new ArrayList<>();
        boxes.stream().flatMapToDouble(box -> DoubleStream.of(min.applyAsDouble(box), max.applyAsDouble(box)))
                .sorted().forEach(cut -> {
                    if (cuts.isEmpty() || cut - cuts.getLast() > SAME) cuts.add(cut);
                });
        return cuts.stream().mapToDouble(Double::doubleValue).toArray();
    }
}
