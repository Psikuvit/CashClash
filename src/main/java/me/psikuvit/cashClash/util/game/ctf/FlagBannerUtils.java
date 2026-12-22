package me.psikuvit.cashClash.util.game.ctf;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.gamemode.impl.FlagState;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.Map;

/**
 * Utility class for managing flag banners in Capture The Flag mode.
 * Handles banner spawning, rotation, particle effects, and player attachment.
 */
public class FlagBannerUtils {

    private static final double BANNER_ORBIT_RADIUS = 2.0;
    private static final double BANNER_ANGULAR_SPEED = 0.03;
    private static final double CARRIED_BANNER_HEIGHT = 2.0;
    private static final double CARRIED_BANNER_BEHIND_DISTANCE = 0.5;
    private static final int CARRIER_HAT_RESEND_TICKS = 20;

    private FlagBannerUtils() {
        throw new AssertionError("Utility class");
    }

    /**
     * Spawn a flag banner (BlockDisplay) at a location
     *
     * @param location The location to spawn the banner at
     * @param color The color of the banner (RED or BLUE)
     * @return The spawned BlockDisplay entity, or null if failed
     */
    public static BlockDisplay spawnFlagBanner(Location location, Color color) {
        if (location == null || location.getWorld() == null) {
            return null;
        }

        // Create banner 2 blocks above the flag plate
        Location bannerLoc = location.clone().add(0, 2, 0);

        // Spawn BlockDisplay entity for the flag
        return location.getWorld().spawn(bannerLoc, BlockDisplay.class, banner -> {
            Material bannerMaterial = color == Color.RED ? Material.RED_BANNER : Material.BLUE_BANNER;
            banner.setBlock(bannerMaterial.createBlockData());
            banner.setGlowing(true);
            banner.setGlowColorOverride(color);
            banner.setPersistent(false);
            banner.getPersistentDataContainer().set(Keys.CTF_FLAG_BANNER, PersistentDataType.BOOLEAN, true);
        });
    }

    /**
     * Removes every flag banner entity in a world: ones tagged as flag banners, plus any untagged
     * banner {@link BlockDisplay} left behind before banners were tagged. Placed banner blocks are
     * blocks, not entities, so decorative banners are never touched.
     *
     * @return how many banners were removed
     */
    public static int removeBannerEntities(World world) {
        int removed = 0;
        for (BlockDisplay display : world.getEntitiesByClass(BlockDisplay.class)) {
            boolean tagged = display.getPersistentDataContainer().has(Keys.CTF_FLAG_BANNER, PersistentDataType.BOOLEAN);
            if (tagged || Tag.BANNERS.isTagged(display.getBlock().getMaterial())) {
                display.remove();
                removed++;
            }
        }
        return removed;
    }

    /**
     * Check if a banner is able to be rotated (not held by player, not dead, etc.)
     *
     * @param banner The banner to check
     * @param location The flag location
     * @param isHeld Whether the flag is currently held
     * @return True if the banner can be rotated
     */
    public static boolean isBannerRotatable(BlockDisplay banner, Location location, boolean isHeld) {
        return banner != null && !banner.isDead() && location != null && !isHeld;
    }

     /**
      * Update banner position and rotation in a perfect circle around the plate
      *
      * @param banner The banner to rotate
      * @param centerPlate The center plate location
      * @param newTheta The new rotation angle
      */
     public static void updateBannerTransform(BlockDisplay banner, Location centerPlate, double newTheta) {
         if (banner == null || centerPlate == null) {
             return;
         }

         // Compute position on circumference
         double centerX = centerPlate.getX();
         double centerY = centerPlate.getY();
         double centerZ = centerPlate.getZ();

         double x = centerX + Math.cos(newTheta) * BANNER_ORBIT_RADIUS;
         double z = centerZ + Math.sin(newTheta) * BANNER_ORBIT_RADIUS;

         // Create rotation using Y-axis formula
         float yaw = (float) (-newTheta + Math.PI / 2);
         Location newLoc = new Location(centerPlate.getWorld(), x, banner.getY(), z);

         LocationUtils.applyOrbitTransformation(banner, newLoc, yaw);
     }

