package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.command.CommandValidation;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.items.PDCDetection;
import me.psikuvit.cashClash.util.items.PDCSetter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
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

    private static final String SPECTATE_TYPE = "spectate";
    private static final String DUELS_TYPE = "duels";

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
            ConfigurationSection section = mannequins.getConfigurationSection(id);
            if (section == null) continue;

            String type = section.getString("type", "arena");
            Location loc = LocationUtils.deserializeLocation(section.getConfigurationSection("loc"));
            if (loc == null) continue;

            if (SPECTATE_TYPE.equals(type) || DUELS_TYPE.equals(type)) {
                spawnMannequin(loc, id, SPECTATE_TYPE.equals(type) ? Keys.SPECTATE_NPC_KEY : Keys.DUELS_NPC_KEY);
            } else if (count >= configManager.getMaxLobbyNpcs()) {
                continue;
            } else if ("arena".equals(type)) {
                spawnMannequin(loc, id, Keys.ARENA_NPC_KEY);
                count++;
            } else if ("coming-soon".equals(type)) {
                spawnMannequin(loc, id, Keys.COMING_SOON_NPC_KEY);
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
                if (PDCDetection.isHubNPC(mannequin)) {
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
        String id = save("arena", loc, creator);
        spawnMannequin(loc, id, Keys.ARENA_NPC_KEY);

        Messages.send(creator, "lobby.npc-spawned");
        Messages.send(creator, "lobby.npc-spawned-id",
                "id", id);
    }

    /**
     * Create and save the villager that opens the list of games to watch. It doesn't count toward
     * {@code npc.max-lobby-npcs}.
     *
     * @param look the villager's biome look, or null for the biome's own
     */
    public void createSpectateMannequin(Location loc, Villager.Type look, Player creator) {
        String id = createLookingMannequin(SPECTATE_TYPE, Keys.SPECTATE_NPC_KEY, loc, look, creator);
        Messages.send(creator, "spectate.npc-spawned", "id", id);
    }

    /**
     * Create and save the villager that opens the duels menu, like the spectate one.
     */
    public void createDuelsMannequin(Location loc, Villager.Type look, Player creator) {
        String id = createLookingMannequin(DUELS_TYPE, Keys.DUELS_NPC_KEY, loc, look, creator);
        Messages.send(creator, "duels.npc-spawned", "id", id);
    }

    private String createLookingMannequin(String type, NamespacedKey key, Location loc, Villager.Type look, Player creator) {
        String id = save(type, loc, creator);
        if (look != null) {
            data.set("mannequins." + id + ".villager-type", look.getKey().getKey());
            saveData();
        }
        spawnMannequin(loc, id, key);
        return id;
    }

    private String save(String type, Location loc, Player creator) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        String path = "mannequins." + id;
        data.set(path + ".type", type);
        LocationUtils.serializeLocation(data, path + ".loc", loc);
        data.set(path + ".created-by", creator.getName());
        data.set(path + ".created-at", System.currentTimeMillis());
        saveData();
        return id;
    }

    /**
     * Whether the hub already has {@code npc.max-lobby-npcs} NPCs - telling the creator so.
     */
    private boolean atLimit(Player creator) {
        int max = configManager.getMaxLobbyNpcs();
        ConfigurationSection mannequins = data.getConfigurationSection("mannequins");
        if (mannequins == null || mannequins.getKeys(false).stream()
                .filter(id -> !List.of(SPECTATE_TYPE, DUELS_TYPE).contains(mannequins.getString(id + ".type", "arena"))).count() < max) return false;
        Messages.send(creator, "lobby.npc-limit-reached", "max", String.valueOf(max));
        return true;
    }

    /**
     * Spawn a hub NPC at the given location, {@code key} telling what it opens. Not saved with its
     * chunk: the NPCs are respawned from mannequins.yml, and a saved copy in a chunk that wasn't
     * loaded during a reload would come back next to the new one.
     */
    private void spawnMannequin(Location loc, String id, NamespacedKey key) {
        // the spectate and duels NPCs face the direction they were made with
        if (!key.equals(Keys.SPECTATE_NPC_KEY) && !key.equals(Keys.DUELS_NPC_KEY)) loc.setYaw(90);
        loc.setPitch(0);
        String look = data.getString("mannequins." + id + ".villager-type");
        Villager.Type villagerType = look == null ? null : CommandValidation.parseVillagerType(look);

        loc.getWorld().spawn(loc, Villager.class, mannequin -> {
            // Remove display name (no "arenanpc" above them)
            mannequin.setCustomNameVisible(false);
            mannequin.setAI(false);
            mannequin.setSilent(true);
            mannequin.setPersistent(false);
            if (villagerType != null) mannequin.setVillagerType(villagerType);
            PDCSetter.of(mannequin).set(key, PersistentDataType.BYTE, (byte) 1).apply();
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
        Messages.debug(DebugCategory.LOBBY, "Hub NPC " + id + " spawned, its chunk kept loaded");
    }

    /**
     * Create and save a new "Coming Soon" mannequin at the given location.
     */
    public void createComingSoonMannequin(Location loc, Player creator) {
        if (atLimit(creator)) return;
        String id = save("coming-soon", loc, creator);
        spawnMannequin(loc, id, Keys.COMING_SOON_NPC_KEY);

        Messages.send(creator, "lobby.coming-soon-npc-spawned");
        Messages.send(creator, "lobby.coming-soon-npc-spawned-id", "id", id);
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
            Location mannequinLoc = LocationUtils.deserializeLocation(mannequins.getConfigurationSection(id + ".loc"));
            if (mannequinLoc == null || !center.getWorld().equals(mannequinLoc.getWorld())) continue;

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

