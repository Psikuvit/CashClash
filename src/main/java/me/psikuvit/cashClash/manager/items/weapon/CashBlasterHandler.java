package me.psikuvit.cashClash.manager.items.weapon;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.WeaponItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.effects.TeamColorUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.RewardType;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import me.psikuvit.cashClash.util.items.PDCDetection;
import me.psikuvit.cashClash.util.items.PDCSetter;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cash Blaster: a sneak-right-click supercharge toggle, and - while supercharged -
 * a fully-charged shot that consumes 4 arrows and launches a Profit Vortex arrow.
 * The vortex slows enemies inside it and credits the shooter's team when one of
 * them dies inside it; a spectral-vortex variant glows enemies first.
 */
public class CashBlasterHandler extends WeaponItemHandler {

    // The small circle at a vortex's centre, in the shooter's team colour
    private static final double CENTER_RING_RADIUS = 0.6;
    private static final int CENTER_RING_POINTS = 16;
    private static final Color OUTSIDE_GAME_CENTER_COLOR = Color.fromRGB(255, 215, 0);

    private final Map<UUID, Boolean> cashBlasterSupercharged;

    private final Map<Location, UUID> profitVortexOwners;
    private final Map<UUID, Location> caughtInProfitVortex;
    private final Map<Location, Set<UUID>> spectralVortexMarkedPlayers;

    public CashBlasterHandler(WeaponItemManager manager) {
        super(manager);
        this.cashBlasterSupercharged = new HashMap<>();
        this.profitVortexOwners = new HashMap<>();
        this.caughtInProfitVortex = new HashMap<>();
        this.spectralVortexMarkedPlayers = new HashMap<>();
    }

    /**
     * Cash Blaster supercharge toggle: left-click while holding the Cash Blaster.
     * Toggles the supercharged state with a short cooldown and feedback sound.
     */
    public void onCashBlasterToggle(Player player) {
        if (!hasCashBlasterInHand(player)) return;

        UUID uuid = player.getUniqueId();
        if (cooldownManager.isOnCooldown(uuid, CooldownManager.Keys.CASH_BLASTER_TOGGLE)) {
            return;
        }

        boolean enabled = !cashBlasterSupercharged.getOrDefault(uuid, false);
        cashBlasterSupercharged.put(uuid, enabled);
        Messages.debug(player, DebugCategory.ITEMS, "Cash Blaster supercharge " + (enabled ? "on" : "off"));
        cooldownManager.setCooldownSeconds(uuid, CooldownManager.Keys.CASH_BLASTER_TOGGLE, 1);
        syncVortexCooldownOverlay(player);

        if (enabled) {
            Messages.send(player, "customitem.cash-blaster-supercharged");
            SoundUtils.play(player, Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.0f);
        } else {
            Messages.send(player, "customitem.cash-blaster-supercharge-disabled");
            SoundUtils.play(player, Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 1.0f);
        }
    }

    public boolean hasCashBlasterInHand(Player player) {
        return PDCDetection.getWeapon(player.getInventory().getItemInMainHand()) == WeaponItem.CASH_BLASTER;
    }

    public boolean isSupercharged(Player player) {
        return cashBlasterSupercharged.getOrDefault(player.getUniqueId(), false);
    }

    /**
     * Whether the player has enough arrows to actually complete a supercharged shot: the arrows
     * the vortex itself consumes on landing, plus the 1 arrow vanilla consumes just to nock and
     * fire the bow (already gone from the inventory by the time {@link #onCashBlasterShoot}'s
     * EntityShootBowEvent check runs, with no way to refund it once spent).
     */
    public boolean hasEnoughArrowsToCharge(Player player) {
        return getProfitVortexArrowCount(player) >= cfg.getCashBlasterVortexArrowCost() + 1;
    }

