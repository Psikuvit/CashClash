package me.psikuvit.cashClash.util.game.payload;

import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The payload's solid shape turned as one piece. Its collision parts make one outline, which is
 * turned with the payload and filled with boxes that can't turn themselves: in even steps of
 * {@code collision-step} along every side that isn't lined up with the world, and exactly the
 * outline along every side that is. Each turn's layout is worked out once and kept, so a payload
 * moving straight only ever slides the same boxes along.
 */
final class PayloadShape {

    private static final double EPSILON = 1e-6;
    private static final double QUARTER_TURN = 1e-5;
    private static final int CACHED_TURNS = 64;
    // The shell's second wall, this far inside the first: a client walks through the side of an
    // entity that has already got into it, which a lag spike can do
    private static final double INNER_WALL_DEPTH = 0.15;
    // How much of the bottom of a box its cubes may leave open - no player fits through a gap
    // this low, and it saves a whole row of cubes on a box a little taller than they are
    private static final double OPEN_BOTTOM = 0.4;

    /**
     * One cube of the client's shell, by its bottom middle, measured from the payload's position.
     */
    record Cube(double x, double y, double z, double edge) {}

    /**
     * The shape at one turn, measured from the payload's position.
     *
     * @param boxes what the server goes by (players, projectiles, placements)
     * @param cubes the client-only happy ghasts standing in for it, inner wall included
     */
    record Layout(List<BoundingBox> boxes, List<Cube> cubes) {}

    /**
     * A collision part's box as built: the middle of its bottom, measured from the payload's
     * position, its width along X and Z, and its height.
     */
    record Part(double offsetX, double offsetY, double offsetZ, BoundingBox box) {}

    /**
     * A collision part as built, before any turn, already {@code margin} wider on every side.
     */
    private record Rect(double minX, double minZ, double maxX, double maxZ, double bottom, double top) {}

    /**
     * A stretch along Z of one column, and how far down and up the shape is solid there.
     */
    private record Span(double lo, double hi, double bottom, double top) {
        double length() {
            return hi - lo;
        }
    }

    private record Column(double minX, double maxX, List<Span> spans) {
        double width() {
            return maxX - minX;
        }
    }

    private record Block(double minX, double maxX, double minZ, double maxZ, double bottom, double top) {}

