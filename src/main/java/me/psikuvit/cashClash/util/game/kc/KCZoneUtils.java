package me.psikuvit.cashClash.util.game.kc;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.gamemode.impl.KCZone;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.ptp.PresidentialBuffSelectionUtils;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.Collection;

/**
 * Spawns and despawns the temporary display entities that make up a Kill Confirm capture zone:
 * a flat glowing 3x3 wool platform, the dead player's nametag floating above it, a countdown
 * timer above that, and - on a Money or Heart Tag - an emerald or totem floating over it all. Mirrors CTF's flag-banner convention (util.game.ctf.FlagBannerUtils) of using
 * BlockDisplay/ItemDisplay entities rather than real placed blocks, so nothing needs to be
 * reverted in the world.
 */
public final class KCZoneUtils {

    private static final Vector3f PLATFORM_SCALE = new Vector3f(3f, 0.15f, 3f);
    // Glow of the floating emerald (Money Tag) / totem (Heart Tag)
    private static final Color GREEN_GLOW = Color.fromRGB(0, 220, 90);
    private static final Color YELLOW_GLOW = Color.fromRGB(255, 220, 40);
    private static final Color RED_GLOW = Color.fromRGB(220, 40, 40);
    private static final Color BLUE_GLOW = Color.fromRGB(60, 90, 255);

    // Dim/uncolored look used for the first ZONE_ACTIVATION_DELAY_MS while a zone is still
    // "pending" (spawned but not yet capturable), swapped for ACTIVE_BRIGHTNESS + the kind's
    // glow color once it lights up.
    private static final Display.Brightness PENDING_BRIGHTNESS = new Display.Brightness(3, 3);
    private static final Display.Brightness ACTIVE_BRIGHTNESS = new Display.Brightness(15, 15);

    // Sentinel stored in KCZone#lastDisplayedTimerSeconds while showing "Overtime!" instead of
    // a countdown number - distinct from the -1 "not yet displayed" default and any real second count.
    private static final int OVERTIME_SENTINEL = -2;
    private static final int NO_TIME_LIMIT_SENTINEL = -3;

    // Height of the timer above a tag's platform, over the nametag
    private static final double TIMER_Y_OFFSET = 1.7;

    // Beam 1 is seen from across the map, well past a display's default range
    private static final float NEUTRAL_BEAM_VIEW_RANGE = 8f;

    private static final int BEAM_POINTS_PER_BLOCK = 8;
    private static final float BEAM_PARTICLE_SIZE = 2.0f;
    private static final int BEAM_PARTICLES_PER_POINT = 3;
    // "Lasting" for the beam is simulated by redrawing it a few times in quick succession -
    // DUST particles are otherwise a single-tick burst with no built-in lifetime control.
    // Height, y-offset, and total duration are configurable (gamemodes.kill-confirm.beam-*);
    // the refresh cadence itself isn't (not requested).
    private static final int BEAM_REFRESH_INTERVAL_TICKS = 2;

    private KCZoneUtils() {
        throw new AssertionError("Utility class");
    }

