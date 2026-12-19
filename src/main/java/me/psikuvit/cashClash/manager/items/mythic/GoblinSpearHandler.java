package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.manager.items.armor.TectonicCapHandler;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.weapon.SoulKatanaHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.ChanceBag;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.game.TimerDisplayUtils;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.items.CustomModelDataMapper;
import me.psikuvit.cashClash.util.items.ItemUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Display;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Trident;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Goblin Spear - throwable trident whose thrown hits can poison (Venom Javelin), and a dash
 * charge ability that catches and drags enemies.
 */
public class GoblinSpearHandler extends MythicItemHandler {

    private static final int PRIORITY_CHARGE_TIMER = 4;
    private static final double CATCH_REACH = 1.5;
    private static final double GRAVITY = 0.08;
    private static final double AIR_DRAG = 0.98;

    private final Map<UUID, List<LivingEntity>> goblinSpearCharging;
    private final Map<UUID, BukkitTask> chargeTasks;
    private final ChanceBag venomJavelinChance;
    private final Map<UUID, Trident> landingSpears; // Thrower -> their spear, while its thrown hit's damage is dealt
    private final Map<UUID, Long> chargeEndedAt;
    // Died in the void from a charge: the void cooldown starts on their respawn
    private final Set<UUID> pendingVoidCooldowns;

    public GoblinSpearHandler(MythicItemManager manager) {
        super(manager);
        this.goblinSpearCharging = new ConcurrentHashMap<>();
        this.chargeTasks = new ConcurrentHashMap<>();
        this.venomJavelinChance = new ChanceBag();
        this.landingSpears = new ConcurrentHashMap<>();
        this.chargeEndedAt = new ConcurrentHashMap<>();
        this.pendingVoidCooldowns = ConcurrentHashMap.newKeySet();
    }

