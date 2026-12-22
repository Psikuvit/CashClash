package me.psikuvit.cashClash.arena;

import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.enums.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Villager;
import org.bukkit.util.BlockVector;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Holds information about a template world used by arenas (template id -> world name). Resolves
 * the World live by name on every access instead of caching a reference, so a reload/unload
 * elsewhere can never leave this holding a stale World.
 */
public class TemplateWorld {

    private final String id;
    private String worldName;

    private Location lobbySpawn;
    private Location spectatorSpawn;

    private final List<Location> teamRedSpawns;
    private final List<Location> teamBlueSpawns;

    // Each team's player spots in its shop area (template-space)
    public static final int SHOP_SPOTS = 4;
    private final Map<TeamColor, Location[]> shopSpawns = new EnumMap<>(TeamColor.class);
    private final List<Location> villagersSpawnPoint;
    private Villager.Type villagerType;

    // CTF Flag locations
    private Location redFlagLoc;
    private Location blueFlagLoc;

    // Each team's own mini shop villager
    private final Map<TeamColor, Location> miniShopVillagers;

    // Where each team's flag moves to for a CTF Final Stand, closer together than the usual spots
    private final Map<TeamColor, Location> finalStandFlags;

    // The spots Kill Confirm's neutral money tag can spawn on, one picked at random each time
    private final List<Location> neutralTags;

    // Two opposite corners of the area the Final Stand border starts out around
    private final Location[] borderCorners = new Location[2];

    // Each team's spawn room and the doorways into it
    private final Map<TeamColor, BlockRegion> spawnRooms;
    private final Map<TeamColor, List<BlockRegion>> spawnRoomDoors;

    // Each team's two spawn lines, which bound its spawn zone
    private final Map<TeamColor, SpawnLine[]> spawnLines;
    private final Map<TeamColor, Location[]> noBlockAreas;
    private final Map<Integer, Location[]> neutralNoBlockAreas = new HashMap<>();
    private final Set<BlockVector> respawningWater;

    // A payload map plays Payload and nothing else
    public static final int PAYLOAD_CHECKPOINTS = 4;
    private boolean payloadMap;
    private String payloadModel;
    private final Map<Integer, PayloadCheckpoint> payloadCheckpoints;

    // The outlines around a payload map's spawns that give whoever is inside Resistance
    public static final int PAYLOAD_ZONES = 5;
    public static final int MAX_ZONE_POINTS = 40;
    private final Map<Integer, PayloadTrail> payloadZones = new HashMap<>();

    // Each team's numbered payload spawns, each up to PAYLOAD_SPAWN_POSITIONS player spots
    public static final int PAYLOAD_SPAWNS = 4;
    public static final int NEUTRAL_NO_BLOCK_AREAS = 4;
    public static final int PAYLOAD_SPAWN_POSITIONS = 4;
    private final Map<TeamColor, Location[][]> payloadSpawns;

    // A mini shop villager in a payload spawn, serving whichever team spawns there
    public static final int PAYLOAD_MINI_SHOP_SPAWNS = 5;
    private final Map<TeamColor, Location[]> payloadMiniShops;

    public TemplateWorld(String id, World world) {
        this.id = id;
        this.worldName = world != null ? world.getName() : null;
        this.teamRedSpawns = new ArrayList<>();
        this.teamBlueSpawns = new ArrayList<>();
        this.villagersSpawnPoint = new ArrayList<>();
        this.miniShopVillagers = new EnumMap<>(TeamColor.class);
        this.finalStandFlags = new EnumMap<>(TeamColor.class);
        this.neutralTags = new ArrayList<>();
        this.spawnRooms = new EnumMap<>(TeamColor.class);
        this.spawnRoomDoors = new EnumMap<>(TeamColor.class);
        this.spawnLines = new EnumMap<>(TeamColor.class);
        this.noBlockAreas = new EnumMap<>(TeamColor.class);
        this.respawningWater = new LinkedHashSet<>();
        this.payloadCheckpoints = new HashMap<>();
        this.payloadSpawns = new EnumMap<>(TeamColor.class);
        this.payloadMiniShops = new EnumMap<>(TeamColor.class);
    }

