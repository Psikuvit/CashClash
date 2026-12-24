package me.psikuvit.cashClash.arena;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.WorldFolders;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BlockVector;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages the arenas games are played in - as many as there are {@code arenas/arena<N>.yml} files,
 * made and removed with {@code /cc arena create|delete} - and the template worlds they copy.
 */
public class ArenaManager {

    private static final Pattern ARENA_FILE = Pattern.compile("arena(\\d+)\\.yml");
    private static final Pattern ARENA_NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final Map<Integer, Arena> arenas; // Arena number -> Arena
    private final Map<Integer, Integer> arenaPlayerCounts; // Track player count per arena

    // Template registry id -> TemplateWorld
    private final Map<String, TemplateWorld> templates;
    private final GameManager gameManager;
    private final ConfigManager configManager;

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
     * Load templates from individual YAML files in templates folder
     */
    private void loadTemplates() {
        File templatesDir = new File(CashClashPlugin.getInstance().getDataFolder(), "templates");
        if (!templatesDir.exists()) {
            if (!templatesDir.mkdirs()) {
                Messages.debug(DebugCategory.ARENA, "Could not create templates directory: " + templatesDir.getAbsolutePath());
            }
            return;
        }

        File[] templateFiles = templatesDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (templateFiles == null || templateFiles.length == 0) {
            Messages.debug(DebugCategory.ARENA, "No template files found in templates folder");
            return;
        }

        for (File file : templateFiles) {
            String id = file.getName().replace(".yml", "");
            FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);

            String worldName = cfg.getString("world");
            if (worldName == null) {
                Messages.debug(DebugCategory.ARENA, "Template " + id + " has no world configured, skipping");
                continue;
            }

            World w = Bukkit.getWorld(worldName);
            if (w == null) {
                if (WorldFolders.exists(worldName)) {
                    try {
                        w = Bukkit.createWorld(new WorldCreator(worldName));
                    } catch (Exception ex) {
                        Messages.debug(DebugCategory.ARENA, "Failed to load world for template " + id + ": " + ex.getMessage());
                    }
                }
            }

            if (w == null) {
                Messages.debug(DebugCategory.ARENA, "Could not load world '" + worldName + "' for template " + id);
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

            for (TeamColor team : TeamColor.values()) {
                for (int spot = 1; spot <= TemplateWorld.SHOP_SPOTS; spot++) {
                    Location loc = LocationUtils.deserializeLocation(cfg.getConfigurationSection(shopSpawnPath(team, spot)));
                    if (loc != null) tpl.setShopSpawn(team, spot, loc);
                }
            }

            String villagerType = cfg.getString("villager-type");
            if (villagerType != null) tpl.setVillagerType(Registry.VILLAGER_TYPE.get(NamespacedKey.minecraft(villagerType.toLowerCase(Locale.ROOT))));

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

            for (String pos : cfg.getStringList("respawning-water")) {
                String[] xyz = pos.split(",");
                if (xyz.length != 3) continue;
                try {
                    tpl.addRespawningWater(new BlockVector(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])));
                } catch (NumberFormatException ignored) {
                }
            }

