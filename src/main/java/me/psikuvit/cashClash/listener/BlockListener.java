package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.event.PayloadClearBlockEvent;
import me.psikuvit.cashClash.event.PlayerBackToGameEvent;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.PayloadGamemode;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.BoomboxHandler;
import me.psikuvit.cashClash.manager.items.custom.BouncePadHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.lobby.PracticeRangeManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.SpawnZoneUtils;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consolidated listener for all BlockBreakEvent and BlockPlaceEvent handling.
 * Handles: lobby protection, shop phase protection, map protection, custom items,
 * water/lava flow restrictions, web limits, leaf blocks.
 */
public class BlockListener implements Listener {

    /**
     * What the practice range's placed blocks and fluids are tracked under, in place of a game
     * session's id.
     */
    private static final UUID PRACTICE_ZONE = new UUID(0L, 0L);

    private final ConfigManager configManager;
    private final GameManager gameManager;
    private final ItemsConfig itemsConfig;
    private final PracticeRangeManager practiceRangeManager;
    private final CustomItemManager customItemManager;

    public BlockListener(ConfigManager configManager, GameManager gameManager, ItemsConfig itemsConfig,
                         PracticeRangeManager practiceRangeManager, CustomItemManager customItemManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
        this.itemsConfig = itemsConfig;
        this.practiceRangeManager = practiceRangeManager;
        this.customItemManager = customItemManager;
    }

