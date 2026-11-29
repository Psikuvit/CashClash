package me.psikuvit.cashClash.arena;

import java.util.Locale;

/**
 * The eight ways a payload can face and move: the four compass points and the four between them.
 * The yaw is Minecraft's (0 = south, 90 = west, 180 = north, -90 = east).
 */
public enum PayloadDirection {
    NORTH("North", 180f),
    NORTHEAST("North East", -135f),
    EAST("East", -90f),
    SOUTHEAST("South East", -45f),
    SOUTH("South", 0f),
    SOUTHWEST("South West", 45f),
    WEST("West", 90f),
    NORTHWEST("North West", 135f);

    private final String displayName;
    private final float yaw;

    PayloadDirection(String displayName, float yaw) {
        this.displayName = displayName;
        this.yaw = yaw;
    }

    public String getDisplayName() {
        return displayName;
    }

    public float getYaw() {
        return yaw;
    }

    /**
     * Reads a direction typed in a command or saved to a template file: {@code northeast},
     * {@code north_east}, {@code north-east} and {@code ne} all work. Null if it isn't one.
     */
    public static PayloadDirection parse(String text) {
        if (text == null) return null;
        String key = text.toUpperCase(Locale.ROOT).replace("_", "").replace("-", "");
        return switch (key) {
            case "N" -> NORTH;
            case "NE" -> NORTHEAST;
            case "E" -> EAST;
            case "SE" -> SOUTHEAST;
            case "S" -> SOUTH;
            case "SW" -> SOUTHWEST;
            case "W" -> WEST;
            case "NW" -> NORTHWEST;
            default -> {
                for (PayloadDirection direction : values()) {
                    if (direction.name().equals(key)) yield direction;
                }
                yield null;
            }
        };
    }
}
