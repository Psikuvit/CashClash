package me.psikuvit.cashClash.gamemode.impl;

import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * State for one Kill Confirm capture zone: the 3x3 area spawned at a death location that the
 * killer's team can confirm or the victim's team can deny, or the neutral money tag either team
 * can capture. Not a record - occupant hold-timers and the spawned display entities are mutated
 * in place while the zone is active.
 */
public class KCZone {

    /**
     * A death's tag, or the neutral tag paying money (or, in sudden death, a heart).
     */
    public enum ZoneKind {
        NAMETAG,
        MONEY,
        HEART,
        BUFFIE
    }

    private final Location center;
    private final int killerTeam;
    private final String victimName;
    private final ZoneKind kind;
    private final long activatesAtMs;
    private final long expiresAtMs;
    private final ProtectThePresidentGamemode.PresidentialBuff buff;

    // Per-player hold-start timestamp (ms). A player's progress resets whenever they leave and
    // re-enter the zone - removing their entry here is how that reset is implemented.
    private final Map<UUID, Long> occupantEntryTimestamps = new HashMap<>();

    private BlockDisplay platformDisplay;
    private Entity iconDisplay;
    private TextDisplay timerDisplay;
    // The emerald (Money Tag) or totem (Heart Tag) floating over a bonus tag; null on a plain one
    private ItemDisplay bonusIconDisplay;
    // "Contested!" over the tag while a finished hold is blocked by an enemy on it; null otherwise
    private TextDisplay contestedDisplay;

    // Whether the 0.5s grey "pending activation" visuals have already been swapped to the
    // lit, kind-colored state. Guards KCZoneUtils#activateZoneEntities from re-running per tick.
    private boolean activated;

    // Whether the halfway-point beam pulse has already fired. Guards against re-firing every
    // tick once the zone's countdown crosses its midpoint.
    private boolean halfwayPulseFired;

    // Last whole-second value written to timerDisplay, so KCZoneUtils#updateTimerDisplay only
    // touches the entity when the displayed number actually needs to change.
    private int lastDisplayedTimerSeconds = -1;

    public KCZone(Location center, int killerTeam, String victimName, ZoneKind kind, long activatesAtMs, long expiresAtMs) {
        this.center = center;
        this.killerTeam = killerTeam;
        this.victimName = victimName;
        this.kind = kind;
        this.activatesAtMs = activatesAtMs;
        this.expiresAtMs = expiresAtMs;
        this.buff = null;
    }

    /**
     * A PTP buffie: a neutral tag giving {@code buff} instead of money.
     */
    public KCZone(Location center, ProtectThePresidentGamemode.PresidentialBuff buff, long activatesAtMs, long expiresAtMs) {
        this.center = center;
        this.killerTeam = 0;
        this.victimName = "";
        this.kind = ZoneKind.BUFFIE;
        this.activatesAtMs = activatesAtMs;
        this.expiresAtMs = expiresAtMs;
        this.buff = buff;
    }

    public ProtectThePresidentGamemode.PresidentialBuff getBuff() {
        return buff;
    }

    public Location getCenter() {
        return center;
    }

    public int getKillerTeam() {
        return killerTeam;
    }

    /**
     * Whether this is the neutral money tag, which either team can capture - 0 as its killer team.
     */
    public boolean isNeutral() {
        return killerTeam == 0;
    }

    public String getVictimName() {
        return victimName;
    }

    public ZoneKind getKind() {
        return kind;
    }

    public long getActivatesAtMs() {
        return activatesAtMs;
    }

    public long getExpiresAtMs() {
        return expiresAtMs;
    }

    public Map<UUID, Long> getOccupantEntryTimestamps() {
        return occupantEntryTimestamps;
    }

    public BlockDisplay getPlatformDisplay() {
        return platformDisplay;
    }

    public void setPlatformDisplay(BlockDisplay platformDisplay) {
        this.platformDisplay = platformDisplay;
    }

    public Entity getIconDisplay() {
        return iconDisplay;
    }

    public void setIconDisplay(Entity iconDisplay) {
        this.iconDisplay = iconDisplay;
    }

    public TextDisplay getTimerDisplay() {
        return timerDisplay;
    }

    public void setTimerDisplay(TextDisplay timerDisplay) {
        this.timerDisplay = timerDisplay;
    }

    public ItemDisplay getBonusIconDisplay() {
        return bonusIconDisplay;
    }

    public void setBonusIconDisplay(ItemDisplay bonusIconDisplay) {
        this.bonusIconDisplay = bonusIconDisplay;
    }

    public TextDisplay getContestedDisplay() {
        return contestedDisplay;
    }

    public void setContestedDisplay(TextDisplay contestedDisplay) {
        this.contestedDisplay = contestedDisplay;
    }

    public boolean isActivated() {
        return activated;
    }

    public void setActivated(boolean activated) {
        this.activated = activated;
    }

    public int getLastDisplayedTimerSeconds() {
        return lastDisplayedTimerSeconds;
    }

    public void setLastDisplayedTimerSeconds(int lastDisplayedTimerSeconds) {
        this.lastDisplayedTimerSeconds = lastDisplayedTimerSeconds;
    }

    public boolean isHalfwayPulseFired() {
        return halfwayPulseFired;
    }

    public void setHalfwayPulseFired(boolean halfwayPulseFired) {
        this.halfwayPulseFired = halfwayPulseFired;
    }

    public boolean isPendingActivation(long now) {
        return now < activatesAtMs;
    }

    public boolean isExpired(long now) {
        return now >= expiresAtMs;
    }

    /**
     * Midpoint between activation and expiry - when the countdown timer reaches this instant,
     * the halfway beam pulse fires (see KCZoneUtils#spawnActivationBeam).
     */
    public long getHalfwayAtMs() {
        return activatesAtMs + (expiresAtMs - activatesAtMs) / 2;
    }
}
