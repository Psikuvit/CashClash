package me.psikuvit.cashClash.manager.items.custom;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.effects.TeamColorUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.util.items.BlockModelDisplay;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Bounce Pad: places a 5-second SLIME_BLOCK pad that launches same-team players
 * who step on it (wall-mounted pads launch outward along their face, floor pads
 * along the player's look direction). Enemy players are rejected by the pad.
 */
public class BouncePadHandler extends CustomItemHandler {

    /** The "team" of a pad placed outside a game - anyone else outside a game can use it. */
    private static final int OUTSIDE_GAME_TEAM = 0;

    // The ring circling a pad's middle, in the placer's team colour - just clear of the block's corners
    private static final double RING_RADIUS = 0.85;
    private static final int RING_POINTS = 24;
    private static final Color OUTSIDE_GAME_RING_COLOR = Color.fromRGB(120, 200, 255);

    // Bounce pad tracking - stores location -> owner team + the face it's attached to
    private final Map<Location, BouncePadInfo> bouncePadTeams;

    /**
     * @param attachedFace The block face the pad was placed against (UP for a floor pad,
     *                      a horizontal face for a wall-mounted pad); also the direction
     *                      players are launched when they touch it.
     * @param placer       who placed it
     * @param ringTask     redraws the team-coloured ring around the pad until it's removed
     * @param model        the pack's bounce pad model shown over the slime block
     */
    private record BouncePadInfo(int teamNumber, BlockFace attachedFace, UUID placer, BukkitTask ringTask, ItemDisplay model) {}

    public BouncePadHandler(CustomItemManager manager) {
        super(manager);
        this.bouncePadTeams = new HashMap<>();
    }

    public void placeBouncePad(Player player, ItemStack item, Block clickedBlock, BlockFace face, EquipmentSlot hand) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        int teamNumber = OUTSIDE_GAME_TEAM;
        if (session != null) {
            Team team = session.getPlayerTeam(player);
            if (team == null) return;
            teamNumber = team.getTeamNumber();

            if (session.getState() == GameState.SHOPPING || session.isActionsRestricted()) {
                Messages.sendPhaseRestriction(player, session, "customitem.cannot-place-during-shopping");
                return;
            }
        }

        Block placeBlock = clickedBlock.getRelative(face);

        if (!placeBlock.getType().isAir()) {
            Messages.send(player, "customitem.cannot-place-bounce-pad");
            return;
        }
        if (PayloadObstacles.isInside(placeBlock)) {
            Messages.send(player, "gamemode-payload.cannot-place-in-payload");
            return;
        }
        int max = CashClashPlugin.getInstance().getConfigManager().getPracticeMaxBouncePads();
        if (session == null && bouncePadTeams.values().stream().filter(pad -> pad.placer().equals(player.getUniqueId())).count() >= max) {
            Messages.send(player, "practice.max-bounce-pads", "max", String.valueOf(max));
            SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        ItemDisplay model = BlockModelDisplay.place(placeBlock, Material.SLIME_BLOCK, CustomItem.BOUNCE_PAD);
        Location blockLoc = placeBlock.getLocation();
        Location ringCenter = blockLoc.clone().add(0.5, 0.5, 0.5);
        Color ringColor = TeamColorUtils.particleColor(player, OUTSIDE_GAME_RING_COLOR);
        BukkitTask ringTask = SchedulerUtils.runTaskTimer(() -> {
            if (BlockModelDisplay.isGone(placeBlock, Material.SLIME_BLOCK)) {
                removePad(blockLoc, model);
                return;
            }
            ParticleUtils.circle(ringCenter, RING_RADIUS, RING_POINTS, 0, ringColor, 1.0f);
        }, 0L, 2L);
        bouncePadTeams.put(blockLoc, new BouncePadInfo(teamNumber, face, player.getUniqueId(), ringTask, model));

        consumeItem(player, item, hand);
        Messages.debug(player, DebugCategory.ITEMS,"Bounce Pad placed from " + hand);
        Messages.send(player, "customitem.bounce-pad-placed");
        SoundUtils.play(player, Sound.BLOCK_SLIME_BLOCK_PLACE, 1.0f, 1.0f);

        SchedulerUtils.runTaskLater(() -> removePad(blockLoc, model), cfg.getBouncePadLifetimeSeconds() * 20L);
    }

    /**
     * Takes away the pad at {@code blockLoc} - its ring, model and block - if it's still the one
     * shown by {@code model}.
     */
    private void removePad(Location blockLoc, ItemDisplay model) {
        BouncePadInfo pad = bouncePadTeams.get(blockLoc);
        if (pad == null || pad.model() != model) return;
        bouncePadTeams.remove(blockLoc);
        if (pad.ringTask() != null) pad.ringTask().cancel();
        BlockModelDisplay.remove(pad.model());
        Block block = blockLoc.getBlock();
        if (block.getType() == Material.SLIME_BLOCK) {
            block.setType(Material.AIR);
        }
    }

    public void handleBouncePad(Player player, Block block) {
        Location blockLoc = block.getLocation();
        BouncePadInfo pad = bouncePadTeams.get(blockLoc);
        if (pad == null) return;

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        int playerTeamNumber = OUTSIDE_GAME_TEAM;
        if (session != null) {
            Team playerTeam = session.getPlayerTeam(player);
            if (playerTeam == null) return;
            playerTeamNumber = playerTeam.getTeamNumber();
        }

        if (playerTeamNumber != pad.teamNumber()) {
            Messages.send(player, "customitem.bounce-pad-enemy-team");
            return;
        }

        boolean wallMounted = pad.attachedFace() != BlockFace.UP && pad.attachedFace() != BlockFace.DOWN;

        Vector direction;
        if (wallMounted) {
            // Wall-mounted pad: launch outward along the wall's face instead of the player's look direction
            direction = pad.attachedFace().getDirection();
        } else {
            direction = player.getLocation().getDirection();
        }
        direction.setY(0).normalize();
        // Side bounces (wall-mounted) launch much flatter than a floor pad.
        double upwardVelocity = wallMounted ? cfg.getBouncePadUpwardVelocity() * cfg.getBouncePadWallMountUpwardScale() : cfg.getBouncePadUpwardVelocity();
        Vector velocity = direction.multiply(cfg.getBouncePadForwardVelocity()).setY(upwardVelocity);
        player.setVelocity(velocity);

        SoundUtils.play(player, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0f, 1.2f);
    }

    public boolean isBouncePad(Block block) {
        if (block.getType() != Material.SLIME_BLOCK) return false;
        return bouncePadTeams.containsKey(block.getLocation());
    }

    /**
     * Whether this block is a bounce pad that was placed wall-mounted (as opposed to a
     * floor pad). Used to gate the side-touch bounce trigger to wall pads only - a floor
     * pad brushed from the side shouldn't launch the player.
     */
    public boolean isWallMountedBouncePad(Block block) {
        if (block.getType() != Material.SLIME_BLOCK) return false;
        BouncePadInfo pad = bouncePadTeams.get(block.getLocation());
        if (pad == null) return false;
        return pad.attachedFace() != BlockFace.UP && pad.attachedFace() != BlockFace.DOWN;
    }

    @Override
    public void cleanup() {
        bouncePadTeams.forEach((loc, pad) -> {
            if (pad.ringTask() != null) pad.ringTask().cancel();
            BlockModelDisplay.remove(pad.model());
            Block block = loc.getBlock();
            if (block.getType() == Material.SLIME_BLOCK) {
                block.setType(Material.AIR);
            }
        });
        bouncePadTeams.clear();
    }
}
