package me.psikuvit.cashClash.manager.items.custom;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.effects.TeamColorUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.util.items.BlockModelDisplay;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Boombox: places a 12-second JUKEBOX that pulses 4 times (every 3s), drawing a
 * forming ring of notes and granting same-team players within radius a temporary
 * speed boost each pulse (flag carriers excluded in CTF).
 */
public class BoomboxHandler extends CustomItemHandler {

    // The ring floating over a placed boombox, in the placer's team colour
    private static final double FLOATING_RING_HEIGHT = 1.5;
    private static final double FLOATING_RING_RADIUS = 0.6;
    private static final int FLOATING_RING_POINTS = 20;
    private static final Color OUTSIDE_GAME_RING_COLOR = Color.fromRGB(20, 20, 20);

    // Where each one stands, and who placed it
    private final Map<Location, UUID> activeBoomboxes;
    private final Map<Location, BukkitTask> floatingRingTasks;
    // The pack's speed box model shown over each placed jukebox
    private final Map<Location, ItemDisplay> boomboxModels;

    public BoomboxHandler(CustomItemManager manager) {
        super(manager);
        this.activeBoomboxes = new HashMap<>();
        this.floatingRingTasks = new HashMap<>();
        this.boomboxModels = new HashMap<>();
    }

    public void placeBoombox(Player player, ItemStack item, Block clickedBlock, EquipmentSlot hand) {
        Location placeLoc = clickedBlock.getRelative(BlockFace.UP).getLocation();
        Block placeBlock = placeLoc.getBlock();

        GameSession boomboxSession = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (boomboxSession != null && (boomboxSession.getState() == GameState.SHOPPING || boomboxSession.isActionsRestricted())) {
            Messages.sendPhaseRestriction(player, boomboxSession, "customitem.cannot-place-during-shopping");
            return;
        }

        if (placeBlock.getType() != Material.AIR) {
            Messages.send(player, "customitem.cannot-place-boombox");
            return;
        }
        if (PayloadObstacles.isInside(placeBlock)) {
            Messages.send(player, "gamemode-payload.cannot-place-in-payload");
            return;
        }
        int max = CashClashPlugin.getInstance().getConfigManager().getPracticeMaxSpeedboxes();
        if (boomboxSession == null && Collections.frequency(activeBoomboxes.values(), player.getUniqueId()) >= max) {
            Messages.send(player, "practice.max-speedboxes", "max", String.valueOf(max));
            SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        ItemDisplay model = BlockModelDisplay.place(placeBlock, Material.JUKEBOX, CustomItem.BOOMBOX);
        activeBoomboxes.put(placeBlock.getLocation(), player.getUniqueId());
        boomboxModels.put(placeBlock.getLocation(), model);
        startFloatingRing(placeBlock, model, TeamColorUtils.particleColor(player, OUTSIDE_GAME_RING_COLOR));

        consumeItem(player, item, hand);
        Messages.debug(player, DebugCategory.ITEMS, "Speedbox placed at " + placeBlock.getX() + " " + placeBlock.getY() + " " + placeBlock.getZ());
        Messages.send(player, "mythic.boombox-placed");
        SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.5f);

        final Location boomLoc = placeBlock.getLocation().clone().add(0.5, 0.5, 0.5);
        double radius = cfg.getBoomboxRadius();

        // Pulse every 3 seconds (0, 3, 6, 9 seconds = 4 pulses total)
        for (int i = 0; i < 4; i++) {
            int delay = i * 3 * 20; // 3 seconds between pulses
            SchedulerUtils.runTaskLater(() -> {
                if (!activeBoomboxes.containsKey(placeBlock.getLocation())) return;

                World world = boomLoc.getWorld();
                if (world == null) return;

                SoundUtils.playAt(boomLoc, Sound.BLOCK_NOTE_BLOCK_BASS, 2.0f, 0.5f);
                spawnBoomboxRing(boomLoc, radius);
                applyBoomboxSpeedBoost(player, boomLoc, world, radius);
            }, delay);
        }

        SchedulerUtils.runTaskLater(() -> removeBoombox(placeBlock.getLocation(), model), 12 * 20L);

    }

