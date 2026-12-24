package me.psikuvit.cashClash.util.enums;

import java.util.Locale;

/**
 * The duels players can queue for: two 1v1s with a fixed kit, and two 2v2s with a buy phase.
 */
public enum DuelMode {
    SWORD("Sword", 1),
    UHC("UHC", 1),
    STANDARD("Standard", 2),
    OP("OP", 2);

    private final String displayName;
    private final int teamSize;

    DuelMode(String displayName, int teamSize) {
        this.displayName = displayName;
        this.teamSize = teamSize;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * The duel's key in config.yml, e.g. {@code duels.maps.uhc}.
     */
    public String getConfigKey() {
        return name().toLowerCase(Locale.ROOT);
    }

    public int getTeamSize() {
        return teamSize;
    }

    /**
     * How many players it takes to start one.
     */
    public int getPlayers() {
        return teamSize * 2;
    }

    /**
     * Whether players buy their gear in a buy phase instead of getting a fixed kit.
     */
    public boolean hasShop() {
        return this == STANDARD || this == OP;
    }

    /**
     * Whether the shop sells every mythic, one of each per player; otherwise it sells none.
     */
    public boolean sellsMythics() {
        return this == OP;
    }
}
