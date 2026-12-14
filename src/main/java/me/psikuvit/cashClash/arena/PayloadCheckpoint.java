package me.psikuvit.cashClash.arena;

import me.psikuvit.cashClash.util.LocationUtils;
import org.bukkit.Location;
import org.bukkit.util.BlockVector;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * One stretch of a payload map's route: the start (with its direction), up to
 * {@link #MAX_SUB_POINTS} numbered sub points in between, and the end the attackers push the
 * payload to. Also the attackers' spawn while this is the checkpoint being pushed to, the red
 * concrete that walls them in there during the defenders' setup time, and the trail shown to the
 * defenders out of their spawn then.
 */
public class PayloadCheckpoint {

    public static final int MAX_SUB_POINTS = 20;
    public static final int MAX_ZONE_POINTS = 40;

    private PayloadPoint start;
    private final Map<Integer, PayloadPoint> subPoints = new TreeMap<>();
    private Location end;
    private Location attackerSpawn;
    private final Set<BlockVector> barrierBlocks = new LinkedHashSet<>();
    private final PayloadTrail defenseTrail = new PayloadTrail();
    private final PayloadTrail defenderZone = new PayloadTrail();

    public PayloadPoint getStart() {
        return start;
    }

    public void setStart(PayloadPoint start) {
        this.start = start;
    }

    /**
     * @return the sub points in number order
     */
    public Map<Integer, PayloadPoint> getSubPoints() {
        return new TreeMap<>(subPoints);
    }

    public void setSubPoint(int number, PayloadPoint point) {
        if (point == null) subPoints.remove(number);
        else subPoints.put(number, point);
    }

    public Location getEnd() {
        return LocationUtils.clone(end);
    }

    public void setEnd(Location end) {
        this.end = LocationUtils.clone(end);
    }

    public Location getAttackerSpawn() {
        return LocationUtils.clone(attackerSpawn);
    }

    public void setAttackerSpawn(Location attackerSpawn) {
        this.attackerSpawn = LocationUtils.clone(attackerSpawn);
    }

    public Set<BlockVector> getBarrierBlocks() {
        return new LinkedHashSet<>(barrierBlocks);
    }

    public boolean addBarrierBlock(BlockVector block) {
        return barrierBlocks.add(block);
    }

    public boolean removeBarrierBlock(BlockVector block) {
        return barrierBlocks.remove(block);
    }

    public void clearBarrierBlocks() {
        barrierBlocks.clear();
    }

    /**
     * @return the trail out of the defenders' spawn while this checkpoint is defended - changes to
     *         it are this checkpoint's own
     */
    public PayloadTrail getDefenseTrail() {
        return defenseTrail;
    }

    /**
     * @return the outline around the defenders' spawn while this checkpoint is defended (start,
     *         points, end, closed back to the start) - defenders inside get Resistance
     */
    public PayloadTrail getDefenderZone() {
        return defenderZone;
    }

    /**
     * Whether the route can be pushed along: it needs its start and its end.
     */
    public boolean isComplete() {
        return start != null && start.location() != null && start.direction() != null && end != null;
    }

    /**
     * The route in order: start, every sub point by number, then the end (which takes the
     * direction of the stretch before it). Empty if the checkpoint isn't complete.
     */
    public List<PayloadPoint> getRoute() {
        if (!isComplete()) return List.of();

        List<PayloadPoint> route = new ArrayList<>();
        route.add(start);
        route.addAll(subPoints.values());
        route.add(new PayloadPoint(end, route.getLast().direction()));
        return route;
    }
}