    /**
     * Handle Goblin Spear hit. Ranged (thrown) hits deal damage, and a fixed-luck share of them
     * also poison (Venom Javelin); melee hits only deal vanilla melee damage - no poison, so
     * meleeing with the spear doesn't get the throw-only debuff for free.
     * @param shooter The attacker
     * @param victim The victim
     * @param isMelee Whether this is a melee hit (skips the redundant damage call and the poison)
     */
    public void handleGoblinSpearHit(Player shooter, LivingEntity victim, boolean isMelee) {
        Messages.debug(shooter, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Hit " + victim.getName() + " (Melee: " + isMelee + ")");

        if (!isMelee) {
            victim.damage(cfg.getGoblinSpearDamage(), shooter);

            if (inGame(shooter) && venomJavelinChance.roll(shooter.getUniqueId(), cfg.getGoblinVenomChancePercent())) {
                if (victim instanceof Player victimPlayer) {
                    CashClashPlayer.applyEffect(victimPlayer, PotionEffectType.POISON, cfg.getGoblinPoisonDuration(), cfg.getGoblinPoisonLevel(), false, true);
                } else {
                    victim.addPotionEffect(new PotionEffect(PotionEffectType.POISON, cfg.getGoblinPoisonDuration(), cfg.getGoblinPoisonLevel(), false, true));
                }
                Messages.debug(shooter, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Venom Javelin - Poison " + (cfg.getGoblinPoisonLevel() + 1));
            }
        } else {
            Messages.debug(shooter, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Melee hit - no poison");
        }

        ParticleUtils.slime(victim.getLocation().add(0, 1, 0), 20, 0.5);
    }

    /**
     * Start Goblin Spear charge ability.
     * Player charges forward, catching enemies and dealing damage + poison when hitting a wall.
     */
    public void startGoblinSpearCharge(Player player) {
        UUID uuid = player.getUniqueId();

        // Remove respawn protection when starting charge
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session != null) {
            CashClashPlayer ccp = session.getCashClashPlayer(uuid);
            if (ccp != null) {
                ccp.setRespawnProtection(0L);
            }
        }

        if (isVoidCooldown(uuid) || cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.GOBLIN_SPEAR_CHARGE)
                || CashClashPlugin.getInstance().getCustomItemManager().getHandler(InvisCloakHandler.class).isInvisActive(uuid)) {
            manager.flashCooldown(player);
            return;
        }

        // Check if already charging
        if (goblinSpearCharging.containsKey(uuid)) {
            return;
        }

        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Charge started!");
        Messages.send(player, "mythic.charge-activated");
        SoundUtils.play(player, Sound.ENTITY_RAVAGER_ROAR, 1.0f, 1.5f);

        // Initialize caught players list
        goblinSpearCharging.put(uuid, new ArrayList<>());
        // crouching is the client's own call; a fixed standing pose is what every other player sees
        player.setSneaking(false);
        player.setPose(Pose.STANDING, true);

        // Get charge direction
        Vector chargeDirection = player.getLocation().getDirection().setY(0).normalize();
        double chargeSpeed = cfg.getGoblinChargeSpeed();
        int maxDuration = cfg.getGoblinChargeMaxDuration();

        // Start charge runnable
        BukkitRunnable chargeRunnable = new BukkitRunnable() {
            int ticks = 0;
            Location last;
            Location pushedTo;

            @Override
            public void run() {
                if (!player.isOnline() || ticks >= maxDuration) {
                    endCharge(player, false, ticks, chargeDirection);
                    cancel();
                    return;
                }
                if (isStuck(player)) {
                    stopChargeEarly(player);
                    return;
                }

                if (player.isSneaking()) player.setSneaking(false);
                Location previous = last;
                // until the client confirms a push the server keeps it there, which reads as stalled again
                if (pushedTo == null || !isAt(player.getLocation(), pushedTo)) {
                    Location to = pushOverEdge(player, last, chargeDirection, chargeSpeed);
                    if (to != null) pushedTo = to;
                }
                last = player.getLocation();

                Vector velocity = chargeDirection.clone().multiply(chargeSpeed);
                // every tick's push sets the client's vertical speed too, which ate its own jumps
                boolean jumping = player.isOnGround() && player.getCurrentInput().isJump();
                velocity.setY(jumping ? jumpSpeed(player) : fallSpeed(player, previous, last));
                player.setVelocity(velocity);

                // Check for wall collision
                Location checkLoc = player.getLocation().add(chargeDirection.clone().multiply(0.5));
                if (checkLoc.getBlock().getType().isSolid() || PayloadObstacles.isInside(checkLoc)
                        || PayloadObstacles.isInside(checkLoc.clone().add(0, player.getHeight() / 2, 0))) {
                    endCharge(player, true, ticks, chargeDirection);
                    cancel();
                    return;
                }

                // Check for nearby enemies to catch
                List<LivingEntity> caughtPlayers = goblinSpearCharging.get(uuid);
                for (Entity entity : player.getNearbyEntities(CATCH_REACH, CATCH_REACH, CATCH_REACH)) {
                    if (!AbilityTargets.isEnemy(player, entity)) continue;
                    LivingEntity target = (LivingEntity) entity;
                    if (caughtPlayers.contains(target)) continue;

                    // Catch the player
                    caughtPlayers.add(target);
                    Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Caught " + target.getName());
                    AbilityTargets.playSound(target, Sound.ENTITY_PLAYER_HURT, 1.0f, 1.0f);
                }

                // Drag caught players along
                Location dragLoc = player.getLocation().add(0, 0.5, 0);
                for (LivingEntity caught : caughtPlayers) {
                    if (AbilityTargets.isPresent(caught)) {
                        interruptCaught(caught);
                        caught.teleport(dragLoc);
                    }
                }

                // Green trail while charging - raised slightly so it reads at chest height, not underfoot
                ParticleUtils.spawnDust(player.getLocation().add(0, 0.8, 0), Color.fromRGB(0, 200, 0), 1.2f, 6, 0.25);

                ticks++;
            }
        };
        BukkitTask chargeTask = SchedulerUtils.runTaskTimer(chargeRunnable, 0L, 1L);
        if (chargeTask != null) chargeTasks.put(uuid, chargeTask);

        // Track the task
        manager.trackTask(uuid, chargeTask);

        TimerDisplayUtils.startCountdownTimer(player, maxDuration * 50L, PRIORITY_CHARGE_TIMER,
                seconds -> CashClashPlugin.getInstance().getMessagesConfig()
                        .getMessage("mythic.goblin-charge-timer", "seconds", String.valueOf(seconds)));
    }

    /**
     * End Goblin Spear charge. If it ended on a wall, the charger takes recoil damage and each
     * caught enemy takes its own damage - both scaled by how long the charge ran, each with its own
     * per-second rate.
     */
    private void endCharge(Player player, boolean hitWall, int ticksTraveled, Vector chargeDirection) {
        UUID uuid = player.getUniqueId();
        List<LivingEntity> caughtPlayers = goblinSpearCharging.remove(uuid);
        player.setPose(Pose.STANDING, false);
        chargeTasks.remove(uuid);
        chargeEndedAt.put(uuid, System.currentTimeMillis());
        TimerDisplayUtils.stopCountdownTimer(uuid, PRIORITY_CHARGE_TIMER);

        if (!hitWall) {
            Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Charge ended without wall impact");
        } else {
            double secondsTraveled = ticksTraveled / 20.0;
            double damage = secondsTraveled * cfg.getGoblinChargeRecoilDamagePerSecond();
            double enemyDamage = secondsTraveled * cfg.getGoblinChargeEnemyDamagePerSecond();
            int poisonDuration = cfg.getGoblinChargePoisonDuration();
            int poisonLevel = cfg.getGoblinChargePoisonLevel();

            player.setNoDamageTicks(0);
            player.damage(damage);
            player.setNoDamageTicks(0);

            Location impact = player.getLocation().add(0, 1, 0);
            ParticleUtils.radialLineBurst(impact, chargeDirection, Color.fromRGB(0, 200, 0), 2.5, 6);
            SoundUtils.play(player, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.0f, 0.8f);

            if (caughtPlayers == null || caughtPlayers.isEmpty()) {
                Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Charge ended, no players caught, self recoil damage " + damage);
            } else {
                for (LivingEntity caught : caughtPlayers) {
                    if (!AbilityTargets.isPresent(caught)) continue;

                    caught.setNoDamageTicks(0);
                    caught.damage(enemyDamage, player);
                    caught.setNoDamageTicks(0);
                    if (inGame(player)) AbilityTargets.applyEffect(caught, PotionEffectType.POISON, poisonDuration, poisonLevel, false, true);

                    // Visual effects
                    ParticleUtils.damageIndicator(caught.getLocation().add(0, 1, 0), 20, 0.5);
                    AbilityTargets.playSound(caught, Sound.ENTITY_PLAYER_HURT, 1.0f, 0.8f);

                    Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Wall impact dealt " + enemyDamage + " damage + Poison to " + caught.getName());
                }

                Messages.send(player, "mythic.wall-impact", "{damage}", String.valueOf((int) enemyDamage), "{enemy_count}", String.valueOf(caughtPlayers.size()));
            }
        }

        // Set cooldown
        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.GOBLIN_SPEAR_CHARGE, cfg.getGoblinChargeCooldown());
        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Charge cooldown set to " + cfg.getGoblinChargeCooldown() + "s");

        // Stop the player
        player.setVelocity(new Vector(0, 0, 0));
    }

