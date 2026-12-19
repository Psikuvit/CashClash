package me.psikuvit.cashClash.util.game.ptp;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.KCZone;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode.PresidentialBuff;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.manager.items.mythic.WardenGlovesHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import me.psikuvit.cashClash.util.game.TimerDisplayUtils;
import me.psikuvit.cashClash.util.game.kc.KCZoneUtils;
import me.psikuvit.cashClash.util.game.kc.KCZoneValidator;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Protect the President's buffies, one per session: through combat a neutral tag keeps spawning
 * on the map's neutraltag spots with Kill Confirm's money tag rules (a beam in the buff's colour
 * {@code warning-seconds} before, capture time, overtime, contested, Final Stand). Capturing it
 * gives a random {@link PresidentialBuff} to the capturer, or - when a president captures it - to
 * a random living teammate, or the first one to respawn if none is alive. A buffie lasts until
 * its holder dies, shows as an enchanted potion over their head, and the Alchemist Wand can't
 * strip it.
 */
public final class PTPBuffies {

    private static final int ZONE_TICK_EVERY = 5;
    private static final int REFUSED_FLASH_TICKS = 20;
    private static final Color REFUSED_COLOR = Color.fromRGB(255, 30, 30);

    private static final class RefusedFlash {
        private final Player viewer;
        private final UUID holder;
        private final ItemDisplay copy;
        private final ItemDisplay original;
        private int ticksLeft = REFUSED_FLASH_TICKS;

        private RefusedFlash(Player viewer, UUID holder, ItemDisplay copy, ItemDisplay original) {
            this.viewer = viewer;
            this.holder = holder;
            this.copy = copy;
            this.original = original;
        }
    }

    private final GameSession session;
    private final ProtectThePresidentGamemode ptp;
    private final Map<UUID, PresidentialBuff> holders = new HashMap<>();
    private final Map<UUID, ItemDisplay> overheads = new HashMap<>();
    private final Map<TeamColor, PresidentialBuff> waitingForRespawn = new EnumMap<>(TeamColor.class);
    private final List<RefusedFlash> flashes = new ArrayList<>();

    private BukkitTask task;
    private int ticks;
    private long nextWarningAt;
    private long spawnAt;
    private Location spot;
    private PresidentialBuff nextBuff;
    private BlockDisplay beam;
    private KCZone zone;

    public PTPBuffies(GameSession session, ProtectThePresidentGamemode ptp) {
        this.session = session;
        this.ptp = ptp;
    }

    /**
     * Starts the cycle at a combat phase's start.
     */
    public void start() {
        stop();
        if (!config().isPTPBuffiesEnabled()) return;
        task = SchedulerUtils.runTaskTimer(this::tick, 0L, 1L);
        schedule(session.now());
    }

