package me.psikuvit.cashClash.util.game.payload;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;

/**
 * Green lines along the edges of the payload's hitbox in a template, following it as it moves.
 */
public class PayloadOutline {

    private static final Material COLOR = Material.EMERALD_BLOCK;
    private static final double THICKNESS = 0.08;
    private static final int MOVE_TICKS = 2;

    private final World world;
    private final List<BlockDisplay> lines = new ArrayList<>();
    private List<BoundingBox> drawn = List.of();

    public PayloadOutline(World world) {
        this.world = world;
    }

    public void draw(List<BoundingBox> hitboxes) {
        if (hitboxes.equals(drawn) && lines.stream().allMatch(BlockDisplay::isValid)) return;
        drawn = hitboxes;

        List<BoxEdges.Edge> edges = BoxEdges.of(hitboxes);
        if (edges.size() != lines.size() || lines.stream().anyMatch(line -> !line.isValid())) remove();
        for (int i = 0; i < edges.size(); i++) {
            PayloadGuide.Line line = new PayloadGuide.Line(edges.get(i).from(), edges.get(i).to(), COLOR, THICKNESS, THICKNESS);
            if (i >= lines.size()) {
                BlockDisplay display = (BlockDisplay) line.spawn(world);
                display.setTeleportDuration(MOVE_TICKS);
                lines.add(display);
                continue;
            }
            lines.get(i).teleport(line.at().toLocation(world));
            lines.get(i).setTransformation(line.transformation());
        }
    }

    public void remove() {
        lines.forEach(BlockDisplay::remove);
        lines.clear();
    }
}
