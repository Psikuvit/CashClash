package me.psikuvit.cashClash.arena;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BlockVector;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Manages exactly 5 fixed arenas that players can browse and join, and template worlds used by arenas
 */
public class ArenaManager {

    private final Map<Integer, Arena> arenas; // Arena number (1-5) -> Arena
    private final Map<Integer, Integer> arenaPlayerCounts; // Track player count per arena

    // Template registry id -> TemplateWorld
    private final Map<String, TemplateWorld> templates;
    private final GameManager gameManager;
    private final ConfigManager configManager;

    // Fixed the number of arenas
    private static final int MAX_ARENAS = 5;

    // Server-wide lobby spawn (optional)
    private Location serverLobbySpawn;
    // Shared waiting room for queued players (optional)
    private Location waitingLobbySpawn;

    public ArenaManager(ConfigManager configManager, GameManager gameManager) {
        this.gameManager = gameManager;
        this.configManager = configManager;
        this.arenas = new LinkedHashMap<>();
        this.arenaPlayerCounts = new HashMap<>();
        this.templates = new HashMap<>();

        // Load any saved template and arena configurations
        loadTemplates();
        loadArenas();
        loadServerLobby();
        loadWaitingLobby();
    }

    /**
     * Initialize arena objects (no templates assigned yet). Admin must configure template worlds.
     */
    public void initializeArenas() {
        // Ensure we have exactly MAX_ARENAS entries without overwriting ones loaded from disk
        for (int i = 1; i <= MAX_ARENAS; i++) {
            String arenaName = "Arena" + i;
            if (!arenas.containsKey(i)) {
                // create default empty arena placeholder only if missing
                try {
                    Arena arena = new Arena(arenaName, null);
                    arenas.put(i, arena);
                    Messages.debug("ARENA", "Created placeholder " + arenaName);
                } catch (Exception e) {
                    Messages.debug("ARENA", "Failed to create placeholder " + arenaName + ": " + e.getMessage());
                }
            } else {
                Messages.debug("ARENA", "Arena slot " + i + " already loaded: " + arenas.get(i).getName());
            }

            arenaPlayerCounts.putIfAbsent(i, 0);
        }

        Messages.debug("ARENA", "Arenas ensured (loaded or created placeholders). Configure templates and assign them via admin commands if needed.");
    }