    public String getId() {
        return id;
    }

    /**
     * @return the live World, resolved by name - null if unset or not currently loaded.
     */
    public World getWorld() {
        return worldName == null ? null : Bukkit.getWorld(worldName);
    }
    public void setWorld(World world) {
        this.worldName = world != null ? world.getName() : null;
    }
    public String getWorldName() {
        return worldName;
    }
    /**
     * @return a clone of the lobby spawn - callers can freely mutate the result without
     *         corrupting this template's stored location.
     */
    public Location getLobbySpawn() {
        return LocationUtils.clone(lobbySpawn);
    }
    public void setSpawn(Location lobbySpawn) {
        this.lobbySpawn = lobbySpawn;
    }
    public Location getSpectatorSpawn() {
        return LocationUtils.clone(spectatorSpawn);
    }
    public void setSpectatorSpawn(Location loc) {
        this.spectatorSpawn = loc;
    }

    public void setTeamRedSpawn(int idx, Location loc) {
        ensureListSize(teamRedSpawns, idx + 1);
        teamRedSpawns.set(idx, loc);
    }

    public void setTeamBlueSpawn(int idx, Location loc) {
        ensureListSize(teamBlueSpawns, idx + 1);
        teamBlueSpawns.set(idx, loc);
    }

    private void ensureListSize(List<Location> list, int size) {
        while (list.size() < size) list.add(null);
    }

    public Location getTeamRedSpawn(int idx) {
        if (idx < 0 || idx >= teamRedSpawns.size()) return null;
        return LocationUtils.clone(teamRedSpawns.get(idx));
    }

    public Location getTeamBlueSpawn(int idx) {
        if (idx < 0 || idx >= teamBlueSpawns.size()) return null;
        return LocationUtils.clone(teamBlueSpawns.get(idx));
    }

    /**
     * @param spot 1 to {@link #SHOP_SPOTS}
     * @return that spot of the team's in its shop area, or null if not set
     */
    public Location getShopSpawn(TeamColor team, int spot) {
        Location[] spots = shopSpawns.get(team);
        return spots == null ? null : LocationUtils.clone(spots[spot - 1]);
    }

    public void setShopSpawn(TeamColor team, int spot, Location loc) {
        shopSpawns.computeIfAbsent(team, k -> new Location[SHOP_SPOTS])[spot - 1] = loc;
    }

    /**
     * @return the biome look of this map's shop and mini shop villagers, or null to go by the
     *         biome they stand in
     */
    public Villager.Type getVillagerType() {
        return villagerType;
    }

    public void setVillagerType(Villager.Type villagerType) {
        this.villagerType = villagerType;
    }

    /**
     * @return a defensive copy - both the list and each Location in it are safe for the caller
     *         to mutate without affecting this template.
     */
    public List<Location> getVillagersSpawnPoint() {
        return villagersSpawnPoint.stream().map(LocationUtils::clone).collect(Collectors.toList());
    }
    public void addVillagerSpawnPoint(Location loc) {
        villagersSpawnPoint.add(loc);
    }

    /**
     * Removes the shop or mini shop villager spot nearest {@code near}, if one is within
     * {@code maxDistance} blocks.
     *
     * @return the spot that was removed, or null if none was close enough
     */
    public Location removeVillagerNear(Location near, double maxDistance) {
        double maxDistanceSq = maxDistance * maxDistance;
        Location nearest = null;
        double nearestSq = maxDistanceSq;

        for (Location loc : villagersSpawnPoint) {
            double distanceSq = distanceSq(loc, near);
            if (distanceSq <= nearestSq) {
                nearest = loc;
                nearestSq = distanceSq;
            }
        }
        TeamColor nearestMiniShop = null;
        for (Map.Entry<TeamColor, Location> entry : miniShopVillagers.entrySet()) {
            double distanceSq = distanceSq(entry.getValue(), near);
            if (distanceSq <= nearestSq) {
                nearest = entry.getValue();
                nearestSq = distanceSq;
                nearestMiniShop = entry.getKey();
            }
        }

        if (nearestMiniShop != null) {
            miniShopVillagers.remove(nearestMiniShop);
        } else if (nearest != null) {
            villagersSpawnPoint.remove(nearest);
        }
        return LocationUtils.clone(nearest);
    }