    /**
     * Handle a Cash Blaster shot. Normal mode: arrow damage times {@code arrow-damage-multiplier}.
     * Supercharged mode: requires a fully drawn bow, consumes 4 arrows and launches a Profit Vortex
     * arrow that spawns a damaging/levitating vortex on impact.
     */
    public void onCashBlasterShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!hasCashBlasterInHand(player)) return;
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;

        // Normal mode: the damage bonus with no vanilla critical, keeping the bonus flat
        if (!cashBlasterSupercharged.getOrDefault(player.getUniqueId(), false)) {
            arrow.setDamage(arrow.getDamage() * cfg.getCashBlasterArrowDamageMultiplier());
            arrow.setCritical(false);
            startCashBlasterTrail(arrow, false, false);
            return;
        }

        event.setCancelled(true);
        if (Messages.isDebugEnabled(DebugCategory.ITEMS)) {
            Messages.debug(player, DebugCategory.ITEMS, "Profit Vortex shot at " + event.getForce() + " draw with "
                    + getProfitVortexArrowCount(player) + " arrows, cooldown "
                    + cooldownManager.getRemainingCooldownMs(player.getUniqueId(), CooldownManager.Keys.CASH_BLASTER_VORTEX) + "ms");
        }
        if (event.getForce() < cfg.getFullyChargedThreshold()) {
            Messages.send(player, "customitem.cash-blaster-vortex-full-charge");
            SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        if (cooldownManager.isOnCooldown(player.getUniqueId(), CooldownManager.Keys.CASH_BLASTER_VORTEX)) {
            return;
        }

        int arrowCost = cfg.getCashBlasterVortexArrowCost();
        if (getProfitVortexArrowCount(player) < arrowCost) {
            Messages.send(player, "customitem.cash-blaster-vortex-need-arrows");
            return;
        }

        SchedulerUtils.runTaskLater(() -> removeProfitVortexArrows(player, arrowCost), 1L);
        boolean firedArrowWasSpectral = arrow instanceof SpectralArrow;
        int spectralArrowsConsumed = countSpectralArrowsConsumed(player, arrowCost) + (firedArrowWasSpectral ? 1 : 0);
        Arrow vortexArrow = player.launchProjectile(Arrow.class);
        vortexArrow.setDamage(vortexArrow.getDamage() * cfg.getCashBlasterArrowDamageMultiplier());
        vortexArrow.setCritical(false);
        PDCSetter.of(vortexArrow)
                .set(Keys.PROFIT_VORTEX_ARROW, PersistentDataType.BYTE, (byte) 1)
                .set(Keys.PROFIT_VORTEX_GLOW_SECONDS, PersistentDataType.INTEGER, spectralArrowsConsumed * 2)
                .apply();

        startCashBlasterTrail(vortexArrow, true, spectralArrowsConsumed > 0);
        cooldownManager.setCooldownSeconds(player.getUniqueId(), CooldownManager.Keys.CASH_BLASTER_VORTEX, cfg.getCashBlasterVortexCooldown());
        // Next tick: vanilla applies the bow's own one-tick use cooldown after this event and would overwrite it.
        SchedulerUtils.runTask(() -> syncVortexCooldownOverlay(player));
    }

    /**
     * Shows the Profit Vortex cooldown as the vanilla gray overlay on the Cash Blaster, only while
     * it's supercharged. A bow whose cooldown group is on cooldown can't be drawn at all, and in
     * normal mode the vortex cooldown doesn't stop it shooting, so the overlay is cleared there.
     */
    public void syncVortexCooldownOverlay(Player player) {
        if (!player.isOnline()) return;

        long remainingMs = isSupercharged(player)
                ? cooldownManager.getRemainingCooldownMs(player.getUniqueId(), CooldownManager.Keys.CASH_BLASTER_VORTEX)
                : 0;
        player.setCooldown(Keys.CASH_BLASTER_COOLDOWN_GROUP, (int) (remainingMs / 50L));
    }

    /**
     * A tagged Profit Vortex arrow hit the ground/wall: spawn the vortex at the impact point.
     * Runs a particle spiral for the vortex duration, slowing and crediting enemies inside it.
     */
    public void onProfitVortexArrowHit(AbstractArrow arrow) {
        if (!arrow.getPersistentDataContainer().has(Keys.PROFIT_VORTEX_ARROW, PersistentDataType.BYTE)) {
            return;
        }
        if (!(arrow.getShooter() instanceof Player shooter)) return;

        Location vortexLocation = arrow.getLocation();
        SoundUtils.playAt(vortexLocation, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 1.5f);

        profitVortexOwners.put(vortexLocation, shooter.getUniqueId());
        Messages.debug(shooter, DebugCategory.ITEMS, "Profit Vortex opened at " + vortexLocation.getBlockX() + " "
                + vortexLocation.getBlockY() + " " + vortexLocation.getBlockZ());

        int glowSeconds = arrow.getPersistentDataContainer().getOrDefault(
                Keys.PROFIT_VORTEX_GLOW_SECONDS, PersistentDataType.INTEGER, 0);
        boolean isSpectral = glowSeconds > 0;
        spectralVortexMarkedPlayers.put(vortexLocation, new HashSet<>());

        arrow.remove();

        double radius = cfg.getCashBlasterVortexRadius();
        int durationTicks = cfg.getCashBlasterVortexDurationTicks();
        int slownessAmplifier = cfg.getCashBlasterVortexSlownessAmplifier();
        Color teamColor = TeamColorUtils.particleColor(shooter, OUTSIDE_GAME_CENTER_COLOR);
        Location centerRing = vortexLocation.clone().add(0, 0.2, 0);

        BukkitTask vortexTask = SchedulerUtils.runTaskTimer(() -> {
            ParticleUtils.circle(centerRing, CENTER_RING_RADIUS, CENTER_RING_POINTS, 0, teamColor, 1.2f);
            for (double angle = 0; angle < Math.PI * 2; angle += Math.PI / 24) {
                double x = Math.cos(angle) * radius;
                double z = Math.sin(angle) * radius;

                Location particleLocation = vortexLocation.clone().add(x, 0.2, z);

                if (isSpectral && ((int) (angle * 10) % 6 == 0)) {
                    ParticleUtils.spawnDust(particleLocation, Color.fromRGB(255, 255, 255), 1.5f, 5, 0.05);
                    ParticleUtils.spawnDust(particleLocation, Color.fromRGB(255, 215, 0), 1.5f, 4, 0.05);
                } else {
                    ParticleUtils.spawnDust(particleLocation, Color.fromRGB(120, 255, 120), 1.2f, 3, 0.05);
                }
                ParticleUtils.spawnDust(particleLocation, Color.fromRGB(0, 120, 0), 1.2f, 2, 0.05);
            }

            for (LivingEntity target : AbilityTargets.enemiesNear(shooter, vortexLocation, radius, radius, radius)) {
                if (target.getLocation().distanceSquared(vortexLocation) > radius * radius) continue;

                if (isSpectral && !spectralVortexMarkedPlayers.get(vortexLocation).contains(target.getUniqueId())) {
                    AbilityTargets.applyEffect(target, PotionEffectType.GLOWING, (glowSeconds + 1) * 20, 0, false, true);
                    spectralVortexMarkedPlayers.get(vortexLocation).add(target.getUniqueId());
                }
                AbilityTargets.applyEffect(target, PotionEffectType.SLOWNESS, 20, slownessAmplifier);
                caughtInProfitVortex.put(target.getUniqueId(), vortexLocation);
            }
        }, 0L, 5L);

        SchedulerUtils.runTaskLater(() -> {
            if (vortexTask != null) {
                vortexTask.cancel();
            }
            profitVortexOwners.remove(vortexLocation);
            spectralVortexMarkedPlayers.remove(vortexLocation);
            caughtInProfitVortex.entrySet().removeIf(entry -> entry.getValue().equals(vortexLocation));
            SoundUtils.playAt(vortexLocation, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.5f, 1.2f);
        }, durationTicks);
    }

    /**
     * Player died while inside a Profit Vortex: award 400 coins to the vortex owner's team.
     */
    public void onProfitVortexDeath(PlayerDeathEvent event) {
        onProfitVortexDeath(event.getEntity(), event.getEntity().getKiller());
    }

    /**
     * The same payout for a kill that wasn't a death - a player who left mid-fight while in the
     * vortex, credited to whoever hit them last.
     */
    public void onProfitVortexDeath(Player victim, Player killer) {
        if (!caughtInProfitVortex.containsKey(victim.getUniqueId())) return;
        if (killer == null) return;

        Location vortexLocation = caughtInProfitVortex.get(victim.getUniqueId());
        if (vortexLocation.distance(victim.getLocation()) > 5) return;

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(killer);
        if (session == null) return;

        Team killerTeam = session.getPlayerTeam(killer);
        if (killerTeam == null) return;

        int coins = cfg.getCashBlasterVortexKillReward();
        Messages.debug(killer, DebugCategory.ITEMS, victim.getName() + " died in a Profit Vortex - " + coins + " coins to each teammate");
        for (UUID uuid : killerTeam.getPlayers()) {
            session.getRewardManager().grant(uuid, RewardType.CASH_BLASTER_VORTEX, coins);

            Player teammate = Bukkit.getPlayer(uuid);
            if (teammate == null || !teammate.isOnline()) continue;
            playVortexReward(teammate, coins);
        }

        caughtInProfitVortex.remove(victim.getUniqueId());
    }

    /**
     * A practice-range mob killed inside a Profit Vortex pays the killer like a kill in a game
     * pays their team - just them, since the range has no teams, and silently, so it never
     * counts toward their lifetime coins earned.
     */
    public void onProfitVortexMobDeath(LivingEntity mob, Player killer) {
        Location vortexLocation = caughtInProfitVortex.remove(mob.getUniqueId());
        if (vortexLocation == null || vortexLocation.distance(mob.getLocation()) > 5) return;

        int coins = cfg.getCashBlasterVortexKillReward();
        CashClashPlayer wallet = CashClashPlayer.from(killer);
        if (wallet != null) wallet.addCoinsSilently(coins);
        playVortexReward(killer, coins);
    }

    private void playVortexReward(Player player, int coins) {
        SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_BELL, 1.0f, 1.0f);
        Messages.send(player, "customitem.cash-blaster-vortex-reward", "amount", String.valueOf(coins));
        ParticleUtils.emeraldRing(player, cfg.getCashBlasterVortexEmeraldCount());
    }

    /**
     * Counts the total arrows (normal + spectral) in the player's inventory.
     */
    private int getProfitVortexArrowCount(Player player) {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            if (item.getType() == Material.ARROW || item.getType() == Material.SPECTRAL_ARROW) {
                count += item.getAmount();
            }
        }
        return count;
    }

    /**
     * Removes arrows from the player's inventory (normal arrows first, then spectral).
     */
    private void removeProfitVortexArrows(Player player, int amount) {
        int needed = amount;

        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            if (item.getType() != Material.ARROW) continue;

            int itemAmount = item.getAmount();
            if (itemAmount <= needed) {
                needed -= itemAmount;
                item.setAmount(0);
            } else {
                item.setAmount(itemAmount - needed);
                needed = 0;
            }
            if (needed <= 0) return;
        }

        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            if (item.getType() != Material.SPECTRAL_ARROW) continue;

            int itemAmount = item.getAmount();
            if (itemAmount <= needed) {
                needed -= itemAmount;
                item.setAmount(0);
            } else {
                item.setAmount(itemAmount - needed);
                needed = 0;
            }
            if (needed <= 0) return;
        }
    }

    /**
     * Counts how many of the arrows consumed for a Profit Vortex are spectral. Each spectral
     * arrow (including the one actually fired) extends the glow applied to caught enemies.
     */
    private int countSpectralArrowsConsumed(Player player, int arrowsNeeded) {
        int remaining = arrowsNeeded;
        int spectralUsed = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            if (item.getType() != Material.ARROW && item.getType() != Material.SPECTRAL_ARROW) continue;
            int taken = Math.min(item.getAmount(), remaining);
            if (item.getType() == Material.SPECTRAL_ARROW) {
                spectralUsed += taken;
            }
            remaining -= taken;
            if (remaining <= 0) break;
        }
        return spectralUsed;
    }

    /**
     * Trails a Cash Blaster arrow: happy villager particles in normal mode, a rotating pair of
     * them (plus white/yellow sparkle when spectral) in Profit Vortex mode. Self-cancelling.
     */
    private void startCashBlasterTrail(AbstractArrow arrow, boolean vortex, boolean spectral) {
        SchedulerUtils.runTaskTimer(new BukkitRunnable() {
            double rotation = 0;

            @Override
            public void run() {
                if (!arrow.isValid() || arrow.isOnGround() || arrow.isInBlock()) {
                    cancel();
                    return;
                }
                Location center = arrow.getLocation();
                if (!vortex) {
                    ParticleUtils.spawn(Particle.HAPPY_VILLAGER, center, 2, 0);
                    return;
                }
                double radius = 0.18;
                double x1 = Math.cos(rotation) * radius;
                double y1 = Math.sin(rotation) * radius;
                double x2 = Math.cos(rotation + Math.PI) * radius;
                double y2 = Math.sin(rotation + Math.PI) * radius;
                ParticleUtils.spawn(Particle.HAPPY_VILLAGER, center.clone().add(x1, y1, 0), 1, 0);
                ParticleUtils.spawn(Particle.HAPPY_VILLAGER, center.clone().add(x2, y2, 0), 1, 0);
                if (spectral) {
                    ParticleUtils.spawnDust(center, Color.WHITE, 1.0f, 1, 0.05);
                    ParticleUtils.spawnDust(center, Color.fromRGB(255, 230, 70), 1.0f, 1, 0.08);
                }
                rotation += 0.55;
            }
        }, 0L, 1L);
    }

    @Override
    public void cleanup() {
        cashBlasterSupercharged.keySet().forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) player.setCooldown(Keys.CASH_BLASTER_COOLDOWN_GROUP, 0);
        });
        cashBlasterSupercharged.clear();
        profitVortexOwners.clear();
        caughtInProfitVortex.clear();
        spectralVortexMarkedPlayers.clear();
    }
}
