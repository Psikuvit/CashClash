package me.psikuvit.cashClash.util.enums;

import me.psikuvit.cashClash.shop.items.CustomArmorItem;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Represents armor sets that must be purchased together.
 */
public enum ArmorSet {
    INVESTORS("Investor's Set", "All 4 pieces grant increased coin bonuses."),
    FLAMEBRINGER("Flamebringer Set", "Boots + Leggings grant fire effects."),
    DEATHMAULER("Deathmauler Set", "Chestplate + Leggings heal on kill."),
    DRAGON("Dragon Set", "Helmet + Chestplate + Boots for full dragon power.");

    private final String displayName;
    private final String description;

    ArmorSet(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    /**
     * Gets all armor pieces that belong to this set.
     */
    public List<CustomArmorItem> getPieces() {
        return Arrays.stream(CustomArmorItem.values())
                .filter(item -> item.getArmorSet() == this)
                .collect(Collectors.toList());
    }

    /**
     * Calculates the total price for the entire set.
     */
    public long getTotalPrice() {
        return getPieces().stream()
                .mapToLong(CustomArmorItem::getPrice)
                .sum();
    }
}