    private static double distanceSq(Location loc, Location near) {
        if (loc == null || near == null || loc.getWorld() != near.getWorld()) return Double.MAX_VALUE;
        return loc.distanceSquared(near);
    }

    /**
     * Get Red flag location (CTF mode)
     */
    public Location getRedFlagLoc() {
        return LocationUtils.clone(redFlagLoc);
    }

    /**
     * Set Red flag location (CTF mode)
     */
    public void setRedFlagLoc(Location loc) {
        this.redFlagLoc = loc;
    }

    /**
     * Get Blue flag location (CTF mode)
     */
    public Location getBlueFlagLoc() {
        return LocationUtils.clone(blueFlagLoc);
    }

    /**
     * Set Blue flag location (CTF mode)
     */
    public void setBlueFlagLoc(Location loc) {
        this.blueFlagLoc = loc;
    }

    /**
     * @return where the team's mini shop villager stands, or null if it has none
     */
    public Location getMiniShopVillager(TeamColor team) {
        return LocationUtils.clone(miniShopVillagers.get(team));
    }

    public void setMiniShopVillager(TeamColor team, Location loc) {
        if (loc == null) miniShopVillagers.remove(team);
        else miniShopVillagers.put(team, loc);
    }

    /**
     * @return where the team's flag stands during a CTF Final Stand, or null if not set
     */
    public Location getFinalStandFlag(TeamColor team) {
        return LocationUtils.clone(finalStandFlags.get(team));
    }

    public void setFinalStandFlag(TeamColor team, Location loc) {
        if (loc == null) finalStandFlags.remove(team);
        else finalStandFlags.put(team, loc);
    }

    /**
     * @return a copy of every spot Kill Confirm's neutral money tag can spawn on
     */
    public List<Location> getNeutralTags() {
        return neutralTags.stream().map(LocationUtils::clone).collect(Collectors.toList());
    }

    public void addNeutralTag(Location loc) {
        neutralTags.add(loc);
    }

    /**
     * Removes the neutral tag spot nearest {@code near}, if one is within {@code maxDistance}
     * blocks.
     *
     * @return whether one was removed
     */
    public boolean removeNeutralTagNear(Location near, double maxDistance) {
        Location nearest = null;
        double best = maxDistance * maxDistance;
        for (Location spot : neutralTags) {
            if (spot.getWorld() == null || !spot.getWorld().equals(near.getWorld())) continue;
            double distance = spot.distanceSquared(near);
            if (distance <= best) {
                best = distance;
                nearest = spot;
            }
        }
        return nearest != null && neutralTags.remove(nearest);
    }

    /**
     * @param corner 1 or 2
     * @return that corner of the Final Stand border's starting area, or null if not set
     */
    public Location getBorderCorner(int corner) {
        return LocationUtils.clone(borderCorners[corner - 1]);
    }

    public void setBorderCorner(int corner, Location loc) {
        borderCorners[corner - 1] = loc;
    }

    /**
     * @return the team's spawn room, or null if none is set
     */
    public BlockRegion getSpawnRoom(TeamColor team) {
        return spawnRooms.get(team);
    }

    public void setSpawnRoom(TeamColor team, BlockRegion room) {
        if (room == null) spawnRooms.remove(team);
        else spawnRooms.put(team, room);
    }

    public List<BlockRegion> getSpawnRoomDoors(TeamColor team) {
        return List.copyOf(spawnRoomDoors.getOrDefault(team, List.of()));
    }

