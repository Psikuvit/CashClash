package me.psikuvit.cashClash.manager.items.custom;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.util.ActionBarQueue;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.effects.TeamColorUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Blooming Rose: places a cherry-blossom structure that creates a healing zone.
 * Same-team players inside are healed back to a 2-heart floor each second and take
 * reduced damage; on expiry (or manual destruction of any structure block) the tree
 * is torn down and nearby teammates get a burst of Regen I. Also runs a once-per-
 * plugin-life actionbar loop showing teammates' HP to rose holders.
 */
public class BloomingRoseHandler extends CustomItemHandler {

    private static final int PRIORITY_ROSE_HP_REVEAL = 4;
    private static final long ROSE_HP_REVEAL_DISPLAY_MS = 1000L;
    // The boundary ring's colour outside a game, where there's no team: the tree's cherry-log bark
    private static final Color OUTSIDE_GAME_RING_COLOR = Color.fromRGB(112, 52, 110);
    private static final int TRUNK_HEIGHT = 6;
    private static final int CANOPY_RADIUS = 2;

    // Blooming Rose - placed sakura zones keyed by trunk location
    private final Map<Location, BloomingRoseZone> bloomingRoseZones;
    private BukkitTask hpRevealTask;
    private final Set<UUID> activeRoseActionBarPlayers;

    /**
     * @param session       the game session the rose was placed in (used for team lookups on expiry),
     *                      or null outside a game, where only the placer is protected
     * @param teamNumber    the team the placer belongs to - only same-team players get protection/regen
     * @param owner         the placer
     * @param center        the trunk location (zone centre)
     * @param expiresAt     epoch millis the zone naturally expires
     * @param originalBlocks every block the structure occupies (log + leaves), mapped to what was
     *                      there before placement so it can be restored, not just cleared to air
     * @param task          the zone upkeep task (drift particles + floor heal + expiry)
     * @param ringTask      the infinite boundary-ring redraw task - has no expiry check of its
     *                      own, so it must be cancelled here rather than left to stop itself
     */
    private record BloomingRoseZone(GameSession session, int teamNumber, UUID owner, Location center, long expiresAt,
                                    Map<Block, BlockData> originalBlocks, BukkitTask task, BukkitTask ringTask) {}

    public BloomingRoseHandler(CustomItemManager manager) {
        super(manager);
        this.bloomingRoseZones = new HashMap<>();
        this.activeRoseActionBarPlayers = new HashSet<>();
    }

    public void placeBloomingRose(Player player, ItemStack item, Location loc) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        Team team = session != null ? session.getPlayerTeam(player) : null;
        if (session != null && team == null) return;
        int teamNumber = team != null ? team.getTeamNumber() : 0;
        UUID owner = player.getUniqueId();
        if (cooldownManager.isOnCooldown(owner, CooldownManager.Keys.BLOOMING_ROSE)) return;

        if (session == null && countPracticeRoses(owner) >= cfg.getBloomingRosePracticeMaxPlaced()) {
            Messages.send(player, "customitem.blooming-rose-practice-limit",
                    "max", String.valueOf(cfg.getBloomingRosePracticeMaxPlaced()));
            return;
        }
        if (PayloadObstacles.isInside(loc.getBlock().getRelative(BlockFace.UP))) {
            Messages.send(player, "gamemode-payload.cannot-place-in-payload");
            return;
        }

        consumeItem(player, item);
        int cooldownSeconds = cfg.getBloomingRoseCooldownSeconds();
        cooldownManager.setCooldownSeconds(owner, CooldownManager.Keys.BLOOMING_ROSE, cooldownSeconds);
        player.setCooldown(Keys.BLOOMING_ROSE_COOLDOWN_GROUP, cooldownSeconds * 20);

        Block origin = loc.getBlock();
        Map<Block, BlockData> originalBlocks = new HashMap<>();
        buildRoseStructure(origin, originalBlocks);