    /**
     * Ends a charge on the spot, before it reaches a wall: pulled by an Orb of Gravitation or
     * Carl's Battleaxe, or stuck in a web, water or lava. Nobody takes impact or recoil damage,
     * caught enemies are let go, and the charger stops moving forward.
     */
    public void stopChargeEarly(LivingEntity entity) {
        if (!(entity instanceof Player player) || !goblinSpearCharging.containsKey(player.getUniqueId())) return;

        BukkitTask task = chargeTasks.get(player.getUniqueId());
        if (task != null) task.cancel();
        endCharge(player, false, 0, new Vector());

        Messages.send(player, "mythic.charge-stopped-early");
        SoundUtils.play(player, Sound.ENTITY_RAVAGER_STUNNED, 1.0f, 1.0f);
    }

    /**
     * A player caught and dragged by a Goblin Spear charge or Carl's axe throw: their Tectonic
     * Cap slam and Dragon Outrage don't go off, and a Phantom Slice dash stops. Run every tick
     * they're dragged, since the slam's interrupt only lasts while something keeps moving them.
     */
    public void interruptCaught(LivingEntity target) {
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        target.setFallDistance(0);
        plugin.getCustomArmorManager().getHandler(TectonicCapHandler.class).interruptSlam(target);
        plugin.getCustomArmorManager().getHandler(DragonSetHandler.class).cancelOutrage(target);
        plugin.getWeaponItemManager().getHandler(SoulKatanaHandler.class).interruptDash(target);
    }

