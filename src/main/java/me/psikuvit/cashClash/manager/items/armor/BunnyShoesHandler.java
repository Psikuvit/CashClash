package me.psikuvit.cashClash.manager.items.armor;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.HudSegment;
import me.psikuvit.cashClash.manager.items.mythic.WardenGlovesHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bunny Shoes - sneak toggle burst of Speed.
 */
public class BunnyShoesHandler extends ArmorSetHandler {

    private final Map<UUID, Boolean> bunnyToggleReady;
    private final Map<UUID, BukkitTask> bindingTasks;
    private final Map<UUID, BukkitTask> speedActive = new ConcurrentHashMap<>();

    public BunnyShoesHandler(CustomArmorManager manager) {
        super(manager);
        this.bunnyToggleReady = new ConcurrentHashMap<>();
        this.bindingTasks = new ConcurrentHashMap<>();
    }

    public boolean hasBunnyShoes(Player player) {
        for (CustomArmorItem ca : getEquippedCustomArmor(player)) {
            if (ca == CustomArmorItem.BUNNY_SHOES) return true;
        }
        return false;
    }

    @Override
    public List<HudSegment> hudSegments(Player player) {
        if (!hasBunnyShoes(player)) return List.of();
        List<HudSegment> segments = new ArrayList<>();
        addCooldownSegment(segments, player.getUniqueId(), CooldownManager.Keys.BUNNY_SHOES, "bunny-shoes");
        return segments;
    }

    public void onPlayerToggleSneak(Player p, boolean sneaking) {
        if (!hasBunnyShoes(p)) return;
        if (!p.isOnline()) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;
        if (p.isDead()) return;
        if (p.getHealth() <= 0) return;
        UUID id = p.getUniqueId();

        if (sneaking) {
            bunnyToggleReady.put(id, true);
        } else {
            Boolean ready = bunnyToggleReady.get(id);
            if (ready != null && ready) {
                bunnyToggleReady.put(id, false);
                tryActivateBunnyShoes(p);
            }
        }
    }

    private void tryActivateBunnyShoes(Player p) {
        if (!p.isOnline()) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;
        if (p.isDead()) return;
        if (p.getHealth() <= 0) return;
        UUID id = p.getUniqueId();

        // Blocked while a mythic shift ability is active
        if (manager.isMythicShiftLocked(id)) return;

        // Blocked for the whole duration of an active Alchemist Wand Taunt (the wielder is
        // tanking for their team, not evading) - separate from the 0.5s debounce lock above,
        // which only covers the moment the shift ability itself activates.
        if (CashClashPlugin.getInstance().getMythicItemManager().getHandler(AlchemistWandHandler.class).isTaunting(id)) return;

        // Blocked for the whole duration of an active Warden Gloves Rising Fury - same shape
        // as the Alchemist Wand Taunt check above.
        if (CashClashPlugin.getInstance().getMythicItemManager().getHandler(WardenGlovesHandler.class).isRisingFuryActive(id)) return;

        if (isInShoppingPhase(p)) {
            sendShoppingPhaseRestriction(p, "gamestate.cannot-use-custom-armor-shopping");
            return;
        }

        // Check if player is silenced (carrying enemy flag in CTF)
        if (isSilenced(p)) {
            Messages.send(p, "listener.cannot-use-items-while-silenced");
            return;
        }

        if (cooldownManager.isOnCooldown(id, CooldownManager.Keys.BUNNY_SHOES) || speedActive.containsKey(id)) {
            return;
        }

        int duration = cfg.getBunnyShoesDuration();
        Messages.debug(p, DebugCategory.ARMOR, "Bunny Shoes used - " + duration + "s of Speed");
        CashClashPlayer.applyEffect(p, PotionEffectType.SPEED, duration * 20, 1);
        bindShoesUntilCooldownEnds(p, duration);
        speedActive.put(id, SchedulerUtils.runTaskLater(() -> startCooldownAfterSpeed(p), duration * 20L));

        Messages.send(p, "armor.bunny-shoes-activated", "duration", String.valueOf(duration));
        ParticleUtils.bunnyDiamond(p.getLocation().clone().add(0, 0.08, 0));
        SoundUtils.play(p, Sound.ENTITY_BREEZE_IDLE_AIR, 1.0f, 1.0f);
    }

    /**
     * The cooldown only starts once the Speed has worn off - unless the buy phase came first,
     * which resets cooldowns anyway.
     */
    private void startCooldownAfterSpeed(Player p) {
        UUID id = p.getUniqueId();
        speedActive.remove(id);
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(p);
        if (session != null && session.getState() != GameState.COMBAT) return;
        cooldownManager.setCooldownSeconds(id, CooldownManager.Keys.BUNNY_SHOES, cfg.getBunnyShoesCooldown());
        Messages.debug(p, DebugCategory.ARMOR,"Bunny Shoes speed ended - " + cfg.getBunnyShoesCooldown() + "s cooldown started");
    }

    /**
     * Curses the worn shoes with Binding for the Speed and the cooldown after it, so they can't be
     * swapped off to dodge it.
     */
    private void bindShoesUntilCooldownEnds(Player p, int speedSeconds) {
        setBinding(p.getInventory().getBoots(), true);

        UUID id = p.getUniqueId();
        BukkitTask previous = bindingTasks.remove(id);
        if (previous != null) previous.cancel();
        bindingTasks.put(id, SchedulerUtils.runTaskLater(() -> {
            bindingTasks.remove(id);
            unbindShoes(p);
        }, (speedSeconds + cfg.getBunnyShoesCooldown()) * 20L));
    }

    private void unbindShoes(Player p) {
        for (ItemStack item : p.getInventory().getContents()) {
            setBinding(item, false);
        }
    }

    private static void setBinding(ItemStack item, boolean bound) {
        if (item == null || PDCDetection.getCustomArmor(item) != CustomArmorItem.BUNNY_SHOES) return;
        if (item.containsEnchantment(Enchantment.BINDING_CURSE) == bound) return;

        if (bound) {
            item.addUnsafeEnchantment(Enchantment.BINDING_CURSE, 1);
        } else {
            item.removeEnchantment(Enchantment.BINDING_CURSE);
        }
    }

    /**
     * Expose the bunny shoes toggle-ready state so it can be cleared on death.
     */
    public Map<UUID, Boolean> getBunnyToggleReady() {
        return bunnyToggleReady;
    }

    @Override
    public void cleanup() {
        bunnyToggleReady.clear();
        speedActive.values().forEach(BukkitTask::cancel);
        speedActive.clear();
        bindingTasks.forEach((id, task) -> {
            task.cancel();
            Player player = Bukkit.getPlayer(id);
            if (player != null) unbindShoes(player);
        });
        bindingTasks.clear();
    }

    @Override
    public void resetRoundTracking() {
        // Bunny toggle state is cleared on death, not at round start
    }
}
