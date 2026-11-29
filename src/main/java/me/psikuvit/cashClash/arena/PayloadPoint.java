package me.psikuvit.cashClash.arena;

import org.bukkit.Location;

/**
 * One point of a payload checkpoint's route: where it is (template space) and which way the
 * payload faces on the stretch that starts there. The end point has no direction - the payload
 * keeps the one it arrived with.
 */
public record PayloadPoint(Location location, PayloadDirection direction) {

    public PayloadPoint {
        location = location != null ? location.clone() : null;
    }

    @Override
    public Location location() {
        return location != null ? location.clone() : null;
    }
}
