package me.psikuvit.cashClash.rank;

/**
 * A staff rank, set with {@code /cc rank} (a builder with {@code /builder}) and saved with the
 * player's data. Every rank is op; a builder is op only so they can use command and structure
 * blocks, and may run nothing but {@code builder.commands}.
 */
public enum Rank {
    OWNER("Owner"),
    ADMIN("Admin"),
    BUILDER("Builder");

    private final String displayName;

    Rank(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
