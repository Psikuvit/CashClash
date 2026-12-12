package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Hub pressure plates turned into launch pads with /cc launchpressureplate. Each pad keeps the
 * direction its maker faced, so it always throws players the same way (towards the NPCs, say),
 * forward and up. Saved to launch-pads.yml.
 */
public class LaunchPadManager implements Listener {

    private final ConfigManager configManager;
    private final GameManager gameManager;
    private final File file;
    private final Map<String, Float> pads = new HashMap<>();
    private final Map<UUID, Long> lastLaunch = new HashMap<>();

    public LaunchPadManager(ConfigManager configManager, GameManager gameManager) {
        this.configManager = configManager;
        this.gameManager = gameManager;
        this.file = new File(CashClashPlugin.getInstance().getDataFolder(), "launch-pads.yml");
        load();
    }

    public static boolean isPressurePlate(Block block) {
        return block != null && Tag.PRESSURE_PLATES.isTagged(block.getType());
    }

    /**
     * Turns the plate into a pad launching along {@code yaw}, or back into a plain plate if it
     * already is one. Returns whether it's a pad now.
     */
    public boolean toggle(Block plate, float yaw) {
        String key = key(plate.getLocation());
        boolean added = pads.remove(key) == null;
        if (added) pads.put(key, yaw);
        save();
        return added;
    }

    @EventHandler
    public void onStepOnPad(PlayerInteractEvent event) {
        if (event.getAction() != Action.PHYSICAL || !isPressurePlate(event.getClickedBlock())) return;
        Float yaw = pads.get(key(event.getClickedBlock().getLocation()));
        Player player = event.getPlayer();
        if (yaw == null || gameManager.getPlayerSession(player) != null) return;

        long now = System.currentTimeMillis();
        Long last = lastLaunch.get(player.getUniqueId());
        if (last != null && now - last < configManager.getLaunchPadCooldownTicks() * 50L) return;
        lastLaunch.put(player.getUniqueId(), now);

        double radians = Math.toRadians(yaw);
        Vector forward = new Vector(-Math.sin(radians), 0, Math.cos(radians)).multiply(configManager.getLaunchPadForwardStrength());
        player.setVelocity(forward.setY(configManager.getLaunchPadUpStrength()));
        SoundUtils.play(player, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0f, 1.0f);
    }

    private static String key(Location loc) {
        return loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }

    private void load() {
        if (!file.exists()) return;
        ConfigurationSection section = YamlConfiguration.loadConfiguration(file).getConfigurationSection("pads");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            pads.put(key.replace(';', ','), (float) section.getDouble(key));
        }
    }

    private void save() {
        YamlConfiguration data = new YamlConfiguration();
        pads.forEach((key, yaw) -> data.set("pads." + key.replace(',', ';'), (double) yaw));
        try {
            data.save(file);
        } catch (IOException e) {
            CashClashPlugin.getInstance().getLogger().severe("Failed to save launch-pads.yml: " + e.getMessage());
        }
    }
}