    /**
     * Ends the cycle and takes every buffie off - at a round's or the game's end.
     */
    public void stop() {
        if (task != null) task.cancel();
        task = null;
        clearTag();
        for (UUID uuid : new ArrayList<>(holders.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            PresidentialBuff buff = holders.remove(uuid);
            if (player != null && player.isOnline()) removeBuff(player, buff, false);
            removeOverhead(uuid);
        }
        overheads.values().forEach(ItemDisplay::remove);
        overheads.clear();
        waitingForRespawn.clear();
        new ArrayList<>(flashes).forEach(this::endFlash);
        flashes.clear();
    }

    /**
     * A holder who dies or leaves loses their buffie.
     */
    public void lose(Player player) {
        PresidentialBuff buff = holders.remove(player.getUniqueId());
        if (buff == null) return;
        removeBuff(player, buff, true);
        removeOverhead(player.getUniqueId());
        Messages.send(player, "gamemode-ptp.buffie-lost", "color", buff.getColorTag(), "buff", buff.getName());
        Messages.debug(player, Messages.DebugCategory.GAMEMODE, "[PTP] Lost the " + buff.getName() + " buffie");
    }

    /**
     * A buffie captured while every teammate was dead goes to the first of them to respawn.
     */
    public void onSpawn(Player player) {
        if (!ptp.isNotPresident(player.getUniqueId())) return;
        Team team = session.getPlayerTeam(player);
        if (team == null) return;
        PresidentialBuff buff = waitingForRespawn.remove(TeamColor.fromTeamNumber(team.getTeamNumber()));
        if (buff != null) give(player, buff);
    }

    public boolean has(UUID uuid, PresidentialBuff buff) {
        return holders.get(uuid) == buff;
    }

    /**
     * Whether {@code type} on this player is their buffie's own effect.
     */
    public boolean isBuffieEffect(UUID uuid, PotionEffectType type) {
        PresidentialBuff buff = holders.get(uuid);
        return buff == PresidentialBuff.OFFENSE && type == PotionEffectType.STRENGTH
                || buff == PresidentialBuff.SPEED && type == PotionEffectType.SPEED;
    }

    /**
     * An Alchemist Wand strip reaching a buffie holder: the potion over their head flashes red
     * for the wielder alone, who hears a conduit deactivate and is told it can't be done.
     *
     * @return whether the target holds a buffie
     */
    public boolean refuseClear(Player wielder, LivingEntity target) {
        PresidentialBuff buff = holders.get(target.getUniqueId());
        if (buff == null) return false;

        ItemDisplay original = overheads.get(target.getUniqueId());
        if (original != null && original.isValid()) {
            ItemDisplay copy = spawnPotionDisplay(original.getLocation(), buff, false);
            copy.setVisibleByDefault(false);
            copy.setGlowing(true);
            copy.setGlowColorOverride(REFUSED_COLOR);
            wielder.showEntity(CashClashPlugin.getInstance(), copy);
            wielder.hideEntity(CashClashPlugin.getInstance(), original);
            flashes.add(new RefusedFlash(wielder, target.getUniqueId(), copy, original));
        }
        wielder.playSound(wielder.getLocation(), Sound.BLOCK_CONDUIT_DEACTIVATE, SoundCategory.MASTER, 2f, 0.8f);
        Messages.send(wielder, "gamemode-ptp.buffie-cant-clear");
        Messages.debug(wielder, Messages.DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up refused on " + target.getName() + "'s " + buff.getName() + " buffie");
        return true;
    }

    private void tick() {
        ticks++;
        tickOverheads();
        tickFlashes();
        if (ticks % ZONE_TICK_EVERY != 0) return;
        if (session.isSequenceLocked() || session.isActionsRestricted()) return;
        if (session.isRoundEnding() || session.getState() != GameState.COMBAT) return;

        long now = session.now();
        tickCycle(now);
        tickZone(now);
    }

    private void schedule(long now) {
        ConfigManager cfg = config();
        int seconds = ThreadLocalRandom.current().nextInt(cfg.getPTPBuffieIntervalMinSeconds(), cfg.getPTPBuffieIntervalMaxSeconds() + 1);
        nextWarningAt = now + seconds * 1000L;
        spawnAt = 0;
    }

    private void tickCycle(long now) {
        ConfigManager cfg = config();
        if (nextWarningAt > 0 && now >= nextWarningAt) {
            nextWarningAt = 0;
            TemplateWorld template = session.getArenaTemplate();
            List<Location> spots = template != null ? template.getNeutralTags() : List.of();
            if (spots.isEmpty()) return;

            PresidentialBuff[] buffs = PresidentialBuff.values();
            nextBuff = buffs[ThreadLocalRandom.current().nextInt(buffs.length)];
            spot = LocationUtils.copyToWorld(spots.get(ThreadLocalRandom.current().nextInt(spots.size())), session.getGameWorld());
            spawnAt = now + cfg.getPTPBuffieWarningSeconds() * 1000L;
            beam = KCZoneUtils.spawnNeutralBeam(spot, nextBuff.getBeamGlass(), nextBuff.getColor());
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_PREPARE_ATTACK,
                    cfg.getKCNeutralWarningSoundVolume(), cfg.getKCNeutralWarningSoundPitch());
            Messages.broadcast(session.getPlayers(), "gamemode-ptp.buffie-warning", "color", nextBuff.getColorTag(),
                    "buff", nextBuff.getName(), "seconds", String.valueOf(cfg.getPTPBuffieWarningSeconds()));
            Messages.debug(Messages.DebugCategory.GAMEMODE, "[PTP] Buffie warning: " + nextBuff.getName());
        }

        if (spawnAt > 0 && now >= spawnAt) {
            spawnAt = 0;
            removeBeam();
            long activatesAt = now + cfg.getKCZoneActivationDelayMs();
            zone = new KCZone(KCZoneValidator.findSafeCenter(spot), nextBuff, activatesAt, activatesAt + cfg.getPTPBuffieLifespanMs());
            KCZoneUtils.spawnZoneEntities(zone, now);
            SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_PREPARE_ATTACK,
                    cfg.getKCNeutralSpawnSoundVolume(), cfg.getKCNeutralSpawnSoundPitch());
            Messages.broadcast(session.getPlayers(), "gamemode-ptp.buffie-spawned", "color", nextBuff.getColorTag(), "buff", nextBuff.getName());
        }
    }