    public void addSpawnRoomDoor(TeamColor team, BlockRegion door) {
        spawnRoomDoors.computeIfAbsent(team, t -> new ArrayList<>()).add(door);
    }

    public void clearSpawnRoomDoors(TeamColor team) {
        spawnRoomDoors.remove(team);
    }

    /**
     * @param line 1 or 2
     * @return that spawn line of the team, never null - {@link SpawnLine#EMPTY} if it isn't set
     */
    public SpawnLine getSpawnLine(TeamColor team, int line) {
        SpawnLine[] lines = spawnLines.get(team);
        SpawnLine spawnLine = lines != null ? lines[line - 1] : null;
        if (spawnLine == null) return SpawnLine.EMPTY;
        return new SpawnLine(LocationUtils.clone(spawnLine.start()), LocationUtils.clone(spawnLine.end()));
    }

    public void setSpawnLine(TeamColor team, int line, SpawnLine spawnLine) {
        spawnLines.computeIfAbsent(team, t -> new SpawnLine[2])[line - 1] = spawnLine;
    }

    public void clearSpawnLines(TeamColor team) {
        spawnLines.remove(team);
    }

    /**
     * @param corner 1 to 4
     * @return that corner of the team's no-block spawn area, or null if it isn't set
     */
    public Location getNoBlockCorner(TeamColor team, int corner) {
        Location[] corners = noBlockAreas.get(team);
        return corners == null ? null : LocationUtils.clone(corners[corner - 1]);
    }

    public void setNoBlockCorner(TeamColor team, int corner, Location loc) {
        noBlockAreas.computeIfAbsent(team, t -> new Location[4])[corner - 1] = loc;
    }

    /**
     * @param spawn the spawn number the neutral area belongs to, 1 to {@link #NEUTRAL_NO_BLOCK_AREAS}
     * @param corner 1 to 4
     */
    public Location getNeutralNoBlockCorner(int spawn, int corner) {
        Location[] corners = neutralNoBlockAreas.get(spawn);
        return corners == null ? null : LocationUtils.clone(corners[corner - 1]);
    }

    public void setNeutralNoBlockCorner(int spawn, int corner, Location loc) {
        neutralNoBlockAreas.computeIfAbsent(spawn, s -> new Location[4])[corner - 1] = loc;
    }

    /**
     * @return the four corners of a neutral no-block area, or null until all four are set
     */
    public Location[] getNeutralNoBlockArea(int spawn) {
        Location[] corners = new Location[4];
        for (int i = 0; i < 4; i++) {
            corners[i] = getNeutralNoBlockCorner(spawn, i + 1);
            if (corners[i] == null) return null;
        }
        return corners;
    }

    /**
     * Water sources placed with the respawning water bucket: each comes back every round.
     */
    public Set<BlockVector> getRespawningWater() {
        return Set.copyOf(respawningWater);
    }

    public void addRespawningWater(BlockVector pos) {
        respawningWater.add(pos);
    }

    public boolean removeRespawningWater(BlockVector pos) {
        return respawningWater.remove(pos);
    }

    /**
     * @return the four corners of the team's no-block spawn area, or null until all four are set
     */
    public Location[] getNoBlockArea(TeamColor team) {
        Location[] corners = new Location[4];
        for (int i = 0; i < 4; i++) {
            corners[i] = getNoBlockCorner(team, i + 1);
            if (corners[i] == null) return null;
        }
        return corners;
    }

    /**
     * Whether this map only plays Payload - and Payload only plays on maps like it.
     */
    public boolean isPayloadMap() {
        return payloadMap;
    }

    public void setPayloadMap(boolean payloadMap) {
        this.payloadMap = payloadMap;
    }

    /**
     * The name of the payload model this map picked ({@code gamemodes.payload.models}), or null
     * for the default one.
     */
    public String getPayloadModel() {
        return payloadModel;
    }

    public void setPayloadModel(String payloadModel) {
        this.payloadModel = payloadModel;
    }