        Location center = origin.getLocation();
        long expiresAt = System.currentTimeMillis() + cfg.getBloomingRoseZoneDurationSeconds() * 1000L;
        BukkitTask upkeepTask = startRoseZoneTask(center, originalBlocks, expiresAt, session, teamNumber, owner);
        BukkitTask ringTask = spawnRoseFormationVisual(center, TeamColorUtils.particleColor(player, OUTSIDE_GAME_RING_COLOR));
        bloomingRoseZones.put(center, new BloomingRoseZone(session, teamNumber, owner, center, expiresAt, originalBlocks,
                upkeepTask, ringTask));

        Messages.debug(player, DebugCategory.ITEMS, "Blooming Rose planted - " + originalBlocks.size() + " blocks for "
                + cfg.getBloomingRoseZoneDurationSeconds() + "s");
        Messages.send(player, "customitem.blooming-rose-placed");
        SoundUtils.playAt(center, Sound.BLOCK_CHERRY_WOOD_PLACE, 1.0f, 1.0f);

        startBloomingRoseHpRevealLoop();
    }

    /**
     * Roses a player has standing in the practice range.
     */
    private int countPracticeRoses(UUID owner) {
        int count = 0;
        for (BloomingRoseZone zone : bloomingRoseZones.values()) {
            if (zone.session() == null && zone.owner().equals(owner)) count++;
        }
        return count;
    }

    /**
     * Builds the 6-high CHERRY_LOG trunk with a small CHERRY_LEAVES canopy at the top and two
     * single-log branch offshoots, recording each block's original state before overwriting it
     * so the structure can be fully torn down (and the map restored, not left as air) on expiry
     * or manual destruction (the intended counterplay).
     */
    private void buildRoseStructure(Block origin, Map<Block, BlockData> originalBlocks) {
        World world = origin.getWorld();
        int baseX = origin.getX();
        int baseY = origin.getY() + 1;
        int baseZ = origin.getZ();

        for (int i = 0; i < TRUNK_HEIGHT; i++) {
            grow(world.getBlockAt(baseX, baseY + i, baseZ), Material.CHERRY_LOG, originalBlocks);
        }

        int canopyY = baseY + TRUNK_HEIGHT;
        for (int dx = -CANOPY_RADIUS; dx <= CANOPY_RADIUS; dx++) {
            for (int dz = -CANOPY_RADIUS; dz <= CANOPY_RADIUS; dz++) {
                if (Math.abs(dx) == CANOPY_RADIUS && Math.abs(dz) == CANOPY_RADIUS) continue; // rounded canopy
                grow(world.getBlockAt(baseX + dx, canopyY, baseZ + dz), Material.CHERRY_LEAVES, originalBlocks);
            }
        }
        grow(world.getBlockAt(baseX, canopyY + 1, baseZ), Material.CHERRY_LEAVES, originalBlocks);

        grow(world.getBlockAt(baseX + 1, baseY + 3, baseZ), Material.CHERRY_LOG, originalBlocks);
        grow(world.getBlockAt(baseX - 1, baseY + 3, baseZ), Material.CHERRY_LOG, originalBlocks);
    }

    /**
     * Puts one block of the tree in, remembering what was there - except inside the payload,
     * where the tree just has a gap: only the spot it's planted on is checked, like any other
     * placed block, so a rose can go down right next to the payload.
     */
    private static void grow(Block block, Material material, Map<Block, BlockData> originalBlocks) {
        if (PayloadObstacles.isInside(block)) return;
        originalBlocks.put(block, block.getBlockData());
        block.setType(material, false);
    }

    /**
     * Zone upkeep: every second it drifts red dust off the leaves, draws a red ring at the
     * zone's healing radius, heals same-team members below the health floor back up to it,
     * and tears the structure down once it expires.
     */
    private BukkitTask startRoseZoneTask(Location center, Map<Block, BlockData> originalBlocks, long expiresAt,
                                         GameSession session, int teamNumber, UUID owner) {
        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {

            private int tick;

            @Override
            public void run() {
                if (System.currentTimeMillis() >= expiresAt) {
                    destroyBloomingRose(center);
                    cancel();
                    return;
                }
                tick++;

                // tick increments once per call, and this task runs every 5 ticks - so "once per
                // second" is every 4 calls (4 * 5 ticks = 20 ticks = 1s), not every 20 calls
                // (which would be every 5 real seconds). With the zone's 6s total lifetime, the
                // old "% 20" only ever fired once, right before the zone expired - the leaf
                // particles and health-floor healing were effectively never visible/active.
                if (tick % 4 == 0) {
                    Color red = Color.fromRGB(220, 20, 20);
                    for (Block block : originalBlocks.keySet()) {
                        if (block.getType() == Material.CHERRY_LEAVES) {
                            ParticleUtils.spawnDust(block.getLocation().add(0.5, 0.5, 0.5),
                                    red, 0.6f, 1, 0.15);
                        }
                    }
                    healRoseMembersToFloor(center, session, teamNumber, owner);
                }
            }
        }, 20L, 5L);
    }

    /**
     * Draws a team-coloured ring on the ground at the zone's healing radius so players can see its bounds -
     * a direct point-by-point loop (not routed through the shared ring helpers) redrawn often
     * enough that it never visibly fades between draws, with a generous size/count per point so
     * it's unmistakable even against grass/terrain.
     */
    private void spawnRoseRadiusRing(Location center, Color color) {
        double radius = cfg.getBloomingRoseZoneRadius();
        int points = 48;

        // +0.5 X/Z: center is the trunk block's corner coordinate, not its visual middle.
        ParticleUtils.circle(center.clone().add(0.5, 0, 0.5), radius, points, 1, color, 1.0f);
    }

    /**
     * Heals any same-team player inside the zone whose health has fallen below the 2-heart floor
     * back up to it (scaled through the shared healing-reduction hook).
     */
    private void healRoseMembersToFloor(Location center, GameSession session, int teamNumber, UUID owner) {
        double floor = cfg.getBloomingRoseMinHealthFloor();
        double radius = cfg.getBloomingRoseZoneRadius();

        for (Entity entity : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof Player target)) continue;
            if (!isRoseAlly(session, teamNumber, owner, target)) continue;
            if (target.getHealth() >= floor) continue;

            // CashClashPlayer.heal already applies the shared healing-reduction multiplier.
            CashClashPlayer.heal(target, floor - target.getHealth());
        }
    }

    /**
     * Tears down an active zone (expiry or manual destruction): restores every structure block
     * to whatever was there before the rose was placed (not just air) and grants teammates
     * inside the radius Regen I for the configured duration.
     */
    private void destroyBloomingRose(Location center) {
        BloomingRoseZone zone = bloomingRoseZones.remove(center);
        if (zone == null) return;

        if (zone.task() != null) zone.task().cancel();
        if (zone.ringTask() != null) zone.ringTask().cancel();
        for (Map.Entry<Block, BlockData> entry : zone.originalBlocks().entrySet()) {
            Block block = entry.getKey();
            if (block.getType() == Material.CHERRY_LOG || block.getType() == Material.CHERRY_LEAVES) {
                block.setBlockData(entry.getValue(), false);
            }
        }
        triggerRoseRegen(zone);
    }

    /**
     * Detects manual destruction of a tracked structure block (GameListener's BlockBreakEvent) -
     * the intended counterplay - or the payload clearing one, collapsing the whole zone.
     *
     * @return whether the block was part of a rose
     */
    public boolean onRoseStructureBroken(Block block) {
        for (Map.Entry<Location, BloomingRoseZone> entry : new ArrayList<>(bloomingRoseZones.entrySet())) {
            if (entry.getValue().originalBlocks().containsKey(block)) {
                destroyBloomingRose(entry.getKey());
                return true;
            }
        }
        return false;
    }

    private void triggerRoseRegen(BloomingRoseZone zone) {
        double radius = cfg.getBloomingRoseZoneRadius();
        int durationTicks = cfg.getBloomingRoseRegenDurationSeconds() * 20;

        for (Entity entity : zone.center().getWorld().getNearbyEntities(zone.center(), radius, radius, radius)) {
            if (!(entity instanceof Player target)) continue;
            if (!isRoseAlly(zone.session(), zone.teamNumber(), zone.owner(), target)) continue;
            CashClashPlayer.applyEffect(target, PotionEffectType.REGENERATION, durationTicks, 0);
            Messages.send(target, "customitem.blooming-rose-teammates-regen");
        }
    }

    /**
     * @return the active same-team zone reduction % for a player standing inside one, else 0
     */
    public double getBloomingRoseDamageReduction(Player player) {
        BloomingRoseZone zone = findRoseZone(player);
        if (zone == null) return 0.0;
        return cfg.getBloomingRoseDamageReductionPercent();
    }

    /**
     * @return the active same-team zone health floor for a player standing inside one, else -1
     */
    public double getBloomingRoseMinHealth(Player player) {
        BloomingRoseZone zone = findRoseZone(player);
        if (zone == null) return -1.0;
        return cfg.getBloomingRoseMinHealthFloor();
    }

    /**
     * Whether a player is down to their team rose's health floor, where hits can't hurt them.
     */
    public boolean isOnHealthFloor(Player player) {
        double floor = getBloomingRoseMinHealth(player);
        return floor > 0 && player.getHealth() <= floor + 0.01;
    }

    private BloomingRoseZone findRoseZone(Player player) {
        double radius = cfg.getBloomingRoseZoneRadius();
        for (BloomingRoseZone zone : bloomingRoseZones.values()) {
            if (zone.originalBlocks().isEmpty()) continue;
            if (zone.center().getWorld().equals(player.getWorld())
                    && zone.center().distance(player.getLocation()) <= radius
                    && isRoseAlly(zone.session(), zone.teamNumber(), zone.owner(), player)) {
                return zone;
            }
        }
        return null;
    }

    /**
     * Whether a rose protects a player: the placer's teammates in a game, only the placer outside one.
     */
    private boolean isRoseAlly(GameSession session, int teamNumber, UUID owner, Player target) {
        return session != null ? isSameTeam(session, teamNumber, target) : target.getUniqueId().equals(owner);
    }

    /**
     * Sakura formation visual: a formingRing (zone radius) in the placer's team colour that
     * draws in while two pink figure-eight cursors converge from opposite ends around the trunk.
     * Also starts the boundary ring's continuous redraw loop (same colour), which - unlike the two
     * animations above - never stops on its own, so its task is returned for the caller to track
     * and cancel when the zone is destroyed.
     */
    private BukkitTask spawnRoseFormationVisual(Location center, Color ringColor) {
        double radius = cfg.getBloomingRoseZoneRadius();
        Color pink = Color.fromRGB(255, 150, 190);

        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int formed;

            @Override
            public void run() {
                formed += 6;
                if (formed >= 90) {
                    ParticleUtils.formingRing(center.clone().add(0, 1, 0), radius, 90, 90, ringColor, 0.12f);
                    cancel();
                    return;
                }
                ParticleUtils.formingRing(center.clone().add(0, 1, 0), radius, 90, formed, ringColor, 0.12f);
            }
        }, 0L, 1L);
        Location figureEightCenter = center.clone().add(0.5, 1, 0.5); // +0.5 X/Z: block-center, not corner
        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            // Reveal progress is time-based (tick / FIGURE_EIGHT_DURATION_TICKS) rather than a
            // fixed points-per-call increment, so the whole draw-in reliably takes 5s regardless
            // of the point count below.
            private static final int FIGURE_EIGHT_DURATION_TICKS = 100; // 5s
            private int tick;

            @Override
            public void run() {
                tick++;
                int formed = (int) Math.ceil(60.0 * tick / FIGURE_EIGHT_DURATION_TICKS);
                if (formed >= 60) {
                    ParticleUtils.figureEight(figureEightCenter, radius * 0.5, pink, 60, 60, false);
                    ParticleUtils.figureEight(figureEightCenter, radius * 0.5, pink, 60, 60, true);
                    cancel();
                    return;
                }
                ParticleUtils.figureEight(figureEightCenter, radius * 0.5, pink, 60, formed, false);
                ParticleUtils.figureEight(figureEightCenter, radius * 0.5, pink, 60, formed, true);
            }
        }, 0L, 1L);
        return SchedulerUtils.runTaskTimer(() -> spawnRoseRadiusRing(center, ringColor), 0L, 1);
    }

    /**
     * Lazy actionbar loop, started on first rose placement and left running until {@link #cleanup()}
     * cancels it: every 10 ticks, players holding a Blooming Rose see their teammates' current HP.
     */
    private void startBloomingRoseHpRevealLoop() {
        if (hpRevealTask != null) return;

        hpRevealTask = SchedulerUtils.runTaskTimer(() -> {
            Collection<? extends Player> onlinePlayers = Bukkit.getOnlinePlayers();
            Set<UUID> stillActive = new HashSet<>();

            for (Player holder : onlinePlayers) {
                if (PDCDetection.getCustomItem(holder.getInventory().getItemInMainHand()) != CustomItem.BLOOMING_ROSE) continue;
                GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(holder);
                if (session == null) continue;
                Team team = session.getPlayerTeam(holder);
                if (team == null) continue;

                StringBuilder sb = new StringBuilder("<white>Rose HP:</white> <aqua>You</aqua> <red>❤ ")
                        .append(String.format("%.1f", holder.getHealth())).append("</red>");
                for (Player teammate : onlinePlayers) {
                    if (teammate.equals(holder)) continue;
                    Team t = session.getPlayerTeam(teammate);
                    if (t == null || t.getTeamNumber() != team.getTeamNumber()) continue;
                    sb.append("  <aqua>").append(teammate.getName()).append("</aqua> <red>❤ ")
                            .append(String.format("%.1f", teammate.getHealth())).append("</red>");
                }
                ActionBarQueue.get().startDisplay(holder, sb.toString(), PRIORITY_ROSE_HP_REVEAL, ROSE_HP_REVEAL_DISPLAY_MS);
                stillActive.add(holder.getUniqueId());
            }

            for (UUID uuid : activeRoseActionBarPlayers) {
                if (!stillActive.contains(uuid)) {
                    ActionBarQueue.get().stopDisplay(uuid);
                }
            }
            activeRoseActionBarPlayers.clear();
            activeRoseActionBarPlayers.addAll(stillActive);
        }, 0L, 10L);
    }

    @Override
    public void cleanup() {
        bloomingRoseZones.values().forEach(zone -> {
            if (zone.task() != null) zone.task().cancel();
            if (zone.ringTask() != null) zone.ringTask().cancel();
            for (Map.Entry<Block, BlockData> entry : zone.originalBlocks().entrySet()) {
                Block block = entry.getKey();
                if (block.getType() == Material.CHERRY_LOG || block.getType() == Material.CHERRY_LEAVES) {
                    block.setBlockData(entry.getValue(), false);
                }
            }
        });
        bloomingRoseZones.clear();

        if (hpRevealTask != null) {
            hpRevealTask.cancel();
            hpRevealTask = null;
        }

        for (UUID uuid : activeRoseActionBarPlayers) {
            ActionBarQueue.get().stopDisplay(uuid);
        }
        activeRoseActionBarPlayers.clear();
    }
}
