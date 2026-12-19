package me.psikuvit.cashClash.manager.items.custom;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Totem of Haunting: a one-time death save. On a would-be-lethal hit the totem is
 * consumed, the holder is healed to the configured revival health and gains a few
 * seconds of invincibility, while an expanding 3-arm smoke spiral debuffs nearby
 * enemies with Slowness I + Weakness I.
 */
public class TotemOfHauntingHandler extends CustomItemHandler {

    // Totem of Haunting - active death-save invincibility window
    private final Set<UUID> totemInvincible;

    public TotemOfHauntingHandler(CustomItemManager manager) {
        super(manager);
        this.totemInvincible = new HashSet<>();
    }

    public boolean isTotemInvincible(UUID uuid) {
        return totemInvincible.contains(uuid);
    }

    /**
     * Called from DamageListener when a would-be-lethal hit from another player is detected
     * on a player holding the Totem of Haunting (main or off hand).
     */
    public void triggerTotemOfHaunting(Player player, ItemStack totemItem) {
        UUID uuid = player.getUniqueId();

        consumeTotem(player, totemItem);
        CashClashPlayer.setHealth(player, cfg.getTotemRevivalHealth());

        totemInvincible.add(uuid);
        int invincibilitySeconds = cfg.getTotemInvincibilitySeconds();
        Messages.debug(player, DebugCategory.ITEMS, "Totem of Haunting saved them - back at " + cfg.getTotemRevivalHealth()
                + " health, invincible for " + invincibilitySeconds + "s");
        SchedulerUtils.runTaskLater(() -> totemInvincible.remove(uuid), invincibilitySeconds * 20L);

        Messages.send(player, "customitem.totem-haunting-triggered");
        SoundUtils.playAt(player.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 0.6f);
        SoundUtils.playAt(player.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.4f, 0.5f);

        spawnHauntingSpiral(player);
    }

    /**
     * Removes one Totem of Haunting from whichever hand held it (main or off hand).
     */
    private void consumeTotem(Player player, ItemStack totemItem) {
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main.equals(totemItem)) {
            consumeItem(player, main);
            return;
        }
        ItemStack off = player.getInventory().getItemInOffHand();
        if (off.getAmount() > 1) {
            off.setAmount(off.getAmount() - 1);
        } else {
            player.getInventory().setItemInOffHand(null);
        }
    }

    /**
     * Expanding black smoke spiral - applies Slowness I + Weakness I to enemy players the first
     * moment the expanding smoke reaches them, rather than as an instant flat-radius check.
     */
    private void spawnHauntingSpiral(Player player) {
        Location origin = player.getLocation();
        double maxRadius = cfg.getTotemDebuffRadius();
        int debuffDurationTicks = cfg.getTotemDebuffDurationSeconds() * 20;
        int totalTicks = 20; // ~1s spiral formation
        int arms = 3;
        Set<UUID> alreadyDebuffed = new HashSet<>();

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        Team playerTeam = session != null ? session.getPlayerTeam(player) : null;

        SchedulerUtils.runTaskTimer(new BukkitRunnable() {

            private int tick;

            @Override
            public void run() {
                tick++;
                double currentRadius = maxRadius * tick / totalTicks;
                // Same 3-arm spiral formula, just spawned twice per arm per tick for a denser trail.
                for (int arm = 0; arm < arms; arm++) {
                    ParticleUtils.smokeSpiralFrame(origin, currentRadius, arm, arms);
                    ParticleUtils.smokeSpiralFrame(origin, currentRadius, arm, arms);
                }

                World world = origin.getWorld();
                if (world != null) {
                    for (Entity entity : world.getNearbyEntities(origin, maxRadius, maxRadius, maxRadius)) {
                        if (!(entity instanceof LivingEntity target) || target.equals(player)) continue;
                        if (!canHit(session != null, target)) continue;
                        if (alreadyDebuffed.contains(target.getUniqueId())) continue;
                        if (playerTeam != null && session.getPlayerTeam((Player) target) == playerTeam) continue;
                        if (target.getLocation().distance(origin) > currentRadius + 1.0) continue;

                        alreadyDebuffed.add(target.getUniqueId());
                        applyStackedEffect(target, PotionEffectType.SLOWNESS, debuffDurationTicks);
                        applyStackedEffect(target, PotionEffectType.WEAKNESS, debuffDurationTicks);
                        if (target instanceof Player witness) {
                            Messages.send(witness, "customitem.totem-haunting-witness", "player_name", player.getName());
                        }
                    }
                }

                if (tick >= totalTicks) {
                    cancel();
                }
            }
        }, 0L, 1L);
    }

    /**
     * Applies Slowness/Weakness, bumping the amplifier one level above whatever the target
     * already has instead of overwriting it - so a second/third totem pop in range stacks.
     */
    private void applyStackedEffect(LivingEntity target, PotionEffectType type, int durationTicks) {
        PotionEffect existing = target instanceof Player player ? CashClashPlayer.getEffect(player, type) : target.getPotionEffect(type);
        int amplifier = existing != null ? existing.getAmplifier() + 1 : 0;
        applyEffect(target, type, durationTicks, amplifier, false, true);
    }

    @Override
    public void cleanup() {
        totemInvincible.clear();
    }
}
