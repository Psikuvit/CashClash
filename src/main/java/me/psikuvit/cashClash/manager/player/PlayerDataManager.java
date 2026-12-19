package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.storage.DatabaseProvider;
import me.psikuvit.cashClash.storage.MySQLProvider;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.storage.SQLiteProvider;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Singleton manager responsible for caching player data and delegating persistence
 * to a configured DatabaseProvider.
 */
public class PlayerDataManager implements Shutdownable {

    private final Map<UUID, PlayerData> cache;
    private final DatabaseProvider provider;

    private PlayerDataManager(DatabaseProvider provider) {
        this.provider = provider;
        this.cache = new ConcurrentHashMap<>();
    }

    /**
     * Build the PlayerDataManager for this server, picking its storage provider from config.
     * Called once from {@link CashClashPlugin#onEnable()}'s composition root.
     */
    public static PlayerDataManager create(CashClashPlugin plugin) throws SQLException {
        var cfg = plugin.getConfig();
        String type = cfg.getString("storage.type", "sqlite").toLowerCase();
        PlayerDataManager manager;
        if (type.equals("mysql")) {
            String url = cfg.getString("storage.mysql.url");
            String user = cfg.getString("storage.mysql.user");
            String pass = cfg.getString("storage.mysql.pass");
            manager = new PlayerDataManager(new MySQLProvider(url, user, pass));
        } else {
            File dbFile = new File(plugin.getDataFolder(), "players.db");
            manager = new PlayerDataManager(new SQLiteProvider(dbFile));
        }

        manager.provider.init();
        return manager;
    }

    public Optional<PlayerData> getCached(UUID uuid) {
        return Optional.ofNullable(cache.get(uuid));
    }

    /**
     * Load PlayerData from cache or storage. If not present, create a new default PlayerData.
     */
    public PlayerData getOrLoadData(UUID uuid) {
        return cache.computeIfAbsent(uuid, id -> {
            try {
                Optional<PlayerData> opt = provider.loadPlayer(id);
                Messages.debug(DebugCategory.STORAGE, "Loaded " + id + (opt.isPresent() ? "" : " - nothing stored, starting fresh"));
                if (opt.isPresent()) return opt.get();
            } catch (SQLException e) {
                logFailure("load player " + id, e);
            }
            return new PlayerData(uuid);
        });
    }

    public void shutdown() {
        long now = System.currentTimeMillis();
        cache.values().forEach(d -> {
            accumulatePlaytime(d, now);
            try {
                provider.savePlayer(d);
            } catch (SQLException e) {
                logFailure("save player " + d.getUuid() + " during shutdown", e);
            }
        });

        try {
            provider.close();
        } catch (IOException e) {
            logFailure("close the database", e);
        }
    }

    /**
     * Lost or unread player data is never only debug output.
     */
    private static void logFailure(String action, Exception e) {
        CashClashPlugin.getInstance().getLogger().log(Level.WARNING, "Failed to " + action, e);
    }

    /**
     * Records the moment a player came online so their playtime can be accumulated.
     */
    public void markJoined(UUID uuid, long now) {
        PlayerData d = getOrLoadData(uuid);
        if (d.getLastSeen() <= 0) d.setLastSeen(now);
    }

    /**
     * Accumulates playtime since the player joined, persists the data and drops it
     * from the cache. Returns the amount of playtime accumulated in milliseconds.
     */
    public long markLeft(UUID uuid, long now) {
        PlayerData d = getOrLoadData(uuid);
        long played = accumulatePlaytime(d, now);
        try {
            provider.savePlayer(d);
            Messages.debug(DebugCategory.STORAGE, "Saved " + uuid + " on quit after " + played / 1000L + "s online");
        } catch (SQLException e) {
            logFailure("save player " + uuid + " on quit", e);
        }
        cache.remove(uuid);
        return played;
    }

    /**
     * Adds the online duration since the last markJoined call to the player's total
     * playtime and resets the session marker.
     */
    private long accumulatePlaytime(PlayerData d, long now) {
        long last = d.getLastSeen();
        long played = 0L;
        if (last > 0 && now > last) {
            played = now - last;
            d.addPlaytimeMillis(played);
        }
        d.setLastSeen(0L);
        return played;
    }

    /**
     * Loads all stored players (used by the leaderboard worker). Online players are
     * read from the cache so their latest values are included. Cache entries take
     * precedence over the stored copies for the same UUID.
     */
    public List<PlayerData> loadAllPlayers() {
        Map<UUID, PlayerData> merged = new ConcurrentHashMap<>();
        try {
            List<PlayerData> stored = provider.loadAllPlayers();
            for (PlayerData data : stored) {
                if (data != null && data.getUuid() != null) merged.putIfAbsent(data.getUuid(), data);
            }
        } catch (SQLException e) {
            logFailure("load all players", e);
        }
        merged.putAll(cache);
        return new ArrayList<>(merged.values());
    }

    public PlayerData getData(UUID uuid) {
        return getOrLoadData(uuid);
    }

    /**
     * A player's data for a one-off read or change while they may be offline: the cached copy
     * when they're online, otherwise loaded from storage (a fresh one if nothing is stored)
     * without being cached. Empty if storage couldn't be read - saving a fresh copy then would
     * wipe what's stored.
     */
    public Optional<PlayerData> readData(UUID uuid) {
        PlayerData cached = cache.get(uuid);
        if (cached != null) return Optional.of(cached);
        try {
            return Optional.of(provider.loadPlayer(uuid).orElseGet(() -> new PlayerData(uuid)));
        } catch (SQLException e) {
            logFailure("load player " + uuid, e);
            return Optional.empty();
        }
    }

    /**
     * Saves a player's data straight away rather than on quit.
     *
     * @return false if storage refused it
     */
    public boolean saveData(PlayerData data) {
        try {
            provider.savePlayer(data);
            Messages.debug(DebugCategory.STORAGE, "Saved " + data.getUuid());
            return true;
        } catch (SQLException e) {
            logFailure("save player " + data.getUuid(), e);
            return false;
        }
    }

    /**
     * Zeroes every stored and online player's stats ({@link PlayerData#resetStats}) and saves
     * them. Online players' playtime starts counting again from now.
     *
     * @return how many players were reset
     */
    public int resetAllStats() {
        long now = System.currentTimeMillis();
        List<PlayerData> all = loadAllPlayers();
        for (PlayerData data : all) {
            data.resetStats();
            if (cache.containsKey(data.getUuid())) data.setLastSeen(now);
            try {
                provider.savePlayer(data);
            } catch (SQLException e) {
                logFailure("save player " + data.getUuid() + " during the stats reset", e);
            }
        }
        return all.size();
    }

    public void incWins(UUID uuid) {
        PlayerData d = getOrLoadData(uuid);
        d.incWins();
    }

    public void incLosses(UUID uuid) {
        PlayerData d = getOrLoadData(uuid);
        d.incLosses();
    }

    public void incDeaths(UUID uuid) {
        PlayerData d = getOrLoadData(uuid);
        d.incDeaths();
    }

    public void incKills(UUID uuid) {
        PlayerData d = getOrLoadData(uuid);
        d.incKills();
    }

    public void addInvestedCoins(UUID uuid, long amount) {
        PlayerData d = getOrLoadData(uuid);
        d.addInvestedCoins(amount);
    }

    public void addEarnedCoins(UUID uuid, long amount) {
        PlayerData d = getOrLoadData(uuid);
        d.addEarnedCoins(amount);
    }
}
