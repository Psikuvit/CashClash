package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.custom.OrbOfGravitationHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.FormatUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.PresidentialBuff;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Bat;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Alchemist Wand - teammate Blink Swap with short damage protection for the wielder, a "Tidy Up"
 * window that reveals every player's potion effects and cleanses/strips them on your next melee
 * hit, and a Taunt that chains nearby teammates and redirects their damage to the wielder.
 */
public class AlchemistWandHandler extends MythicItemHandler {

    // Debuffs Tidy Up cleanses off the wielder's own team on a teammate hit.
    private static final Set<PotionEffectType> TIDY_UP_NEGATIVE_EFFECTS = Set.of(
            PotionEffectType.POISON, PotionEffectType.WEAKNESS, PotionEffectType.SLOWNESS,
            PotionEffectType.MINING_FATIGUE, PotionEffectType.NAUSEA, PotionEffectType.BLINDNESS,
            PotionEffectType.HUNGER, PotionEffectType.WITHER, PotionEffectType.LEVITATION,
            PotionEffectType.UNLUCK, PotionEffectType.DARKNESS, PotionEffectType.BAD_OMEN,
            PotionEffectType.INFESTED, PotionEffectType.GLOWING
    );

    // Buffs Tidy Up strips off the enemy team on an enemy hit.
    private static final Set<PotionEffectType> TIDY_UP_POSITIVE_EFFECTS = Set.of(
            PotionEffectType.STRENGTH, PotionEffectType.REGENERATION, PotionEffectType.SPEED,
            PotionEffectType.RESISTANCE, PotionEffectType.FIRE_RESISTANCE, PotionEffectType.ABSORPTION
    );

    // Alchemist Blink Swap protection: hits remaining, and when the window lapses
    private final Map<UUID, Integer> alchemistBlinkProtection;
    private final Map<UUID, Long> alchemistBlinkProtectionExpiry;

    // Alchemist Wand Tidy Up tracking
    private final Map<UUID, Long> alchemistTidyUpExpiry;
    private final Map<UUID, BukkitTask> alchemistTidyUpTimeoutTasks;
    private final Map<UUID, BukkitTask> alchemistTidyUpDisplayTasks;
    // wielder -> target -> effect -> bottle display (only visible to the wielder)
    private final Map<UUID, Map<UUID, Map<PotionEffectType, ItemDisplay>>> alchemistTidyUpBottles;

    // Alchemist Wand Taunt tracking
    private final Map<UUID, TauntSession> alchemistTaunts;   // wielder -> their active session
    private final Map<UUID, UUID> alchemistTauntRedirect;    // chained player -> wielder
    private final Set<UUID> alchemistTauntRedirecting;       // transient re-entrancy guard

    public AlchemistWandHandler(MythicItemManager manager) {
        super(manager);
        this.alchemistBlinkProtection = new ConcurrentHashMap<>();
        this.alchemistBlinkProtectionExpiry = new ConcurrentHashMap<>();
        this.alchemistTidyUpExpiry = new ConcurrentHashMap<>();
        this.alchemistTidyUpTimeoutTasks = new ConcurrentHashMap<>();
        this.alchemistTidyUpDisplayTasks = new ConcurrentHashMap<>();
        this.alchemistTidyUpBottles = new ConcurrentHashMap<>();
        this.alchemistTaunts = new ConcurrentHashMap<>();
        this.alchemistTauntRedirect = new ConcurrentHashMap<>();
        this.alchemistTauntRedirecting = ConcurrentHashMap.newKeySet();
    }

    // ==================== BLINK SWAP (unchanged) ====================

    /**
     * Alchemist Wand Blink Swap.
     * Swaps positions with the player directly under the crosshair.
     * Target must be within the configured range (blink-swap.range) and have line of sight.
     */
    public void useAlchemistBlinkSwap(Player player) {
        UUID uuid = player.getUniqueId();

        Messages.debug(player, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Blink Swap triggered");

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.ALCHEMIST_BLINK_SWAP)) {
            Messages.debug(player, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Blink Swap on cooldown - "
                    + cooldownManager.getRemainingCooldownSeconds(uuid, CooldownManager.Keys.ALCHEMIST_BLINK_SWAP) + "s");
            manager.flashCooldown(player);
            return;
        }

        LivingEntity target = AbilityTargets.lookedAt(player, cfg.getAlchemistBlinkSwapRange(),
                cfg.getAlchemistBlinkSwapHitboxSize(), entity -> AbilityTargets.isAlly(player, entity));
        if (target == null) {
            Messages.debug(player, DebugCategory.MYTHIC, "ALCHEMIST_WAND: No teammate in sight");
            return;
        }

        if (isFlagCarrier(player, target)) {
            Messages.send(player, "mythic.alchemist-blink-flag-carrier");
            return;
        }

        Location playerLocation = player.getLocation().clone();
        Location targetLocation = target.getLocation().clone();

        playAlchemistBlinkVisual(playerLocation);
        playAlchemistBlinkVisual(targetLocation);

        OrbOfGravitationHandler orb = CashClashPlugin.getInstance().getCustomItemManager().getHandler(OrbOfGravitationHandler.class);
        orb.swapPlaces(player, target);
        player.teleport(targetLocation);
        target.teleport(playerLocation);

        grantBlinkProtection(player, cfg.getAlchemistBlinkProtectionHits());
        if (target instanceof Player teammate && cfg.getAlchemistBlinkTeammateProtectionHits() > 0) {
            grantBlinkProtection(teammate, cfg.getAlchemistBlinkTeammateProtectionHits());
        }

        SoundUtils.play(player, Sound.ENTITY_EVOKER_CAST_SPELL, 1.0f, 1.0f);

        cooldownManager.setCooldownSeconds(
                uuid,
                CooldownManager.Keys.ALCHEMIST_BLINK_SWAP,
                cfg.getAlchemistBlinkSwapCooldown()
        );

