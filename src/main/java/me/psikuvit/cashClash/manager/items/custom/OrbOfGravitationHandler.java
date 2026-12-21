package me.psikuvit.cashClash.manager.items.custom;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.manager.items.mythic.GoblinSpearHandler;
import me.psikuvit.cashClash.manager.items.weapon.SoulKatanaHandler;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.util.items.PDCDetection;
import me.psikuvit.cashClash.util.items.PDCSetter;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orb of Gravitation: thrown as a Snowball tagged with its owner and a hits budget.
 * Enemy players in flight can shoot it with fully-charged arrows to destroy it;
 * it also detonates on natural impact or on a manual right-click while live.
 * Detonation pulls all enemies within range toward its centre, applying Slowness I
 * and drawing shrinking colour-lerped beams. The item is only consumed once the orb
 * fully resolves.
 */
public class OrbOfGravitationHandler extends CustomItemHandler {

    private final Map<UUID, Integer> orbHitsRemaining;
    private final Map<UUID, UUID> orbOwners;
    private final Map<UUID, BukkitTask> orbTrailTasks;
    private final Map<UUID, ItemDisplay> orbDisplays;
    private final List<List<LivingEntity>> activePulls;

    public OrbOfGravitationHandler(CustomItemManager manager) {
        super(manager);
        this.orbHitsRemaining = new HashMap<>();
        this.orbOwners = new HashMap<>();
        this.orbTrailTasks = new HashMap<>();
        this.orbDisplays = new HashMap<>();
        this.activePulls = new ArrayList<>();
    }

    /**
     * A Dragon Rush out of an orb's pull frees {@code mover} from it -
     * unless they land on {@code destination} who that same orb is pulling too.
     */
    public void releaseOnTeleport(LivingEntity mover, LivingEntity destination) {
        for (List<LivingEntity> pulled : activePulls) {
            if (!pulled.contains(mover) || pulled.contains(destination)) continue;
            pulled.remove(mover);
            Messages.debug(DebugCategory.ITEMS, "Orb of Gravitation let go of " + mover.getName() + " - teleported to " + destination.getName());
        }
    }

    /**
     * A Blink Swap between someone an orb pulls and someone it doesn't hands the pull over: the
     * one landing in the pulled spot is pulled until the orb ends, the other gets away.
     */
    public void swapPlaces(LivingEntity first, LivingEntity second) {
        for (List<LivingEntity> pulled : activePulls) {
            boolean hasFirst = pulled.contains(first);
            if (hasFirst == pulled.contains(second)) continue;
            LivingEntity freed = hasFirst ? first : second;
            LivingEntity caught = hasFirst ? second : first;
            pulled.remove(freed);
            pulled.add(caught);
            if (caught instanceof Player player) Messages.send(player, "customitem.orb-pulled");
            Messages.debug(DebugCategory.ITEMS, "Orb of Gravitation pulls " + caught.getName() + " in place of " + freed.getName() + " - Blink Swap");
        }
    }

    public boolean isOrbEntity(Entity entity) {
        return entity instanceof Snowball && orbHitsRemaining.containsKey(entity.getUniqueId());
    }

    /**
     * @return true if the player has at least one live orb still in flight (right-click again
     * then detonates it manually instead of throwing another)
     */
    public boolean hasLiveOrb(Player player) {
        UUID owner = player.getUniqueId();
        for (UUID stored : orbOwners.values()) {
            if (owner.equals(stored)) return true;
        }
        return false;
    }

    /**
     * Detonates the player's live orb (manual right-click while one is in flight).
     */
    public void activateOrbByOwner(Player player) {
        UUID owner = player.getUniqueId();
        for (Map.Entry<UUID, UUID> entry : new ArrayList<>(orbOwners.entrySet())) {
            if (owner.equals(entry.getValue())) {
                Entity entity = Bukkit.getEntity(entry.getKey());
                if (entity instanceof Snowball orb && !orb.isDead()) {
                    activateOrb(orb);
                }
                return;
            }
        }
    }

