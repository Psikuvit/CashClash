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
}