        Messages.debug(player, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Blink Swap successful with " + target.getName());
    }

    /**
     * Whether a Blink Swap target is carrying a CTF flag - nobody can swap places with them, or
     * the swap would carry the flag across the map.
     */
    private boolean isFlagCarrier(Player wielder, LivingEntity target) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(wielder);
        return session != null && session.getGamemode() instanceof CaptureTheFlagGamemode ctf
                && ctf.isSilenced(target.getUniqueId());
    }

    /**
     * Opens a Blink Swap protection window - for the wielder and for the teammate they swapped
     * with: {@code hits} hits absorbed, expiring after protection-seconds even if none are used.
     */
    private void grantBlinkProtection(Player player, int hits) {
        UUID uuid = player.getUniqueId();
        int seconds = cfg.getAlchemistBlinkProtectionSeconds();

        alchemistBlinkProtection.put(uuid, hits);
        alchemistBlinkProtectionExpiry.put(uuid, System.currentTimeMillis() + seconds * 1000L);

        Messages.send(player, "mythic.alchemist-blink-protected",
                "{hits}", String.valueOf(hits),
                "{seconds}", String.valueOf(seconds));
        SoundUtils.play(player, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.6f);

        BukkitTask expiryTask = SchedulerUtils.runTaskLater(
                () -> endBlinkProtection(player, true), seconds * 20L);
        manager.trackTask(uuid, expiryTask);
    }

    /**
     * Closes a protection window and tells the player, whether it ran out of hits or out of
     * time. No-ops if it already ended, so the timeout task can fire harmlessly after the
     * hits were spent.
     */
    private void endBlinkProtection(Player player, boolean expired) {
        UUID uuid = player.getUniqueId();
        if (alchemistBlinkProtection.remove(uuid) == null) return;
        alchemistBlinkProtectionExpiry.remove(uuid);

        if (!player.isOnline()) return;
        Messages.send(player, expired ? "mythic.alchemist-blink-protection-expired" : "mythic.alchemist-blink-protection-used");
        SoundUtils.play(player, Sound.BLOCK_BEACON_DEACTIVATE, 0.8f, 1.2f);
    }

    /**
     * Read-only counterpart to {@link #handleAlchemistBlinkProtection}, for callers that want to
     * know a hit will be absorbed without spending it - the attacker's feedback cue is decided
     * on the PvP event, which fires separately from the one that consumes the hit.
     */
    public boolean isBlinkProtected(UUID uuid) {
        Integer hitsRemaining = alchemistBlinkProtection.get(uuid);
        if (hitsRemaining == null || hitsRemaining <= 0) return false;

        Long expiry = alchemistBlinkProtectionExpiry.get(uuid);
        return expiry != null && System.currentTimeMillis() < expiry;
    }

    /**
     * Checks and consumes one hit of Blink Swap protection.
     *
     * @return true if the damage should be cancelled
     */
    public boolean handleAlchemistBlinkProtection(Player player) {
        UUID uuid = player.getUniqueId();

        Integer hitsRemaining = alchemistBlinkProtection.get(uuid);
        if (hitsRemaining == null || hitsRemaining <= 0) return false;

        Long expiry = alchemistBlinkProtectionExpiry.get(uuid);
        if (expiry == null || System.currentTimeMillis() >= expiry) {
            endBlinkProtection(player, true);
            return false;
        }

        if (hitsRemaining <= 1) {
            endBlinkProtection(player, false);
        } else {
            alchemistBlinkProtection.put(uuid, hitsRemaining - 1);
        }
        return true;
    }

    /**
     * Creates a yellow spiral effect for Alchemist Wand Blink Swap.
     */
    private void playAlchemistBlinkVisual(Location location) {
        if (location == null || location.getWorld() == null) return;

        Location center = location.clone();

        BukkitRunnable blinkRunnable = new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 13 || center.getWorld() == null) {
                    cancel();
                    return;
                }

                double progress = ticks / 13.0;
                double radius = 0.25 + (progress * 0.75);
                double height = progress * 1.8;
                double angle = ticks * 0.8;

                for (int i = 0; i < 3; i++) {
                    double offsetAngle = angle + (i * (Math.PI * 2 / 3));

                    double x = Math.cos(offsetAngle) * radius;
                    double z = Math.sin(offsetAngle) * radius;

                    Location particleLocation = center.clone().add(x, height, z);

                    ParticleUtils.spawn(Particle.WITCH, particleLocation, 2, 0.05);
                }

                ticks++;
            }
        };
        SchedulerUtils.runTaskTimer(blinkRunnable, 0L, 1L);
    }

    // ==================== TIDY UP ====================

    /**
     * Left-click activation: opens a window (config duration, default 10s) during which the
     * wielder sees every session player's active potion effects as bottle icons above their
     * heads, and their next melee hit resolves the ability - see {@link #onAlchemistMeleeHit}.
     */
    public void useAlchemistTidyUp(Player wielder) {
        UUID uuid = wielder.getUniqueId();
        Messages.debug(wielder, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up triggered");

        if (alchemistTidyUpExpiry.containsKey(uuid)) {
            return; // already active, left-clicking again does nothing extra
        }

        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.ALCHEMIST_TIDY_UP)) {
            Messages.debug(wielder, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up on cooldown - "
                    + cooldownManager.getRemainingCooldownSeconds(uuid, CooldownManager.Keys.ALCHEMIST_TIDY_UP) + "s");
            manager.flashCooldown(wielder);
            return;
        }

        int durationTicks = cfg.getAlchemistTidyUpDuration() * 20;
        alchemistTidyUpExpiry.put(uuid, System.currentTimeMillis() + durationTicks * 50L);
        alchemistTidyUpBottles.put(uuid, new ConcurrentHashMap<>());

        BukkitTask displayTask = startAlchemistTidyUpDisplayTask(wielder, uuid);
        alchemistTidyUpDisplayTasks.put(uuid, displayTask);

        BukkitTask timeoutTask = SchedulerUtils.runTaskLater(() -> endAlchemistTidyUp(wielder, true), durationTicks);
        alchemistTidyUpTimeoutTasks.put(uuid, timeoutTask);

        Messages.send(wielder, "mythic.alchemist-tidy-up-activated");
        SoundUtils.play(wielder, Sound.BLOCK_BREWING_STAND_BREW, 1.0f, 1.2f);
    }

    /**
     * @return true if the wielder currently has an active, unexpired Tidy Up window.
     */
    public boolean isTidyUpActive(UUID uuid) {
        Long expiry = alchemistTidyUpExpiry.get(uuid);
        return expiry != null && expiry > System.currentTimeMillis();
    }

    /**
     * Refreshes every session player's bottle-icon row every 4 ticks while a Tidy Up window is
     * active - throttled rather than every tick, matching the codebase's other redraw-throttle
     * conventions (e.g. Tectonic Cap's fall-warning ring).
     */
    private BukkitTask startAlchemistTidyUpDisplayTask(Player wielder, UUID wielderId) {
        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            @Override
            public void run() {
                if (!wielder.isOnline() || !alchemistTidyUpExpiry.containsKey(wielderId)) {
                    cancel();
                    return;
                }
                refreshAlchemistTidyUpBottles(wielder, wielderId);
            }
        }, 0L, 4L);
    }

    /**
     * Whose potion effects a Tidy Up window shows: every player in the wielder's game, or outside
     * one the wielder and the practice range's mobs.
     */
    private List<LivingEntity> tidyUpTargets(Player wielder) {
        List<LivingEntity> targets = new ArrayList<>();
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(wielder);
        if (session != null) {
            for (UUID uuid : session.getPlayers()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && player.isOnline()) targets.add(player);
            }
            return targets;
        }

        targets.add(wielder);
        for (LivingEntity entity : wielder.getWorld().getLivingEntities()) {
            if (PDCDetection.isPracticeMob(entity) || PDCDetection.isPracticeTeammate(entity)) targets.add(entity);
        }
        return targets;
    }

    /**
     * The side of the practice range a Tidy Up hit lands on: the wielder and the piglin
     * teammates, or the enemy mobs.
     */
    private List<LivingEntity> practiceSide(Player wielder, boolean teammates) {
        List<LivingEntity> side = new ArrayList<>();
        if (teammates) side.add(wielder);
        for (LivingEntity entity : wielder.getWorld().getLivingEntities()) {
            if (teammates ? PDCDetection.isPracticeTeammate(entity) : PDCDetection.isPracticeMob(entity)) side.add(entity);
        }
        return side;
    }

    private void refreshAlchemistTidyUpBottles(Player wielder, UUID wielderId) {
        Map<UUID, Map<PotionEffectType, ItemDisplay>> perTarget =
                alchemistTidyUpBottles.computeIfAbsent(wielderId, k -> new ConcurrentHashMap<>());

        List<LivingEntity> targets = tidyUpTargets(wielder);
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(wielder);
        Set<UUID> targetIds = new HashSet<>();
        targets.forEach(target -> targetIds.add(target.getUniqueId()));
        for (UUID trackedId : new ArrayList<>(perTarget.keySet())) {
            if (!targetIds.contains(trackedId)) removeAlchemistTidyUpBottlesFor(perTarget, trackedId);
        }

        for (LivingEntity target : targets) {
            Map<PotionEffectType, ItemDisplay> bottles = perTarget.computeIfAbsent(target.getUniqueId(), k -> new LinkedHashMap<>());

            Set<PotionEffectType> active = new HashSet<>();
            for (PotionEffect effect : target.getActivePotionEffects()) {
                if (!isGamemodeEffect(session, target, effect.getType())) active.add(effect.getType());
            }

            bottles.keySet().removeIf(type -> {
                if (active.contains(type)) return false;
                ItemDisplay display = bottles.get(type);
                if (display != null && !display.isDead()) display.remove();
                return true;
            });

            for (PotionEffectType type : active) {
                if (bottles.size() >= cfg.getAlchemistTidyUpIconsPerSide() * 2) break;
                bottles.computeIfAbsent(type, t -> spawnAlchemistTidyUpBottle(wielder, target, t));
            }

            layoutAlchemistTidyUpBottles(target, bottles);
        }
    }

    private void removeAlchemistTidyUpBottlesFor(Map<UUID, Map<PotionEffectType, ItemDisplay>> perTarget, UUID targetUuid) {
        Map<PotionEffectType, ItemDisplay> bottles = perTarget.remove(targetUuid);
        if (bottles == null) return;
        for (ItemDisplay display : bottles.values()) {
            if (display != null && !display.isDead()) display.remove();
        }
    }

    /**
     * Spawns one potion-bottle icon for a single active effect above a target's head, tinted to
     * match the effect and visible only to the Tidy Up wielder (nothing else in this codebase
     * does per-viewer visibility yet - setVisibleByDefault(false) + Player#showEntity is new).
     */
    private ItemDisplay spawnAlchemistTidyUpBottle(Player wielder, LivingEntity target, PotionEffectType type) {
        ItemStack potion = new ItemStack(Material.POTION);
        ItemMeta meta = potion.getItemMeta();
        if (meta instanceof PotionMeta potionMeta) {
            potionMeta.setColor(colorForAlchemistEffect(type));
            potion.setItemMeta(potionMeta);
        }

        ItemDisplay display = target.getWorld().spawn(target.getEyeLocation(), ItemDisplay.class, d -> {
            d.setItemStack(potion);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            d.setBillboard(Display.Billboard.CENTER);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInvulnerable(true);
            d.setVisibleByDefault(false);
        });
        wielder.showEntity(CashClashPlugin.getInstance(), display);
        return display;
    }

    /**
     * Lays out a target's bottle icons on both sides of the health over their head: the first to
     * the right of it, the second to the left, the third further right and so on. The offsets are
     * the displays' own, so like the buffies the row faces the wielder from wherever they look.
     */
    private void layoutAlchemistTidyUpBottles(LivingEntity target, Map<PotionEffectType, ItemDisplay> bottles) {
        Location base = target.getEyeLocation().add(0, cfg.getAlchemistTidyUpIconHeight(), 0);
        base.setPitch(0f);
        double first = target instanceof Player ? cfg.getAlchemistTidyUpIconSideOffset() : cfg.getAlchemistTidyUpIconPracticeSideOffset();
        int slot = 0;
        for (ItemDisplay display : bottles.values()) {
            int pair = slot / 2;
            double x = first + pair * cfg.getAlchemistTidyUpIconSpacing();
            if (slot++ % 2 == 1) x = -x;
            display.teleport(base);
            Transformation t = display.getTransformation();
            display.setTransformation(new Transformation(new Vector3f((float) x, 0f, 0f), t.getLeftRotation(), t.getScale(), t.getRightRotation()));
        }
    }

    private Color colorForAlchemistEffect(PotionEffectType type) {
        if (type == PotionEffectType.SPEED) return Color.fromRGB(120, 200, 255);
        if (type == PotionEffectType.STRENGTH) return Color.fromRGB(150, 20, 20);
        if (type == PotionEffectType.POISON) return Color.fromRGB(80, 160, 40);
        if (type == PotionEffectType.WEAKNESS) return Color.fromRGB(60, 60, 60);
        if (type == PotionEffectType.SLOWNESS) return Color.fromRGB(90, 60, 140);
        if (type == PotionEffectType.REGENERATION) return Color.fromRGB(255, 130, 170);
        if (type == PotionEffectType.RESISTANCE) return Color.fromRGB(120, 90, 60);
        if (type == PotionEffectType.FIRE_RESISTANCE) return Color.fromRGB(255, 150, 40);
        if (type == PotionEffectType.ABSORPTION) return Color.fromRGB(255, 210, 0);
        return Color.WHITE;
    }

    /**
     * Resolves an active Tidy Up window on the wielder's next melee hit (called from
     * DamageListener.processMythicDamageEffects, which only fires while the wand is still the
     * item in the attacker's hand at hit time, matching every other mythic on-hit effect).
     * Hitting a teammate cleanses the whole team's debuffs; hitting an enemy strips the whole
     * enemy team's buffs. Ends the window regardless of whether any effects were present. In the
     * practice range the piglins are the wielder's team and the enemy mobs the other one.
     */
    public void onAlchemistMeleeHit(Player attacker, LivingEntity victim) {
        UUID attackerId = attacker.getUniqueId();
        Long expiry = alchemistTidyUpExpiry.get(attackerId);
        if (expiry == null || System.currentTimeMillis() >= expiry) return;

        boolean sameTeam;
        List<LivingEntity> affected = new ArrayList<>();
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(attacker);
        if (session != null) {
            if (!(victim instanceof Player victimPlayer)) return;
            Team attackerTeam = session.getPlayerTeam(attacker);
            Team victimTeam = session.getPlayerTeam(victimPlayer);
            if (attackerTeam == null || victimTeam == null) return;

            sameTeam = attackerTeam.getTeamNumber() == victimTeam.getTeamNumber();
            for (UUID memberUuid : (sameTeam ? attackerTeam : victimTeam).getPlayers()) {
                Player member = Bukkit.getPlayer(memberUuid);
                if (member != null && member.isOnline()) affected.add(member);
            }
        } else if (PDCDetection.isPracticeTeammate(victim) || PDCDetection.isPracticeMob(victim)) {
            sameTeam = PDCDetection.isPracticeTeammate(victim);
            affected.addAll(practiceSide(attacker, sameTeam));
        } else {
            return;
        }

        Set<PotionEffectType> effectsToRemove = sameTeam ? TIDY_UP_NEGATIVE_EFFECTS : TIDY_UP_POSITIVE_EFFECTS;
        Color beamColor = sameTeam ? Color.WHITE : Color.fromRGB(15, 15, 15);
        Sound sound = sameTeam ? Sound.BLOCK_BEACON_ACTIVATE : Sound.ENTITY_WITHER_HURT;
        String messageKey = sameTeam ? "mythic.alchemist-tidy-up-cleansed" : "mythic.alchemist-tidy-up-stripped";

        for (LivingEntity member : affected) {
            if (!sameTeam && session != null && session.getGamemode() instanceof ProtectThePresidentGamemode ptp) {
                ptp.getBuffies().refuseClear(attacker, member);
            }
            boolean tidiedAny = false;
            for (PotionEffectType type : effectsToRemove) {
                if (keepsEffect(session, member, type)) {
                    if (member.hasPotionEffect(type)) {
                        Messages.debug(attacker, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up kept " + type.getKey().getKey() + " on " + member.getName());
                    }
                    continue;
                }
                if (tidyEffect(member, type)) tidiedAny = true;
            }
            if (sameTeam && cleanseAbilityDebuffs(member)) tidiedAny = true;
            if (!sameTeam && stripInvisibility(member)) {
                tidiedAny = true;
                Messages.debug(attacker, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up stripped invisibility off " + member.getName());
            }

            if (tidiedAny) {
                ParticleUtils.verticalBeam(member.getLocation(), beamColor, 5.0, 6, 0.5f, 6);
                SoundUtils.playAt(member.getLocation(), sound, 1.0f, 1.2f);
                if (member instanceof Player player) Messages.send(player, messageKey);
            }
        }

        Messages.debug(attacker, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Tidy Up resolved on " + victim.getName()
                + " (" + (sameTeam ? "cleanse" : "strip") + ")");

        endAlchemistTidyUp(attacker, false);
    }

    /**
     * An enemy's invisibility comes off: an Invisibility Cloak is switched off the way its owner
     * would (armor back on show, its cooldown started), any other invisibility just removed.
     */
    private boolean stripInvisibility(LivingEntity member) {
        InvisCloakHandler cloak = CashClashPlugin.getInstance().getCustomItemManager().getHandler(InvisCloakHandler.class);
        if (member instanceof Player player && cloak.isInvisActive(player.getUniqueId())) {
            cloak.toggleInvisCloak(player, false);
            return true;
        }
        if (!member.hasPotionEffect(PotionEffectType.INVISIBILITY)) return false;
        AbilityTargets.removeEffect(member, PotionEffectType.INVISIBILITY);
        return true;
    }

    /**
     * Effects Tidy Up leaves on anyone: the gamemode's own ({@link #isGamemodeEffect}) and
     * levitation while they're still in the blood tornado that keeps re-applying it.
     */
    private boolean keepsEffect(GameSession session, LivingEntity member, PotionEffectType type) {
        if (type == PotionEffectType.LEVITATION && manager.getHandler(BloodwrenchHandler.class).isInBloodTornado(member)) return true;
        return isGamemodeEffect(session, member, type);
    }

    /**
     * Effects a gamemode puts on a player, which Tidy Up neither removes nor shows a bottle for:
     * a CTF flag carrier's Slowness and glow, a PTP president's glow and their buff's Strength or
     * Speed, and a PTP buffie's Strength or Speed.
     */
    private boolean isGamemodeEffect(GameSession session, LivingEntity member, PotionEffectType type) {
        if (session == null) return false;

        UUID uuid = member.getUniqueId();
        if (session.getGamemode() instanceof ProtectThePresidentGamemode ptp && ptp.getBuffies().isBuffieEffect(uuid, type)) return true;
        if (session.getGamemode() instanceof CaptureTheFlagGamemode ctf && ctf.isSilenced(uuid)) {
            return type == PotionEffectType.SLOWNESS || type == PotionEffectType.GLOWING;
        }
        if (!(session.getGamemode() instanceof ProtectThePresidentGamemode ptp) || ptp.isNotPresident(uuid)) return false;
        return type == PotionEffectType.GLOWING
                || type == PotionEffectType.STRENGTH && ptp.hasBuff(uuid, PresidentialBuff.OFFENSE)
                || type == PotionEffectType.SPEED && ptp.hasBuff(uuid, PresidentialBuff.SPEED);
    }

    /**
     * The cleanse's debuffs that aren't potion effects, all removed outright: Hunter's Mark, a
     * healing reduction (Soul Katana's, or a Blood Sphere's once they've left it), fire, and
     * BlazeBite's frostbite and freeze solid.
     *
     * @return whether any was removed
     */
    private boolean cleanseAbilityDebuffs(LivingEntity member) {
        UUID uuid = member.getUniqueId();
        boolean cleansed = false;

        HuntersMarkHandler huntersMark = CashClashPlugin.getInstance().getCustomItemManager().getHandler(HuntersMarkHandler.class);
        if (huntersMark.isMarked(uuid)) {
            huntersMark.clearHunterMark(uuid);
            cleansed = true;
        }
        if (member instanceof Player player && CashClashPlayer.isHealingReduced(player)
                && !manager.getHandler(BloodwrenchHandler.class).isInBloodSphere(player)) {
            CashClashPlayer.clearHealingReduction(player);
            cleansed = true;
        }
        if (member.getFireTicks() > 0) {
            member.setFireTicks(0);
            cleansed = true;
        }
        if (manager.getHandler(BlazebiteHandler.class).cleanseFreeze(uuid)) cleansed = true;
        return cleansed;
    }

    /**
     * Tidies one effect off a target: removed if it has at most {@code remove-max-seconds} left,
     * otherwise its time left is halved. An infinite effect is removed - it has no time to halve.
     *
     * @return false if the target didn't have the effect
     */
    private boolean tidyEffect(LivingEntity target, PotionEffectType type) {
        PotionEffect effect = target instanceof Player player ? CashClashPlayer.getEffect(player, type) : target.getPotionEffect(type);
        if (effect == null) return false;

        AbilityTargets.removeEffect(target, type);
        int ticksLeft = effect.getDuration();
        if (!effect.isInfinite() && ticksLeft > cfg.getAlchemistTidyUpRemoveMaxSeconds() * 20) {
            AbilityTargets.applyEffect(target, effect.withDuration(ticksLeft / 2));
        }
        return true;
    }

    /**
     * Tears down an active (or expired) Tidy Up window: cancels its tasks, removes every
     * bottle icon and starts the cooldown. Safe to call for a player who never had one active. When it ends because the
     * 10s ran out without a qualifying hit ({@code expired}), the wielder gets a "you lost Tidy
     * Up" sound + message - a hit-consumed end already has its own cleanse/strip feedback.
     */
    private void endAlchemistTidyUp(Player wielder, boolean expired) {
        UUID uuid = wielder.getUniqueId();
        boolean wasActive = alchemistTidyUpExpiry.containsKey(uuid);
        if (wasActive) cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.ALCHEMIST_TIDY_UP, cfg.getAlchemistTidyUpCooldown());

        BukkitTask timeoutTask = alchemistTidyUpTimeoutTasks.remove(uuid);
        if (timeoutTask != null) timeoutTask.cancel();

        BukkitTask displayTask = alchemistTidyUpDisplayTasks.remove(uuid);
        if (displayTask != null) displayTask.cancel();

        Map<UUID, Map<PotionEffectType, ItemDisplay>> perTarget = alchemistTidyUpBottles.remove(uuid);
        if (perTarget != null) {
            for (Map<PotionEffectType, ItemDisplay> bottles : perTarget.values()) {
                for (ItemDisplay display : bottles.values()) {
                    if (display != null && !display.isDead()) display.remove();
                }
            }
        }

        alchemistTidyUpExpiry.remove(uuid);

        if (expired && wasActive && wielder.isOnline()) {
            Messages.send(wielder, "mythic.alchemist-tidy-up-lost");
            SoundUtils.play(wielder, Sound.BLOCK_GLASS_BREAK, 1.0f, 0.8f);
        }
    }

    // ==================== TAUNT ====================

    /**
     * One pairwise chain link, formed at activation between two candidates within
     * {@code chain-radius} of each other. {@code anchor} is the invisible leashable mob
     * (tracks {@code a}, leashed to {@code b}) rendering the lead visual for this edge.
     */
    private record TauntEdge(UUID a, UUID b, Bat anchor) {}

    /**
     * One wielder's active Taunt. {@code chainedPlayers} and {@code edges} are mutable
     * (contents change every tick as edges break) even though the record itself is immutable.
     */
    private record TauntSession(UUID wielder, Set<UUID> chainedPlayers, List<TauntEdge> edges,
                                 long expiresAt, BukkitTask tickTask) {}

    /**
     * Shift+right-click activation: chains the wielder to nearby teammates (or, while
     * {@code test-mode-all-players} is on, any nearby player) within {@code chain-radius},
     * transitively through other already-chained players, and starts the live edge-breaking
     * tick task that keeps the chain graph honest for the duration.
     */
    public void useAlchemistTaunt(Player wielder) {
        UUID uuid = wielder.getUniqueId();

        Messages.debug(wielder, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Taunt triggered");

        if (alchemistTaunts.containsKey(uuid)) return;
        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.ALCHEMIST_TAUNT)) {
            Messages.debug(wielder, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Taunt on cooldown - "
                    + cooldownManager.getRemainingCooldownSeconds(uuid, CooldownManager.Keys.ALCHEMIST_TAUNT) + "s");
            manager.flashCooldown(wielder);
            return;
        }

        List<LivingEntity> candidates = alchemistTauntCandidates(wielder);
        List<TauntEdge> edges = buildAlchemistTauntEdges(candidates);

        Set<UUID> reachable = alchemistTauntReachable(uuid, edges);
        edges.removeIf(edge -> !reachable.contains(edge.a()) || !reachable.contains(edge.b()));

        Set<UUID> chained = new HashSet<>(reachable);
        chained.remove(uuid);

        List<TauntEdge> liveEdges = new ArrayList<>();
        for (TauntEdge edge : edges) {
            if (!(Bukkit.getEntity(edge.a()) instanceof LivingEntity a)) continue;
            if (!(Bukkit.getEntity(edge.b()) instanceof LivingEntity b)) continue;
            liveEdges.add(new TauntEdge(edge.a(), edge.b(), spawnAlchemistTauntAnchor(a, b)));
        }

        for (UUID chainedUuid : chained) {
            alchemistTauntRedirect.put(chainedUuid, uuid);
        }

        int durationTicks = cfg.getAlchemistTauntDuration() * 20;
        long expiresAt = System.currentTimeMillis() + durationTicks * 50L;

        BukkitTask tickTask = startAlchemistTauntTick(wielder, uuid);
        alchemistTaunts.put(uuid, new TauntSession(uuid, chained, liveEdges, expiresAt, tickTask));

        Messages.debug(wielder,DebugCategory.MYTHIC, "ALCHEMIST_WAND: Taunt activated with " + chained.size() + " chained players");
        Messages.send(wielder, "mythic.alchemist-taunt-activated");
        SoundUtils.play(wielder, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.0f, 0.8f);
    }

    /**
     * Who the Taunt can chain: the wielder's team, or outside a game the wielder and the practice
     * range's piglin teammates.
     */
    private List<LivingEntity> alchemistTauntCandidates(Player wielder) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(wielder);
        if (session == null) return practiceSide(wielder, true);

        List<LivingEntity> candidates = new ArrayList<>();

        if (cfg.isAlchemistTauntTestModeAllPlayers()) {
            for (UUID uuid : session.getPlayers()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null && p.isOnline()) candidates.add(p);
            }
            return candidates;
        }

        Team wielderTeam = session.getPlayerTeam(wielder);
        if (wielderTeam == null) return candidates;

        for (UUID uuid : wielderTeam.getPlayers()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) candidates.add(p);
        }
        return candidates;
    }

    private List<TauntEdge> buildAlchemistTauntEdges(List<LivingEntity> candidates) {
        List<TauntEdge> edges = new ArrayList<>();
        double radius = cfg.getAlchemistTauntChainRadius();

        for (int i = 0; i < candidates.size(); i++) {
            LivingEntity first = candidates.get(i);
            for (int j = i + 1; j < candidates.size(); j++) {
                LivingEntity second = candidates.get(j);
                if (!first.getWorld().equals(second.getWorld())) continue;
                if (first.getLocation().distance(second.getLocation()) <= radius) {
                    edges.add(new TauntEdge(first.getUniqueId(), second.getUniqueId(), null));
                }
            }
        }
        return edges;
    }

    /**
     * BFS over the edge graph from {@code root} - the set of UUIDs reachable through any chain
     * of live edges (including {@code root} itself).
     */
    private Set<UUID> alchemistTauntReachable(UUID root, List<TauntEdge> edges) {
        Map<UUID, Set<UUID>> adjacency = new HashMap<>();
        for (TauntEdge edge : edges) {
            adjacency.computeIfAbsent(edge.a(), k -> new HashSet<>()).add(edge.b());
            adjacency.computeIfAbsent(edge.b(), k -> new HashSet<>()).add(edge.a());
        }

        Set<UUID> reachable = new HashSet<>();
        Deque<UUID> toVisit = new ArrayDeque<>();
        toVisit.add(root);

        while (!toVisit.isEmpty()) {
            UUID current = toVisit.poll();
            if (!reachable.add(current)) continue;
            for (UUID neighbor : adjacency.getOrDefault(current, Set.of())) {
                if (!reachable.contains(neighbor)) toVisit.add(neighbor);
            }
        }
        return reachable;
    }

    /**
     * Real players can't be leashed in vanilla, so the lead visual is faked with one invisible,
     * AI-less, no-gravity anchor Bat per edge: teleported every tick to track {@code a}'s
     * position, leashed to {@code b} (Mob#setLeashHolder accepts any LivingEntity, including a
     * Player) so the vanilla rope renders between the two.
     */
    private Bat spawnAlchemistTauntAnchor(LivingEntity a, LivingEntity b) {
        Bat anchor = a.getWorld().spawn(a.getLocation(), Bat.class, bat -> {
            bat.setInvisible(true);
            bat.setSilent(true);
            bat.setAI(false);
            bat.setGravity(false);
            bat.setInvulnerable(true);
            bat.setCollidable(false);
            bat.setPersistent(false);
        });
        anchor.setLeashHolder(b);
        return anchor;
    }

    private BukkitTask startAlchemistTauntTick(Player wielder, UUID wielderId) {
        return SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            @Override
            public void run() {
                TauntSession taunt = alchemistTaunts.get(wielderId);
                if (taunt == null) {
                    cancel();
                    return;
                }
                if (!wielder.isOnline() || System.currentTimeMillis() >= taunt.expiresAt()) {
                    endAlchemistTaunt(wielder, true);
                    cancel();
                    return;
                }
                tickAlchemistTauntEdges(taunt);
                if (taunt.chainedPlayers().isEmpty()) {
                    endAlchemistTaunt(wielder, true);
                    cancel();
                }
            }
        }, 0L, 1L);
    }

    /**
     * Every tick: reposition each edge's anchor to follow its tracked endpoint, drop any edge
     * whose two endpoints are no longer both online/alive/within radius (unleashing + removing
     * its anchor), then recompute wielder-reachability over the surviving edges - a player only
     * loses their chain once they have zero remaining links back to the wielder.
     */
    private void tickAlchemistTauntEdges(TauntSession taunt) {
        double radius = cfg.getAlchemistTauntChainRadius();
        Iterator<TauntEdge> iterator = taunt.edges().iterator();

        while (iterator.hasNext()) {
            TauntEdge edge = iterator.next();
            LivingEntity a = Bukkit.getEntity(edge.a()) instanceof LivingEntity entity ? entity : null;
            LivingEntity b = Bukkit.getEntity(edge.b()) instanceof LivingEntity entity ? entity : null;

            boolean valid = a != null && AbilityTargets.isPresent(a) && !a.isDead()
                    && b != null && AbilityTargets.isPresent(b) && !b.isDead()
                    && a.getWorld().equals(b.getWorld())
                    && a.getLocation().distance(b.getLocation()) <= radius;

            if (!valid) {
                removeAlchemistTauntAnchor(edge);
                iterator.remove();
                continue;
            }

            if (edge.anchor() != null && !edge.anchor().isDead()) {
                edge.anchor().teleport(a.getLocation());
            }
        }

        Set<UUID> reachable = alchemistTauntReachable(taunt.wielder(), taunt.edges());
        Iterator<UUID> chainedIterator = taunt.chainedPlayers().iterator();
        while (chainedIterator.hasNext()) {
            UUID chainedUuid = chainedIterator.next();
            if (!reachable.contains(chainedUuid)) {
                chainedIterator.remove();
                alchemistTauntRedirect.remove(chainedUuid);
            }
        }
    }

    private void removeAlchemistTauntAnchor(TauntEdge edge) {
        Bat anchor = edge.anchor();
        if (anchor == null || anchor.isDead()) return;
        anchor.setLeashHolder(null);
        anchor.remove();
    }

    /**
     * Tears down an active (or expired) Taunt: cancels its tick task, unleashes and removes
     * every edge's anchor, drops every redirect entry pointing at this wielder and starts the cooldown. Safe to
     * call for a player who never had one active. {@code natural} distinguishes the 7s timer
     * genuinely running out, or the chain dropping to zero connected players (both play a
     * deactivation sound + message) from a forced end via cleanupPlayer/cleanup (death,
     * disconnect, plugin shutdown - no feedback needed).
     */
    private void endAlchemistTaunt(Player wielder, boolean natural) {
        UUID uuid = wielder.getUniqueId();
        TauntSession taunt = alchemistTaunts.remove(uuid);
        if (taunt == null) return;
        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.ALCHEMIST_TAUNT, cfg.getAlchemistTauntCooldown());

        if (taunt.tickTask() != null) taunt.tickTask().cancel();
        for (TauntEdge edge : taunt.edges()) {
            removeAlchemistTauntAnchor(edge);
        }

        alchemistTauntRedirect.values().removeIf(wielderUuid -> wielderUuid.equals(uuid));

        if (natural && wielder.isOnline()) {
            Messages.send(wielder, "mythic.alchemist-taunt-ended");
            SoundUtils.play(wielder, Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 0.8f);
        }
    }

    /**
     * @return true if the wielder currently has an active, unexpired Taunt.
     */
    public boolean isTaunting(UUID uuid) {
        TauntSession taunt = alchemistTaunts.get(uuid);
        return taunt != null && taunt.expiresAt() > System.currentTimeMillis();
    }

    /**
     * @return the wielder a chained player's damage should redirect to, or null if they're not
     * currently chained to anyone.
     */
    public UUID getTauntRedirectTarget(UUID chainedUuid) {
        return alchemistTauntRedirect.get(chainedUuid);
    }

    public boolean isRedirecting(UUID wielderUuid) {
        return alchemistTauntRedirecting.contains(wielderUuid);
    }

    /**
     * Deals redirected damage to the wielder under a transient re-entrancy guard, so the
     * EntityDamageEvent this triggers for the wielder isn't itself mistaken for another
     * redirect target while it's being processed. The wielder has no invincibility frames
     * while taunting, so every redirected hit lands, and only the damage moves - the hit's
     * knockback stays with the teammate it was aimed at.
     */
    public void redirectTauntDamage(Player wielder, double amount, Entity damager) {
        UUID uuid = wielder.getUniqueId();
        try {
            alchemistTauntRedirecting.add(uuid);
            wielder.setNoDamageTicks(0);
            manager.withoutKnockback(wielder, () -> wielder.damage(amount, damager));
            wielder.setNoDamageTicks(0);
        } finally {
            alchemistTauntRedirecting.remove(uuid);
        }
    }

    /**
     * A hit moved onto a taunting wielder who can't be hurt right now (Overdrive, Totem, Dragon
     * Rush, Blink Swap, the Blooming Rose's floor) cuts the Taunt short by
     * {@code taunt.invincible-hit-cut-seconds}. A chained teammate's own invincibility doesn't.
     */
    public void onInvincibleRedirectedHit(Player wielder) {
        UUID uuid = wielder.getUniqueId();
        TauntSession taunt = alchemistTaunts.get(uuid);
        if (taunt == null || taunt.expiresAt() <= System.currentTimeMillis()) return;
        boolean debug = cfg.isAlchemistTauntInvincibleHitDebug();
        if (!alchemistTauntRedirecting.contains(uuid)) {
            if (debug) Messages.send(wielder, "mythic.alchemist-taunt-direct-debug",
                    "left", FormatUtils.formatDecimal((taunt.expiresAt() - System.currentTimeMillis()) / 1000.0, 1));
            return;
        }
        long cutMs = (long) (cfg.getAlchemistTauntInvincibleHitCutSeconds() * 1000);
        alchemistTaunts.put(uuid, new TauntSession(uuid, taunt.chainedPlayers(), taunt.edges(),
                taunt.expiresAt() - cutMs, taunt.tickTask()));
        long leftMs = taunt.expiresAt() - cutMs - System.currentTimeMillis();
        Messages.debug(wielder, DebugCategory.MYTHIC, "ALCHEMIST_WAND: Invincible against a moved hit - Taunt "
                + cutMs + "ms shorter, " + leftMs + "ms left");
        if (debug) Messages.send(wielder, "mythic.alchemist-taunt-cut-debug",
                "cut", FormatUtils.formatDecimal(cutMs / 1000.0, 1), "left", FormatUtils.formatDecimal(Math.max(0, leftMs) / 1000.0, 1));
        if (leftMs <= 0) endAlchemistTaunt(wielder, true);
    }

    // ==================== LIFECYCLE ====================

    @Override
    protected Set<String> silencedAbilities() {
        return Set.of("blink-swap");
    }

    @Override
    public List<HudSegment> hudSegments(Player player) {
        List<HudSegment> segments = new ArrayList<>();
        UUID uuid = player.getUniqueId();
        addCooldownSegment(segments, uuid, CooldownManager.Keys.ALCHEMIST_BLINK_SWAP, "blink-swap");
        Long tidyUpEnds = alchemistTidyUpExpiry.get(uuid);
        long tidyUpLeft = tidyUpEnds == null ? 0 : tidyUpEnds - System.currentTimeMillis();
        if (tidyUpLeft > 0) {
            segments.add(new HudSegment(hudText("duration", "ability", hudText("ability.tidy-up"),
                    "seconds", String.valueOf(ceilSeconds(tidyUpLeft))), false));
        }
        addCooldownSegment(segments, uuid, CooldownManager.Keys.ALCHEMIST_TIDY_UP, "tidy-up");
        addCooldownSegment(segments, uuid, CooldownManager.Keys.ALCHEMIST_TAUNT, "taunt");
        return segments;
    }

    @Override
    public void cleanup() {
        alchemistBlinkProtection.clear();
        alchemistBlinkProtectionExpiry.clear();

        alchemistTidyUpTimeoutTasks.values().forEach(task -> { if (task != null) task.cancel(); });
        alchemistTidyUpTimeoutTasks.clear();
        alchemistTidyUpDisplayTasks.values().forEach(task -> { if (task != null) task.cancel(); });
        alchemistTidyUpDisplayTasks.clear();
        for (Map<UUID, Map<PotionEffectType, ItemDisplay>> perTarget : alchemistTidyUpBottles.values()) {
            for (Map<PotionEffectType, ItemDisplay> bottles : perTarget.values()) {
                for (ItemDisplay display : bottles.values()) {
                    if (display != null && !display.isDead()) display.remove();
                }
            }
        }
        alchemistTidyUpBottles.clear();
        alchemistTidyUpExpiry.clear();

        for (TauntSession taunt : alchemistTaunts.values()) {
            if (taunt.tickTask() != null) taunt.tickTask().cancel();
            for (TauntEdge edge : taunt.edges()) {
                removeAlchemistTauntAnchor(edge);
            }
        }
        alchemistTaunts.clear();
        alchemistTauntRedirect.clear();
        alchemistTauntRedirecting.clear();
    }

    /**
     * Handles a dying/disconnecting player in every role they might hold - Tidy Up wielder,
     * Tidy Up target (bottles tracked under every OTHER active wielder), Taunt wielder, or a
     * chained/edge player elsewhere (the next tick of that Taunt's edge-breaking task will
     * naturally drop the now-invalid edge, but the redirect entry is scrubbed immediately so a
     * damage event arriving before that tick doesn't redirect onto a dead/offline chain).
     */
    @Override
    public void cleanupPlayer(Player player) {
        UUID uuid = player.getUniqueId();

        alchemistBlinkProtection.remove(uuid);
        alchemistBlinkProtectionExpiry.remove(uuid);

        endAlchemistTidyUp(player, false);
        for (Map<UUID, Map<PotionEffectType, ItemDisplay>> perTarget : alchemistTidyUpBottles.values()) {
            removeAlchemistTidyUpBottlesFor(perTarget, uuid);
        }

        endAlchemistTaunt(player, false);
        alchemistTauntRedirect.remove(uuid);
    }
}
