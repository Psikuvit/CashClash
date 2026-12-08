package me.psikuvit.cashClash.util.game.payload;

import org.jetbrains.annotations.Nullable;

/**
 * A side of a payload collision part's hitbox, by the number {@code /cc modify collisionhitboxsize}
 * takes and the template guides label it with. North, east, south and west are the world's, as
 * the payload was built in the template.
 */
public enum PayloadSide {
    TOP(1, "Top"),
    BOTTOM(2, "Bottom"),
    NORTH(3, "North"),
    EAST(4, "East"),
    SOUTH(5, "South"),
    WEST(6, "West");

    private final int number;
    private final String displayName;

    PayloadSide(int number, String displayName) {
        this.number = number;
        this.displayName = displayName;
    }

    public int getNumber() {
        return number;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static @Nullable PayloadSide fromNumber(int number) {
        for (PayloadSide side : values()) {
            if (side.number == number) return side;
        }
        return null;
    }
}