    /**
     * Where a player's placed blocks are tracked: their game's session, the practice range, or
     * nowhere (the plain hub) when null.
     */
    private UUID zoneId(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session != null) return session.getSessionId();
        return practiceRangeManager.isPracticing(player) ? PRACTICE_ZONE : null;
    }

    /**
     * Whether a block was placed by a practicing player and is still there - the only hub blocks
     * practicing players may break.
     */
    public static boolean isPracticePlacedBlock(Block block) {
        return practicePlacedBlocks.contains(block.getLocation().toBlockLocation());
    }

    /**
     * A floating countdown over a placed utility block. {@code colorTag} is a MiniMessage
     * colour name rather than a {@link org.bukkit.Color} because the label is text; each
     * utility gets the colour of the block it placed. {@code material} is what the block was
     * when the timer went up, so the ticker can drop the label the moment it stops being that.
     */
    private record DespawnTimer(TextDisplay display, Material material, long expiresAt, String colorTag) {}

    private static final Map<UUID, Set<Location>> placedBlocks = new ConcurrentHashMap<>();
    private static final Set<Location> practicePlacedBlocks = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Map<Integer, Integer>> waterLavaSourceCount = new ConcurrentHashMap<>();
    private static final Map<Location, BukkitTask> webDespawnTasks = new ConcurrentHashMap<>();
    private static final Map<Location, BukkitTask> leafDecayTasks = new ConcurrentHashMap<>();

    /**
     * How long after water is placed in front of a waterloggable block the same player's bucket
     * can't scoop: the client may follow that click with its own bucket use, which the bucket -
     * empty by then - would turn into scooping the water straight back up.
     */
    private static final long REDIRECT_FOLLOW_UP_MS = 250L;
    private final Map<UUID, Long> bucketRedirectedAt = new ConcurrentHashMap<>();
    // How many leaves each player has placed this round, per game - each step shortens the next ones
    private static final Map<UUID, Map<UUID, Integer>> leavesPlacedThisRound = new ConcurrentHashMap<>();
    // What a placed fluid displaced, so the map can be put back exactly as it was once the
    // fluid despawns rather than left as a hole where a plant or lever used to be.
    private static final Map<Location, BlockData> fluidReplacedBlocks = new ConcurrentHashMap<>();
    private static final Map<Location, DespawnTimer> despawnTimers = new ConcurrentHashMap<>();
    private static BukkitTask despawnTimerTask;

    /**
     * One "quick fluid" placement: its whole extent computed once as a plain synchronous pass
     * (see {@link #planQuickFluid}) rather than a live recursion racing against a possible
     * concurrent drain. {@code rings} is reveal order - each inner list is every cell the fluid
     * reaches on the same flow tick, revealed or removed together, one ring per flow tick. The
     * source block itself isn't in {@code rings}; it's tracked and drained separately, always
     * last.
     */
    private static final class PlacedFluid {
        final Location origin;
        final Material fluid;
        final UUID sessionId;
        final List<List<FluidStep>> rings;
        final long despawnAt;
        volatile boolean active = true;
        // Who emptied the bucket; null for fluid that didn't come from one
        UUID placer;
        // Placements of this fluid emptied onto one another, this one included - they drain and
        // despawn as one body (see joinPlacements)
        Set<PlacedFluid> group;

        PlacedFluid(Location origin, Material fluid, UUID sessionId, List<List<FluidStep>> rings, long despawnAt) {
            this.origin = origin;
            this.fluid = fluid;
            this.sessionId = sessionId;
            this.rings = rings;
            this.despawnAt = despawnAt;
            this.group = new HashSet<>();
            this.group.add(this);
        }
    }

    /**
     * One planned cell and the fluid level it's placed at: the horizontal hop count for a cell
     * the fluid spreads into, {@link #FALLING_FLUID_LEVEL} for one it falls through.
     */
    private record FluidStep(Location location, int level) {}

    private static final int MAX_FLOWING_FLUID_LEVEL = 7;
    private static final int FALLING_FLUID_LEVEL = 8;
    private static final BlockFace[] HORIZONTAL_FACES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    private static final BlockFace[] TOUCHING_FACES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
            BlockFace.UP, BlockFace.DOWN};
    private static final Color OBSIDIAN_BREAK_COLOR = Color.fromRGB(150, 60, 220);

    private static final Map<Location, PlacedFluid> fluidCells = new ConcurrentHashMap<>();

    // ==================== BLOCK PLACE ====================

    public static void cleanupRound(UUID sessionId) {
        leavesPlacedThisRound.remove(sessionId);
        Set<Location> blocks = placedBlocks.remove(sessionId);
        if (blocks != null) {
            for (Location loc : blocks) {
                cancelWebDespawnTask(loc);
                cancelLeafDecayTask(loc);
                removeDespawnTimer(loc);
            }
        }
        if (blocks == null) {
            Messages.debug(Messages.DebugCategory.BLOCKS, "No blocks to clean up for session " + sessionId);
            return;
        }
        Messages.debug(Messages.DebugCategory.BLOCKS, "Cleaning up " + blocks.size() + " placed block(s) for session " + sessionId);
        for (Location loc : blocks) {
            if (loc == null) continue;
            restoreAfterFluid(loc.getBlock());
        }
    }

    /**
     * Clean up tracked blocks when a session ends. Only that session's fluids are dropped -
     * other games (and the practice range) keep theirs.
     */
    public static void cleanupSession(UUID sessionId) {
        placedBlocks.remove(sessionId);
        leavesPlacedThisRound.remove(sessionId);
        waterLavaSourceCount.remove(sessionId);
        fluidCells.entrySet().removeIf(entry -> {
            if (!entry.getValue().sessionId.equals(sessionId)) return false;
            fluidReplacedBlocks.remove(entry.getKey());
            return true;
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Material bucket = event.getBucket();
        if (bucket != Material.WATER_BUCKET && bucket != Material.LAVA_BUCKET) return;

        Player player = event.getPlayer();
        UUID zoneId = zoneId(player);
        if (zoneId == null) {
            Messages.debug(player, Messages.DebugCategory.BLOCKS, "fluid:bucket ignored: player not in a session or the practice range");
            return;
        }

        if (bucketRefused(player)) {
            event.setCancelled(true);
            player.updateInventory();
            return;
        }

        Block target = event.getBlock();
        if (PayloadObstacles.isInside(target)) {
            event.setCancelled(true);
            player.updateInventory();
            Messages.send(player, "gamemode-payload.cannot-place-in-payload");
            return;
        }

        if (bucket == Material.WATER_BUCKET && target.getBlockData() instanceof Waterlogged) {
            event.setCancelled(true);
            placeWaterInFront(player, event.getBlockClicked(), event.getBlockFace(), event.getHand(), zoneId);
            return;
        }

        placeFromBucket(player, target, bucket, zoneId);
    }

    /**
     * Every water and lava bucket keeps what it was first bought or given as through being
     * emptied and refilled (vanilla hands back a fresh, untagged bucket each time), so the buy
     * phase can put it back - see {@link KitService#restoreBuckets}.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmptyKeepOrigin(PlayerBucketEmptyEvent event) {
        ItemStack used = event.getPlayer().getInventory().getItem(event.getHand());
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE || !isFluidBucket(used)) return;
        event.setItemStack(KitService.bucketAs(used, Material.BUCKET));
    }

    /**
     * @see #onBucketEmptyKeepOrigin
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFillKeepOrigin(PlayerBucketFillEvent event) {
        ItemStack used = event.getPlayer().getInventory().getItem(event.getHand());
        ItemStack filled = event.getItemStack();
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE || used.getType() != Material.BUCKET || !isFluidBucket(filled)) return;
        event.setItemStack(KitService.bucketAs(used, filled.getType()));
    }

    private static boolean isFluidBucket(ItemStack item) {
        return item != null && (item.getType() == Material.WATER_BUCKET || item.getType() == Material.LAVA_BUCKET);
    }

    /**
     * Buckets only empty during combat: in the buy phase (or any other moment the game holds
     * actions back) the bucket stays full and the player is told why.
     */
    private boolean bucketRefused(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null || (session.getState() == GameState.COMBAT && !session.isActionsRestricted())) return false;

        boolean buyPhase = session.getState() != GameState.COMBAT && session.getState() != GameState.ENDING;
        Messages.send(player, buyPhase ? "customitem.cannot-place-during-shopping" : "gamestate.round-is-over");
        return true;
    }

    /**
     * A water bucket used on a waterloggable block that has a use of its own - a trapdoor, a
     * fence gate, a sign - places water the way it does for a crouching player instead of using
     * the block: see {@link #placeWaterInFront}. Crouching players already get that from vanilla.
     * Runs after the item use may have been refused - e.g. a Hunter's Mark in the off hand taking
     * the click.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWaterBucketOnUsableBlock(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (event.useItemInHand() == Event.Result.DENY) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || clicked == null || event.getHand() == null) return;
        if (item == null || item.getType() != Material.WATER_BUCKET || event.getPlayer().isSneaking()) return;
        if (!(clicked.getBlockData() instanceof Waterlogged) || !clicked.getType().isInteractable()) return;

        Player player = event.getPlayer();
        UUID zoneId = zoneId(player);
        if (zoneId == null || bucketRefused(player)) return;

        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        placeWaterInFront(player, clicked, event.getBlockFace(), event.getHand(), zoneId);
    }

    /**
     * Water aimed into a waterloggable block goes into the block in front of the clicked face
     * instead - where it lands for a crouching player - since placed fluid never waterlogs
     * anything. Refused when that spot is solid or waterloggable too.
     */
    private void placeWaterInFront(Player player, Block clicked, BlockFace face, EquipmentSlot hand, UUID zoneId) {
        Block inFront = clicked.getRelative(face);
        if (inFront.getType().isSolid() || inFront.getBlockData() instanceof Waterlogged) {
            Messages.debug(player, Messages.DebugCategory.BLOCKS, "fluid:bucket refused: " + describe(clicked) + " is waterloggable, "
                    + describe(inFront) + " in front of it");
            Messages.send(player, "listener.water-bucket-waterlog-blocked");
            player.updateInventory();
            return;
        }
        if (PayloadObstacles.isInside(inFront)) {
            Messages.send(player, "gamemode-payload.cannot-place-in-payload");
            player.updateInventory();
            return;
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            player.getInventory().setItem(hand, KitService.bucketAs(player.getInventory().getItem(hand), Material.BUCKET));
        }
        player.swingHand(hand);
        bucketRedirectedAt.put(player.getUniqueId(), System.currentTimeMillis());
        SoundUtils.playAt(inFront.getLocation(), Sound.ITEM_BUCKET_EMPTY, 1.0f, 1.0f);
        placeFromBucket(player, inFront, Material.WATER_BUCKET, zoneId);
        inFront.setType(Material.WATER);
    }

    /**
     * Places an emptied bucket's fluid as a tracked placement at {@code target}: joins, drains or
     * washes away whatever placed fluid is already there, plans the spread and puts the despawn
     * countdown over the source once it has landed.
     */
    private void placeFromBucket(Player player, Block target, Material bucket, UUID zoneId) {
        Location origin = target.getLocation().toBlockLocation();
        boolean water = bucket == Material.WATER_BUCKET;
        Material fluid = water ? Material.WATER : Material.LAVA;

        PlacedFluid placedHere = fluidCells.get(origin);
        boolean onPlacedSource = placedHere != null && origin.equals(placedHere.origin);
        if (water && onPlacedSource && placedHere.fluid == Material.LAVA) {
            washAwayLava(placedHere);
        } else if (!water && onPlacedSource && placedHere.fluid == Material.WATER) {
            drainGroup(placedHere, "source replaced by lava");
        } else if (placedHere == null) {
            rememberReplacedBlock(target);
        }
        trackPlacedBlock(zoneId, target);
        PlacedFluid placement = placeQuickFluid(target, origin, fluid, zoneId);
        placement.placer = player.getUniqueId();
        if (placedHere != null && placedHere.active && placedHere.fluid == fluid) {
            joinPlacements(placedHere, placement);
        }

        Messages.debug(player, Messages.DebugCategory.BLOCKS, "fluid:bucket " + fluid + " at " + at(origin)
                + " | target was " + describe(target)
                + " | flow-distance=" + itemsConfig.getFluidFlowDistance(fluid)
                + " despawn=" + itemsConfig.getFluidDespawnSeconds(fluid) + "s");

        // Bucket-empty fires before the block actually updates, so wait a tick to confirm the
        // source really landed before putting a countdown label over it.
        SchedulerUtils.runTask(() -> {
            if (target.getType() != fluid) {
                Messages.debug(player, Messages.DebugCategory.BLOCKS, "fluid:source +1t " + at(origin) + " = " + describe(target)
                        + "  <-- SOURCE NEVER PLACED / ALREADY GONE");
                return;
            }
            showDespawnTimer(target, fluid, itemsConfig.getFluidDespawnSeconds(fluid) * 20L, water ? "aqua" : "gold");
            if (water) solidifyLavaAround(target, zoneId);
        });
    }

    /**
     * Draining the block a placement's source lives at should behave like vanilla: the whole
     * connected body starts draining with it, right away - not linger frozen in place until its
     * despawn timer (started back at placement time) eventually gets around to it. See
     * {@link #drainPlacement} for how that drain is staggered rather than instant. Draining a
     * non-source spread block instead just removes that one block; the source is still feeding
     * the rest of the pool, same as vanilla leaves the rest of a body alone when you scoop from
     * its edge.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Long redirectedAt = bucketRedirectedAt.remove(event.getPlayer().getUniqueId());
        if (redirectedAt != null && System.currentTimeMillis() - redirectedAt < REDIRECT_FOLLOW_UP_MS) {
            event.setCancelled(true);
            event.getPlayer().updateInventory();
            return;
        }

        Block target = event.getBlockClicked();
        Location loc = target.getLocation().toBlockLocation();

        PlacedFluid placement = fluidCells.get(loc);
        if (placement == null) {
            Messages.debug(event.getPlayer(), Messages.DebugCategory.BLOCKS, "fluid:drained untracked " + describe(target) + " at " + at(loc)
                    + " - left entirely to vanilla");
            return;
        }

        if (loc.equals(placement.origin)) {
            drainGroup(placement, "source scooped by " + event.getPlayer().getName());
            return;
        }

        fluidCells.remove(loc);
        fluidReplacedBlocks.remove(loc);

        Messages.debug(event.getPlayer(), Messages.DebugCategory.BLOCKS, "fluid:scooped tracked " + describe(target) + " at " + at(loc)
                + " (origin=" + at(placement.origin) + ", was a spread block) - untracked, no neighbors touched");
    }

    /**
     * A block placed into a placed fluid takes that cell over. Covering the source - with leaves,
     * say - drains the whole pool the same way scooping it up does.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlacedInFluid(BlockPlaceEvent event) {
        Block block = event.getBlock();
        if (block.getType() == Material.WATER || block.getType() == Material.LAVA) return;

        Location loc = block.getLocation().toBlockLocation();
        PlacedFluid placement = fluidCells.get(loc);
        if (placement == null) return;

        fluidReplacedBlocks.remove(loc);
        if (loc.equals(placement.origin)) {
            drainGroup(placement, "source covered by " + event.getPlayer().getName());
        } else {
            fluidCells.remove(loc);
        }
    }

    /**
     * Leaves placed into a water source hold the water; breaking them lets it out as a source of
     * its own. It spreads and despawns as a placed bucket's water, not by vanilla flow, and puts
     * back air when it goes.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWaterloggedLeavesBroken(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isLeafBlock(block.getType()) || !(block.getBlockData() instanceof Waterlogged leaves) || !leaves.isWaterlogged()) return;
        UUID zoneId = zoneId(event.getPlayer());
        if (zoneId == null) return;

        Location loc = block.getLocation().toBlockLocation();
        SchedulerUtils.runTask(() -> {
            if (block.getType() != Material.WATER || fluidCells.containsKey(loc)) return;
            trackPlacedBlock(zoneId, block);
            placeQuickFluid(block, loc, Material.WATER, zoneId);
            showDespawnTimer(block, Material.WATER, itemsConfig.getFluidDespawnSeconds(Material.WATER) * 20L, "aqua");
            Messages.debug(event.getPlayer(), Messages.DebugCategory.BLOCKS, "fluid:water out of broken leaves at " + at(loc) + " - quick water with a despawn timer");
        });
    }

    /**
     * The payload clearing its path. Clearing a placed fluid's source drains the whole pool, the
     * same way scooping it does; a spread cell it clears just leaves its placement.
     */
    @EventHandler
    public void onPayloadClearBlock(PayloadClearBlockEvent event) {
        Location loc = event.getBlock().getLocation().toBlockLocation();
        PlacedFluid placement = fluidCells.get(loc);
        if (placement == null) return;

        fluidReplacedBlocks.remove(loc);
        if (loc.equals(placement.origin)) {
            drainGroup(placement, "source cleared by the payload");
        } else {
            fluidCells.remove(loc);
        }
    }

    /**
     * A player respawning clears their team's no-block spawn area of everything players placed
     * in it, whoever placed it: blocks, webs, leaves, fluids, Bounce Pads, Speedboxes and Blooming
     * Rose trees. The map's own blocks stay.
     */
    @EventHandler
    public void onSpawnClearNoBlockArea(PlayerBackToGameEvent event) {
        Player player = event.getPlayer();
        GameSession session = gameManager.getPlayerSession(player);
        Team team = session == null ? null : session.getPlayerTeam(player);
        if (team == null || session.getArenaTemplate() == null || session.getGameWorld() == null) return;

        Location[] corners = session.getArenaTemplate().getNoBlockArea(TeamColor.fromTeamNumber(team.getTeamNumber()));
        if (corners != null) clearNoBlockArea(session, corners);

        int inUse = session.getGamemode() instanceof PayloadGamemode payload ? payload.getCheckpoint() : 0;
        for (int spawn = 1; spawn <= TemplateWorld.NEUTRAL_NO_BLOCK_AREAS; spawn++) {
            if (inUse != 0 && spawn != inUse) continue;
            Location[] neutral = session.getArenaTemplate().getNeutralNoBlockArea(spawn);
            if (neutral == null) continue;
            clearNoBlockArea(session, neutral);
            Messages.debug(player, Messages.DebugCategory.BLOCKS, player.getName() + " spawned - cleared neutral no-block area " + spawn);
        }
    }

    private void clearNoBlockArea(GameSession session, Location[] corners) {
        World world = session.getGameWorld();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Location corner : corners) {
            minX = Math.min(minX, corner.getBlockX());
            maxX = Math.max(maxX, corner.getBlockX());
            minY = Math.min(minY, corner.getBlockY());
            maxY = Math.max(maxY, corner.getBlockY());
            minZ = Math.min(minZ, corner.getBlockZ());
            maxZ = Math.max(maxZ, corner.getBlockZ());
        }
        minY -= configManager.getNoBlockAreaClearBelow();
        maxY += configManager.getNoBlockAreaClearAbove();

        BloomingRoseHandler roses = customItemManager.getHandler(BloomingRoseHandler.class);
        BouncePadHandler pads = customItemManager.getHandler(BouncePadHandler.class);
        BoomboxHandler boomboxes = customItemManager.getHandler(BoomboxHandler.class);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!SpawnZoneUtils.isInOutline(corners, new Location(world, x + 0.5, 0, z + 0.5))) continue;
                for (int y = minY; y <= maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir() || roses.onRoseStructureBroken(block)) continue;
                    if (pads.isBouncePad(block) || boomboxes.isBoombox(block)) {
                        block.setType(Material.AIR);
                        continue;
                    }
                    clearPlacedAt(session.getSessionId(), block);
                }
            }
        }
    }

    /**
     * Clears a block or fluid cell a player placed, putting back whatever it replaced. A fluid's
     * source drains its whole pool, as scooping it does.
     */
    private void clearPlacedAt(UUID sessionId, Block block) {
        Location loc = block.getLocation().toBlockLocation();
        PlacedFluid placement = fluidCells.get(loc);
        if (placement != null && placement.sessionId.equals(sessionId)) {
            if (loc.equals(placement.origin)) {
                drainGroup(placement, "cleared from a no-block spawn area");
            } else {
                fluidCells.remove(loc);
                restoreAfterFluid(block);
            }
        }

        Set<Location> placed = placedBlocks.get(sessionId);
        if (placed != null && placed.remove(loc)) {
            cancelWebDespawnTask(loc);
            cancelLeafDecayTask(loc);
            removeDespawnTimer(loc);
            if (placement == null) restoreAfterFluid(block);
        }
    }

    /**
     * Lava turning to obsidian or cobblestone against water. A placement whose source solidifies
     * stops spreading and drains, like scooping it - the planned rings used to keep flowing out
     * of the new obsidian. A spread cell that solidifies just leaves its placement. Either way the
     * new block despawns like the obsidian placed water makes (see {@link #solidifyLavaAround}).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFluidSolidified(BlockFormEvent event) {
        Location loc = event.getBlock().getLocation().toBlockLocation();
        PlacedFluid placement = fluidCells.get(loc);
        if (placement == null) return;

        Material formed = event.getNewState().getType();
        if (loc.equals(placement.origin)) {
            drainGroup(placement, "source turned to " + formed);
        } else {
            fluidCells.remove(loc);
        }

        SchedulerUtils.runTask(() -> {
            if (loc.isWorldLoaded() && loc.getBlock().getType() == formed) scheduleSolidifiedDespawn(loc.getBlock(), formed);
        });
    }

    /**
     * Placed water reaching lava turns that lava to obsidian, placed lava and the map's own
     * alike. A placed lava source that turns drains the rest of its pool, like scooping it.
     */
    private void solidifyLavaAround(Block water, UUID zoneId) {
        for (BlockFace face : TOUCHING_FACES) {
            Block lava = water.getRelative(face);
            if (lava.getType() != Material.LAVA) continue;

            Location loc = lava.getLocation().toBlockLocation();
            PlacedFluid placement = fluidCells.get(loc);
            if (placement == null) {
                fluidReplacedBlocks.putIfAbsent(loc, lava.getBlockData());
            } else if (loc.equals(placement.origin)) {
                drainGroup(placement, "source turned to obsidian by water");
            } else {
                fluidCells.remove(loc);
            }

            lava.setType(Material.OBSIDIAN, false);
            trackPlacedBlock(zoneId, lava);
            SoundUtils.playAt(loc.clone().add(0.5, 0.5, 0.5), Sound.BLOCK_LAVA_EXTINGUISH, 0.6f, 1.0f);
            scheduleSolidifiedDespawn(lava, Material.OBSIDIAN);
        }
    }

    /**
     * Lava that met water stays solid for {@code obsidian-despawn-seconds} under a purple
     * countdown, then breaks with a puff of purple and gives back whatever was there before.
     */
    private void scheduleSolidifiedDespawn(Block block, Material formed) {
        long ticks = itemsConfig.getFluidObsidianDespawnSeconds() * 20L;
        showDespawnTimer(block, formed, ticks, "light_purple");

        Location loc = block.getLocation().toBlockLocation();
        runUtilityLater(loc.getWorld(), () -> {
            if (!loc.isWorldLoaded()) return;
            Block current = loc.getBlock();
            if (current.getType() != formed) return;

            Location center = loc.clone().add(0.5, 0.5, 0.5);
            ParticleUtils.spawnDust(center, OBSIDIAN_BREAK_COLOR, 0.6f, 14, 0.35);
            SoundUtils.playAt(center, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 0.8f, 0.9f);
            restoreAfterFluid(current);
        }, ticks);
    }

    /**
     * Drains every placement in a group (see {@link #joinPlacements}), each the way
     * {@link #drainPlacement} drains one.
     */
    private void drainGroup(PlacedFluid placement, String reason) {
        for (PlacedFluid member : List.copyOf(placement.group)) {
            drainPlacement(member, reason);
        }
    }

    /**
     * A placement's despawn timer ran out. In a group only the member with the latest timer
     * drains it - an earlier one leaves the body to that one.
     */
    private void despawnPlacement(PlacedFluid placement) {
        for (PlacedFluid member : placement.group) {
            if (member.active && member.despawnAt > placement.despawnAt) return;
        }
        drainGroup(placement, "despawn timer");
    }

    /**
     * Joins a placement to the one its fluid was emptied onto, so draining any source in the
     * group drains the whole body, however many buckets went on top of each other. The group
     * lasts as long as its newest member, and every source's countdown label says so.
     */
    private static void joinPlacements(PlacedFluid existing, PlacedFluid added) {
        Set<PlacedFluid> group = existing.group;
        group.addAll(added.group);

        long despawnAt = 0;
        for (PlacedFluid member : group) {
            member.group = group;
            despawnAt = Math.max(despawnAt, member.despawnAt);
        }
        for (PlacedFluid member : group) {
            extendDespawnTimer(member.origin, despawnAt);
        }
    }

    /**
     * Drains an entire placement - source and every revealed/still-pending ring. Marking it
     * inactive and untracking the source immediately is what stops {@link #revealRing} from
     * placing any ring that hadn't gone out yet, so a placement drained before it even finished
     * spreading (or before it started at all) yields no further flow, matching how vanilla
     * behaves when a source is scooped the instant it's placed. Already-revealed rings stay
     * tracked (still protected from vanilla reprocessing) right up until the tick they're
     * actually restored: removal is staggered source-first, then outward ring by ring, one ring
     * per {@code drain-ticks} of that fluid - matching how vanilla recession actually
     * cascades (the ring touching the now-missing source is the first to lose its supply and
     * recede, which is what leaves the next ring out unsupplied a tick later, and so on outward)
     * rather than the whole body vanishing in one instant frame.
     */
    private void drainPlacement(PlacedFluid placement, String reason) {
        if (!placement.active) return;
        placement.active = false;
        fluidCells.remove(placement.origin);

        Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:draining placement at " + at(placement.origin) + " (" + reason + ")");

        long tickInterval = itemsConfig.getFluidDrainTicks(placement.fluid);
        long delay = 0;
        SchedulerUtils.runTaskLater(() -> removeFluidRing(placement, List.of(placement.origin), true), delay);
        delay += tickInterval;

        for (List<FluidStep> ring : placement.rings) {
            List<Location> cells = ring.stream().map(FluidStep::location).toList();
            SchedulerUtils.runTaskLater(() -> removeFluidRing(placement, cells, false), delay);
            delay += tickInterval;
        }
    }

    /**
     * Water emptied onto a placed lava source removes the whole lava placement on the spot, so the
     * water spreads into its cells. The lava source is never remembered as the water's replaced
     * block: restoring it when the water drained left untracked lava on the map for good.
     */
    private void washAwayLava(PlacedFluid lava) {
        for (PlacedFluid member : List.copyOf(lava.group)) {
            member.active = false;
            fluidCells.remove(member.origin);
            if (!member.origin.equals(lava.origin)) {
                Block source = member.origin.getBlock();
                if (source.getType() == Material.LAVA) restoreAfterFluid(source);
            }

            for (List<FluidStep> ring : member.rings) {
                for (FluidStep step : ring) {
                    Location loc = step.location();
                    if (fluidCells.get(loc) != member) continue;

                    fluidCells.remove(loc);
                    Block block = loc.getBlock();
                    if (block.getType() == Material.LAVA) restoreAfterFluid(block);
                }
            }
        }

        Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:lava placement at " + at(lava.origin) + " washed away by water on its source");
    }

    /**
     * Restores (or untracks) every block in one ring. Only the source ring gets a sound cue. A
     * cell another placement has taken over since - a bucket emptied onto it - is left to that one.
     */
    private void removeFluidRing(PlacedFluid placement, List<Location> ring, boolean playSound) {
        for (Location loc : ring) {
            PlacedFluid owner = fluidCells.get(loc);
            if (owner != null && owner != placement) continue;

            Block block = loc.getBlock();
            Material type = block.getType();
            if (type == Material.WATER || type == Material.LAVA) {
                Location center = loc.clone().add(0.5, 0.5, 0.5);
                if (type == Material.WATER) {
                    ParticleUtils.spawn(Particle.SPLASH, center, 6, 0.3, 0.2, 0.3, 0.05);
                    if (playSound) SoundUtils.playAt(center, Sound.ENTITY_GENERIC_SPLASH, 0.5f, 1.0f);
                } else {
                    ParticleUtils.spawn(Particle.LAVA, center, 4, 0.25, 0.2, 0.25, 0);
                    if (playSound) SoundUtils.playAt(center, Sound.BLOCK_LAVA_EXTINGUISH, 0.5f, 1.0f);
                }
                restoreAfterFluid(block);
            }
            fluidCells.remove(loc);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockPlaceGame(BlockPlaceEvent event) {
        if (event.isCancelled()) return;

        Player player = event.getPlayer();
        UUID zoneId = zoneId(player);
        if (zoneId == null) return;

        GameSession session = gameManager.getPlayerSession(player);
        if (session != null && !validateBlockPlaceContext(event, player, session)) {
            return;
        }

        Block block = event.getBlock();
        Material blockType = block.getType();
        UUID playerId = player.getUniqueId();
        if (session == null) practicePlacedBlocks.add(block.getLocation().toBlockLocation());

        if (handleWebPlacement(event, blockType, zoneId, playerId, block)) return;
        if (handleLeafPlacement(event, blockType, zoneId, playerId, block)) return;
        if (session == null) {
            schedulePracticeBlockDespawn(block);
            return;
        }
        if (handleWaterLavaPlacement(event, blockType, zoneId, playerId, player, session)) return;

        trackPlacedBlock(zoneId, block);
    }

    /**
     * Any other block a practicing player places goes after the same 8 seconds as leaves and
     * webs, so the hub doesn't keep it.
     */
    private void schedulePracticeBlockDespawn(Block block) {
        Location loc = block.getLocation().toBlockLocation();
        Material type = block.getType();
        showDespawnTimer(block, type, 160, "gray");
        SchedulerUtils.runTaskLater(() -> {
            practicePlacedBlocks.remove(loc);
            if (block.getType() != type) return;

            Location center = loc.clone().add(0.5, 0.5, 0.5);
            ParticleUtils.spawn(Particle.FALLING_DUST, center, 10, 0.3, block.getBlockData());
            SoundUtils.playAt(center, block.getBlockData().getSoundGroup().getBreakSound(), 1.0f, 1.0f);
            block.setType(Material.AIR);
        }, 160);
    }

    /**
     * A practicing player's own placed blocks break without dropping anything - the hub's other
     * blocks stay protected by {@code LobbyListener}.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPracticeBlockBreak(BlockBreakEvent event) {
        if (isPracticePlacedBlock(event.getBlock())) event.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPracticeBlockBroken(BlockBreakEvent event) {
        Location loc = event.getBlock().getLocation().toBlockLocation();
        if (practicePlacedBlocks.remove(loc)) removeDespawnTimer(loc);
    }

    /**
     * Validate block placement context (session, world, state)
     */
    private boolean validateBlockPlaceContext(BlockPlaceEvent event, Player player, GameSession session) {
        if (session == null) return false;

        if (!player.getWorld().equals(session.getGameWorld())) {
            Messages.debug(player, Messages.DebugCategory.BLOCKS, "World mismatch in BlockPlaceEvent");
            event.setCancelled(true);
            return false;
        }

        if (session.isActionsRestricted()) {
            Messages.debug(player, Messages.DebugCategory.BLOCKS, "Block placement blocked during a restricted sequence");
            event.setCancelled(true);
            return false;
        }

        GameState state = session.getState();
        Material blockType = event.getBlockPlaced().getType();

        if (state == GameState.SHOPPING) {
            // Only allow water/lava buckets during shopping (for refill)
            if (blockType != Material.WATER && blockType != Material.LAVA) {
                Messages.debug(player, Messages.DebugCategory.BLOCKS, "Only water/lava placement allowed during SHOPPING");
                event.setCancelled(true);
                return false;
            }
        } else if (state != GameState.COMBAT) {
            Messages.debug(player, Messages.DebugCategory.BLOCKS, "Block placement refused: the session isn't in COMBAT or SHOPPING");
            event.setCancelled(true);
            return false;
        }

        return true;
    }

    /**
     * Handle web block placement (max 8 per player)
     */
    private boolean handleWebPlacement(BlockPlaceEvent event, Material blockType, UUID sessionId, UUID playerId, Block block) {
        if (blockType != Material.COBWEB) return false;

        // Track placed block and schedule despawn (limit handled by inventory control)
        trackPlacedBlock(sessionId, block);
        scheduleWebDespawn(block);
        showDespawnTimer(block, Material.COBWEB, 160, "white");
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        event.setCancelled(true);
    }

    /**
     * Handle leaf block placement - no placement limit, just tracking for despawn/cleanup.
     */
    private boolean handleLeafPlacement(BlockPlaceEvent event, Material blockType, UUID sessionId, UUID playerId, Block block) {
        if (!isLeafBlock(blockType)) return false;

        long lifespanTicks = leafLifespanTicks(sessionId, playerId);
        trackPlacedBlock(sessionId, block);
        scheduleLeafDecay(block, lifespanTicks);
        showDespawnTimer(block, blockType, lifespanTicks, "green");
        return true;
    }

    /**
     * How long a player's next placed leaves last: {@code leaves.start-seconds}, less
     * {@code seconds-per-step} for every {@code blocks-per-step} leaves they've already placed
     * this round, never under {@code minimum-seconds}. The count starts over at the next buy
     * phase ({@link #cleanupRound}); practice leaves always last the full time.
     */
    private long leafLifespanTicks(UUID zoneId, UUID playerId) {
        int start = itemsConfig.getLeafStartSeconds();
        if (PRACTICE_ZONE.equals(zoneId)) return start * 20L;

        int placedBefore = leavesPlacedThisRound.computeIfAbsent(zoneId, k -> new ConcurrentHashMap<>())
                .merge(playerId, 1, Integer::sum) - 1;
        int steps = placedBefore / Math.max(1, itemsConfig.getLeafBlocksPerStep());
        int seconds = Math.max(itemsConfig.getLeafMinimumSeconds(), start - steps * itemsConfig.getLeafSecondsPerStep());
        return seconds * 20L;
    }

    /**
     * Handle water/lava placement (max 4 per team)
     */
    private boolean handleWaterLavaPlacement(BlockPlaceEvent event, Material blockType, UUID sessionId, UUID playerId, Player player, GameSession session) {
        if (blockType != Material.WATER && blockType != Material.LAVA) return false;

        Team team = session.getTeamRed().hasPlayer(playerId) ? session.getTeamRed() : session.getTeamBlue();
        int teamNum = team.getTeamNumber();

        int currentCount = waterLavaSourceCount.computeIfAbsent(sessionId, k -> new HashMap<>())
            .getOrDefault(teamNum, 0);

        if (currentCount >= 4) {
            event.setCancelled(true);
            Messages.send(player, "listener.max-water-lava-sources");
            return true;
        }

        waterLavaSourceCount.get(sessionId).put(teamNum, currentCount + 1);
        trackPlacedBlock(sessionId, event.getBlock());

        Location origin = event.getBlock().getLocation().toBlockLocation();
        placeQuickFluid(event.getBlock(), origin, blockType, sessionId);
        showDespawnTimer(event.getBlock(), blockType, itemsConfig.getFluidDespawnSeconds(blockType) * 20L,
                blockType == Material.WATER ? "aqua" : "gold");
        return true;
    }

    // ==================== PLACED-UTILITY DESPAWN TIMERS ====================

    /**
     * Put a colour-matched countdown above a placed utility block so both teams can read how
     * much longer it will be there. Only the block the player actually placed gets one - the
     * water/lava blocks {@link #placeQuickFluid} spreads out from it would otherwise stack a
     * dozen overlapping labels on one puddle.
     *
     * @param material what the block is expected to be for as long as the timer runs - passed
     *                 explicitly rather than read off {@code block}, since the bucket path
     *                 places its fluid a tick after the event that starts the timer
     */
    private static void showDespawnTimer(Block block, Material material, long durationTicks, String colorTag) {
        Location loc = block.getLocation().toBlockLocation();
        if (loc.getWorld() == null) return;
        removeDespawnTimer(loc);

        TextDisplay display = loc.getWorld().spawn(loc.clone().add(0.5, 1.1, 0.5), TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
        });

        despawnTimers.put(loc, new DespawnTimer(display, material,
                utilityClock(loc.getWorld()) + durationTicks * 50L, colorTag));
        startDespawnTimerTask();
    }

    /**
     * One shared ticker drives every countdown label instead of a task per block - a team can
     * easily have dozens of leaves and webs out at once. Stops itself once nothing is left to
     * count down.
     */
    private static void startDespawnTimerTask() {
        if (despawnTimerTask != null) return;

        despawnTimerTask = SchedulerUtils.runTaskTimer(() -> {
            Map<World, Long> clocks = new HashMap<>();
            despawnTimers.entrySet().removeIf(entry -> {
                Location loc = entry.getKey();
                DespawnTimer timer = entry.getValue();
                long remainingMs = timer.expiresAt() - clocks.computeIfAbsent(loc.getWorld(), BlockListener::utilityClock);

                // isWorldLoaded() rather than a null check: a session's world copy is deleted
                // when the game ends, and touching a block in it after that would blow up.
                boolean finished = remainingMs <= 0
                        || timer.display().isDead()
                        || !loc.isWorldLoaded()
                        || loc.getBlock().getType() != timer.material();
                if (finished) {
                    if (!timer.display().isDead()) timer.display().remove();
                    return true;
                }

                long seconds = (long) Math.ceil(remainingMs / 1000.0);
                timer.display().text(Messages.parse("<" + timer.colorTag() + ">" + seconds + "s</" + timer.colorTag() + ">"));
                return false;
            });

            if (despawnTimers.isEmpty() && despawnTimerTask != null) {
                despawnTimerTask.cancel();
                despawnTimerTask = null;
            }
        }, 0L, 10L);
    }

    /**
     * Moves a countdown label's end time, e.g. when its fluid joins a group that lasts longer.
     */
    private static GameSession sessionIn(World world) {
        if (world == null) return null;
        for (GameSession session : CashClashPlugin.getInstance().getGameManager().getActiveSessions()) {
            if (world.equals(session.getGameWorld())) return session;
        }
        return null;
    }

    /**
     * A placed utility's despawn: in a game's world it waits through a pause like every other
     * match timer.
     */
    private static BukkitTask runUtilityLater(World world, Runnable task, long delayTicks) {
        GameSession session = sessionIn(world);
        return session != null ? session.runTaskLater(task, delayTicks) : SchedulerUtils.runTaskLater(task, delayTicks);
    }

    /**
     * The clock utility countdowns go by - the match clock in a game's world, so it stops while
     * paused (see {@link GameSession#now}).
     */
    private static long utilityClock(World world) {
        GameSession session = sessionIn(world);
        return session != null ? session.now() : System.currentTimeMillis();
    }

    private static void extendDespawnTimer(Location loc, long expiresAt) {
        despawnTimers.computeIfPresent(loc.toBlockLocation(),
                (key, timer) -> new DespawnTimer(timer.display(), timer.material(), expiresAt, timer.colorTag()));
    }

    private static void removeDespawnTimer(Location loc) {
        DespawnTimer timer = despawnTimers.remove(loc.toBlockLocation());
        if (timer != null && !timer.display().isDead()) {
            timer.display().remove();
        }
    }

    /**
     * Track a placed block location
     */
    private void trackPlacedBlock(UUID sessionId, Block block) {
        Location loc = block.getLocation().toBlockLocation();
        placedBlocks.computeIfAbsent(sessionId, k -> new HashSet<>()).add(loc);
    }

    /**
     * In the practice range lava only hurts and ignites whoever emptied it - another player's
     * bucket can't burn you. The map's own lava still does.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPracticeLavaDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.LAVA || !(event.getEntity() instanceof Player player)) return;
        if (!inOthersPracticeLava(player)) return;
        event.setCancelled(true);
        Messages.debug(player, Messages.DebugCategory.BLOCKS, "fluid:practice lava damage cancelled - not their lava");
    }

    /**
     * @see #onPracticeLavaDamage
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPracticeLavaIgnite(EntityCombustByBlockEvent event) {
        if (event.getEntity() instanceof Player player && inOthersPracticeLava(player)) event.setCancelled(true);
    }

    private boolean inOthersPracticeLava(Player player) {
        if (!practiceRangeManager.isPracticing(player)) return false;
        BoundingBox box = player.getBoundingBox();
        World world = player.getWorld();
        boolean others = false;
        for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++) {
            for (int y = (int) Math.floor(box.getMinY()); y <= (int) Math.floor(box.getMaxY()); y++) {
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType() != Material.LAVA) continue;
                    PlacedFluid placement = fluidCells.get(block.getLocation());
                    if (placement == null || player.getUniqueId().equals(placement.placer)) return false;
                    others = true;
                }
            }
        }
        return others;
    }

    /**
     * Suppresses vanilla flow for any fluid this plugin placed. planQuickFluid already worked out
     * its full reach in every direction; letting vanilla flow on top of that is what produced the
     * terrain-dependent, sometimes-it-does-sometimes-it-doesn't spreading that the fixed reach
     * exists to replace.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onWaterLavaSpread(BlockFromToEvent event) {
        if (event.isCancelled()) return;

        Material type = event.getBlock().getType();
        if (type != Material.WATER && type != Material.LAVA) return;

        Location from = event.getBlock().getLocation().toBlockLocation();
        Location to = event.getToBlock().getLocation().toBlockLocation();
        if (fluidCells.containsKey(from)) {
            event.setCancelled(true);
            Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:cancelled vanilla flow " + at(from) + " -> " + at(to));
        } else {
            Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:untracked vanilla flow allowed " + at(from) + " -> " + at(to)
                    + " (not a tracked block - left to vanilla)");
        }
    }

    /**
     * A tracked fluid block is meant to be entirely frozen - never reprocessed by vanilla's own
     * fluid logic, only ever changed by this class's own spread/despawn/restore code. Removing a
     * neighboring block (e.g. draining a source with {@link #onBucketFill}) still fires a normal
     * physics update to its neighbors regardless of how those neighbors were themselves placed,
     * which is a separate notification path from {@link #onWaterLavaSpread}'s BlockFromToEvent
     * cancellation - cancelling it here too closes that gap instead of letting vanilla's fluid
     * tick reprocess (and reshape) the frozen ring right after a drain.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFluidPhysics(BlockPhysicsEvent event) {
        Block block = event.getBlock();
        Material type = block.getType();
        if (type != Material.WATER && type != Material.LAVA) return;

        Location loc = block.getLocation().toBlockLocation();
        if (!fluidCells.containsKey(loc)) return;

        event.setCancelled(true);
        Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:cancelled physics update on frozen " + describe(block) + " at " + at(loc));
    }

    /** Compact "x,y,z" for the FLUID debug lines. */
    private static String at(Location loc) {
        return loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }

    private static String describe(Block block) {
        String type = block.getType().toString();
        if (block.getBlockData() instanceof Levelled levelled) {
            return type + "(level=" + levelled.getLevel() + ")";
        }
        return type;
    }

    /** Why a direction was refused, for the FLUID trace. */
    private static String flowBlockedReason(Block block) {
        Material type = block.getType();
        if (type == Material.WATER || type == Material.LAVA) return "already " + type;
        if (block.getBlockData() instanceof Waterlogged) return "waterloggable";
        if (type.isSolid()) return "solid " + type;
        return "allowed";
    }

    /**
     * Records a block the fluid is about to overwrite, unless it was only air. A player-placed
     * web or leaf block (the latter only ever reached by lava) is destroyed for good instead of
     * remembered: its despawn task gives up once it is gone, so putting it back when the fluid
     * drains would leave it there permanently.
     */
    private static void rememberReplacedBlock(Block block) {
        Material type = block.getType();
        if (type == Material.AIR) return;

        Location loc = block.getLocation().toBlockLocation();
        if (type == Material.COBWEB && webDespawnTasks.containsKey(loc)) {
            cancelWebDespawnTask(loc);
            removeDespawnTimer(loc);
            practicePlacedBlocks.remove(loc);
            Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:washed away placed web at " + at(loc));
            return;
        }
        if (isPlacedLeaves(block)) {
            cancelLeafDecayTask(loc);
            removeDespawnTimer(loc);
            practicePlacedBlocks.remove(loc);
            Location center = loc.clone().add(0.5, 0.5, 0.5);
            ParticleUtils.spawn(Particle.LARGE_SMOKE, center, 6, 0.3, 0.3, 0.3, 0.02);
            SoundUtils.playAt(center, Sound.BLOCK_FIRE_EXTINGUISH, 0.6f, 1.2f);
            Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:burned placed leaves at " + at(loc));
            return;
        }
        fluidReplacedBlocks.putIfAbsent(loc, block.getBlockData());
    }

    private static boolean isPlacedLeaves(Block block) {
        return isLeafBlock(block.getType()) && leafDecayTasks.containsKey(block.getLocation().toBlockLocation());
    }

    /**
     * Puts back whatever the fluid displaced here, or clears to air if it displaced nothing.
     */
    private static void restoreAfterFluid(Block block) {
        Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:despawn " + at(block.getLocation().toBlockLocation()) + " was " + describe(block));
        BlockData original = fluidReplacedBlocks.remove(block.getLocation().toBlockLocation());
        if (original != null) {
            block.setBlockData(original, false);
        } else {
            block.setType(Material.AIR);
        }
    }

    /**
     * Whether the spread may step into a block. Anything without a collision box gives way -
     * plants, buttons, levers, torches - so a direction is never skipped just because something
     * is standing in it, which is the vanilla behaviour being replaced. Only real map geometry
     * stops the flow, and waterlogging stays refused. Lava also burns through player-placed
     * leaves, falling or spreading into them like open space.
     */
    private boolean canFlowInto(Block block, Material fluid) {
        Material type = block.getType();
        if (type == Material.WATER || type == Material.LAVA) return false;
        if (PayloadObstacles.isInside(block)) return false;
        if (fluid == Material.LAVA && isPlacedLeaves(block)) return true;
        if (block.getBlockData() instanceof Waterlogged) return false;
        return !type.isSolid();
    }

    /**
     * Places one spread block as <em>flowing</em> fluid at the level the plan gave it - its
     * horizontal hop count while spreading, falling while it drops. Physics stays off: vanilla
     * would immediately recompute these into its own flow pattern, which is the behaviour this
     * whole spread exists to replace. Only the block the player placed is left as a source.
     */
    private void placeFlowingFluid(Block block, Material fluid, int level) {
        rememberReplacedBlock(block);
        block.setType(fluid, false);

        if (!(block.getBlockData() instanceof Levelled levelled)) return;

        levelled.setLevel(Math.clamp(level, levelled.getMinimumLevel() + 1, levelled.getMaximumLevel()));
        block.setBlockData(levelled, false);
    }

    /**
     * Computes and starts revealing a "quick fluid" placement: the whole reachable extent is
     * planned once, synchronously, up front (see {@link #planQuickFluid}) - there's no live
     * recursion for a concurrent drain to race against, since nothing is placed until the plan is
     * already final. The source sits alone for one full flow tick before the first ring goes
     * out, same as vanilla - starting the reveal inline made the whole spread land a step ahead
     * of where real water would be. Also starts the placement's despawn timer immediately, same
     * as the source's own countdown label.
     */
    private PlacedFluid placeQuickFluid(Block source, Location origin, Material fluid, UUID sessionId) {
        long despawnTicks = itemsConfig.getFluidDespawnSeconds(fluid) * 20L;
        PlacedFluid placement = new PlacedFluid(origin, fluid, sessionId, planQuickFluid(source, fluid),
                utilityClock(origin.getWorld()) + despawnTicks * 50L);
        fluidCells.put(origin, placement);

        SchedulerUtils.runTaskLater(() -> revealRing(placement, 0), itemsConfig.getFluidFlowTicks(fluid));
        runUtilityLater(origin.getWorld(), () -> despawnPlacement(placement), despawnTicks);
        return placement;
    }

    /**
     * Works out the full extent of a placement in one synchronous pass, as rings in reveal
     * order - each ring is every cell the fluid reaches on the same flow tick. A cell with open
     * space under it only falls, one block per tick, at most {@code fall-max-depth} below where
     * it went over the edge. Only a cell sitting on solid ground spreads sideways, up to
     * {@code flow-distance} hops from the source in total. A column that never lands (runs out of
     * fall depth, or drops into other fluid) therefore never spreads from mid-air, and columns
     * fall side by side instead of one after another. Beyond that the reach is deliberately
     * unconditional: vanilla decides per-direction whether fluid advances based on the
     * surrounding terrain, and a fixed reach replaces that so a placed bucket always produces the
     * same shape whatever it's placed against.
     */
    private List<List<FluidStep>> planQuickFluid(Block source, Material fluid) {
        record Front(Location location, int hops, int fallLeft) {}

        int flowDistance = itemsConfig.getFluidFlowDistance(fluid);
        int fallMaxDepth = itemsConfig.getFluidFallMaxDepth(fluid);

        Location origin = source.getLocation().toBlockLocation();
        Set<Location> seen = new HashSet<>();
        seen.add(origin);

        List<List<FluidStep>> rings = new ArrayList<>();
        List<Front> frontier = List.of(new Front(origin, 0, fallMaxDepth));
        while (!frontier.isEmpty()) {
            List<FluidStep> ring = new ArrayList<>();
            List<Front> nextFrontier = new ArrayList<>();

            for (Front cell : frontier) {
                Location below = cell.location().clone().add(0, -1, 0);
                Block belowBlock = below.getBlock();
                if (canFlowInto(belowBlock, fluid)) {
                    if (cell.fallLeft() > 0 && seen.add(below)) {
                        ring.add(new FluidStep(below, FALLING_FLUID_LEVEL));
                        nextFrontier.add(new Front(below, cell.hops(), cell.fallLeft() - 1));
                    }
                    continue;
                }
                if (!belowBlock.getType().isSolid() || cell.hops() >= flowDistance) continue;

                int hops = cell.hops() + 1;
                for (BlockFace face : HORIZONTAL_FACES) {
                    Location side = cell.location().clone().add(face.getModX(), 0, face.getModZ());
                    if (!seen.add(side) || !canFlowInto(side.getBlock(), fluid)) continue;
                    ring.add(new FluidStep(side, Math.min(hops, MAX_FLOWING_FLUID_LEVEL)));
                    nextFrontier.add(new Front(side, hops, fallMaxDepth));
                }
            }

            if (ring.isEmpty()) break;
            rings.add(ring);
            frontier = nextFrontier;
        }

        return rings;
    }

    /**
     * Reveals one ring, then schedules the next - one ring per flow tick, matching how fluid used
     * to spread one hop at a time. Bails out, placing nothing further, the moment the placement
     * is drained: {@code active} is checked fresh on every call, so this stops immediately
     * whether the drain happened before this ring's turn even came up (including before the very
     * first ring - a placement drained the instant it's placed produces no flow at all, matching
     * vanilla) or partway through revealing.
     */
    private void revealRing(PlacedFluid placement, int index) {
        if (!placement.active || index >= placement.rings.size()) return;

        int ringNumber = index + 1;
        for (FluidStep step : placement.rings.get(index)) {
            Location loc = step.location();
            Block block = loc.getBlock();
            if (!canFlowInto(block, placement.fluid)) {
                Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:  ring " + ringNumber + " skip " + at(loc) + ": " + flowBlockedReason(block));
                continue;
            }

            placeFlowingFluid(block, placement.fluid, step.level());
            fluidCells.put(loc, placement);
            trackPlacedBlock(placement.sessionId, block);
            Messages.debug(Messages.DebugCategory.BLOCKS, "fluid:  ring " + ringNumber + " placed " + describe(block) + " at " + at(loc));
            if (placement.fluid == Material.WATER) solidifyLavaAround(block, placement.sessionId);
        }

        SchedulerUtils.runTaskLater(() -> revealRing(placement, index + 1), itemsConfig.getFluidFlowTicks(placement.fluid));
    }

    /**
     * Schedule an arrow to despawn after 5 seconds.
     */
    private void scheduleArrowDespawn(AbstractArrow arrow) {
        SchedulerUtils.runTaskLater(() -> {
            if (!arrow.isDead()) {
                ParticleUtils.spawn(Particle.CRIT, arrow.getLocation(), 8, 0.2);
                SoundUtils.playAt(arrow.getLocation(), Sound.ENTITY_ARROW_HIT, 0.5f, 1.2f);
                arrow.remove();
            }
        }, 100);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onArrowShoot(EntityShootBowEvent event) {
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;
        scheduleArrowDespawn(arrow);
    }

    // ==================== STATIC UTILITIES ====================

    /**
     * Handle leaf block breaks - don't drop items.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onLeafBreak(BlockBreakEvent event) {
        if (event.isCancelled()) return;

        Block block = event.getBlock();
        Material type = block.getType();

        if (isLeafBlock(type)) {
            event.setDropItems(false);
            cancelLeafDecayTask(block.getLocation());
            removeDespawnTimer(block.getLocation());
        }
    }

    private static void cancelLeafDecayTask(Location loc) {
        BukkitTask task = leafDecayTasks.remove(loc.toBlockLocation());
        if (task != null) {
            task.cancel();
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onBlockBreakShopPhase(BlockBreakEvent event) {
        if (event.isCancelled()) return;

        Player player = event.getPlayer();
        GameSession session = gameManager.getPlayerSession(player);

        if (session != null && (session.getState() == GameState.SHOPPING || session.isActionsRestricted())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockBreakMapProtection(BlockBreakEvent event) {
        if (event.isCancelled()) return;

        Player player = event.getPlayer();
        GameSession session = gameManager.getPlayerSession(player);

        if (session == null) return;

        UUID sessionId = session.getSessionId();
        Block block = event.getBlock();
        Location loc = block.getLocation().toBlockLocation();

        Set<Location> sessionPlacedBlocks = placedBlocks.get(sessionId);

        if (!isBlockPlayerPlaced(sessionPlacedBlocks, loc)) {
            if (session.getState() == GameState.COMBAT && configManager.getBreakablePlants().contains(block.getType())) {
                event.setDropItems(false);
                clearHangingColumn(block);
                return;
            }
            event.setCancelled(true);
            return;
        }

        // Block was player-placed, allow breaking and remove from tracking
        sessionPlacedBlocks.remove(loc);
        removeDespawnTimer(loc);

        // Update water/lava source count if applicable
        updateBlockTypeCountOnBreak(session, player, block);
    }

    /**
     * Breaking kelp takes the kelp above it with it, and cave vines the vines below - vanilla
     * pops those as items. They're cleared here instead, so a broken plant drops nothing.
     */
    private static void clearHangingColumn(Block broken) {
        Material type = broken.getType();
        if (type == Material.KELP || type == Material.KELP_PLANT) {
            for (Block b = broken.getRelative(BlockFace.UP); b.getType() == Material.KELP || b.getType() == Material.KELP_PLANT;
                 b = b.getRelative(BlockFace.UP)) {
                b.setType(Material.WATER, false);
            }
        } else if (type == Material.CAVE_VINES || type == Material.CAVE_VINES_PLANT) {
            for (Block b = broken.getRelative(BlockFace.DOWN); b.getType() == Material.CAVE_VINES || b.getType() == Material.CAVE_VINES_PLANT;
                 b = b.getRelative(BlockFace.DOWN)) {
                b.setType(Material.AIR, false);
            }
        }
    }

    /**
     * Check if a block was placed by a player
     */
    private boolean isBlockPlayerPlaced(Set<Location> sessionPlacedBlocks, Location loc) {
        return sessionPlacedBlocks != null && sessionPlacedBlocks.contains(loc);
    }

    /**
     * Update block type counts when a block is broken
     */
    private void updateBlockTypeCountOnBreak(GameSession session, Player player, Block block) {
        Material blockType = block.getType();
        if (blockType != Material.WATER && blockType != Material.LAVA) return;

        Team playerTeam = session.getTeamRed().hasPlayer(player.getUniqueId()) ? session.getTeamRed() : session.getTeamBlue();
        if (playerTeam == null) return;

        int teamNum = playerTeam.getTeamNumber();
        Map<Integer, Integer> counts = waterLavaSourceCount.get(session.getSessionId());
        if (counts != null) {
            int current = counts.getOrDefault(teamNum, 0);
            if (current > 0) {
                counts.put(teamNum, current - 1);
            }
        }
    }

    /**
     * Schedule web block to despawn after 8 seconds with visual effects.
     */
    private void scheduleWebDespawn(Block block) {
        Location loc = block.getLocation().toBlockLocation();
        BukkitTask task = runUtilityLater(loc.getWorld(), () -> {
            if (block.getType() == Material.COBWEB) {
                Location center = loc.clone().add(0.5, 0.5, 0.5);
                ParticleUtils.spawn(Particle.CLOUD, center, 10, 0.25, 0.25, 0.25, 0.01);
                SoundUtils.playAt(center, Sound.BLOCK_WOOL_BREAK, 0.6f, 1.0f);
                block.setType(Material.AIR);
            }
            webDespawnTasks.remove(loc);
            practicePlacedBlocks.remove(loc);
        }, 160);
        
        webDespawnTasks.put(loc, task);
    }

    /**
     * Cancel web despawn task if player touches it.
     */
    private static void cancelWebDespawnTask(Location loc) {
        BukkitTask task = webDespawnTasks.remove(loc);
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * Handle web block breaks - don't drop items.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onWebBreak(BlockBreakEvent event) {
        if (event.isCancelled()) return;

        Block block = event.getBlock();
        if (block.getType() == Material.COBWEB) {
            event.setDropItems(false);
            cancelWebDespawnTask(block.getLocation());
            removeDespawnTimer(block.getLocation());
        }
    }

    /**
     * Schedule leaf block to decay after {@code lifespanTicks} with visual effects.
     */
    private void scheduleLeafDecay(Block block, long lifespanTicks) {
        Location loc = block.getLocation().toBlockLocation();
        BukkitTask task = runUtilityLater(loc.getWorld(), () -> {
            if (isLeafBlock(block.getType())) {
                Location center = loc.clone().add(0.5, 0.5, 0.5);
                ParticleUtils.spawn(Particle.FALLING_DUST, center, 10, 0.3, block.getBlockData());
                SoundUtils.playAt(center, Sound.BLOCK_GRASS_BREAK, 1.0f, 1.0f);

                block.setType(Material.AIR);
            }
            leafDecayTasks.remove(loc);
            practicePlacedBlocks.remove(loc);
        }, lifespanTicks);
        leafDecayTasks.put(loc, task);
    }

    /**
     * Check if a material is a leaf block.
     */
    private static boolean isLeafBlock(Material material) {
        return material == Material.OAK_LEAVES || material == Material.SPRUCE_LEAVES ||
               material == Material.BIRCH_LEAVES || material == Material.JUNGLE_LEAVES ||
               material == Material.ACACIA_LEAVES || material == Material.DARK_OAK_LEAVES ||
               material == Material.MANGROVE_LEAVES || material == Material.CHERRY_LEAVES ||
               material == Material.PALE_OAK_LEAVES;
    }
}

