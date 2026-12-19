package me.psikuvit.cashClash.manager.items.armor;

import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.util.ChanceBag;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Bullseye Pants - a fixed-luck share of the wearer's shots become storming arrows.
 */
public class BullseyePantsHandler extends ArmorSetHandler {

    private final ChanceBag stormArrowChance;

    // Each storm's own arrows, mapped to how many of that storm's arrows each victim has taken
    private final Map<UUID, Map<UUID, Integer>> stormArrowHits;

    public BullseyePantsHandler(CustomArmorManager manager) {
        super(manager);
        this.stormArrowChance = new ChanceBag();
        this.stormArrowHits = new HashMap<>();
    }

    /**
     * Registers one storm's burst of arrows, so the arrows that land on the same victim deal less
     * and less ({@link #stormHitMultiplier}).
     */
    public void trackStorm(Iterable<UUID> arrowIds) {
        Map<UUID, Integer> hits = new HashMap<>();
        for (UUID arrowId : arrowIds) stormArrowHits.put(arrowId, hits);
    }

    public void forgetStormArrow(UUID arrowId) {
        stormArrowHits.remove(arrowId);
    }

    /**
     * The damage multiplier for a storm arrow landing on {@code victimId}: each arrow from the same
     * storm that already hit them takes {@code storm-arrow-falloff-percent} of the original
     * damage off, up to {@code storm-arrow-max-falloff-percent}.
     */
    public double stormHitMultiplier(UUID arrowId, UUID victimId) {
        Map<UUID, Integer> hits = stormArrowHits.remove(arrowId);
        if (hits == null) return 1.0;
        int earlier = hits.merge(victimId, 1, Integer::sum) - 1;
        double falloff = Math.min(cfg.getBullseyeStormArrowMaxFalloffPercent(), earlier * cfg.getBullseyeStormArrowFalloffPercent());
        return 1.0 - falloff / 100.0;
    }

    public boolean hasBullseyePants(Player player) {
        for (CustomArmorItem ca : getEquippedCustomArmor(player)) {
            if (ca == CustomArmorItem.BULLSEYE_PANTS) return true;
        }
        return false;
    }

    /**
     * Rolls whether the wearer's shot is a storming arrow - exactly the configured share of their
     * shots, e.g. 1 in every 4 at 25%. Always false without Bullseye Pants on.
     */
    public boolean rollStormArrow(Player player) {
        if (!hasBullseyePants(player)) return false;
        boolean storm = stormArrowChance.roll(player.getUniqueId(), cfg.getBullseyeStormChancePercent());
        Messages.debug(player, DebugCategory.ARMOR, "Bullseye Pants shot: " + (storm ? "storm arrow" : "plain arrow"));
        return storm;
    }

    @Override
    public void cleanup() {
        stormArrowChance.clear();
        stormArrowHits.clear();
    }

    @Override
    public void resetRoundTracking() {
        stormArrowChance.clear();
    }
}