    /**
     * Launches the orb as a Snowball tagged with its owner. The item is NOT consumed yet - it is
     * only consumed once the orb fully resolves (destroyed, pulled-and-expired, or detonated).
     * Each throw starts {@code cooldown-seconds} before the next one, shown as the gray overlay
     * once the orb resolves (see {@link #showCooldownOverlay}).
     */
    public void throwOrbOfGravitation(Player player) {
        if (cooldownManager.isOnCooldown(player.getUniqueId(), CooldownManager.Keys.ORB_OF_GRAVITATION)) return;
        cooldownManager.setCooldownSeconds(player.getUniqueId(), CooldownManager.Keys.ORB_OF_GRAVITATION, cfg.getOrbCooldownSeconds());

        Snowball orb = player.launchProjectile(Snowball.class);
        Vector direction = player.getLocation().getDirection();
        orb.setVelocity(direction.multiply(cfg.getOrbThrowSpeed()));
        orb.setGravity(false);
        orb.setVisibleByDefault(false);

        PDCSetter.of(orb)
                .set(Keys.ITEM_ID, PersistentDataType.STRING, CustomItem.ORB_OF_GRAVITATION.name())
                .set(Keys.ITEM_OWNER, PersistentDataType.STRING, player.getUniqueId().toString())
                .apply();

        UUID orbUuid = orb.getUniqueId();
        orbHitsRemaining.put(orbUuid, cfg.getOrbHitsToDestroy());
        orbOwners.put(orbUuid, player.getUniqueId());

        // Cosmetic "magma slime" riding the orb - a magma-cream ItemDisplay closely follows the
        // invisible Snowball, which stays the real projectile/collision entity underneath so all
        // existing hit-detection (ProjectileHitEvent, charged-arrow hits) keeps working unchanged.
        ItemDisplay orbDisplay = orb.getWorld().spawn(orb.getLocation(), ItemDisplay.class, d -> {
            ItemStack orbItem = new ItemStack(Material.GUNPOWDER);
            CustomModelDataMapper.applyCustomModel(orbItem, CustomItem.ORB_OF_GRAVITATION);
            d.setItemStack(orbItem);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            d.setBillboard(Display.Billboard.CENTER);
            d.setBrightness(new Display.Brightness(15, 15));
            Transformation t = d.getTransformation();
            d.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(), new Vector3f(1.4f, 1.4f, 1.4f), t.getRightRotation()));
        });
        orbDisplays.put(orbUuid, orbDisplay);

        BukkitTask trailTask = SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private float spin;

            @Override
            public void run() {
                if (orb.isDead() || !orbHitsRemaining.containsKey(orbUuid)) {
                    cancel();
                    return;
                }
                // Re-affirm velocity every tick so gravity/drag can't slowly bleed off the
                // straight-line cruise - keeps it "slowly flying where the player aimed".
                orb.setVelocity(direction.clone().multiply(cfg.getOrbThrowSpeed()));

                spin += 8f;
                orbDisplay.teleport(orb.getLocation());
                orbDisplay.setRotation(spin, 0f);
                ParticleUtils.spawnDust(orb.getLocation(), Color.fromRGB(180, 140, 40), 0.8f, 2, 0.1);
            }
        }, 0L, 1L);
        orbTrailTasks.put(orbUuid, trailTask);

        SoundUtils.play(player, Sound.ENTITY_SNOWBALL_THROW, 1.0f, 0.8f);
    }

    /**
     * Detonates a live orb (manual right-click, natural impact, or 4th charged-arrow hit):
     * removes it and pulls all enemies within range toward its centre for the pull duration,
     * applying Slowness I and shrinking light-yellow->red beams as each target closes in.
     */
    public void activateOrb(Snowball orb) {
        UUID orbUuid = orb.getUniqueId();
        if (!orbHitsRemaining.containsKey(orbUuid) || orb.isDead()) return;

        UUID ownerUuid = orbOwners.get(orbUuid);
        cleanupOrbTracking(orbUuid);

        Location center = orb.getLocation().clone();
        orb.remove();

        Player owner = ownerUuid != null ? Bukkit.getPlayer(ownerUuid) : null;
        if (owner != null) {
            consumeOrbItem(owner);
            SoundUtils.play(owner, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 0.6f);
        }
        SoundUtils.playAt(center, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.6f);

        double radius = cfg.getOrbPullRadius();
        int durationTicks = cfg.getOrbPullDurationTicks();
        int slownessTicks = cfg.getOrbSlownessDurationSeconds() * 20;

        GameSession session = owner != null ? CashClashPlugin.getInstance().getGameManager().getPlayerSession(owner) : null;
        Team team = session != null ? session.getPlayerTeam(owner) : null;

        // Slowness I once + a colour progress marker for the beam lerp
        boolean inGame = isGameWorld(center.getWorld());
        GoblinSpearHandler goblinSpear = CashClashPlugin.getInstance().getMythicItemManager().getHandler(GoblinSpearHandler.class);
        DragonSetHandler dragon = CashClashPlugin.getInstance().getCustomArmorManager().getHandler(DragonSetHandler.class);
        SoulKatanaHandler soulKatana = CashClashPlugin.getInstance().getWeaponItemManager().getHandler(SoulKatanaHandler.class);
        List<LivingEntity> pulled = new ArrayList<>();
        for (Entity entity : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof LivingEntity target) || target.equals(owner)) continue;
            if (!canHit(inGame, target) || isSpectating(target)) continue;
            if (!target.hasLineOfSight(center) || PayloadObstacles.blocksSight(target.getEyeLocation(), center)) continue;
            if (team != null) {
                Team targetTeam = session.getPlayerTeam((Player) target);
                if (targetTeam != null && targetTeam.getTeamNumber() == team.getTeamNumber()) continue;
            }
            if (target instanceof Player pulledPlayer) Messages.send(pulledPlayer, "customitem.orb-pulled");
            goblinSpear.stopChargeEarly(target);
            dragon.cancelOutrage(target);
            soulKatana.interruptDash(target);
            pulled.add(target);
        }

        Messages.debug(owner, DebugCategory.ITEMS, "Orb of Gravitation went off - pulls "
                + pulled.stream().map(LivingEntity::getName).toList() + " for " + durationTicks + " ticks");

        Color pullYellow = Color.fromRGB(255, 220, 60);
        activePulls.add(pulled);
        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            private int tick;

            @Override
            public void run() {
                tick++;
                boolean pullingAnyone = false;

                for (LivingEntity target : new ArrayList<>(pulled)) {
                    if (!target.isValid() || target.isDead() || isSpectating(target)) continue;
                    Vector toCenter = center.toVector().subtract(target.getLocation().toVector());

                    if (toCenter.lengthSquared() < 0.25) {
                        // Arrived - kill residual momentum instead of letting it overshoot and get
                        // yanked back and forth, and just barely hover/sway in place. No beam once
                        // fully pulled in, matching the line fading out as they arrive.
                        Vector hover = target.getVelocity().multiply(0.2);
                        double phase = (tick + target.getEntityId()) * 0.3;
                        hover.setX(hover.getX() + Math.sin(phase) * 0.03);
                        hover.setZ(hover.getZ() + Math.cos(phase) * 0.03);
                        hover.setY(Math.min(hover.getY(), 0));
                        target.setVelocity(hover);
                        continue;
                    }

                    // Slower pull than before, and the beam stays yellow throughout - only its
                    // length (naturally shrinking as the target closes in) signals progress.
                    target.setVelocity(toCenter.normalize().multiply(0.3));
                    ParticleUtils.beam(center.clone().add(0, 1, 0), target.getLocation().add(0, 1, 0), pullYellow,
                            (float) cfg.getOrbPullBeamParticleSize(), 2);
                    pullingAnyone = true;
                }
                float centerSize = pullingAnyone ? (float) cfg.getOrbPullCenterParticleSize() : 1.0f;
                ParticleUtils.spawnDust(center.clone().add(0, 1, 0), pullYellow, centerSize, 3, 0.3);

                if (tick >= durationTicks) {
                    activePulls.remove(pulled);
                    releasePulledPlayers(pulled, slownessTicks);
                    cancel();
                }
            }
        }, 0L, 1L);
    }

    /**
     * The orb's grip lapsing isn't a clean getaway - everyone it held is slowed again as they
     * walk out of it, so escaping still costs them tempo. Re-applied rather than just leaning
     * on the Slowness from detonation, which has usually run out by the time the pull ends.
     */
    private void releasePulledPlayers(List<LivingEntity> pulled, int slownessTicks) {
        for (LivingEntity target : pulled) {
            if (!target.isValid() || target.isDead() || isSpectating(target)) continue;
            applyEffect(target, PotionEffectType.SLOWNESS, slownessTicks, 0, false, false);
        }
    }

    /**
     * A player waiting out a respawn (or out for the round) is a spectator and can't be pulled.
     */
    private static boolean isSpectating(LivingEntity entity) {
        return entity instanceof Player player && player.getGameMode() == GameMode.SPECTATOR;
    }

    /**
     * A fully-charged bow shot hitting a live orb decrements its hits-remaining counter; on the
     * configured final hit the orb shatters (destroyed = fully resolved, so the item is consumed).
     */
    public void handleOrbHitByChargedArrow(AbstractArrow arrow, Snowball orb) {
        UUID orbUuid = orb.getUniqueId();
        if (!orbHitsRemaining.containsKey(orbUuid)) return;
        if (arrow.getPersistentDataContainer().get(Keys.FULLY_CHARGED_ARROW, PersistentDataType.BYTE) == null) return;

        int left = orbHitsRemaining.get(orbUuid) - 1;
        if (left <= 0) {
            Location loc = orb.getLocation();
            UUID ownerUuid = orbOwners.get(orbUuid);
            cleanupOrbTracking(orbUuid);
            orb.remove();
            arrow.remove();
            Player owner = ownerUuid != null ? Bukkit.getPlayer(ownerUuid) : null;
            if (owner != null) {
                consumeOrbItem(owner);
                Messages.send(owner, "customitem.orb-destroyed");
            }
            SoundUtils.playAt(loc, Sound.BLOCK_GLASS_BREAK, 1.0f, 1.2f);
        } else {
            orbHitsRemaining.put(orbUuid, left);
        }
    }

    private void cleanupOrbTracking(UUID orbUuid) {
        orbHitsRemaining.remove(orbUuid);
        orbOwners.remove(orbUuid);
        BukkitTask trail = orbTrailTasks.remove(orbUuid);
        if (trail != null) trail.cancel();
        ItemDisplay display = orbDisplays.remove(orbUuid);
        if (display != null && !display.isDead()) display.remove();
    }

    /**
     * Consumes a single orb item wherever it sits in the owner's inventory (they may have
     * switched items since throwing, and the item is not consumed until the orb resolves).
     */
    private void consumeOrbItem(Player player) {
        showCooldownOverlay(player);
        ItemStack main = player.getInventory().getItemInMainHand();
        if (PDCDetection.getCustomItem(main) == CustomItem.ORB_OF_GRAVITATION) {
            consumeItem(player, main);
            return;
        }
        for (ItemStack slot : player.getInventory().getContents()) {
            if (slot != null && PDCDetection.getCustomItem(slot) == CustomItem.ORB_OF_GRAVITATION) {
                slot.setAmount(slot.getAmount() - 1);
                return;
            }
        }
    }

    /**
     * The gray cooldown sweep on the player's orbs for what's left of the throw cooldown - only
     * once their thrown orb has resolved. The client won't right-click an item on cooldown, and
     * that click is what detonates an orb still in the air.
     */
    private void showCooldownOverlay(Player player) {
        if (hasLiveOrb(player)) return;
        long remainingMs = cooldownManager.getRemainingCooldownMs(player.getUniqueId(), CooldownManager.Keys.ORB_OF_GRAVITATION);
        if (remainingMs > 0) {
            player.setCooldown(Keys.ORB_OF_GRAVITATION_COOLDOWN_GROUP, (int) (remainingMs / 50L));
        }
    }

    @Override
    public void cleanup() {
        orbTrailTasks.values().forEach(BukkitTask::cancel);
        orbTrailTasks.clear();
        orbDisplays.values().forEach(d -> {
            if (!d.isDead()) d.remove();
        });
        orbDisplays.clear();
        orbHitsRemaining.keySet().forEach(uuid -> {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null) entity.remove();
        });
        orbHitsRemaining.clear();
        orbOwners.clear();
    }
}