    /**
     * Spawn the platform + marker + timer entities for a zone and attach them to it, in the dim
     * "pending activation" look. Call {@link #activateZoneEntities} once the zone's activation
     * delay elapses to light them up.
     *
     * @param now the session's match clock ({@code GameSession#now})
     */
    public static void spawnZoneEntities(KCZone zone, long now) {
        Location center = zone.getCenter();
        if (center == null || center.getWorld() == null) return;

        // Zone centers are victim death locations, so their yaw/pitch is whatever direction the
        // victim happened to be looking when they died. BlockDisplay entities inherit their own
        // spawn rotation into rendering (see FlagBannerUtils#createCarryingTask, which relies on
        // exactly this to orient the CTF banner) - without flattening it here, the platform would
        // spawn tilted whenever a player died looking up/down instead of lying flat on the ground.
        Location flatCenter = center.clone();
        flatCenter.setYaw(0f);
        flatCenter.setPitch(0f);

        Material platformMaterial = platformMaterialFor(zone);

        BlockDisplay platform = flatCenter.getWorld().spawn(flatCenter, BlockDisplay.class, display -> {
            display.setBlock(platformMaterial.createBlockData());
            display.setTransformation(new Transformation(
                    new Vector3f(-1.5f, -0.05f, -1.5f),
                    new AxisAngle4f(0, 0, 0, 1),
                    PLATFORM_SCALE,
                    new AxisAngle4f(0, 0, 0, 1)
            ));
            display.setGlowing(false);
            display.setBrightness(PENDING_BRIGHTNESS);
        });
        zone.setPlatformDisplay(platform);

        Location iconLoc = flatCenter.clone().add(0, 1.2, 0);
        long pendingSeconds = pendingSecondsRemaining(zone, now);
        zone.setIconDisplay(spawnNametag(iconLoc));

        if (zone.getKind() != KCZone.ZoneKind.NAMETAG) {
            double bonusHeight = CashClashPlugin.getInstance().getConfigManager().getKCBonusIconHeight();
            ItemStack bonusItem = switch (zone.getKind()) {
                case BUFFIE -> PresidentialBuffSelectionUtils.createBuffiePotion(zone.getBuff(), false);
                case MONEY -> new ItemStack(Material.EMERALD);
                default -> new ItemStack(Material.TOTEM_OF_UNDYING);
            };
            zone.setBonusIconDisplay(spawnIconItem(flatCenter.clone().add(0, bonusHeight, 0), bonusItem));
        }

        Location timerLoc = flatCenter.clone().add(0, TIMER_Y_OFFSET, 0);
        zone.setTimerDisplay(spawnTimerDisplay(timerLoc, pendingSeconds));

        if (!zone.isNeutral()) SoundUtils.playAt(flatCenter, Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.0f);
    }

    /**
     * Beam 1: the pillar marking where the neutral money tag is about to spawn, from the spot up
     * to {@code neutral-tag.beam-height}, green or - while the tag pays hearts - yellow. Its glow
     * shows through walls.
     */
    public static BlockDisplay spawnNeutralBeam(Location spot, boolean heart) {
        return spawnNeutralBeam(spot, heart ? Material.YELLOW_STAINED_GLASS : Material.LIME_STAINED_GLASS, heart ? YELLOW_GLOW : GREEN_GLOW);
    }

    /**
     * Beam 1 in any glass and glow colour - a PTP buffie's is its buff's colour.
     */
    public static BlockDisplay spawnNeutralBeam(Location spot, Material glass, Color glow) {
        if (spot == null || spot.getWorld() == null) return null;
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        float width = cfg.getKCNeutralBeamWidth();
        float height = (float) cfg.getKCNeutralBeamHeight();
        Location base = spot.clone();
        base.setYaw(0f);
        base.setPitch(0f);
        return base.getWorld().spawn(base, BlockDisplay.class, display -> {
            display.setBlock(glass.createBlockData());
            display.setTransformation(new Transformation(new Vector3f(-width / 2, 0, -width / 2), new AxisAngle4f(),
                    new Vector3f(width, height, width), new AxisAngle4f()));
            display.setBrightness(ACTIVE_BRIGHTNESS);
            display.setGlowing(true);
            display.setGlowColorOverride(glow);
            display.setViewRange(NEUTRAL_BEAM_VIEW_RANGE);
            display.setPersistent(false);
        });
    }

    /**
     * Whole seconds remaining until a zone's activation delay elapses (always at least 1 while
     * still pending), used for the "Activating... Ns" text shown in place of the victim's name.
     */
    private static long pendingSecondsRemaining(KCZone zone, long now) {
        long remainingMs = Math.max(0, zone.getActivatesAtMs() - now);
        return Math.max(1, Math.round(remainingMs / 1000.0));
    }