    /**
     * Whether the spear's abilities - throwing and charging - are on the void cooldown. Melee
     * still works.
     */
    public boolean isVoidCooldown(UUID uuid) {
        return cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.GOBLIN_SPEAR_VOID);
    }

    /**
     * Run as a player dies, before {@link #cleanupPlayer} ends their charge: dying in the void
     * during a charge, or within {@code charge-death-window-seconds} of one ending, puts the spear
     * on the void charge cooldown from their respawn ({@link #onRespawn}).
     */
    public void recordDeath(Player player) {
        UUID uuid = player.getUniqueId();
        Long endedAt = chargeEndedAt.remove(uuid);
        boolean charged = goblinSpearCharging.containsKey(uuid)
                || endedAt != null && System.currentTimeMillis() - endedAt <= cfg.getGoblinVoidChargeDeathWindow() * 1000L;
        EntityDamageEvent lastDamage = player.getLastDamageCause();
        if (charged && lastDamage != null && lastDamage.getCause() == EntityDamageEvent.DamageCause.VOID) {
            pendingVoidCooldowns.add(uuid);
            Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Died in the void from a charge - void cooldown on respawn");
        }
    }

    /**
     * As a player respawns: the void charge cooldown their death earned starts now, or a void
     * cooldown still running gets its overlay back - the client drops it with the death.
     */
    public void onRespawn(Player player) {
        UUID uuid = player.getUniqueId();
        chargeEndedAt.remove(uuid);
        if (pendingVoidCooldowns.remove(uuid)) {
            startVoidCooldown(player, cfg.getGoblinVoidChargeCooldown(), cfg.getGoblinVoidChargeSoundVolume(),
                    "mythic.goblin-spear-void-charge");
            return;
        }
        long remainingMs = cooldownManager.getRemainingCooldownMs(uuid, CooldownManager.Keys.GOBLIN_SPEAR_VOID);
        if (remainingMs > 0) player.setCooldown(Keys.GOBLIN_SPEAR_COOLDOWN_GROUP, (int) (remainingMs / 50L));
    }

    /**
     * The buy phase clears every cooldown, a void cooldown still waiting on a respawn included.
     */
    public void resetVoidCooldown(UUID uuid) {
        pendingVoidCooldowns.remove(uuid);
        chargeEndedAt.remove(uuid);
    }

    private void startVoidCooldown(Player player, int seconds, float volume, String messageKey) {
        cooldownManager.setCooldownSeconds(player.getUniqueId(), CooldownManager.Keys.GOBLIN_SPEAR_VOID, seconds);
        player.setCooldown(Keys.GOBLIN_SPEAR_COOLDOWN_GROUP, seconds * 20);
        SoundUtils.play(player, Sound.ENTITY_RAVAGER_STUNNED, volume, 1.0f);
        Messages.send(player, messageKey);
        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Void cooldown " + seconds + "s");
    }

    /**
     * A crouching client stops itself at a block's edge, which the server can't turn off. When a
     * crouching charger stood still since the last tick, they're moved on by one tick's charge.
     */
    private static Location pushOverEdge(Player player, Location last, Vector direction, double speed) {
        if (last == null || !player.getCurrentInput().isSneak() || !player.isOnGround()) return null;
        Location now = player.getLocation();
        double dx = now.getX() - last.getX();
        double dz = now.getZ() - last.getZ();
        double moved = Math.sqrt(dx * dx + dz * dz);
        if (moved >= speed / 2) return null;

        Location ahead = now.clone().add(direction.clone().multiply(speed));
        if (ahead.getBlock().getType().isSolid() || PayloadObstacles.isInside(ahead)) return null;
        player.teleport(ahead, TeleportFlag.Relative.YAW, TeleportFlag.Relative.PITCH,
                TeleportFlag.Relative.VELOCITY_X, TeleportFlag.Relative.VELOCITY_Y,
                TeleportFlag.Relative.VELOCITY_Z, TeleportFlag.Relative.VELOCITY_ROTATION);
        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Crouching charger stalled at an edge (moved "
                + String.format("%.2f", moved) + " of " + speed + "), pushed on");
        return ahead;
    }

    /**
     * The vertical speed to send with each tick's charge push. The server's own velocity for a
     * player never falls, so sending it back pinned a charger who left the ground to a slow glide;
     * instead the fall carries on from how far they dropped last tick, with vanilla's gravity.
     */
    private static double fallSpeed(Player player, Location previous, Location now) {
        if (previous == null || previous.getWorld() != now.getWorld()) return player.getVelocity().getY();
        if (player.isOnGround()) return -GRAVITY * AIR_DRAG;
        double speed = (now.getY() - previous.getY() - GRAVITY) * AIR_DRAG;
        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Charging in the air, falling at " + String.format("%.2f", speed));
        return speed;
    }

    /**
     * The spear only poisons in a game - never in the practice range.
     */
    private static boolean inGame(Player player) {
        return CashClashPlugin.getInstance().getGameManager().getPlayerSession(player) != null;
    }

    /**
     * A jump's starting speed: the jump strength attribute plus Jump Boost's.
     */
    private static double jumpSpeed(Player player) {
        AttributeInstance strength = player.getAttribute(Attribute.JUMP_STRENGTH);
        double speed = strength != null ? strength.getValue() : 0.42;
        PotionEffect boost = player.getPotionEffect(PotionEffectType.JUMP_BOOST);
        return boost != null ? speed + 0.1 * (boost.getAmplifier() + 1) : speed;
    }

    private static boolean isAt(Location location, Location target) {
        return location.getWorld() == target.getWorld() && location.distanceSquared(target) < 1.0E-6;
    }

    private static boolean isStuck(Player player) {
        if (player.isInWater() || player.isInLava()) return true;
        return player.getLocation().getBlock().getType() == Material.COBWEB
                || player.getEyeLocation().getBlock().getType() == Material.COBWEB;
    }

    /**
     * Check if player is currently charging with Goblin Spear.
     */
    public boolean isGoblinSpearCharging(UUID playerId) {
        if (goblinSpearCharging.containsKey(playerId)) {
            return true;
        }
        for (List<LivingEntity> caught : goblinSpearCharging.values()) {
            for (LivingEntity p : caught) {
                if (p.getUniqueId().equals(playerId)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Check if a player is caught in another player's Goblin Spear charge.
     */
    public boolean isCaughtInGoblinCharge(UUID playerId) {
        for (List<LivingEntity> caught : goblinSpearCharging.values()) {
            for (LivingEntity p : caught) {
                if (p.getUniqueId().equals(playerId)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a player is caught in an enemy's charge, or close enough to one to be caught by it
     * this tick - a landing can come just before the charge's own tick gets to catch them.
     */
    public boolean isCaughtOrInChargeReach(Player player) {
        if (isCaughtInGoblinCharge(player.getUniqueId())) return true;
        for (UUID charging : goblinSpearCharging.keySet()) {
            Player charger = Bukkit.getPlayer(charging);
            if (charger != null && charger.getWorld().equals(player.getWorld()) && AbilityTargets.isEnemy(charger, player)
                    && charger.getBoundingBox().expand(CATCH_REACH).overlaps(player.getBoundingBox())) return true;
        }
        return false;
    }

    /**
     * Get the charger who caught the given victim.
     */
    public UUID getGoblinChargerOf(UUID victimId) {
        for (Map.Entry<UUID, List<LivingEntity>> entry : goblinSpearCharging.entrySet()) {
            for (LivingEntity p : entry.getValue()) {
                if (p.getUniqueId().equals(victimId)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    @Override
    protected Set<String> silencedAbilities() {
        return Set.of("charge");
    }

    @Override
    public List<HudSegment> hudSegments(Player player) {
        List<HudSegment> segments = new ArrayList<>();
        UUID uuid = player.getUniqueId();
        addCooldownSegment(segments, uuid, CooldownManager.Keys.GOBLIN_SPEAR_CHARGE, "charge");
        return segments;
    }

    @Override
    public void cleanup() {
        for (UUID charging : goblinSpearCharging.keySet()) {
            Player player = Bukkit.getPlayer(charging);
            if (player != null) player.setPose(Pose.STANDING, false);
        }
        goblinSpearCharging.clear();
        chargeTasks.clear();
        venomJavelinChance.clear();
        landingSpears.clear();
        chargeEndedAt.clear();
        pendingVoidCooldowns.clear();
    }

    @Override
    public void cleanupPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        venomJavelinChance.reset(uuid);

        // Remove from caught lists
        for (Map.Entry<UUID, List<LivingEntity>> entry : goblinSpearCharging.entrySet()) {
            entry.getValue().removeIf(p -> p.getUniqueId().equals(uuid));
        }

        // End charge if active (no wall impact - the charger disconnected/died mid-charge)
        if (goblinSpearCharging.containsKey(uuid)) {
            endCharge(player, false, 0, new Vector(1, 0, 0));
        }
    }

    /**
     * A thrown trident is a vanilla projectile entity, which always renders the hardcoded
     * trident model no matter what item model the held item has. So the real trident (still
     * needed server-side for flight and hit detection) is hidden from every client in its world
     * and an ItemDisplay showing the Goblin Spear model follows it instead.
     */
    public void attachThrownSpearDisplay(Trident trident) {
        ItemStack spear = new ItemStack(Material.TRIDENT);
        CustomModelDataMapper.applyCustomModel(spear, MythicItem.GOBLIN_SPEAR);

        ItemDisplay display = trident.getWorld().spawn(unrotated(trident.getLocation()), ItemDisplay.class, d -> {
            d.setItemStack(spear);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE); // raw model space: spear axis is +Y, tip up
            d.setBillboard(Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
        });

        for (Player viewer : trident.getWorld().getPlayers()) {
            viewer.hideEntity(CashClashPlugin.getInstance(), trident);
        }

        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            @Override
            public void run() {
                if (!trident.isValid() || !display.isValid()) {
                    display.remove();
                    cancel();
                    return;
                }
                if (trident.getLocation().getY() < trident.getWorld().getMinHeight()) {
                    returnFromVoid(trident);
                    display.remove();
                    cancel();
                    return;
                }

                display.teleport(unrotated(trident.getLocation()));

                // The spear model's +Y axis turned straight onto the flight direction, tip first
                Vector velocity = trident.getVelocity();
                if (velocity.lengthSquared() > 1.0E-6) {
                    Vector3f heading = velocity.toVector3f().normalize();
                    Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0f, 1f, 0f), heading);

                    Transformation t = display.getTransformation();
                    display.setTransformation(new Transformation(t.getTranslation(), rotation,
                            new Vector3f(1.0f, 1.0f, 1.0f), t.getRightRotation()));
                }
            }
        }, 0L, 1L);
    }

    /**
     * Puts the game's Goblin Spear back with the player who bought it, at every buy phase: a spear
     * thrown as a round ends can come down where a teammate picks it up. Anyone else's copy is
     * taken away, a thrown one still out in the world goes too, and the owner is given a new one
     * if they don't have it.
     */
    public void returnToOwner(GameSession session) {
        UUID ownerId = manager.getMythicOwner(session, MythicItem.GOBLIN_SPEAR);
        if (ownerId == null) return;

        for (UUID uuid : session.getPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !uuid.equals(ownerId)) removeSpears(player);
        }

        removeThrownSpears(session);
        Player owner = Bukkit.getPlayer(ownerId);
        if (owner != null) restoreToOwner(owner, session);
    }

    /**
     * A player who owns the game's Goblin Spear but doesn't have it - they threw it and died
     * before it came back - is given it back, and the thrown one is taken out of the world.
     * Nothing happens when they have it, or don't own it. Runs the moment they die (a spear
     * flying back to a dead or spectating thrower would drop on the ground), as they respawn,
     * and at the buy phase through {@link #returnToOwner}.
     */
    public void restoreToOwner(Player player, GameSession session) {
        if (!player.getUniqueId().equals(manager.getMythicOwner(session, MythicItem.GOBLIN_SPEAR)) || holdsSpear(player)) return;

        removeThrownSpears(session);
        player.getInventory().addItem(manager.createMythicItem(MythicItem.GOBLIN_SPEAR, player));
        Messages.debug(player, Messages.DebugCategory.MYTHIC, "GOBLIN_SPEAR: Given back to its owner, who didn't have it");
    }

    /**
     * A game's Goblin Spear never lies on the ground: vanilla drops a spear flying back to a
     * thrower who is dead or spectating as an item. It goes back to its owner instead
     * ({@link #restoreToOwner}).
     *
     * @return whether the item is a game's spear, which mustn't spawn
     */
    public boolean returnDroppedSpear(Item item) {
        if (!isSpear(item.getItemStack())) return false;

        for (GameSession session : CashClashPlugin.getInstance().getGameManager().getActiveSessions()) {
            if (!item.getWorld().equals(session.getGameWorld())) continue;

            UUID ownerId = manager.getMythicOwner(session, MythicItem.GOBLIN_SPEAR);
            Player owner = ownerId != null ? Bukkit.getPlayer(ownerId) : null;
            if (owner != null) restoreToOwner(owner, session);
            return true;
        }
        return false;
    }

    /**
     * A thrown spear's hit. Its damage is dealt by the thrower ({@link #handleGoblinSpearHit}),
     * so while it is, {@link #getLandingSpear} tells that hit apart from a melee one.
     */
    public void handleThrownHit(Player shooter, LivingEntity victim, Trident spear) {
        landingSpears.put(shooter.getUniqueId(), spear);
        try {
            handleGoblinSpearHit(shooter, victim, false);
        } finally {
            landingSpears.remove(shooter.getUniqueId());
        }
    }

    /**
     * The thrown spear whose hit {@code shooterId} is dealing damage for right now, or null.
     */
    public Trident getLandingSpear(UUID shooterId) {
        return landingSpears.get(shooterId);
    }

    private static void removeThrownSpears(GameSession session) {
        World world = session.getGameWorld();
        if (world == null) return;
        for (Trident trident : world.getEntitiesByClass(Trident.class)) {
            String itemId = trident.getPersistentDataContainer().get(Keys.ITEM_ID, PersistentDataType.STRING);
            if (MythicItem.GOBLIN_SPEAR.getConfigKey().equals(itemId)) trident.remove();
        }
        for (Item item : world.getEntitiesByClass(Item.class)) {
            if (isSpear(item.getItemStack())) item.remove();
        }
    }

    private static boolean isSpear(ItemStack item) {
        return item != null && PDCDetection.getMythic(item) == MythicItem.GOBLIN_SPEAR;
    }

    private static boolean holdsSpear(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isSpear(item)) return true;
        }
        return isSpear(player.getItemOnCursor());
    }

    private static void removeSpears(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isSpear(contents[i])) contents[i] = null;
        }
        player.getInventory().setContents(contents);
        if (isSpear(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    /**
     * A spear thrown into the void comes straight back to its thrower - Loyalty only brings a
     * trident back once it has hit something, so one that falls out of the world is lost - on
     * the void throw cooldown.
     */
    private void returnFromVoid(Trident trident) {
        ItemStack spear = trident.getItemStack();
        trident.remove();
        if (trident.getShooter() instanceof Player thrower && thrower.isOnline()) {
            ItemUtils.returnItemToInventoryOrDrop(thrower, spear);
            SoundUtils.play(thrower, Sound.ITEM_TRIDENT_RETURN, 1.0f, 1.0f);
            startVoidCooldown(thrower, cfg.getGoblinVoidThrowCooldown(), cfg.getGoblinVoidThrowSoundVolume(),
                    "mythic.goblin-spear-void-throw");
        }
    }

    /**
     * A FIXED display renders its own yaw/pitch on top of its transformation, so the display is
     * kept unrotated and the transformation alone points it.
     */
    private static Location unrotated(Location location) {
        Location copy = location.clone();
        copy.setYaw(0f);
        copy.setPitch(0f);
        return copy;
    }
}
