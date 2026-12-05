package me.psikuvit.cashClash.util.game.payload;

import me.psikuvit.cashClash.util.Keys;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Something drawn in a payload template while it's being set up. Never saved with the world, so it
 * never ends up in a game.
 */
public sealed interface PayloadGuide {

    float VIEW_RANGE = 2f;

    /**
     * @return the middle of it, where its entity is
     */
    Vector at();

    Entity spawn(World world);

    /**
     * A straight bar of one block's colour.
     */
    record Line(Vector from, Vector to, Material material, double width, double height) implements PayloadGuide {

        @Override
        public Vector at() {
            return from.clone().midpoint(to);
        }

        @Override
        public Entity spawn(World world) {
            return world.spawn(at().toLocation(world), BlockDisplay.class, display -> {
                setUp(display);
                display.setBlock(material.createBlockData());
                display.setTransformation(transformation());
            });
        }

        Transformation transformation() {
            Vector3f along = to.clone().subtract(from).toVector3f();
            float length = along.length();
            Quaternionf turn = length > 0 ? new Quaternionf().rotationTo(new Vector3f(1, 0, 0), along.normalize()) : new Quaternionf();
            Vector3f corner = turn.transform(new Vector3f(-length / 2, (float) -height / 2, (float) -width / 2));
            return new Transformation(corner, turn, new Vector3f(length, (float) height, (float) width), new Quaternionf());
        }
    }

    /**
     * A floating text that always faces the player and shows through walls.
     */
    record Label(Vector at, Component text) implements PayloadGuide {

        @Override
        public Entity spawn(World world) {
            return world.spawn(at.toLocation(world), TextDisplay.class, display -> {
                setUp(display);
                display.text(text);
                display.setBillboard(Display.Billboard.CENTER);
                display.setSeeThrough(true);
            });
        }
    }

    private static void setUp(Display display) {
        mark(display);
        display.setBrightness(new Display.Brightness(15, 15));
        display.setViewRange(VIEW_RANGE);
    }

    static void mark(Entity entity) {
        entity.setPersistent(false);
        entity.getPersistentDataContainer().set(Keys.PAYLOAD_GUIDE, PersistentDataType.BYTE, (byte) 1);
    }

    static boolean isGuide(Entity entity) {
        return entity.getPersistentDataContainer().has(Keys.PAYLOAD_GUIDE, PersistentDataType.BYTE);
    }
}
