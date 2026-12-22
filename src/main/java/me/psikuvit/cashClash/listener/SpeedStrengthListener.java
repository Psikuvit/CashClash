package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Scales Speed I by {@code speed-one-strength}: vanilla's +20% movement speed becomes +20% times
 * the strength. The effect keeps its own attribute modifier; a second one on top, redone
 * whenever a player's Speed changes, multiplies the total up or down to match. Speed II and up
 * are left alone.
 * <p>
 * Also gives players in a game world their map's {@code base-speed}. Going by the world they're
 * in covers every way into and out of a game.
 */
public class SpeedStrengthListener implements Listener {

    private static final double VANILLA_SPEED_PER_LEVEL = 0.2;

    private final ConfigManager configManager;
    private final GameManager gameManager;

    public SpeedStrengthListener(ConfigManager configManager, GameManager gameManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpeedChanged(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!PotionEffectType.SPEED.equals(event.getModifiedType())) return;
        SchedulerUtils.runTask(() -> update(player));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        update(event.getPlayer());
        updateBaseSpeed(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        updateBaseSpeed(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerPostRespawnEvent event) {
        updateBaseSpeed(event.getPlayer());
    }

    private void updateBaseSpeed(Player player) {
        AttributeInstance speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(Keys.MAP_BASE_SPEED);

        TemplateWorld template = gameManager.getActiveSessions().stream()
                .filter(session -> player.getWorld().equals(session.getGameWorld()))
                .map(GameSession::getArenaTemplate).findFirst().orElse(null);
        double scale = template == null ? 0 : configManager.getBaseSpeed(template.getId()) - 1;
        if (scale == 0) return;
        speed.addTransientModifier(new AttributeModifier(Keys.MAP_BASE_SPEED, scale,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
        Messages.debug(player, DebugCategory.EFFECTS, "Base speed x" + (scale + 1) + " on template " + template.getId());
    }

    private void update(Player player) {
        if (!player.isOnline()) return;
        AttributeInstance speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(Keys.SPEED_ONE_STRENGTH);

        PotionEffect effect = player.getPotionEffect(PotionEffectType.SPEED);
        if (effect == null || effect.getAmplifier() != 0) return;

        double scale = (1 + VANILLA_SPEED_PER_LEVEL * configManager.getSpeedOneStrength()) / (1 + VANILLA_SPEED_PER_LEVEL) - 1;
        if (scale == 0) return;
        speed.addModifier(new AttributeModifier(Keys.SPEED_ONE_STRENGTH, scale,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
    }
}