    private final List<Rect> outer;
    private final List<Rect> inner;
    private final double step;
    private final double overhang;
    private final Map<Float, Layout> layouts = new LinkedHashMap<>(CACHED_TURNS, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Float, Layout> eldest) {
            return size() > CACHED_TURNS;
        }
    };

    /**
     * @param margin how much wider than the parts the shape is, on every side
     * @param step   how long each step of a turned side is
     */
    PayloadShape(List<Part> parts, double margin, double step) {
        this.outer = rects(parts, margin);
        this.inner = rects(parts, margin - INNER_WALL_DEPTH);
        this.step = step;
        this.overhang = margin * 2;
    }

    private static List<Rect> rects(List<Part> parts, double margin) {
        List<Rect> rects = new ArrayList<>();
        for (Part part : parts) {
            BoundingBox box = part.box().clone().expand(margin, 0, margin);
            if (box.getWidthX() <= EPSILON || box.getWidthZ() <= EPSILON || box.getHeight() <= EPSILON) continue;
            rects.add(new Rect(part.offsetX() + box.getMinX(), part.offsetZ() + box.getMinZ(), part.offsetX() + box.getMaxX(),
                    part.offsetZ() + box.getMaxZ(), part.offsetY() + box.getMinY(), part.offsetY() + box.getMaxY()));
        }
        return rects;
    }

    /**
     * @param turn how far the payload has turned from the way it was built (degrees)
     */
    Layout at(float turn) {
        return layouts.computeIfAbsent(turn, key -> {
            List<Block> blocks = blocks(outer, key);
            List<Cube> cubes = new ArrayList<>(cubes(blocks));
            cubes.addAll(cubes(blocks(inner, key)));
            List<BoundingBox> boxes = blocks.stream().map(block -> new BoundingBox(block.minX(), block.bottom(), block.minZ(),
                    block.maxX(), block.top(), block.maxZ())).toList();
            return new Layout(boxes, List.copyOf(cubes));
        });
    }

    /**
     * Cuts the turned shape into flat layers wherever a part starts or ends in height - a layer
     * only covers what's solid all the way through it - and covers each one with boxes.
     */
    private List<Block> blocks(List<Rect> rects, float turn) {
        if (rects.isEmpty()) return List.of();
        List<Double> levels = levels(rects);
        List<Column> columns = columns(rects, levels, turn);

        List<Block> blocks = new ArrayList<>();
        List<List<double[]>> layer = null;
        double bottom = 0;
        for (int k = 0; k + 1 < levels.size(); k++) {
            List<List<double[]>> next = new ArrayList<>();
            for (Column column : columns) next.add(through(column, levels.get(k), levels.get(k + 1)));
            if (layer != null && same(layer, next)) continue;
            if (layer != null) blocks.addAll(cover(columns, layer, bottom, levels.get(k)));
            layer = next;
            bottom = levels.get(k);
        }
        if (layer != null) blocks.addAll(cover(columns, layer, bottom, levels.getLast()));
        return blocks;
    }

    private static List<Double> levels(List<Rect> rects) {
        List<Double> levels = new ArrayList<>();
        rects.stream().flatMap(rect -> Stream.of(rect.bottom(), rect.top())).sorted().forEach(y -> {
            if (levels.isEmpty() || y - levels.getLast() > EPSILON) levels.add(y);
        });
        return levels;
    }

    /**
     * @return the stretches of a column solid from {@code bottom} to {@code top}
     */
    private static List<double[]> through(Column column, double bottom, double top) {
        List<double[]> ranges = new ArrayList<>();
        for (Span span : column.spans()) {
            if (span.bottom() > bottom + EPSILON || span.top() < top - EPSILON) continue;
            if (!ranges.isEmpty() && span.lo() <= ranges.getLast()[1] + EPSILON) {
                ranges.getLast()[1] = Math.max(ranges.getLast()[1], span.hi());
            } else {
                ranges.add(new double[]{span.lo(), span.hi()});
            }
        }
        return ranges;
    }

    private static boolean same(List<List<double[]>> a, List<List<double[]>> b) {
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).size() != b.get(i).size()) return false;
            for (int j = 0; j < a.get(i).size(); j++) {
                if (!same(a.get(i).get(j)[0], b.get(i).get(j)[0]) || !same(a.get(i).get(j)[1], b.get(i).get(j)[1])) return false;
            }
        }
        return true;
    }

    /**
     * Slices the turned shape along X into strips no wider than a step, and joins neighbouring
     * strips that are the same to within a quarter of a step - a side that's nearly lined up with
     * X takes steps about as long as one at 45 degrees. On a quarter turn it's cut exactly where
     * the parts' corners are instead, so the shape is the parts' outline.
     */
    private List<Column> columns(List<Rect> rects, List<Double> levels, float turn) {
        double radians = Math.toRadians(turn);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        List<double[][]> corners = new ArrayList<>();
        for (Rect rect : rects) {
            corners.add(new double[][]{
                    turned(rect.minX(), rect.minZ(), cos, sin), turned(rect.maxX(), rect.minZ(), cos, sin),
                    turned(rect.maxX(), rect.maxZ(), cos, sin), turned(rect.minX(), rect.maxZ(), cos, sin)});
        }
        List<Double> xs = new ArrayList<>();
        corners.stream().flatMap(Arrays::stream).map(corner -> corner[0]).sorted().forEach(x -> {
            if (xs.isEmpty() || x - xs.getLast() > EPSILON) xs.add(x);
        });
        double minX = xs.getFirst();
        double maxX = xs.getLast();

        List<Double> cuts = new ArrayList<>();
        boolean linedUp = Math.abs(turn / 90 - Math.rint(turn / 90)) < QUARTER_TURN;
        if (linedUp) {
            for (double x : xs) {
                if (cuts.isEmpty() || x - cuts.getLast() >= shortest()) cuts.add(x);
            }
            if (cuts.size() == 1) cuts.add(maxX);
            cuts.set(cuts.size() - 1, maxX);
        } else {
            double strip = Math.min(step, smallestCube(levels));
            int count = Math.max(1, (int) Math.ceil((maxX - minX) / strip - EPSILON));
            for (int i = 0; i <= count; i++) cuts.add(minX + (maxX - minX) * i / count);
        }
        List<Column> strips = new ArrayList<>();
        for (int i = 0; i + 1 < cuts.size(); i++) {
            strips.add(new Column(cuts.get(i), cuts.get(i + 1), slice(rects, corners, (cuts.get(i) + cuts.get(i + 1)) / 2)));
        }

        List<Column> columns = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= strips.size(); i++) {
            if (i < strips.size() && joins(strips.subList(start, i + 1), linedUp ? EPSILON : step / 4)) continue;
            columns.add(joined(strips.subList(start, i)));
            start = i;
        }
        return columns;
    }

    /**
     * The shortest a box may be along X or Z - anything thinner would take a row of tiny cubes.
     */
    private double shortest() {
        return step / 2;
    }

    private double smallestCube(List<Double> levels) {
        double smallest = PayloadShell.GHAST_SIZE;
        for (int i = 0; i + 1 < levels.size(); i++) smallest = Math.min(smallest, largestCube(levels.get(i + 1) - levels.get(i)));
        return smallest;
    }

    private double largestCube(double height) {
        return Math.min(PayloadShell.GHAST_SIZE, height + overhang);
    }

    private static double[] turned(double x, double z, double cos, double sin) {
        return new double[]{x * cos - z * sin, x * sin + z * cos};
    }

    /**
     * Where the turned shape is along the line {@code x}, with how far down and up it's solid on
     * each stretch - a gap between parts stacked on each other counts as solid.
     */
    private List<Span> slice(List<Rect> rects, List<double[][]> corners, double x) {
        List<Span> crossings = new ArrayList<>();
        for (int r = 0; r < rects.size(); r++) {
            double[][] quad = corners.get(r);
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                double[] a = quad[i];
                double[] b = quad[(i + 1) % 4];
                if (Math.abs(a[0] - b[0]) < EPSILON) {
                    if (Math.abs(a[0] - x) > EPSILON) continue;
                    lo = Math.min(lo, Math.min(a[1], b[1]));
                    hi = Math.max(hi, Math.max(a[1], b[1]));
                    continue;
                }
                if ((a[0] - x) * (b[0] - x) > 0) continue;
                double z = a[1] + (x - a[0]) / (b[0] - a[0]) * (b[1] - a[1]);
                lo = Math.min(lo, z);
                hi = Math.max(hi, z);
            }
            if (hi - lo > EPSILON) crossings.add(new Span(lo, hi, rects.get(r).bottom(), rects.get(r).top()));
        }

        List<Double> cuts = new ArrayList<>();
        crossings.forEach(span -> {
            cuts.add(span.lo());
            cuts.add(span.hi());
        });
        cuts.sort(Comparator.naturalOrder());
        List<Span> spans = new ArrayList<>();
        for (int i = 0; i + 1 < cuts.size(); i++) {
            double lo = cuts.get(i);
            double hi = cuts.get(i + 1);
            if (hi - lo < EPSILON) continue;
            double middle = (lo + hi) / 2;
            double bottom = Double.MAX_VALUE;
            double top = -Double.MAX_VALUE;
            for (Span crossing : crossings) {
                if (crossing.lo() > middle || crossing.hi() < middle) continue;
                bottom = Math.min(bottom, crossing.bottom());
                top = Math.max(top, crossing.top());
            }
            if (top < bottom) continue;
            Span last = spans.isEmpty() ? null : spans.getLast();
            if (last != null && touches(last, lo) && same(last.bottom(), bottom) && same(last.top(), top)) {
                spans.set(spans.size() - 1, new Span(last.lo(), hi, bottom, top));
            } else {
                spans.add(new Span(lo, hi, bottom, top));
            }
        }
        return withoutSlivers(spans);
    }

    private static boolean touches(Span span, double z) {
        return Math.abs(span.hi() - z) < EPSILON;
    }

    /**
     * Hands every stretch too short for a box over to the longer of the stretches it touches,
     * height and all - a sliver where a turned part's corner just reaches into a strip would take
     * a row of tiny cubes. One touching nothing is widened to the shortest a box may be instead.
     */
    private List<Span> withoutSlivers(List<Span> spans) {
        List<Span> left = new ArrayList<>(spans);
        while (true) {
            int sliver = -1;
            for (int i = 0; i < left.size(); i++) {
                Span span = left.get(i);
                boolean touching = i > 0 && touches(left.get(i - 1), span.lo()) || i + 1 < left.size() && touches(span, left.get(i + 1).lo());
                if (touching && span.length() < shortest() && (sliver < 0 || span.length() < left.get(sliver).length())) sliver = i;
            }
            if (sliver < 0) break;
            Span span = left.get(sliver);
            Span before = sliver > 0 && touches(left.get(sliver - 1), span.lo()) ? left.get(sliver - 1) : null;
            Span after = sliver + 1 < left.size() && touches(span, left.get(sliver + 1).lo()) ? left.get(sliver + 1) : null;
            boolean intoBefore = after == null || before != null && before.length() >= after.length();
            if (intoBefore) {
                left.set(sliver - 1, new Span(before.lo(), span.hi(), before.bottom(), before.top()));
            } else {
                left.set(sliver + 1, new Span(span.lo(), after.hi(), after.bottom(), after.top()));
            }
            left.remove(sliver);
        }
        for (int i = 0; i < left.size(); i++) {
            Span span = left.get(i);
            if (span.length() >= shortest()) continue;
            double middle = (span.lo() + span.hi()) / 2;
            left.set(i, new Span(middle - shortest() / 2, middle + shortest() / 2, span.bottom(), span.top()));
        }
        return left;
    }

    private static boolean joins(List<Column> strips, double tolerance) {
        List<Span> first = strips.getFirst().spans();
        for (Column strip : strips) {
            if (strip.spans().size() != first.size()) return false;
        }
        for (int s = 0; s < first.size(); s++) {
            double lowest = Double.MAX_VALUE;
            double highest = -Double.MAX_VALUE;
            double lowestEnd = Double.MAX_VALUE;
            double highestEnd = -Double.MAX_VALUE;
            for (Column strip : strips) {
                Span span = strip.spans().get(s);
                if (!same(span.bottom(), first.get(s).bottom()) || !same(span.top(), first.get(s).top())) return false;
                lowest = Math.min(lowest, span.lo());
                highest = Math.max(highest, span.lo());
                lowestEnd = Math.min(lowestEnd, span.hi());
                highestEnd = Math.max(highestEnd, span.hi());
            }
            if (highest - lowest > tolerance || highestEnd - lowestEnd > tolerance) return false;
        }
        return true;
    }

    private static Column joined(List<Column> strips) {
        List<Span> spans = new ArrayList<>();
        List<Span> first = strips.getFirst().spans();
        for (int s = 0; s < first.size(); s++) {
            int index = s;
            double lo = strips.stream().mapToDouble(strip -> strip.spans().get(index).lo()).average().orElse(0);
            double hi = strips.stream().mapToDouble(strip -> strip.spans().get(index).hi()).average().orElse(0);
            spans.add(new Span(lo, hi, first.get(s).bottom(), first.get(s).top()));
        }
        return new Column(strips.getFirst().minX(), strips.getLast().maxX(), spans);
    }

    /**
     * Covers one layer with as few cubes as it can: over and over, of every box that reaches
     * across neighbouring columns as far as they stay solid all along it - cut down to what's
     * still uncovered in it - the one covering the most per cube the shell needs for it.
     */
    private List<Block> cover(List<Column> columns, List<List<double[]>> layer, double bottom, double top) {
        List<Block> candidates = new ArrayList<>();
        for (int a = 0; a < columns.size(); a++) {
            for (double[] range : layer.get(a)) {
                double lo = range[0];
                double hi = range[1];
                for (int b = a; b < columns.size(); b++) {
                    if (b > a) {
                        double[] next = overlapping(layer.get(b), lo, hi);
                        if (next == null) break;
                        lo = Math.max(lo, next[0]);
                        hi = Math.min(hi, next[1]);
                    }
                    candidates.add(new Block(columns.get(a).minX(), columns.get(b).maxX(), lo, hi, bottom, top));
                }
            }
        }

        List<List<double[]>> covered = new ArrayList<>();
        columns.forEach(column -> covered.add(new ArrayList<>()));
        List<Block> blocks = new ArrayList<>();
        while (true) {
            Block best = null;
            double bestScore = 0;
            int bestCubes = Integer.MAX_VALUE;
            for (Block candidate : candidates) {
                Block block = trimmed(candidate, columns, covered);
                if (block == null) continue;
                double gain = 0;
                for (int j = 0; j < columns.size(); j++) {
                    if (isUnder(columns.get(j), block)) gain += uncoveredLength(covered.get(j), block.minZ(), block.maxZ()) * columns.get(j).width();
                }
                int cubes = cubeCount(block);
                double score = gain / cubes;
                if (score > bestScore + EPSILON || Math.abs(score - bestScore) <= EPSILON && cubes < bestCubes) {
                    best = block;
                    bestScore = score;
                    bestCubes = cubes;
                }
            }
            if (best == null) return blocks;
            blocks.add(best);
            for (int j = 0; j < columns.size(); j++) {
                if (isUnder(columns.get(j), best)) cover(covered.get(j), best.minZ(), best.maxZ());
            }
        }
    }

    private static boolean isUnder(Column column, Block block) {
        return column.minX() >= block.minX() - EPSILON && column.maxX() <= block.maxX() + EPSILON;
    }

    /**
     * The box cut down along Z to the part of it that's still uncovered - but never shorter than
     * one cube of its width, so a sliver left over isn't covered with tiny cubes. Null when it's
     * all covered already.
     */
    private Block trimmed(Block block, List<Column> columns, List<List<double[]>> covered) {
        double first = Double.MAX_VALUE;
        double last = -Double.MAX_VALUE;
        for (int j = 0; j < columns.size(); j++) {
            if (!isUnder(columns.get(j), block)) continue;
            double[] bounds = uncoveredBounds(covered.get(j), block.minZ(), block.maxZ());
            if (bounds == null) continue;
            first = Math.min(first, bounds[0]);
            last = Math.max(last, bounds[1]);
        }
        if (first > last) return null;
        double full = block.maxZ() - block.minZ();
        double length = Math.min(full, Math.max(last - first, Math.min(largestCube(block.top() - block.bottom()),
                block.maxX() - block.minX())));
        double from = Math.max(block.minZ(), Math.min(first, block.maxZ() - length));
        return new Block(block.minX(), block.maxX(), from, from + length, block.bottom(), block.top());
    }

    private static double[] overlapping(List<double[]> ranges, double lo, double hi) {
        for (double[] range : ranges) {
            if (Math.min(hi, range[1]) - Math.max(lo, range[0]) > EPSILON) return range;
        }
        return null;
    }

    /**
     * @return where the uncovered stretches of {@code lo..hi} start and end, or null for none
     */
    private static double[] uncoveredBounds(List<double[]> covered, double lo, double hi) {
        double first = Double.MAX_VALUE;
        double last = -Double.MAX_VALUE;
        double at = lo;
        for (double[] range : covered) {
            if (range[1] <= at + EPSILON) continue;
            double end = Math.min(hi, range[0]);
            if (end - at > EPSILON) {
                first = Math.min(first, at);
                last = Math.max(last, end);
            }
            at = Math.max(at, range[1]);
            if (at >= hi - EPSILON) break;
        }
        if (hi - at > EPSILON) {
            first = Math.min(first, at);
            last = Math.max(last, hi);
        }
        return first <= last ? new double[]{first, last} : null;
    }


    private static boolean same(double a, double b) {
        return Math.abs(a - b) < EPSILON;
    }

    private static double uncoveredLength(List<double[]> covered, double lo, double hi) {
        double length = hi - lo;
        for (double[] range : covered) {
            length -= Math.max(0, Math.min(hi, range[1]) - Math.max(lo, range[0]));
        }
        return Math.max(0, length);
    }

    private static void cover(List<double[]> covered, double lo, double hi) {
        covered.add(new double[]{lo, hi});
        covered.sort(Comparator.comparingDouble(range -> range[0]));
        List<double[]> merged = new ArrayList<>();
        for (double[] range : covered) {
            if (!merged.isEmpty() && range[0] <= merged.getLast()[1] + EPSILON) {
                merged.getLast()[1] = Math.max(merged.getLast()[1], range[1]);
            } else {
                merged.add(new double[]{range[0], range[1]});
            }
        }
        covered.clear();
        covered.addAll(merged);
    }

    private double edge(Block block) {
        return Math.min(largestCube(block.top() - block.bottom()), Math.min(block.maxX() - block.minX(), block.maxZ() - block.minZ()));
    }

    private int cubeCount(Block block) {
        double edge = edge(block);
        return count(block.maxX() - block.minX(), edge) * count(block.maxZ() - block.minZ(), edge) * levels(block, edge);
    }

    private static int levels(Block block, double edge) {
        return Math.max(1, (int) Math.ceil((block.top() - block.bottom() - OPEN_BOTTOM) / edge - EPSILON));
    }

    private static int count(double length, double edge) {
        return Math.max(1, (int) Math.ceil(length / edge - EPSILON));
    }

    /**
     * Fills each box with as few cubes as fit in it, evenly overlapping, flush with its sides and
     * top. A cube taller than its box hangs below it - never by more than twice the margin.
     */
    private List<Cube> cubes(List<Block> blocks) {
        List<Cube> cubes = new ArrayList<>();
        for (Block block : blocks) {
            double edge = edge(block);
            double centerX = (block.minX() + block.maxX()) / 2;
            double centerZ = (block.minZ() + block.maxZ()) / 2;
            int levels = levels(block, edge);
            double height = block.top() - block.bottom();
            for (double offsetX : spread(block.maxX() - block.minX(), edge)) {
                for (double offsetZ : spread(block.maxZ() - block.minZ(), edge)) {
                    for (int level = 0; level < levels; level++) {
                        double bottom = levels == 1 ? block.top() - edge
                                : block.top() - edge - level * Math.max(0, height - edge) / (levels - 1);
                        cubes.add(new Cube(centerX + offsetX, bottom, centerZ + offsetZ, edge));
                    }
                }
            }
        }
        return cubes;
    }

    /**
     * Where the middles of the cubes covering {@code length} go, measured from its middle: as few
     * as cover it, evenly overlapping, the first and last flush with its ends.
     */
    private static List<Double> spread(double length, double edge) {
        int count = count(length, edge);
        if (count <= 1) return List.of(0.0);
        double gap = (length - edge) / (count - 1);
        List<Double> offsets = new ArrayList<>();
        for (int i = 0; i < count; i++) offsets.add(-(length - edge) / 2 + i * gap);
        return offsets;
    }
}