    /**
     * Load templates from individual YAML files in templates folder
     */
    private void loadTemplates() {
        File templatesDir = new File(CashClashPlugin.getInstance().getDataFolder(), "templates");
        if (!templatesDir.exists()) {
            if (!templatesDir.mkdirs()) {
                Messages.debug("ARENA", "Could not create templates directory: " + templatesDir.getAbsolutePath());
            }
            return;
        }

        File[] templateFiles = templatesDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (templateFiles == null || templateFiles.length == 0) {
            Messages.debug("ARENA", "No template files found in templates folder");
            return;
        }

        for (File file : templateFiles) {
            String id = file.getName().replace(".yml", "");
            FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);

            String worldName = cfg.getString("world");
            if (worldName == null) {
                Messages.debug("ARENA", "Template " + id + " has no world configured, skipping");
                continue;
            }

            World w = Bukkit.getWorld(worldName);
            if (w == null) {
                File worldFolder = new File(Bukkit.getWorldContainer(), worldName);
                if (worldFolder.exists() && worldFolder.isDirectory()) {
                    try {
                        w = Bukkit.createWorld(new WorldCreator(worldName));
                    } catch (Exception ex) {
                        Messages.debug("ARENA", "Failed to load world for template " + id + ": " + ex.getMessage());
                    }
                }
            }

            if (w == null) {
                Messages.debug("ARENA", "Could not load world '" + worldName + "' for template " + id);
                continue;
            }

            TemplateWorld tpl = new TemplateWorld(id, w);

            // Load lobby spawn
            if (cfg.contains("lobby")) {
                tpl.setSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection("lobby")));
            }

            // Load spectator spawn
            if (cfg.contains("spectator")) {
                tpl.setSpectatorSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection("spectator")));
            }

            // Load team spawns (up to 4 per team)
            for (int i = 0; i < 4; i++) {
                if (cfg.contains("team1." + i)) {
                    tpl.setTeamRedSpawn(i, LocationUtils.deserializeLocation(cfg.getConfigurationSection("team1." + i)));
                }
                if (cfg.contains("team2." + i)) {
                    tpl.setTeamBlueSpawn(i, LocationUtils.deserializeLocation(cfg.getConfigurationSection("team2." + i)));
                }
            }

            // Load shop spawns
            if (cfg.contains("shop.team1")) {
                tpl.setTeamRedShopSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection("shop.team1")));
            }
            if (cfg.contains("shop.team2")) {
                tpl.setTeamBlueShopSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection("shop.team2")));
            }

            // Load villager spawn points
            if (cfg.contains("villagers")) {
                var villagersSection = cfg.getConfigurationSection("villagers");
                if (villagersSection != null) {
                    for (String key : villagersSection.getKeys(false)) {
                        Location loc = LocationUtils.deserializeLocation(villagersSection.getConfigurationSection(key));
                        if (loc != null) {
                            tpl.addVillagerSpawnPoint(loc);
                        }
                    }
                }
            }

            // Load CTF flag locations
            if (cfg.contains("ctf.red_flag")) {
                tpl.setRedFlagLoc(LocationUtils.deserializeLocation(cfg.getConfigurationSection("ctf.red_flag")));
            }
            if (cfg.contains("ctf.blue_flag")) {
                tpl.setBlueFlagLoc(LocationUtils.deserializeLocation(cfg.getConfigurationSection("ctf.blue_flag")));
            }

            for (int corner = 1; corner <= 2; corner++) {
                String cornerPath = "final_stand_border.corner" + corner;
                if (cfg.contains(cornerPath)) {
                    tpl.setBorderCorner(corner, LocationUtils.deserializeLocation(cfg.getConfigurationSection(cornerPath)));
                }
            }

            for (TeamColor team : TeamColor.values()) {
                String miniShopPath = "minishop.team" + team.getTeamNumber();
                if (cfg.contains(miniShopPath)) {
                    tpl.setMiniShopVillager(team, LocationUtils.deserializeLocation(cfg.getConfigurationSection(miniShopPath)));
                }
                String finalStandFlagPath = "ctf.final_stand_flag.team" + team.getTeamNumber();
                if (cfg.contains(finalStandFlagPath)) {
                    tpl.setFinalStandFlag(team, LocationUtils.deserializeLocation(cfg.getConfigurationSection(finalStandFlagPath)));
                }

                for (int line = 1; line <= 2; line++) {
                    String linePath = "spawn-lines.team" + team.getTeamNumber() + ".line" + line;
                    tpl.setSpawnLine(team, line, new SpawnLine(
                            LocationUtils.deserializeLocation(cfg.getConfigurationSection(linePath + ".start")),
                            LocationUtils.deserializeLocation(cfg.getConfigurationSection(linePath + ".end"))));
                }

                String path = "spawn-rooms.team" + team.getTeamNumber();
                tpl.setSpawnRoom(team, BlockRegion.deserialize(cfg.getString(path + ".room")));
                for (String door : cfg.getStringList(path + ".doors")) {
                    BlockRegion region = BlockRegion.deserialize(door);
                    if (region != null) tpl.addSpawnRoomDoor(team, region);
                }
            }

            loadPayload(cfg, tpl);

            templates.put(id, tpl);
            Messages.debug("ARENA", "Loaded template: " + id + " -> " + w.getName());
        }
    }

    /**
     * Persist a template to its own YAML file in templates folder
     */
    public void saveTemplate(String id) {
        TemplateWorld tpl = templates.get(id);
        if (tpl == null) return;

        File templatesDir = new File(CashClashPlugin.getInstance().getDataFolder(), "templates");
        if (!templatesDir.exists()) {
            if (!templatesDir.mkdirs()) {
                Messages.debug("ARENA", "Could not create templates directory");
                return;
            }
        }

        File file = new File(templatesDir, id + ".yml");
        FileConfiguration cfg = new YamlConfiguration();

        cfg.set("world", tpl.getWorldName());

        if (tpl.getLobbySpawn() != null) {
            LocationUtils.serializeLocation(cfg, "lobby", tpl.getLobbySpawn());
        }

        if (tpl.getSpectatorSpawn() != null) {
            LocationUtils.serializeLocation(cfg, "spectator", tpl.getSpectatorSpawn());
        }

        for (int i = 0; i < 4; i++) {
            Location t1 = tpl.getTeamRedSpawn(i);
            if (t1 != null) {
                LocationUtils.serializeLocation(cfg, "team1." + i, t1);
            }

            Location t2 = tpl.getTeamBlueSpawn(i);
            if (t2 != null) {
                LocationUtils.serializeLocation(cfg, "team2." + i, t2);
            }
        }

        if (tpl.getTeamRedShopSpawn() != null) {
            LocationUtils.serializeLocation(cfg, "shop.team1", tpl.getTeamRedShopSpawn());
        }

        if (tpl.getTeamBlueShopSpawn() != null) {
            LocationUtils.serializeLocation(cfg, "shop.team2", tpl.getTeamBlueShopSpawn());
        }

        // Save villager spawn points
        int index = 0;
        for (Location villagerLoc : tpl.getVillagersSpawnPoint()) {
            if (villagerLoc != null) {
                LocationUtils.serializeLocation(cfg, "villagers." + index, villagerLoc);
                index++;
            }
        }

        // Save CTF flag locations
        if (tpl.getRedFlagLoc() != null) {
            LocationUtils.serializeLocation(cfg, "ctf.red_flag", tpl.getRedFlagLoc());
        }
        if (tpl.getBlueFlagLoc() != null) {
            LocationUtils.serializeLocation(cfg, "ctf.blue_flag", tpl.getBlueFlagLoc());
        }

        for (int corner = 1; corner <= 2; corner++) {
            Location borderCorner = tpl.getBorderCorner(corner);
            if (borderCorner != null) {
                LocationUtils.serializeLocation(cfg, "final_stand_border.corner" + corner, borderCorner);
            }
        }

        for (TeamColor team : TeamColor.values()) {
            Location miniShop = tpl.getMiniShopVillager(team);
            if (miniShop != null) {
                LocationUtils.serializeLocation(cfg, "minishop.team" + team.getTeamNumber(), miniShop);
            }
            Location finalStandFlag = tpl.getFinalStandFlag(team);
            if (finalStandFlag != null) {
                LocationUtils.serializeLocation(cfg, "ctf.final_stand_flag.team" + team.getTeamNumber(), finalStandFlag);
            }

            for (int line = 1; line <= 2; line++) {
                String linePath = "spawn-lines.team" + team.getTeamNumber() + ".line" + line;
                SpawnLine spawnLine = tpl.getSpawnLine(team, line);
                if (spawnLine.start() != null) LocationUtils.serializeLocation(cfg, linePath + ".start", spawnLine.start());
                if (spawnLine.end() != null) LocationUtils.serializeLocation(cfg, linePath + ".end", spawnLine.end());
            }

            String path = "spawn-rooms.team" + team.getTeamNumber();
            BlockRegion room = tpl.getSpawnRoom(team);
            if (room != null) cfg.set(path + ".room", room.serialize());
            List<BlockRegion> doors = tpl.getSpawnRoomDoors(team);
            if (!doors.isEmpty()) cfg.set(path + ".doors", doors.stream().map(BlockRegion::serialize).toList());
        }

        savePayload(cfg, tpl);

        try {
            cfg.save(file);
            Messages.debug("ARENA", "Saved template: " + id + " to " + file.getName());
        } catch (IOException e) {
            Messages.debug("ARENA", "Failed to save template " + id + ": " + e.getMessage());
        }
    }

    private void loadPayload(FileConfiguration cfg, TemplateWorld tpl) {
        tpl.setPayloadMap(cfg.getBoolean("payload.map", false));
        for (TeamColor team : TeamColor.values()) {
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
                for (int position = 1; position <= TemplateWorld.PAYLOAD_SPAWN_POSITIONS; position++) {
                    Location location = LocationUtils.deserializeLocation(cfg.getConfigurationSection(
                            payloadSpawnPath(team, spawn, position)));
                    if (location != null) tpl.setPayloadSpawn(team, spawn, position, location);
                }
            }
        }
        for (int number = 1; number <= TemplateWorld.PAYLOAD_CHECKPOINTS; number++) {
            String path = "payload.checkpoints." + number;
            if (!cfg.contains(path)) continue;

            PayloadCheckpoint checkpoint = tpl.getPayloadCheckpoint(number);
            checkpoint.setStart(loadPayloadPoint(cfg, path + ".start"));
            ConfigurationSection points = cfg.getConfigurationSection(path + ".points");
            if (points != null) {
                for (String key : points.getKeys(false)) {
                    try {
                        checkpoint.setSubPoint(Integer.parseInt(key), loadPayloadPoint(cfg, path + ".points." + key));
                    } catch (NumberFormatException ignored) {
                        Messages.debug("ARENA", "Template " + tpl.getId() + " has a bad payload sub point number: " + key);
                    }
                }
            }
            checkpoint.setEnd(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".end")));
            checkpoint.setAttackerSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".attackers-spawn")));
            for (String block : cfg.getStringList(path + ".barriers")) {
                String[] parts = block.split(",");
                if (parts.length != 3) continue;
                try {
                    checkpoint.addBarrierBlock(new BlockVector(Integer.parseInt(parts[0].trim()),
                            Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim())));
                } catch (NumberFormatException ignored) {
                    Messages.debug("ARENA", "Template " + tpl.getId() + " has a bad payload barrier block: " + block);
                }
            }
        }
    }

    private PayloadPoint loadPayloadPoint(FileConfiguration cfg, String path) {
        Location location = LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".location"));
        if (location == null) return null;
        return new PayloadPoint(location, PayloadDirection.parse(cfg.getString(path + ".direction")));
    }

    private void savePayload(FileConfiguration cfg, TemplateWorld tpl) {
        if (tpl.isPayloadMap()) cfg.set("payload.map", true);
        for (TeamColor team : TeamColor.values()) {
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
                for (int position = 1; position <= TemplateWorld.PAYLOAD_SPAWN_POSITIONS; position++) {
                    Location location = tpl.getPayloadSpawn(team, spawn, position);
                    if (location != null) LocationUtils.serializeLocation(cfg, payloadSpawnPath(team, spawn, position), location);
                }
            }
        }
        for (int number = 1; number <= TemplateWorld.PAYLOAD_CHECKPOINTS; number++) {
            PayloadCheckpoint checkpoint = tpl.getPayloadCheckpoint(number);
            String path = "payload.checkpoints." + number;
            savePayloadPoint(cfg, path + ".start", checkpoint.getStart());
            checkpoint.getSubPoints().forEach((key, point) -> savePayloadPoint(cfg, path + ".points." + key, point));
            if (checkpoint.getEnd() != null) LocationUtils.serializeLocation(cfg, path + ".end", checkpoint.getEnd());
            if (checkpoint.getAttackerSpawn() != null) {
                LocationUtils.serializeLocation(cfg, path + ".attackers-spawn", checkpoint.getAttackerSpawn());
            }
            if (!checkpoint.getBarrierBlocks().isEmpty()) {
                cfg.set(path + ".barriers", checkpoint.getBarrierBlocks().stream()
                        .map(b -> b.getBlockX() + "," + b.getBlockY() + "," + b.getBlockZ()).toList());
            }
        }
    }

    private static String payloadSpawnPath(TeamColor team, int spawn, int position) {
        return "payload.spawns." + team.name().toLowerCase(Locale.ROOT) + "." + spawn + "." + position;
    }

    private void savePayloadPoint(FileConfiguration cfg, String path, PayloadPoint point) {
        if (point == null || point.location() == null) return;
        LocationUtils.serializeLocation(cfg, path + ".location", point.location());
        if (point.direction() != null) cfg.set(path + ".direction", point.direction().name());
    }

    // Template management
    public boolean registerTemplate(String id, String worldName) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            File worldFolder = new File(Bukkit.getWorldContainer(), worldName);
            if (worldFolder.exists() && worldFolder.isDirectory()) {
                try {
                    w = Bukkit.createWorld(new WorldCreator(worldName));
                } catch (Exception ex) {
                    Messages.debug("ARENA", "Failed to load world for template '" + id + "': " + ex.getMessage());
                    return false;
                }
            } else {
                return false;
            }
        }
        TemplateWorld tpl = new TemplateWorld(id, w);
        templates.put(id, tpl);
        // persist the template mapping
        saveTemplate(id);
        return true;
    }

    public TemplateWorld getTemplate(String id) {
        return templates.get(id);
    }

    public Map<String, TemplateWorld> getAllTemplates() {
        return templates;
    }

    /**
     * Get arena by number (1-5)
     */
    public Arena getArena(int arenaNumber) {
        return arenas.get(arenaNumber);
    }

    /**
     * Get all arenas
     */
    public Map<Integer, Arena> getAllArenas() {
        return new HashMap<>(arenas);
    }

    /**
     * The arena's current state - read live from its GameSession, if one exists. An arena with
     * no active session (nothing has been created for it yet, or its last session already ended)
     * reports WAITING.
     */
    public GameState getArenaState(int arenaNumber) {
        GameSession session = gameManager.getSessionForArena(arenaNumber);
        return session != null ? session.getState() : GameState.WAITING;
    }

    /**
     * Get player count in arena
     */
    public int getArenaPlayerCount(int arenaNumber) {
        return arenaPlayerCounts.getOrDefault(arenaNumber, 0);
    }

    /**
     * Set player count in arena
     */
    public void setArenaPlayerCount(int arenaNumber, int count) {
        arenaPlayerCounts.put(arenaNumber, count);
    }

    /**
     * Increment player count
     */
    public void incrementPlayerCount(int arenaNumber) {
        arenaPlayerCounts.merge(arenaNumber, 1, Integer::sum);
    }

    /**
     * Decrement player count in arena
     */
    public void decrementPlayerCount(int arenaNumber) {
        arenaPlayerCounts.computeIfPresent(arenaNumber, (k, v) -> Math.max(0, v - 1));
    }

    /**
     * Check if an arena is joinable
     */
    public boolean isArenaJoinable(int arenaNumber) {
        GameState state = getArenaState(arenaNumber);
        int playerCount = getArenaPlayerCount(arenaNumber);
        Arena arena = getArena(arenaNumber);

        int maxPlayers = configManager.getMaxPlayers();

        return arena != null
            && arena.isReady()
            && state == GameState.WAITING
            && playerCount < maxPlayers;
    }

    public Arena getArena(String name) {
        return arenas.values().stream()
            .filter(a -> a.getName().equalsIgnoreCase(name))
            .findFirst()
            .orElse(null);
    }

    private FileConfiguration config() {
        return CashClashPlugin.getInstance().getConfig();
    }

    /**
     * Loads' arena data from the plugin config (if present). Ensures we have 1.MAX_ARENAS entries.
     */
    private void loadArenas() {
        // Load per-arena YAML files from plugin-data/arenas/
        File dir = new File(CashClashPlugin.getInstance().getDataFolder(), "arenas");
        if (!dir.exists()) {
            if (!dir.mkdirs()) {
                Messages.debug("ARENA", "Could not create arenas directory: " + dir.getAbsolutePath());
            }
        }

        for (int i = 1; i <= MAX_ARENAS; i++) {
            File f = new File(dir, "arena" + i + ".yml");
            if (f.exists()) {
                FileConfiguration cfg = YamlConfiguration.loadConfiguration(f);
                String name = cfg.getString("name", "Arena" + i);
                String templateId = cfg.getString("template", null);
                Arena arena = new Arena(name, templateId);

                // Note: spawn and shop positions are stored on templates now.
                arenas.put(i, arena);
                arena.setConfiguredFromFile(true);
                Messages.debug("ARENA", "Loaded arena file: " + f.getName() + " -> " + name);
            } else {
                // create default empty arena placeholder
                String arenaName = "Arena" + i;
                Arena arena = new Arena(arenaName, null);
                arenas.put(i, arena);
            }

            arenaPlayerCounts.put(i, 0);
        }
    }

    /**
     * Save a single arena configuration back to the plugin config and persist to disk.
     */
    public void saveArena(int arenaNumber) {
        Arena arena = arenas.get(arenaNumber);
        if (arena == null) return;

        File dir = new File(CashClashPlugin.getInstance().getDataFolder(), "arenas");
        if (!dir.exists()) {
            if (!dir.mkdirs()) {
                Messages.debug("ARENA", "Could not create arenas directory: " + dir.getAbsolutePath());
            }
        }
        File f = new File(dir, "arena" + arenaNumber + ".yml");
        YamlConfiguration cfg = new YamlConfiguration();

        cfg.set("name", arena.getName());
        cfg.set("template", arena.getTemplateId());

        try {
            cfg.save(f);
            Messages.debug("ARENA", "Saved arena file: " + f.getName() + " -> " + arena.getName());
        } catch (IOException e) {
            Messages.debug("ARENA", "Failed to save arena file: " + f.getAbsolutePath() + " - " + e.getMessage());
        }
    }

    /**
     * Get the arena number for a given arena instance (1.MAX_ARENAS)
     */
    public Integer getArenaNumber(Arena arena) {
        return arenas.entrySet().stream()
            .filter(e -> e.getValue().equals(arena))
            .map(Map.Entry::getKey)
            .findFirst().orElse(null);
    }

    // --- Server lobby spawn handling ---
    private void loadServerLobby() {
        FileConfiguration cfg = config();
        if (!cfg.contains("lobby")) return;

        var section = cfg.getConfigurationSection("lobby");
        if (section == null) return;

        Location loc = LocationUtils.deserializeLocation(section);
        if (loc != null && loc.getWorld() != null) {
            this.serverLobbySpawn = loc;
            Messages.debug("ARENA", "Loaded server lobby spawn: " + loc.getWorld().getName());
        }
    }

    public void saveServerLobby() {
        FileConfiguration cfg = config();

        if (serverLobbySpawn != null) LocationUtils.serializeLocation(cfg, "lobby", serverLobbySpawn);
        else cfg.set("lobby", null);

        CashClashPlugin.getInstance().saveConfig();
        Messages.debug("ARENA", "Saved server lobby spawn to config");
    }

    /**
     * @return a clone - callers can freely mutate the result without corrupting the stored spawn.
     */
    public Location getServerLobbySpawn() {
        return LocationUtils.clone(serverLobbySpawn);
    }

    public void setServerLobbySpawn(Location loc) {
        this.serverLobbySpawn = loc;
        saveServerLobby();
    }

    // --- Waiting room spawn handling (where queued players wait for their game) ---
    private void loadWaitingLobby() {
        ConfigurationSection section = config().getConfigurationSection("waiting-lobby");
        if (section == null) return;

        Location loc = LocationUtils.deserializeLocation(section);
        if (loc != null && loc.getWorld() != null) {
            this.waitingLobbySpawn = loc;
            Messages.debug("ARENA", "Loaded waiting lobby spawn: " + loc.getWorld().getName());
        }
    }

    /**
     * @return a clone, or null if no waiting room has been set
     */
    public Location getWaitingLobbySpawn() {
        return LocationUtils.clone(waitingLobbySpawn);
    }

    public void setWaitingLobbySpawn(Location loc) {
        this.waitingLobbySpawn = loc;
        LocationUtils.serializeLocation(config(), "waiting-lobby", loc);
        CashClashPlugin.getInstance().saveConfig();
    }
}