    private void tickZone(long now) {
        if (zone == null) return;
        if (zone.isPendingActivation(now)) {
            KCZoneUtils.updatePendingActivationDisplay(zone, now);
            return;
        }
        if (!zone.isActivated()) {
            KCZoneUtils.activateZoneEntities(zone);
            KCZoneUtils.spawnActivationBeam(zone);
            zone.setActivated(true);
        }
        if (!zone.isHalfwayPulseFired() && now >= zone.getHalfwayAtMs()) {
            KCZoneUtils.spawnActivationBeam(zone);
            SoundUtils.playAt(zone.getCenter(), Sound.BLOCK_CONDUIT_DEACTIVATE, 1.0f, 1.0f);
            zone.setHalfwayPulseFired(true);
        }

        if (ptp.isFinalStandActive()) {
            KCZoneUtils.showNoTimeLimit(zone);
        } else if (zone.isExpired(now)) {
            if (teamsOnTag().isEmpty()) {
                expire();
                return;
            }
            KCZoneUtils.showOvertime(zone);
        } else {
            KCZoneUtils.updateTimerDisplay(zone, now);
        }
        tickHolds(now);
    }

    /**
     * KC's money tag holds: each player's own hold time, and a finished hold only takes the tag
     * while no enemy is on it.
     */
    private void tickHolds(long now) {
        long required = config().getKCCaptureDurationMs();
        Map<UUID, Long> occupants = zone.getOccupantEntryTimestamps();
        Set<Integer> teamsPresent = teamsOnTag();
        String buffArgs = zone.getBuff().getName();
        String colorTag = zone.getBuff().getColorTag();
        boolean anyoneHolding = false;
        boolean contested = false;

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                occupants.remove(uuid);
                continue;
            }
            if (!isHolding(player)) {
                if (occupants.remove(uuid) != null) {
                    TimerDisplayUtils.stopCountdownTimer(player);
                    Messages.send(player, "gamemode-ptp.buffie-capture-cancelled", "color", colorTag, "buff", buffArgs);
                }
                continue;
            }

