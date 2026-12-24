package me.psikuvit.cashClash.scoreboard.context;

/**
 * Enum representing different scoreboard contexts
 * Used to determine which scoreboard to display based on player state
 */
public enum ContextType {
    LOBBY("LOBBY"),
    GAME_DEFAULT("DEFAULT_GAME"),
    CTF("CTF"),
    PTP("PTP"),
    KILL_CONFIRM("KILL_CONFIRM"),
    CTF_SUDDEN_DEATH("CTF_SUDDEN_DEATH"),
    PTP_SUDDEN_DEATH("PTP_SUDDEN_DEATH"),
    KILL_CONFIRM_SUDDEN_DEATH("KILL_CONFIRM_SUDDEN_DEATH"),
    PAYLOAD("PAYLOAD"),
    DUEL("DUEL");

    private final String displayName;

    ContextType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * Check if this context is a game context (not lobby)
     */
    public boolean isGameContext() {
        return this != LOBBY;
    }

    /**
     * Check if this context is a lobby context
     */
    public boolean isLobbyContext() {
        return this == LOBBY;
    }
}