    /**
     * @param checkpoint 1 to {@link #PAYLOAD_CHECKPOINTS}
     * @return that checkpoint's route, created empty if it has none yet - changes to it are this
     *         template's own
     */
    public PayloadCheckpoint getPayloadCheckpoint(int checkpoint) {
        return payloadCheckpoints.computeIfAbsent(checkpoint, c -> new PayloadCheckpoint());
    }

    /**
     * @param zone 1 to {@link #PAYLOAD_ZONES}
     * @return that Resistance zone's outline (start, points, end, closed back to the start), empty
     *         if it has none yet - changes to it are this template's own
     */
    public PayloadTrail getPayloadZone(int zone) {
        return payloadZones.computeIfAbsent(zone, z -> new PayloadTrail());
    }

    /**
     * One player spot of a team's numbered payload spawn.
     *
     * @param spawn    1 to {@link #PAYLOAD_SPAWNS}
     * @param position 1 to {@link #PAYLOAD_SPAWN_POSITIONS}
     */
    public void setPayloadSpawn(TeamColor team, int spawn, int position, Location location) {
        payloadSpawns.computeIfAbsent(team, t -> new Location[PAYLOAD_SPAWNS][PAYLOAD_SPAWN_POSITIONS])
                [spawn - 1][position - 1] = location;
    }

    public Location getPayloadSpawn(TeamColor team, int spawn, int position) {
        Location[][] spawns = payloadSpawns.get(team);
        return spawns != null ? spawns[spawn - 1][position - 1] : null;
    }

    /**
     * @return the player spots set for a team's numbered payload spawn, empty if it has none
     */
    public List<Location> getPayloadSpawnPositions(TeamColor team, int spawn) {
        List<Location> positions = new ArrayList<>();
        if (spawn < 1 || spawn > PAYLOAD_SPAWNS) return positions;
        for (int position = 1; position <= PAYLOAD_SPAWN_POSITIONS; position++) {
            Location location = getPayloadSpawn(team, spawn, position);
            if (location != null) positions.add(location);
        }
        return positions;
    }

    /**
     * @param spawn 1 to {@link #PAYLOAD_MINI_SHOP_SPAWNS}
     */
    public void setPayloadMiniShop(TeamColor team, int spawn, Location location) {
        payloadMiniShops.computeIfAbsent(team, t -> new Location[PAYLOAD_MINI_SHOP_SPAWNS])[spawn - 1] = LocationUtils.clone(location);
    }

    /**
     * @return the mini shop villager's spot in a team's numbered payload spawn, null if it has none
     */
    public Location getPayloadMiniShop(TeamColor team, int spawn) {
        Location[] shops = payloadMiniShops.get(team);
        if (shops == null || spawn < 1 || spawn > PAYLOAD_MINI_SHOP_SPAWNS) return null;
        return LocationUtils.clone(shops[spawn - 1]);
    }

    /**
     * Whether every checkpoint has a start and an end, so a game can push the payload all the way.
     */
    public boolean isPayloadRouteComplete() {
        for (int checkpoint = 1; checkpoint <= PAYLOAD_CHECKPOINTS; checkpoint++) {
            if (!getPayloadCheckpoint(checkpoint).isComplete()) return false;
        }
        return true;
    }

    public boolean isConfigured() {
        if (worldName == null) return false;
        if (payloadMap && !isPayloadRouteComplete()) return false;
        if (lobbySpawn == null) return false;
        if (spectatorSpawn == null) return false;
        if (teamRedSpawns.size() < 4 || teamBlueSpawns.size() < 4) return false;
        if (teamRedSpawns.stream().anyMatch(Objects::isNull)) return false;
        if (teamBlueSpawns.stream().anyMatch(Objects::isNull)) return false;
        if (villagersSpawnPoint.isEmpty()) return false;
        if (!payloadMap && (redFlagLoc == null || blueFlagLoc == null)) return false;
        return getShopSpawn(TeamColor.RED, 1) != null && getShopSpawn(TeamColor.BLUE, 1) != null;
    }
}