            Long entry = occupants.get(uuid);
            if (entry == null) {
                entry = now;
                occupants.put(uuid, now);
                Messages.send(player, "gamemode-ptp.buffie-capturing", "color", colorTag, "buff", buffArgs);
            }
            anyoneHolding = true;
            long elapsed = now - entry;
            if (elapsed >= required) {
                Team team = session.getPlayerTeam(player);
                if (team == null) continue;
                if (teamsPresent.size() > 1) {
                    contested = true;
                    continue;
                }
                capture(player, team);
                return;
            }
            TimerDisplayUtils.startCountdownTimer(player, required - elapsed, 1,
                    secondsRemaining -> "<gold>Capturing: " + secondsRemaining + "s</gold>");
        }

        if (contested) {
            KCZoneUtils.showContested(zone);
        } else {
            KCZoneUtils.hideContested(zone);
        }
        if (anyoneHolding) KCZoneUtils.spawnCaptureProgressParticles(zone.getCenter());
    }

    private boolean isHolding(Player player) {
        if (player.getGameMode() == GameMode.SPECTATOR || CashClashPlayer.isPlayerDead(player)) return false;
        boolean overdrive = CashClashPlugin.getInstance().getCustomItemManager()
                .getHandler(OverdriveHandler.class).isOverdriveInvincible(player.getUniqueId());
        return !overdrive && KCZoneValidator.isPlayerInZone(player, zone.getCenter());
    }

    private Set<Integer> teamsOnTag() {
        Set<Integer> teams = new HashSet<>();
        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            Team team = player != null && player.isOnline() ? session.getPlayerTeam(player) : null;
            if (team != null && isHolding(player)) teams.add(team.getTeamNumber());
        }
        return teams;
    }

    private void capture(Player capturer, Team team) {
        PresidentialBuff buff = zone.getBuff();
        KCZoneUtils.despawnZoneEntities(zone);
        stopHoldDisplays();
        zone = null;
        schedule(session.now());

        TeamColor color = TeamColor.fromTeamNumber(team.getTeamNumber());
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.buffie-captured", "player_name", capturer.getName(),
                "team_name", color.getDisplayName(), "team_color", color.getDisplayName().toLowerCase(),
                "color", buff.getColorTag(), "buff", buff.getName());

        if (ptp.isNotPresident(capturer.getUniqueId())) {
            give(capturer, buff);
            return;
        }

        List<Player> alive = new ArrayList<>();
        boolean anyTeammate = false;
        for (UUID uuid : team.getPlayers()) {
            Player mate = Bukkit.getPlayer(uuid);
            if (mate == null || !mate.isOnline() || !ptp.isNotPresident(uuid)) continue;
            anyTeammate = true;
            if (!CashClashPlayer.isPlayerDead(mate) && mate.getGameMode() != GameMode.SPECTATOR) alive.add(mate);
        }
        if (!alive.isEmpty()) {
            give(alive.get(ThreadLocalRandom.current().nextInt(alive.size())), buff);
        } else if (anyTeammate) {
            waitingForRespawn.put(color, buff);
            Messages.broadcast(team.getPlayers(), "gamemode-ptp.buffie-waiting", "color", buff.getColorTag(), "buff", buff.getName());
        } else {
            Messages.debug(Messages.DebugCategory.GAMEMODE, "[PTP] President " + capturer.getName() + " captured a buffie with no teammate to give it to");
        }
    }

    private void give(Player player, PresidentialBuff buff) {
        PresidentialBuff old = holders.remove(player.getUniqueId());
        if (old != null) removeBuff(player, old, false);
        holders.put(player.getUniqueId(), buff);

        switch (buff) {
            case OFFENSE -> PresidentialEffectsUtils.applyPotionEffect(player, PotionEffectType.STRENGTH);
            case SPEED -> PresidentialEffectsUtils.applyPotionEffect(player, PotionEffectType.SPEED);
            case HP -> PresidentialEffectsUtils.applyHpBuff(player);
            case POTION_DURATION -> { }
        }

        ConfigManager cfg = config();
        ParticleUtils.shoulderRise(player, PresidentialBuffSelectionUtils.createBuffiePotion(buff, false), buff.getColor(),
                ParticleUtils.RiseSide.BUFFIE, cfg.getMoneyBonusSideOffset(),
                cfg.getMoneyBonusRiseSeconds(), cfg.getMoneyBonusRiseBlocks(), cfg.getMoneyBonusStaySeconds());
        player.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, SoundCategory.MASTER, 3f, 1f);
        Messages.send(player, "gamemode-ptp.buffie-received", "color", buff.getColorTag(), "buff", buff.getName());
        Messages.debug(player, Messages.DebugCategory.GAMEMODE, "[PTP] Got the " + buff.getName() + " buffie");
    }

    /**
     * Takes a buffie's effect off. {@code dying}: mid-death only the extra hearts' value is
     * dropped - the respawn sets max health from it.
     */
    private void removeBuff(Player player, PresidentialBuff buff, boolean dying) {
        switch (buff) {
            case OFFENSE -> CashClashPlayer.removeEffect(player, PotionEffectType.STRENGTH);
            case SPEED -> CashClashPlayer.removeEffect(player, PotionEffectType.SPEED);
            case HP -> {
                CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
                if (ccp == null) break;
                double amount = config().getPTPHpHealAmount();
                if (dying) {
                    ccp.removeHealthModifierValue(amount);
                } else {
                    ccp.removeHealthModifier(amount);
                }
            }
            case POTION_DURATION -> { }
        }
    }

    private void tickOverheads() {
        Iterator<Map.Entry<UUID, PresidentialBuff>> it = holders.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PresidentialBuff> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                removeOverhead(entry.getKey());
                continue;
            }
            Location at = overheadSpot(player);
            ItemDisplay display = overheads.get(entry.getKey());
            if (display == null || !display.isValid()) {
                overheads.put(entry.getKey(), spawnPotionDisplay(at, entry.getValue(), true));
            } else {
                display.teleport(at);
            }
        }
    }

    private Location overheadSpot(Player player) {
        ConfigManager cfg = config();
        UUID uuid = player.getUniqueId();
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        boolean stacked = plugin.getCustomItemManager().getHandler(HuntersMarkHandler.class).getMarkText(uuid) != null
                || plugin.getMythicItemManager().getHandler(WardenGlovesHandler.class).hasFuryIconOver(uuid);
        Location at = player.getEyeLocation().add(0, cfg.getPTPBuffieOverheadHeight() + (stacked ? cfg.getPTPBuffieOverheadStackOffset() : 0), 0);
        at.setPitch(0f);
        return at;
    }

    private ItemDisplay spawnPotionDisplay(Location at, PresidentialBuff buff, boolean glint) {
        float scale = config().getPTPBuffieOverheadScale();
        ItemStack potion = PresidentialBuffSelectionUtils.createBuffiePotion(buff, glint);
        return at.getWorld().spawn(at, ItemDisplay.class, display -> {
            display.setItemStack(potion);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setPersistent(false);
            display.setTeleportDuration(1);
            Transformation t = display.getTransformation();
            display.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(),
                    new Vector3f(scale, scale, scale), t.getRightRotation()));
        });
    }

    private void removeOverhead(UUID uuid) {
        ItemDisplay display = overheads.remove(uuid);
        if (display != null && display.isValid()) display.remove();
    }

    private void tickFlashes() {
        for (RefusedFlash flash : new ArrayList<>(flashes)) {
            Player holder = Bukkit.getPlayer(flash.holder);
            if (--flash.ticksLeft <= 0 || holder == null || !flash.original.isValid() || !flash.viewer.isOnline()) {
                endFlash(flash);
                continue;
            }
            flash.copy.teleport(overheadSpot(holder));
        }
    }

    private void endFlash(RefusedFlash flash) {
        flashes.remove(flash);
        if (flash.copy.isValid()) flash.copy.remove();
        if (flash.viewer.isOnline() && flash.original.isValid()) {
            flash.viewer.showEntity(CashClashPlugin.getInstance(), flash.original);
        }
    }

    private void expire() {
        PresidentialBuff buff = zone.getBuff();
        KCZoneUtils.despawnZoneEntities(zone);
        stopHoldDisplays();
        zone = null;
        SoundUtils.playTo(session.getPlayers(), Sound.ENTITY_EVOKER_CAST_SPELL, 1.0f, 1.0f);
        Messages.broadcast(session.getPlayers(), "gamemode-ptp.buffie-expired", "color", buff.getColorTag(), "buff", buff.getName());
        schedule(session.now());
    }

    private void stopHoldDisplays() {
        for (UUID uuid : zone.getOccupantEntryTimestamps().keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) TimerDisplayUtils.stopCountdownTimer(player);
        }
        zone.getOccupantEntryTimestamps().clear();
    }

    private void removeBeam() {
        if (beam != null && !beam.isDead()) beam.remove();
        beam = null;
    }

    private void clearTag() {
        removeBeam();
        if (zone != null) {
            KCZoneUtils.despawnZoneEntities(zone);
            stopHoldDisplays();
            zone = null;
        }
        nextWarningAt = 0;
        spawnAt = 0;
        spot = null;
    }

    private static ConfigManager config() {
        return CashClashPlugin.getInstance().getConfigManager();
    }
}