            var neutralTagsSection = cfg.getConfigurationSection("kc.neutral_tags");
            if (neutralTagsSection != null) {
                for (String key : neutralTagsSection.getKeys(false)) {
                    Location loc = LocationUtils.deserializeLocation(neutralTagsSection.getConfigurationSection(key));
                    if (loc != null) tpl.addNeutralTag(loc);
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

            for (int spawn = 1; spawn <= TemplateWorld.NEUTRAL_NO_BLOCK_AREAS; spawn++) {
                for (int corner = 1; corner <= 4; corner++) {
                    String cornerPath = "no-block-areas.neutral.spawn" + spawn + ".corner" + corner;
                    if (cfg.contains(cornerPath)) {
                        tpl.setNeutralNoBlockCorner(spawn, corner, LocationUtils.deserializeLocation(cfg.getConfigurationSection(cornerPath)));
                    }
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

                for (int corner = 1; corner <= 4; corner++) {
                    String cornerPath = "no-block-areas.team" + team.getTeamNumber() + ".corner" + corner;
                    if (cfg.contains(cornerPath)) {
                        tpl.setNoBlockCorner(team, corner, LocationUtils.deserializeLocation(cfg.getConfigurationSection(cornerPath)));
                    }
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
            Messages.debug(DebugCategory.ARENA, "Loaded template: " + id + " -> " + w.getName());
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
                Messages.debug(DebugCategory.ARENA, "Could not create templates directory");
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

        for (TeamColor team : TeamColor.values()) {
            for (int spot = 1; spot <= TemplateWorld.SHOP_SPOTS; spot++) {
                Location loc = tpl.getShopSpawn(team, spot);
                if (loc != null) LocationUtils.serializeLocation(cfg, shopSpawnPath(team, spot), loc);
            }
        }

        if (tpl.getVillagerType() != null) cfg.set("villager-type", tpl.getVillagerType().getKey().getKey());

        // Save villager spawn points
        int index = 0;
        for (Location villagerLoc : tpl.getVillagersSpawnPoint()) {
            if (villagerLoc != null) {
                LocationUtils.serializeLocation(cfg, "villagers." + index, villagerLoc);
                index++;
            }
        }

        cfg.set("respawning-water", tpl.getRespawningWater().stream()
                .map(pos -> pos.getBlockX() + "," + pos.getBlockY() + "," + pos.getBlockZ()).toList());

        List<Location> neutralTags = tpl.getNeutralTags();
        for (int i = 0; i < neutralTags.size(); i++) {
            LocationUtils.serializeLocation(cfg, "kc.neutral_tags." + i, neutralTags.get(i));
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

        for (int spawn = 1; spawn <= TemplateWorld.NEUTRAL_NO_BLOCK_AREAS; spawn++) {
            for (int corner = 1; corner <= 4; corner++) {
                Location loc = tpl.getNeutralNoBlockCorner(spawn, corner);
                if (loc != null) LocationUtils.serializeLocation(cfg, "no-block-areas.neutral.spawn" + spawn + ".corner" + corner, loc);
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

            for (int corner = 1; corner <= 4; corner++) {
                Location loc = tpl.getNoBlockCorner(team, corner);
                if (loc != null) LocationUtils.serializeLocation(cfg, "no-block-areas.team" + team.getTeamNumber() + ".corner" + corner, loc);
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
            Messages.debug(DebugCategory.ARENA, "Saved template: " + id + " to " + file.getName());
        } catch (IOException e) {
            Messages.debug(DebugCategory.ARENA, "Failed to save template " + id + ": " + e.getMessage());
        }
    }

    /**
     * Spot 1 keeps the path from when a team only had one, so maps set up back then still load.
     */
    private static String shopSpawnPath(TeamColor team, int spot) {
        return spot == 1 ? "shop.team" + team.getTeamNumber() : "shop-spots.team" + team.getTeamNumber() + "." + spot;
    }

    private void loadPayload(FileConfiguration cfg, TemplateWorld tpl) {
        tpl.setPayloadMap(cfg.getBoolean("payload.map", false));
        tpl.setPayloadModel(cfg.getString("payload.model"));
        for (TeamColor team : TeamColor.values()) {
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
                for (int position = 1; position <= TemplateWorld.PAYLOAD_SPAWN_POSITIONS; position++) {
                    Location location = LocationUtils.deserializeLocation(cfg.getConfigurationSection(
                            payloadSpawnPath(team, spawn, position)));
                    if (location != null) tpl.setPayloadSpawn(team, spawn, position, location);
                }
            }
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_MINI_SHOP_SPAWNS; spawn++) {
                Location shop = LocationUtils.deserializeLocation(cfg.getConfigurationSection(payloadMiniShopPath(team, spawn)));
                if (shop != null) tpl.setPayloadMiniShop(team, spawn, shop);
            }
        }
        for (int zone = 1; zone <= TemplateWorld.PAYLOAD_ZONES; zone++) {
            loadTrail(cfg, payloadZonePath(zone), tpl.getPayloadZone(zone), tpl.getId());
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
                        Messages.debug(DebugCategory.ARENA, "Template " + tpl.getId() + " has a bad payload sub point number: " + key);
                    }
                }
            }
            checkpoint.setEnd(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".end")));
            checkpoint.setAttackerSpawn(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".attackers-spawn")));
            loadTrail(cfg, path + ".defense-trail", checkpoint.getDefenseTrail(), tpl.getId());
            for (String block : cfg.getStringList(path + ".barriers")) {
                String[] parts = block.split(",");
                if (parts.length != 3) continue;
                try {
                    checkpoint.addBarrierBlock(new BlockVector(Integer.parseInt(parts[0].trim()),
                            Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim())));
                } catch (NumberFormatException ignored) {
                    Messages.debug(DebugCategory.ARENA, "Template " + tpl.getId() + " has a bad payload barrier block: " + block);
                }
            }
        }
    }

    private void loadTrail(FileConfiguration cfg, String path, PayloadTrail trail, String templateId) {
        trail.setStart(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".start")));
        trail.setEnd(LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".end")));
        ConfigurationSection points = cfg.getConfigurationSection(path + ".points");
        if (points == null) return;
        for (String key : points.getKeys(false)) {
            try {
                trail.setPoint(Integer.parseInt(key), LocationUtils.deserializeLocation(points.getConfigurationSection(key)));
            } catch (NumberFormatException ignored) {
                Messages.debug(DebugCategory.ARENA, "Template " + templateId + " has a bad trail point number: " + key);
            }
        }
    }

    private void saveTrail(FileConfiguration cfg, String path, PayloadTrail trail) {
        if (trail.getStart() != null) LocationUtils.serializeLocation(cfg, path + ".start", trail.getStart());
        trail.getPoints().forEach((number, point) -> LocationUtils.serializeLocation(cfg, path + ".points." + number, point));
        if (trail.getEnd() != null) LocationUtils.serializeLocation(cfg, path + ".end", trail.getEnd());
    }

    private PayloadPoint loadPayloadPoint(FileConfiguration cfg, String path) {
        Location location = LocationUtils.deserializeLocation(cfg.getConfigurationSection(path + ".location"));
        if (location == null) return null;
        return new PayloadPoint(location, PayloadDirection.parse(cfg.getString(path + ".direction")));
    }

    private void savePayload(FileConfiguration cfg, TemplateWorld tpl) {
        if (tpl.isPayloadMap()) cfg.set("payload.map", true);
        if (tpl.getPayloadModel() != null) cfg.set("payload.model", tpl.getPayloadModel());
        for (TeamColor team : TeamColor.values()) {
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_SPAWNS; spawn++) {
                for (int position = 1; position <= TemplateWorld.PAYLOAD_SPAWN_POSITIONS; position++) {
                    Location location = tpl.getPayloadSpawn(team, spawn, position);
                    if (location != null) LocationUtils.serializeLocation(cfg, payloadSpawnPath(team, spawn, position), location);
                }
            }
            for (int spawn = 1; spawn <= TemplateWorld.PAYLOAD_MINI_SHOP_SPAWNS; spawn++) {
                Location shop = tpl.getPayloadMiniShop(team, spawn);
                if (shop != null) LocationUtils.serializeLocation(cfg, payloadMiniShopPath(team, spawn), shop);
            }
        }
        for (int zone = 1; zone <= TemplateWorld.PAYLOAD_ZONES; zone++) {
            saveTrail(cfg, payloadZonePath(zone), tpl.getPayloadZone(zone));
        }
        for (int number = 1; number <= TemplateWorld.PAYLOAD_CHECKPOINTS; number++) {
            PayloadCheckpoint checkpoint = tpl.getPayloadCheckpoint(number);
            String path = "payload.checkpoints." + number;
            savePayloadPoint(cfg, path + ".start", checkpoint.getStart());
            checkpoint.getSubPoints().forEach((key, point) -> savePayloadPoint(cfg, path + ".points." + key, point));
            if (checkpoint.getEnd() != null) LocationUtils.serializeLocation(cfg, path + ".end", checkpoint.getEnd());
            saveTrail(cfg, path + ".defense-trail", checkpoint.getDefenseTrail());
            if (checkpoint.getAttackerSpawn() != null) {
                LocationUtils.serializeLocation(cfg, path + ".attackers-spawn", checkpoint.getAttackerSpawn());
            }
            if (!checkpoint.getBarrierBlocks().isEmpty()) {
                cfg.set(path + ".barriers", checkpoint.getBarrierBlocks().stream()
                        .map(b -> b.getBlockX() + "," + b.getBlockY() + "," + b.getBlockZ()).toList());
            }
        }
    }

    // Where templates saved before there was a fifth zone already have theirs
    private static String payloadZonePath(int zone) {
        return "payload.checkpoints." + zone + ".defender-zone";
    }

    private static String payloadSpawnPath(TeamColor team, int spawn, int position) {
        return "payload.spawns." + team.name().toLowerCase(Locale.ROOT) + "." + spawn + "." + position;
    }

    private static String payloadMiniShopPath(TeamColor team, int spawn) {
        return "payload.minishops." + team.name().toLowerCase(Locale.ROOT) + "." + spawn;
    }

    private void savePayloadPoint(FileConfiguration cfg, String path, PayloadPoint point) {
        if (point == null) return;
        LocationUtils.serializeLocation(cfg, path + ".location", point.location());
        if (point.direction() != null) cfg.set(path + ".direction", point.direction().name());
    }

    // Template management
    public boolean registerTemplate(String id, String worldName) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            if (WorldFolders.exists(worldName)) {
                try {
                    w = Bukkit.createWorld(new WorldCreator(worldName));
                } catch (Exception ex) {
                    Messages.debug(DebugCategory.ARENA, "Failed to load world for template '" + id + "': " + ex.getMessage());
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

    public Arena getArena(int arenaNumber) {
        return arenas.get(arenaNumber);
    }

    /**
     * Get all arenas
     */
    public Map<Integer, Arena> getAllArenas() {
        return new LinkedHashMap<>(arenas);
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

    /**
     * An arena by name (any case), or by its number.
     */
    public Arena getArena(String name) {
        Arena byName = arenas.values().stream()
            .filter(a -> a.getName().equalsIgnoreCase(name))
            .findFirst()
            .orElse(null);
        if (byName != null) return byName;
        try {
            return arenas.get(Integer.parseInt(name));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether {@code name} can name an arena: letters, digits, {@code _} and {@code -} only, since
     * it also names the arena's game world copies.
     */
    public boolean isValidArenaName(String name) {
        return ARENA_NAME.matcher(name).matches();
    }

    /**
     * Whether another arena than {@code except} (null for none) already has this name, in any case.
     */
    public boolean isArenaNameTaken(String name, Arena except) {
        return arenas.values().stream().anyMatch(a -> a != except && a.getName().equalsIgnoreCase(name));
    }

    /**
     * Makes a new arena under the next free number and saves it.
     *
     * @param templateId the template it plays, or null to assign one later
     * @return the new arena's number
     */
    public int createArena(String name, String templateId) {
        int number = arenas.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
        Arena arena = new Arena(name, templateId);
        arena.setConfiguredFromFile(true);
        arenas.put(number, arena);
        arenaPlayerCounts.put(number, 0);
        saveArena(number);
        return number;
    }

    /**
     * Removes an arena and its file. The template it played is kept.
     */
    public void deleteArena(int arenaNumber) {
        if (arenas.remove(arenaNumber) == null) return;
        arenaPlayerCounts.remove(arenaNumber);
        File f = arenaFile(arenaNumber);
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException e) {
            Messages.debug(DebugCategory.ARENA, "Failed to delete arena file " + f.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    /**
     * Whether a game or duel - running, or loaded by the queue for its next game - is using the arena.
     */
    public boolean isArenaInUse(int arenaNumber) {
        return gameManager.getActiveSessions().stream().anyMatch(session -> session.getArenaNumber() == arenaNumber);
    }

    private FileConfiguration config() {
        return CashClashPlugin.getInstance().getConfig();
    }

    private File arenasDir() {
        return new File(CashClashPlugin.getInstance().getDataFolder(), "arenas");
    }

    private File arenaFile(int arenaNumber) {
        return new File(arenasDir(), "arena" + arenaNumber + ".yml");
    }

    /**
     * Loads every {@code arenas/arena<N>.yml}, however many there are.
     */
    private void loadArenas() {
        File dir = arenasDir();
        if (!dir.exists() && !dir.mkdirs()) {
            Messages.debug(DebugCategory.ARENA, "Could not create arenas directory: " + dir.getAbsolutePath());
        }

        File[] files = dir.listFiles();
        if (files == null) return;

        Map<Integer, File> byNumber = new TreeMap<>();
        for (File f : files) {
            Matcher matcher = ARENA_FILE.matcher(f.getName());
            if (!matcher.matches()) continue;
            try {
                byNumber.put(Integer.parseInt(matcher.group(1)), f);
            } catch (NumberFormatException e) {
                Messages.debug(DebugCategory.ARENA, "Skipping arena file with a bad number: " + f.getName());
            }
        }

        byNumber.forEach((number, f) -> {
            FileConfiguration cfg = YamlConfiguration.loadConfiguration(f);
            Arena arena = new Arena(cfg.getString("name", "Arena" + number), cfg.getString("template", null));
            arena.setDisplayName(cfg.getString("display-name"));
            arena.setConfiguredFromFile(true);
            arenas.put(number, arena);
            arenaPlayerCounts.put(number, 0);
            if (!cfg.contains("display-name")) saveArena(number);
            Messages.debug(DebugCategory.ARENA, "Loaded arena file: " + f.getName() + " -> " + arena.getName());
        });
    }

    /**
     * Re-reads each arena file's {@code display-name}, for {@code /cc reload}.
     */
    public void reloadDisplayNames() {
        arenas.forEach((number, arena) -> {
            File f = arenaFile(number);
            if (f.exists()) arena.setDisplayName(YamlConfiguration.loadConfiguration(f).getString("display-name"));
        });
    }

    /**
     * Save a single arena configuration back to the plugin config and persist to disk.
     */
    public void saveArena(int arenaNumber) {
        Arena arena = arenas.get(arenaNumber);
        if (arena == null) return;

        File dir = arenasDir();
        if (!dir.exists() && !dir.mkdirs()) {
            Messages.debug(DebugCategory.ARENA, "Could not create arenas directory: " + dir.getAbsolutePath());
        }
        File f = arenaFile(arenaNumber);
        YamlConfiguration cfg = new YamlConfiguration();

        cfg.set("name", arena.getName());
        cfg.set("display-name", arena.getDisplayName());
        cfg.set("template", arena.getTemplateId());
        cfg.setComments("display-name", List.of("The map's name everywhere players see it (MiniMessage allowed)"));

        try {
            cfg.save(f);
            Messages.debug(DebugCategory.ARENA, "Saved arena file: " + f.getName() + " -> " + arena.getName());
        } catch (IOException e) {
            Messages.debug(DebugCategory.ARENA, "Failed to save arena file: " + f.getAbsolutePath() + " - " + e.getMessage());
        }
    }

    /**
     * Get the arena number for a given arena instance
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
            Messages.debug(DebugCategory.ARENA, "Loaded server lobby spawn: " + loc.getWorld().getName());
        }
    }

    public void saveServerLobby() {
        FileConfiguration cfg = config();

        if (serverLobbySpawn != null) LocationUtils.serializeLocation(cfg, "lobby", serverLobbySpawn);
        else cfg.set("lobby", null);

        CashClashPlugin.getInstance().saveConfig();
        Messages.debug(DebugCategory.ARENA, "Saved server lobby spawn to config");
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
            Messages.debug(DebugCategory.ARENA, "Loaded waiting lobby spawn: " + loc.getWorld().getName());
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
