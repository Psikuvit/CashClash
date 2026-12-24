package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.SchedulerUtils;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToLongFunction;

/**
 * Computes leaderboards on an async worker so game logic is never slowed down.
 * The cached rankings are refreshed periodically and read synchronously on demand.
 */
public class LeaderboardManager implements Shutdownable {

    private final Map<LeaderboardType, List<PlayerData>> cached = new ConcurrentHashMap<>();
    private final Map<LeaderboardType, Map<UUID, Integer>> ranks = new ConcurrentHashMap<>();
    private BukkitTask task;

    public enum LeaderboardType {
        KILLS("kills", PlayerData::getKills),
        WINS("wins", PlayerData::getWins),
        WIN_STREAK("winstreaks", PlayerData::getBestWinStreak),
        PLAY_TIME("playtime", PlayerData::getPlaytimeMillis),
        COINS_EARNED("coins", PlayerData::getTotalCoinsEarned);

        private final String configKey;
        private final ToLongFunction<PlayerData> value;

        LeaderboardType(String configKey, ToLongFunction<PlayerData> value) {
            this.configKey = configKey;
            this.value = value;
        }

        /**
         * A player's score on this board, as shown.
         */
        public String format(PlayerData data) {
            long score = value.applyAsLong(data);
            if (this != PLAY_TIME) return String.format("%,d", score);
            long minutes = score / 60_000L;
            return minutes / 60 + "h " + minutes % 60 + "m";
        }

        public String getConfigKey() {
            return configKey;
        }

        public static LeaderboardType fromString(String value) {
            if (value == null) return null;
            for (LeaderboardType type : values()) {
                if (type.configKey.equalsIgnoreCase(value)) return type;
            }
            return null;
        }
    }

    private final ConfigManager configManager;
    private final PlayerDataManager playerDataManager;

    public LeaderboardManager(ConfigManager configManager, PlayerDataManager playerDataManager) {
        this.configManager = configManager;
        this.playerDataManager = playerDataManager;
    }

    public void start() {
        refresh();
        int minutes = configManager.getLeaderboardRefreshMinutes();
        if (minutes > 0) {
            task = SchedulerUtils.runTaskTimerAsync(this::refresh, 20L * 60 * minutes, 20L * 60 * minutes);
        }
    }

    @Override
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /**
     * Recomputes every board from stored data - on the timer, or straight away after a stats reset.
     */
    public void refresh() {
        List<PlayerData> all = playerDataManager.loadAllPlayers();
        int limit = configManager.getLeaderboardSize();
        for (LeaderboardType type : LeaderboardType.values()) {
            List<PlayerData> sorted = new ArrayList<>(all);
            sorted.sort(Comparator.comparingLong(type.value).reversed());
            Map<UUID, Integer> places = new HashMap<>();
            for (int i = 0; i < sorted.size(); i++) places.put(sorted.get(i).getUuid(), i + 1);
            ranks.put(type, places);
            cached.put(type, List.copyOf(sorted.subList(0, Math.min(limit, sorted.size()))));
        }
    }

    /**
     * A player's place on a board; one who joined since the last refresh is last.
     */
    public int getRank(LeaderboardType type, UUID player) {
        Map<UUID, Integer> places = ranks.getOrDefault(type, Map.of());
        return places.getOrDefault(player, places.size() + 1);
    }

    public static String nameOf(PlayerData data) {
        String name = Bukkit.getOfflinePlayer(data.getUuid()).getName();
        return name != null ? name : data.getUuid().toString().substring(0, 8);
    }

    /**
     * Returns an immutable snapshot of the cached board.
     */
    public List<PlayerData> getBoard(LeaderboardType type) {
        return cached.getOrDefault(type, List.of());
    }
}
