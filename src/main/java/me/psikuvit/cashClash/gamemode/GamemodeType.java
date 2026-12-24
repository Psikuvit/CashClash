package me.psikuvit.cashClash.gamemode;

import java.util.Locale;

/**
 * Enum for available gamemodes in Cash Clash
 */
public enum GamemodeType {
    PROTECT_THE_PRESIDENT("Protect the President"),
    CAPTURE_THE_FLAG("Capture the Flag"),
    KILL_CONFIRM("Kill Confirm"),
    PAYLOAD("Payload"),
    DUEL("Duel");

    private final String displayName;

    GamemodeType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * The gamemode's key in the config files, e.g. {@code capture-the-flag}.
     */
    public String getConfigKey() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * Whether the gamemode only plays on maps made for it (and those maps play nothing else).
     */
    public boolean needsOwnMap() {
        return this == PAYLOAD;
    }
}
