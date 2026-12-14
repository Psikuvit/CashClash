package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.SpawnLine;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.SpawnZoneUtils;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

/**
 * Draws every map's spawn lines in their team's colour, twice a second: in each running game's
 * world, and in any template world someone is in, so the lines can be checked while they're
 * being set up. {@code spawn-lines.particle-density} scales how many points each line gets.
 */
public class SpawnLineManager implements Shutdownable {

    private static final double POINTS_PER_BLOCK = 2.0;
    private static final float PARTICLE_SIZE = 1.0f;
    // Just above the block's floor, so the line lies on the ground
    private static final double HEIGHT_IN_BLOCK = 0.1;

    private final GameManager gameManager;
    private final ArenaManager arenaManager;
    private final ConfigManager configManager;
    private BukkitTask task;

    public SpawnLineManager(GameManager gameManager, ArenaManager arenaManager, ConfigManager configManager) {
        this.gameManager = gameManager;
        this.arenaManager = arenaManager;
        this.configManager = configManager;
    }

    public void start() {
        task = SchedulerUtils.runTaskTimer(this::drawAll, 20L, 10L);
    }

    private void drawAll() {
        double density = configManager.getSpawnLineParticleDensity();
        double areaDensity = configManager.getNoBlockAreaParticleDensity();
        if (density <= 0 && areaDensity <= 0) return;

        for (GameSession session : gameManager.getActiveSessions()) {
            draw(session.getArenaTemplate(), session.getGameWorld(), density, areaDensity);
        }
        for (TemplateWorld template : arenaManager.getAllTemplates().values()) {
            draw(template, template.getWorld(), density, areaDensity);
        }
    }

    private void draw(TemplateWorld template, World world, double density, double areaDensity) {
        if (template == null || world == null || world.getPlayers().isEmpty()) return;

        for (TeamColor team : TeamColor.values()) {
            if (density > 0) {
                for (int line = 1; line <= 2; line++) {
                    SpawnLine spawnLine = template.getSpawnLine(team, line);
                    if (!spawnLine.isComplete()) continue;
                    drawLine(onFloor(spawnLine.start(), world), onFloor(spawnLine.end(), world), team.getParticleColor(), density);
                }
            }

            Location[] area = template.getNoBlockArea(team);
            if (area == null || areaDensity <= 0) continue;
            drawArea(area, world, team.getParticleColor(), areaDensity);
        }
        if (areaDensity <= 0) return;
        for (int spawn = 1; spawn <= TemplateWorld.NEUTRAL_NO_BLOCK_AREAS; spawn++) {
            Location[] area = template.getNeutralNoBlockArea(spawn);
            if (area != null) drawArea(area, world, Color.WHITE, areaDensity);
        }
    }

    private static void drawArea(Location[] area, World world, Color color, double density) {
        List<Location> outline = SpawnZoneUtils.outline(area);
        for (int i = 0; i < outline.size(); i++) {
            Location from = outline.get(i);
            Location to = outline.get((i + 1) % outline.size());
            drawLine(new Location(world, from.getX(), from.getY() + HEIGHT_IN_BLOCK, from.getZ()),
                    new Location(world, to.getX(), to.getY() + HEIGHT_IN_BLOCK, to.getZ()), color, density);
        }
    }

    private static Location onFloor(Location block, World world) {
        return new Location(world, block.getBlockX() + 0.5, block.getBlockY() + HEIGHT_IN_BLOCK, block.getBlockZ() + 0.5);
    }

    private static void drawLine(Location from, Location to, Color color, double density) {
        double distance = from.distance(to);
        int points = Math.max(1, (int) Math.ceil(distance * POINTS_PER_BLOCK * density));
        for (int i = 0; i <= points; i++) {
            double f = i / (double) points;
            Location point = from.clone().add(to.clone().subtract(from).toVector().multiply(f));
            ParticleUtils.spawnDust(point, color, PARTICLE_SIZE, 1);
        }
    }

    @Override
    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
    }
}
