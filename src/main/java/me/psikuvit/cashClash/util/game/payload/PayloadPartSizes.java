package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.util.Keys;
import org.bukkit.entity.Entity;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;

/**
 * How far each side of a payload collision part's hitbox reaches, as a multiple of its own
 * (1 = as the entity is): stored on the built entity, so it's saved with the template world and
 * copied into every game.
 */
public final class PayloadPartSizes {

    private PayloadPartSizes() {
        throw new AssertionError("Nope.");
    }

    /**
     * @return how far a side reaches from the middle of the part, as a multiple of its own
     */
    public static double scale(Entity entity, PayloadSide side) {
        List<Double> scales = entity.getPersistentDataContainer().get(Keys.PAYLOAD_SIDE_SCALES, PersistentDataType.LIST.doubles());
        return scales == null || scales.size() <= side.ordinal() ? 1.0 : scales.get(side.ordinal());
    }

    public static void setScale(Entity entity, PayloadSide side, double scale) {
        List<Double> scales = new ArrayList<>();
        for (PayloadSide each : PayloadSide.values()) scales.add(each == side ? scale : scale(entity, each));
        if (scales.stream().allMatch(each -> each == 1.0)) {
            entity.getPersistentDataContainer().remove(Keys.PAYLOAD_SIDE_SCALES);
        } else {
            entity.getPersistentDataContainer().set(Keys.PAYLOAD_SIDE_SCALES, PersistentDataType.LIST.doubles(), scales);
        }
    }

    /**
     * The part's hitbox with its sides moved out or in from its middle, measured from the
     * entity's position (the middle of its bottom).
     */
    public static BoundingBox localBox(Entity entity) {
        double half = entity.getWidth() / 2;
        double halfHeight = entity.getHeight() / 2;
        return new BoundingBox(-half * scale(entity, PayloadSide.WEST), halfHeight - halfHeight * scale(entity, PayloadSide.BOTTOM),
                -half * scale(entity, PayloadSide.NORTH), half * scale(entity, PayloadSide.EAST),
                halfHeight + halfHeight * scale(entity, PayloadSide.TOP), half * scale(entity, PayloadSide.SOUTH));
    }
}