    /**
     * Swap a zone's entities from the dim "pending" look to the lit, kind-colored look. Call
     * once, the first tick after {@link KCZone#isPendingActivation} goes false.
     */
    public static void activateZoneEntities(KCZone zone) {
        BlockDisplay platform = zone.getPlatformDisplay();
        if (platform != null && !platform.isDead()) {
            platform.setGlowing(true);
            platform.setGlowColorOverride(tagColor(zone));
            platform.setBrightness(ACTIVE_BRIGHTNESS);
        }

        // Glowing renders through walls independent of the model's own depth test - the only
        // way to make the bonus ItemDisplay visible through walls at all, and it reinforces the
        // TextDisplay nametag's setSeeThrough(true) with the same colored outline the platform gets.
        if (zone.getIconDisplay() instanceof TextDisplay nametag && !nametag.isDead()) {
            if (zone.getKind() == KCZone.ZoneKind.BUFFIE) {
                nametag.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getMessage("gamemode-ptp.buffie-name",
                        "color", zone.getBuff().getColorTag(), "buff", zone.getBuff().getName())));
            } else if (zone.isNeutral()) {
                nametag.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getRaw(
                        zone.getKind() == KCZone.ZoneKind.HEART ? "gamemode-kc.neutral-tag-name-heart" : "gamemode-kc.neutral-tag-name")));
            } else {
                TeamColor victimTeam = TeamColor.fromTeamNumber(zone.getKillerTeam()).opposite();
                String victimTag = victimTeam.getDisplayName().toLowerCase();
                nametag.text(Messages.parse("<" + victimTag + "><bold>" + zone.getVictimName() + "'s Tag</bold></" + victimTag + ">"));
            }
            nametag.setBrightness(ACTIVE_BRIGHTNESS);
            nametag.setGlowing(true);
            nametag.setGlowColorOverride(tagColor(zone));
        }

        ItemDisplay bonusIcon = zone.getBonusIconDisplay();
        if (bonusIcon != null && !bonusIcon.isDead()) {
            bonusIcon.setBrightness(ACTIVE_BRIGHTNESS);
            bonusIcon.setGlowing(true);
            bonusIcon.setGlowColorOverride(zone.getKind() == KCZone.ZoneKind.HEART ? YELLOW_GLOW : tagColor(zone));
        }

        TextDisplay timer = zone.getTimerDisplay();
        if (timer != null && !timer.isDead()) {
            timer.setBrightness(ACTIVE_BRIGHTNESS);
        }
    }

    /**
     * Refresh a zone's countdown timer text to the whole seconds remaining until expiry.
     * No-ops for zones without a timer, or when the displayed number hasn't changed since the
     * last call.
     */
    public static void updateTimerDisplay(KCZone zone, long now) {
        TextDisplay timer = zone.getTimerDisplay();
        if (timer == null || timer.isDead()) return;

        long remainingMs = Math.max(0, zone.getExpiresAtMs() - now);
        int secondsRemaining = (int) Math.ceil(remainingMs / 1000.0);
        if (secondsRemaining == zone.getLastDisplayedTimerSeconds()) return;
        zone.setLastDisplayedTimerSeconds(secondsRemaining);

        timer.text(Messages.parse("<gold><bold>" + secondsRemaining + "s</bold></gold>"));
    }

    /**
     * Swap a zone's timer text to "Overtime!" ({@code gamemode-kc.zone-overtime}) once it's past
     * its normal expiry but a killer-team member is still standing in it. No-ops for zones
     * without a timer, or if it's already showing.
     */
    public static void showOvertime(KCZone zone) {
        TextDisplay timer = zone.getTimerDisplay();
        if (timer == null || timer.isDead()) return;
        if (zone.getLastDisplayedTimerSeconds() == OVERTIME_SENTINEL) return;
        zone.setLastDisplayedTimerSeconds(OVERTIME_SENTINEL);

        timer.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-kc.zone-overtime")));
    }

    /**
     * Swap a zone's timer text for the Final Stand "no time limit" label - its tag stays down
     * until someone takes it. No-ops if it's already showing.
     */
    public static void showNoTimeLimit(KCZone zone) {
        TextDisplay timer = zone.getTimerDisplay();
        if (timer == null || timer.isDead()) return;
        if (zone.getLastDisplayedTimerSeconds() == NO_TIME_LIMIT_SENTINEL) return;
        zone.setLastDisplayedTimerSeconds(NO_TIME_LIMIT_SENTINEL);

        timer.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-kc.zone-no-time-limit")));
    }

    /**
     * A death's tag lies on wool in the dead player's team colour; the neutral money tag on green
     * wool, yellow while it pays hearts.
     */
    private static Material platformMaterialFor(KCZone zone) {
        if (zone.getKind() == KCZone.ZoneKind.BUFFIE) return zone.getBuff().getPlatformWool();
        if (zone.isNeutral()) return zone.getKind() == KCZone.ZoneKind.HEART ? Material.YELLOW_WOOL : Material.GREEN_WOOL;
        return TeamColor.fromTeamNumber(zone.getKillerTeam()).opposite() == TeamColor.RED
                ? Material.RED_WOOL : Material.BLUE_WOOL;
    }

    /**
     * The colour a zone's tag shows as, which its beam matches: the dead player's team colour, or
     * the neutral tag's green (yellow while it pays hearts).
     */
    private static Color tagColor(KCZone zone) {
        if (zone.getKind() == KCZone.ZoneKind.BUFFIE) return zone.getBuff().getColor();
        if (zone.isNeutral()) return zone.getKind() == KCZone.ZoneKind.HEART ? YELLOW_GLOW : GREEN_GLOW;
        TeamColor victimTeam = TeamColor.fromTeamNumber(zone.getKillerTeam()).opposite();
        return victimTeam == TeamColor.RED ? RED_GLOW : BLUE_GLOW;
    }

    private static TextDisplay spawnNametag(Location iconLoc) {
        return iconLoc.getWorld().spawn(iconLoc, TextDisplay.class, display -> {
            display.text(Messages.parse(pendingActivationText()));
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(PENDING_BRIGHTNESS);
            display.setSeeThrough(true);
            display.setShadowed(false);
        });
    }

    /**
     * "Activating..." label for the NAMETAG icon - no seconds count here, since the timer
     * display above it already shows the countdown; showing both duplicated the number.
     */
    private static String pendingActivationText() {
        return "<gray><bold>Activating...</bold></gray>";
    }

    /**
     * Pending countdown text for the timer display - a plain "Ns", since the nametag below it
     * already says "Activating...".
     */
    private static String pendingTimerText(long pendingSeconds) {
        return "<gray><bold>" + pendingSeconds + "s</bold></gray>";
    }

    /**
     * Refresh a zone's pending-activation text while it's still in its activation delay - the
     * nametag shows "Activating..." and the timer above it the countdown.
     */
    public static void updatePendingActivationDisplay(KCZone zone, long now) {
        long pendingSeconds = pendingSecondsRemaining(zone, now);

        if (zone.getIconDisplay() instanceof TextDisplay nametag && !nametag.isDead()) {
            nametag.text(Messages.parse(pendingActivationText()));
        }

        TextDisplay timer = zone.getTimerDisplay();
        if (timer != null && !timer.isDead()) {
            timer.text(Messages.parse(pendingTimerText(pendingSeconds)));
        }
    }

    /**
     * A beam pulsing straight up from a zone, in the colour of its tag, shown once when it
     * activates and again when its countdown timer reaches the halfway point. Redrawn every
     * {@value #BEAM_REFRESH_INTERVAL_TICKS} ticks for
     * {@code gamemodes.kill-confirm.beam-duration-ticks} ticks so the pulse reads as a lasting
     * beam rather than an instant flash.
     */
    public static void spawnActivationBeam(KCZone zone) {
        Location center = zone.getCenter();
        if (center == null || center.getWorld() == null) return;

        var cfg = CashClashPlugin.getInstance().getConfigManager();
        Color color = tagColor(zone);
        Location base = center.clone().add(0, cfg.getKCBeamYOffset(), 0);
        double beamHeight = cfg.getKCBeamHeight();
        int beamDurationTicks = cfg.getKCBeamDurationTicks();

        for (int delay = 0; delay < beamDurationTicks; delay += BEAM_REFRESH_INTERVAL_TICKS) {
            SchedulerUtils.runTaskLater(() ->
                    ParticleUtils.verticalBeam(base, color, beamHeight, BEAM_POINTS_PER_BLOCK, BEAM_PARTICLE_SIZE, BEAM_PARTICLES_PER_POINT),
                    delay);
        }
    }

    private static TextDisplay spawnTimerDisplay(Location loc, long pendingSeconds) {
        return loc.getWorld().spawn(loc, TextDisplay.class, display -> {
            display.text(Messages.parse(pendingTimerText(pendingSeconds)));
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(PENDING_BRIGHTNESS);
            display.setSeeThrough(true);
            display.setShadowed(false);
        });
    }

    private static ItemDisplay spawnIconItem(Location iconLoc, ItemStack item) {
        return iconLoc.getWorld().spawn(iconLoc, ItemDisplay.class, display -> {
            display.setItemStack(item);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(PENDING_BRIGHTNESS);
            Transformation t = display.getTransformation();
            display.setTransformation(new Transformation(
                    t.getTranslation(),
                    t.getLeftRotation(),
                    new Vector3f(1.5f, 1.5f, 1.5f),
                    t.getRightRotation()
            ));
        });
    }

    /**
     * Remove a zone's platform, marker, and timer entities.
     */
    public static void despawnZoneEntities(KCZone zone) {
        if (zone == null) return;
        if (zone.getPlatformDisplay() != null && !zone.getPlatformDisplay().isDead()) {
            zone.getPlatformDisplay().remove();
        }
        if (zone.getIconDisplay() != null && !zone.getIconDisplay().isDead()) {
            zone.getIconDisplay().remove();
        }
        if (zone.getTimerDisplay() != null && !zone.getTimerDisplay().isDead()) {
            zone.getTimerDisplay().remove();
        }
        if (zone.getBonusIconDisplay() != null && !zone.getBonusIconDisplay().isDead()) {
            zone.getBonusIconDisplay().remove();
        }
        hideContested(zone);

        if (!zone.isNeutral()) SoundUtils.playAt(zone.getCenter(), Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 1.0f);
    }

    /**
     * Floats "Contested!" ({@code gamemode-kc.zone-contested}) {@code contested-text-height} above
     * a tag. No-ops if it's already showing.
     */
    public static void showContested(KCZone zone) {
        if (zone.getContestedDisplay() != null && !zone.getContestedDisplay().isDead()) return;
        Location center = zone.getCenter();
        if (center == null || center.getWorld() == null) return;

        Location at = center.clone().add(0, CashClashPlugin.getInstance().getConfigManager().getKCContestedTextHeight(), 0);
        at.setYaw(0f);
        at.setPitch(0f);
        zone.setContestedDisplay(at.getWorld().spawn(at, TextDisplay.class, display -> {
            display.text(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getRaw("gamemode-kc.zone-contested")));
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(ACTIVE_BRIGHTNESS);
            display.setSeeThrough(true);
            display.setShadowed(false);
            display.setPersistent(false);
        }));
    }

    public static void hideContested(KCZone zone) {
        TextDisplay contested = zone.getContestedDisplay();
        if (contested != null && !contested.isDead()) contested.remove();
        zone.setContestedDisplay(null);
    }

    /**
     * Despawn every zone in the given collection (round-end/game-end cleanup).
     */
    public static void cleanupAllZones(Collection<KCZone> zones) {
        for (KCZone zone : zones) {
            despawnZoneEntities(zone);
        }
    }

    /**
     * A brief green pulse shown while a player is actively holding a zone.
     */
    public static void spawnCaptureProgressParticles(Location center) {
        if (center == null || center.getWorld() == null) return;
        ParticleUtils.circle(Particle.HAPPY_VILLAGER, center.clone().add(0, 0.2, 0), 1.5, 0.0, 8, 0);
    }
}
