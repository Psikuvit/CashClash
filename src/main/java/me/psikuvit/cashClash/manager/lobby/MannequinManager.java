package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.items.PDCDetection;
import me.psikuvit.cashClash.util.items.PDCSetter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Manages persistent mannequin NPCs that are saved/loaded with the server.
 * Mannequins are stored in mannequins.yml and respawned on server start.
 */
public class MannequinManager implements Shutdownable {

    private final CashClashPlugin plugin;
    private final File dataFile;
    private final List<Villager> spawnedMannequins = new ArrayList<>();
    private YamlConfiguration data;
    private final ConfigManager configManager;

    public MannequinManager(CashClashPlugin plugin) {
        this.plugin = plugin;
        this.configManager = plugin.getConfigManager();
        this.dataFile = new File(plugin.getDataFolder(), "mannequins.yml");
        loadData();
    }

    /**
     * Load mannequin data from file.
     */
    private void loadData() {
        if (!dataFile.exists()) {
            data = new YamlConfiguration();
            saveData();
        } else {
            data = YamlConfiguration.loadConfiguration(dataFile);
        }
    }

    /**
     * Save mannequin data to file.
     */
    public void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save mannequins.yml", e);
        }
    }

    /**
     * Spawn all saved mannequins. Called on server start.
     */
    public void spawnAll() {
        removeAllSpawned();

        ConfigurationSection mannequins = data.getConfigurationSection("mannequins");
        if (mannequins == null) {
            plugin.getLogger().info("[MannequinManager] No mannequins to spawn");
            return;
        }

        int count = 0;
        for (String id : mannequins.getKeys(false)) {
            if (count >= configManager.getMaxLobbyNpcs()) break;
            ConfigurationSection section = mannequins.getConfigurationSection(id);
            if (section == null) continue;

            String type = section.getString("type", "arena");
            Location loc = LocationUtils.deserializeLocation(section.getConfigurationSection("loc"));
            if (loc == null) continue;

            if ("arena".equals(type)) {
                spawnArenaMannequin(loc, id);
                count++;
            } else if ("coming-soon".equals(type)) {
                spawnComingSoonMannequin(loc, id);
                count++;
            }
        }

        plugin.getLogger().info("[MannequinManager] Spawned " + count + " mannequin(s)");
    }

    /**
     * Remove all spawned mannequins from the world.
     */
    public void removeAllSpawned() {
        for (Villager mannequin : spawnedMannequins) {
            if (mannequin == null) continue;
            mannequin.getLocation().getChunk().removePluginChunkTicket(plugin);
            if (!mannequin.isDead()) mannequin.remove();
        }
        spawnedMannequins.clear();

        // Also remove any orphaned mannequins with our key
        for (World world : Bukkit.getWorlds()) {
            for (Villager mannequin : world.getEntitiesByClass(Villager.class)) {
                if (PDCDetection.isArenaNPC(mannequin) || PDCDetection.isComingSoonNPC(mannequin)) {
                    mannequin.remove();
                }
            }
        }
    }

    /**
     * Shutdown - remove all mannequins (they will be respawned on next start).
     */
    public void shutdown() {
        removeAllSpawned();
        plugin.getLogger().info("[MannequinManager] Removed all mannequins for shutdown");
    }

    /**
     * Reload mannequins - remove and respawn all.
     */
    public void reload() {
        loadData();
        spawnAll();
        plugin.getLogger().info("[MannequinManager] Reloaded mannequins");
    }

    /**
     * Create and save a new arena mannequin at the given location.
     */
    public void createArenaMannequin(Location loc, Player creator) {
        if (atLimit(creator)) return;
        String id = UUID.randomUUID().toString().substring(0, 8);

        // Save to config
        String path = "mannequins." + id;
        data.set(path + ".type", "arena");
        LocationUtils.serializeLocation(data, path + ".loc", loc);
        data.set(path + ".created-by", creator.getName());
        data.set(path + ".created-at", System.currentTimeMillis());
        saveData();

        // Spawn the mannequin
        spawnArenaMannequin(loc, id);

        Messages.send(creator, "lobby.npc-spawned");
        Messages.send(creator, "lobby.npc-spawned-id",
                "id", id);
    }

    /**
     * Whether the hub already has {@code npc.max-lobby-npcs} NPCs - telling the creator so.
     */
    private boolean atLimit(Player creator) {
        int max = configManager.getMaxLobbyNpcs();
        if (getCount() < max) return false;
        Messages.send(creator, "lobby.npc-limit-reached", "max", String.valueOf(max));
        return true;
    }

    /**
     * Spawn an arena mannequin at the given location. Not saved with its chunk: the NPCs are
     * respawned from mannequins.yml, and a saved copy in a chunk that wasn't loaded during a
     * reload would come back next to the new one.
     */
    private void spawnArenaMannequin(Location loc, String id) {
        String skinUrl = configManager.getArenaNPCSkinURL();
        loc.setYaw(90);
        loc.setPitch(0);

        loc.getWorld().spawn(loc, Villager.class, mannequin -> {
            // Remove display name (no "arenanpc" above them)
            mannequin.setCustomNameVisible(false);
            mannequin.setAI(false);
            mannequin.setSilent(true);
            mannequin.setPersistent(false);
            PDCSetter.of(mannequin).set(Keys.ARENA_NPC_KEY, PersistentDataType.BYTE, (byte) 1).apply();
            spawnedMannequins.add(mannequin);
        });
        keepLoaded(loc, id);
    }

    /**
     * An NPC isn't saved with its chunk, so the chunk unloading - everyone off in a game - would
     * delete it for good. A plugin ticket keeps it loaded.
     */
    private void keepLoaded(Location loc, String id) {
        loc.getChunk().addPluginChunkTicket(plugin);
        Messages.debug(Messages.DebugCategory.LOBBY, "Hub NPC " + id + " spawned, its chunk kept loaded");
    }

    /**
     * Create and save a new "Coming Soon" mannequin at the given location.
     */
    public void createComingSoonMannequin(Location loc, Player creator) {
        if (atLimit(creator)) return;
        String id = UUID.randomUUID().toString().substring(0, 8);

        String path = "mannequins." + id;
        data.set(path + ".type", "coming-soon");
        LocationUtils.serializeLocation(data, path + ".loc", loc);
        data.set(path + ".created-by", creator.getName());
        data.set(path + ".created-at", System.currentTimeMillis());
        saveData();

        spawnComingSoonMannequin(loc, id);

        Messages.send(creator, "lobby.coming-soon-npc-spawned");
        Messages.send(creator, "lobby.coming-soon-npc-spawned-id", "id", id);
    }

    /**
     * Spawn a "Coming Soon" mannequin at the given location.
     */
    private void spawnComingSoonMannequin(Location loc, String id) {
        loc.setYaw(90);
        loc.setPitch(0);

        loc.getWorld().spawn(loc, Villager.class, mannequin -> {
            mannequin.setCustomNameVisible(false);
            mannequin.setAI(false);
            mannequin.setSilent(true);
            mannequin.setPersistent(false);
            PDCSetter.of(mannequin).set(Keys.COMING_SOON_NPC_KEY, PersistentDataType.BYTE, (byte) 1).apply();
            spawnedMannequins.add(mannequin);
        });
        keepLoaded(loc, id);
    }

    /**
     * Remove mannequins within a radius and delete from config.
     * @return Number of mannequins removed
     */
    public int removeNearby(Location center, double radius) {
        int removed = 0;

        ConfigurationSection mannequins = data.getConfigurationSection("mannequins");
        if (mannequins == null) return 0;

        List<String> toRemove = new ArrayList<>();

        for (String id : mannequins.getKeys(false)) {
            ConfigurationSection section = mannequins.getConfigurationSection(id);
            if (section == null) continue;

            String worldName = section.getString("world");
            if (!center.getWorld().getName().equals(worldName)) continue;

            double x = section.getDouble("x");
            double y = section.getDouble("y");
            double z = section.getDouble("z");

            Location mannequinLoc = new Location(center.getWorld(), x, y, z);
            if (mannequinLoc.distance(center) <= radius) {
                toRemove.add(id);
            }
        }

        for (String id : toRemove) {
            data.set("mannequins." + id, null);
            removed++;
        }

        if (removed > 0) {
            saveData();
            // Respawn to reflect changes
            spawnAll();
        }

        return removed;
    }

    /**
     * Get count of saved mannequins.
     */
    public int getCount() {
        ConfigurationSection mannequins = data.getConfigurationSection("mannequins");
        return mannequins == null ? 0 : mannequins.getKeys(false).size();
    }
}