    /**
     * Calculate the next rotation angle for a banner
     *
     * @param currentAngle The current rotation angle
     * @return The next rotation angle
     */
    public static double calculateNextRotationAngle(double currentAngle) {
        return LocationUtils.calculateNextOrbitAngle(currentAngle, BANNER_ANGULAR_SPEED);
    }

    /**
     * Spawn team-colored particles around the banner.
     *
     * @param centerPlate The center plate location
     * @param teamNumber The team number (1=Red, 2=Blue, 0=Neutral)
     */
     public static void spawnBannerParticles(Location centerPlate, int teamNumber) {
        Color teamColor = teamNumber == 0 ? Color.fromBGR(30, 30, 30) :
                (teamNumber == 1 ? Color.RED : Color.BLUE);

        for (int i = 0; i < 8; i++) {
            double particleAngle = Math.PI * 2 * i / 8;
            double particleX = BANNER_ORBIT_RADIUS * Math.cos(particleAngle);
            double particleZ = BANNER_ORBIT_RADIUS * Math.sin(particleAngle);
            ParticleUtils.spawnDust(centerPlate.clone().add(particleX, 0.1, particleZ), teamColor, 1, 1, 0);
        }
    }

    /**
     * Move a banner to follow a player (attach to player's head)
     * Uses direct teleport approach for instant rotation with player. The carrier doesn't see
     * this one - riding just behind their head, it filled their first-person screen. They see the
     * banner on their own head instead, sent to them alone as their helmet: the server can't
     * tell which camera view a player is in, but Minecraft never draws your own helmet in first
     * person, so it shows in both third-person views only. It's re-sent every
     * {@value #CARRIER_HAT_RESEND_TICKS} ticks in case the client's inventory resyncs, and their
     * real helmet goes back on their screen when they stop carrying it. A carried banner doesn't
     * glow.
     *
     * @param banner The banner to move
     * @param player The player to follow
     * @param onTaskComplete Callback when task completes
     * @return The BukkitTask for banner carrying
     */
    public static BukkitTask createCarryingTask(BlockDisplay banner, Player player, Runnable onTaskComplete) {
        player.hideEntity(CashClashPlugin.getInstance(), banner);
        banner.setGlowing(false);
        ItemStack carrierHat = new ItemStack(banner.getBlock().getMaterial());

        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int ticks;

            @Override
            public void run() {
                // A carrier who left the game world (sent to the lobby) must not drag the banner along.
                if (!player.isOnline() || banner.isDead() || player.isDead() || player.getWorld() != banner.getWorld()) {
                    cancel();
                    releaseFromCarrier(banner);
                    if (onTaskComplete != null) {
                        onTaskComplete.run();
                    }
                    return;
                }

                if (ticks++ % CARRIER_HAT_RESEND_TICKS == 0) {
                    player.sendEquipmentChange(player, EquipmentSlot.HEAD, carrierHat);
                }

                // Position banner behind the carrying player's head and rotate with player
                Location playerLoc = player.getLocation();
                Location bannerLoc = LocationUtils.getPlayerHeadLoc(playerLoc, CARRIED_BANNER_HEIGHT, CARRIED_BANNER_BEHIND_DISTANCE);

                // Directly teleport banner to match player position and rotation
                banner.teleport(bannerLoc);
                banner.setRotation(playerLoc.getYaw(), playerLoc.getPitch());
            }
        }, 0, 1); // Run every tick for instant synchronization
    }

     /**
      * Stop carrying task and move banner back to plate
      *
      * @param banner The banner to move back
      * @param location The location to move the banner to
      * @param carryingTask The carrying task to cancel
      */
     public static void stopCarryingBanner(BlockDisplay banner, Location location, BukkitTask carryingTask) {
         if (carryingTask != null) {
             carryingTask.cancel();
         }

         if (banner == null || banner.isDead() || location == null) {
             return;
         }

         banner.teleport(location);
         releaseFromCarrier(banner);
         Messages.debug(DebugCategory.GAMEMODE, "[CTF] Moved banner back to plate at " + location);
     }

    /**
     * Undoes {@link #createCarryingTask}'s view: the banner glows again, and whoever was carrying
     * it - the one player it's hidden from - sees it again and gets their real helmet back on
     * their own screen.
     */
    private static void releaseFromCarrier(BlockDisplay banner) {
        banner.setGlowing(true);
        for (Player viewer : banner.getWorld().getPlayers()) {
            if (viewer.canSee(banner)) continue;
            viewer.showEntity(CashClashPlugin.getInstance(), banner);
            viewer.sendEquipmentChange(viewer, EquipmentSlot.HEAD, viewer.getInventory().getHelmet());
        }
    }

     /**
      * Initialize both team banners at their base locations.
      * Returns a map containing base locations and a callback to update flag states.
      *
      * @param redFlagLoc Red flag location
      * @param blueFlagLoc Blue flag location
      * @return Map with initialized flag states, or empty map if initialization fails
      */
     public static Map<TeamColor, FlagState> initializeFlagBanners(Location redFlagLoc, Location blueFlagLoc) {
         Map<TeamColor, FlagState> flagStates = new EnumMap<>(TeamColor.class);

         // Red flag
         if (redFlagLoc != null) {
             BlockDisplay redBanner = spawnFlagBanner(redFlagLoc, Color.RED);
             if (redBanner != null) {
                 flagStates.put(TeamColor.RED, new FlagState(null, 0, redFlagLoc, redBanner, 0.0, null, 0.0, 0L, 3));
                 Messages.debug(DebugCategory.GAMEMODE, "[CTF] Spawned Red flag banner at " + redFlagLoc);
             }
         }

         // Blue flag
         if (blueFlagLoc != null) {
             BlockDisplay blueBanner = spawnFlagBanner(blueFlagLoc, Color.BLUE);
             if (blueBanner != null) {
                 flagStates.put(TeamColor.BLUE, new FlagState(null, 0, blueFlagLoc, blueBanner, 0.0, null, 0.0, 0L, 3));
                 Messages.debug(DebugCategory.GAMEMODE, "[CTF] Spawned Blue flag banner at " + blueFlagLoc);
             }
         }

         return flagStates;
     }

     /**
      * Rotate a specific team's banner based on its current state
      *
      * @param flag The flag state containing banner info
      * @param centerPlate The center plate location for rotation orbit
      * @return Updated FlagState with new rotation angle
      */
     public static FlagState rotateBanner(FlagState flag, Location centerPlate) {
         if (flag == null || !isBannerRotatable(flag.bannerDisplay(), centerPlate, flag.isHeld())) {
             return flag;
         }

         double newTheta = calculateNextRotationAngle(flag.bannerAngle());
         updateBannerTransform(flag.bannerDisplay(), centerPlate, newTheta);

         return flag.withBannerAngle(newTheta);
     }

     /**
      * Remove all banners from players and return them to their base plates.
      * Utility method to clean up banners at end of round.
      *
      * @param flagStates The current flag states
      * @param taskCanceller Function to cancel a task
      */
     public static void removeAllBannersFromPlayers(Map<TeamColor, FlagState> flagStates, java.util.function.Consumer<BukkitTask> taskCanceller) {
         for (FlagState flag : flagStates.values()) {
             if (flag != null && flag.bannerDisplay() != null && !flag.bannerDisplay().isDead()) {
                 // Stop carrying task if active
                 if (flag.carryingTask() != null) {
                     taskCanceller.accept(flag.carryingTask());
                 }

                 if (!flag.isHeld()) {
                     continue; // If not held, banner should already be at plate
                 }

                 // Move banner back to its plate
                 if (flag.getFlagLoc() != null) {
                     stopCarryingBanner(flag.bannerDisplay(), flag.getFlagLoc(), flag.carryingTask());
                 }
             }
         }
     }

     /**
      * Clean up all banner entities
      *
      * @param flagStates The flag states containing banners
      */
     public static void cleanupAllBanners(Map<TeamColor, FlagState> flagStates) {
         for (FlagState flag : flagStates.values()) {
             if (flag != null && flag.bannerDisplay() != null && !flag.bannerDisplay().isDead()) {
                 flag.bannerDisplay().remove();
             }
         }
     }
}