    /**
     * Takes away the boombox at {@code blockLoc} - its pulses, ring, model and block - if it's
     * still the one shown by {@code model}.
     */
    private void removeBoombox(Location blockLoc, ItemDisplay model) {
        if (boomboxModels.get(blockLoc) != model) return;
        activeBoomboxes.remove(blockLoc);
        stopFloatingRing(blockLoc);
        BlockModelDisplay.remove(boomboxModels.remove(blockLoc));
        Block block = blockLoc.getBlock();
        if (block.getType() == Material.JUKEBOX) {
            block.setType(Material.AIR);
        }
    }

    /**
     * Keeps a ring floating over the boombox for as long as it stands, so both teams can tell
     * whose it is. A boombox whose jukebox is taken away by anything else goes with it.
     */
    private void startFloatingRing(Block block, ItemDisplay model, Color color) {
        Location blockLoc = block.getLocation();
        Location ringCenter = blockLoc.clone().add(0.5, FLOATING_RING_HEIGHT, 0.5);
        floatingRingTasks.put(blockLoc, SchedulerUtils.runTaskTimer(() -> {
            if (BlockModelDisplay.isGone(block, Material.JUKEBOX)) {
                removeBoombox(blockLoc, model);
                return;
            }
            ParticleUtils.circle(ringCenter, FLOATING_RING_RADIUS, FLOATING_RING_POINTS, 0, color, 1.0f);
        }, 0L, 2L));
    }

    private void stopFloatingRing(Location blockLoc) {
        BukkitTask task = floatingRingTasks.remove(blockLoc);
        if (task != null) task.cancel();
    }

    /**
     * Draws the speed-radius ring in notes of every colour, forming point-by-point rather than
     * appearing all at once (see ParticleUtils.formingNoteRing).
     */
    private void spawnBoomboxRing(Location center, double radius) {
        int ringPoints = 24;
        int formTicks = 20; // ~1s to fully form within each 3s pulse window
        for (int i = 0; i < ringPoints; i++) {
            int formed = i + 1;
            int delay = Math.round(i * (float) formTicks / ringPoints);
            SchedulerUtils.runTaskLater(() ->
                    ParticleUtils.formingNoteRing(center, radius, ringPoints, formed), delay);
        }
    }

    /**
     * Grants allies within radius (including the placer, excluding the flag carrier) a
     * temporary speed boost. Outside a game the placer is the only ally.
     */
    private void applyBoomboxSpeedBoost(Player placer, Location center, World world, double radius) {
        int durationTicks = cfg.getBoomboxSpeedBoostDuration() * 20;
        int amplifier = cfg.getBoomboxSpeedAmplifier();

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(placer);
        if (session == null) {
            if (placer.isOnline() && !AbilityTargets.isSpectator(placer) && placer.getWorld().equals(world)
                    && placer.getLocation().distance(center) <= radius) {
                CashClashPlayer.applyEffect(placer, PotionEffectType.SPEED, durationTicks, amplifier, false, true);
            }
            return;
        }

        Team placerTeam = session.getPlayerTeam(placer);
        if (placerTeam == null) return;

        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof Player target) || AbilityTargets.isSpectator(target)) continue;
            Team targetTeam = session.getPlayerTeam(target);
            if (targetTeam == null || targetTeam.getTeamNumber() != placerTeam.getTeamNumber()) continue;
            if (session.getGamemode() instanceof CaptureTheFlagGamemode ctf && ctf.isSilenced(target.getUniqueId())) continue;

            CashClashPlayer.applyEffect(target, PotionEffectType.SPEED, durationTicks, amplifier, false, true);
        }
    }

    public boolean isBoombox(Block block) {
        if (block.getType() != Material.JUKEBOX) return false;
        return activeBoomboxes.containsKey(block.getLocation());
    }

    @Override
    public void cleanup() {
        floatingRingTasks.values().forEach(BukkitTask::cancel);
        floatingRingTasks.clear();
        boomboxModels.values().forEach(BlockModelDisplay::remove);
        boomboxModels.clear();
        activeBoomboxes.keySet().forEach(loc -> {
            Block block = loc.getBlock();
            if (block.getType() == Material.JUKEBOX) {
                block.setType(Material.AIR);
            }
        });
        activeBoomboxes.clear();
    }
}
