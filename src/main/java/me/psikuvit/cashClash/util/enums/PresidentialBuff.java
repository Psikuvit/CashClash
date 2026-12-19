package me.psikuvit.cashClash.util.enums;

import org.bukkit.Color;
import org.bukkit.Material;

/**
 * The buffs a PTP president picks from, and that buffies hand out.
 */
public enum PresidentialBuff {
    OFFENSE("Strength", Color.fromRGB(255, 140, 0), Material.ORANGE_STAINED_GLASS, Material.ORANGE_WOOL),
    POTION_DURATION("Potion Duration", Color.WHITE, Material.WHITE_STAINED_GLASS, Material.WHITE_WOOL),
    SPEED("Speed", Color.fromRGB(60, 90, 255), Material.BLUE_STAINED_GLASS, Material.BLUE_WOOL),
    HP("Extra Hearts", Color.fromRGB(220, 40, 40), Material.RED_STAINED_GLASS, Material.RED_WOOL);

    private final String name;
    private final Color color;
    private final Material beamGlass;
    private final Material platformWool;

    PresidentialBuff(String name, Color color, Material beamGlass, Material platformWool) {
        this.name = name;
        this.color = color;
        this.beamGlass = beamGlass;
        this.platformWool = platformWool;
    }

    public String getName() {
        return name;
    }

    /**
     * The buffie's colour: its beam, tag, potion and particles.
     */
    public Color getColor() {
        return color;
    }

    public Material getBeamGlass() {
        return beamGlass;
    }

    public Material getPlatformWool() {
        return platformWool;
    }

    /**
     * The colour as a MiniMessage tag, e.g. {@code <color:#ff8c00>}.
     */
    public String getColorTag() {
        return String.format("<color:#%06x>", color.asRGB());
    }
}
