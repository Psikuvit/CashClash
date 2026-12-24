package me.psikuvit.cashClash.manager.lobby;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.player.LeaderboardManager;
import me.psikuvit.cashClash.manager.player.LeaderboardManager.LeaderboardType;
import me.psikuvit.cashClash.manager.player.PlayerDataManager;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The leaderboards floating in the hub ({@code /cc leaderboard place}, leaderboards.yml): the top
 * players for everyone, and under them each viewer's own place, which only they see.
 */
public class LeaderboardDisplayManager implements Shutdownable {

    private static final double LINE_HEIGHT = 0.25;

    private static final class Board {
        private final String id;
        private final LeaderboardType type;
        private final Location at;
        private final Map<UUID, TextDisplay> ownLines = new HashMap<>();
        private TextDisplay top;

        private Board(String id, LeaderboardType type, Location at) {
            this.id = id;
            this.type = type;
            this.at = at;
        }
    }

    private final CashClashPlugin plugin;
    private final ConfigManager configManager;
    private final MessagesConfig messages;
    private final LeaderboardManager leaderboardManager;
    private final PlayerDataManager playerDataManager;
    private final File file;
    private final YamlConfiguration data;
    private final List<Board> boards = new ArrayList<>();
    private BukkitTask task;

    public LeaderboardDisplayManager(CashClashPlugin plugin) {
        this.plugin = plugin;
        this.configManager = plugin.getConfigManager();
        this.messages = plugin.getMessagesConfig();
        this.leaderboardManager = plugin.getLeaderboardManager();
        this.playerDataManager = plugin.getPlayerDataManager();
        this.file = new File(plugin.getDataFolder(), "leaderboards.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    public void start() {
        ConfigurationSection saved = data.getConfigurationSection("boards");
        if (saved != null) {
            for (String id : saved.getKeys(false)) {
                LeaderboardType type = LeaderboardType.fromString(saved.getString(id + ".type"));
                Location at = LocationUtils.deserializeLocation(saved.getConfigurationSection(id + ".loc"));
                if (type != null && at != null && at.getWorld() != null) add(new Board(id, type, at));
            }
        }
        task = SchedulerUtils.runTaskTimer(this::update, 20L, 20L);
    }

    public void place(LeaderboardType type, Location at) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        data.set("boards." + id + ".type", type.getConfigKey());
        LocationUtils.serializeLocation(data, "boards." + id + ".loc", at);
        save();
        add(new Board(id, type, at));
        update();
    }

    /**
     * Removes the boards within {@code radius} blocks.
     *
     * @return how many there were
     */
    public int removeNear(Location near, double radius) {
        List<Board> found = boards.stream()
                .filter(board -> board.at.getWorld().equals(near.getWorld()) && board.at.distance(near) <= radius).toList();
        for (Board board : found) {
            data.set("boards." + board.id, null);
            despawn(board);
            boards.remove(board);
        }
        if (!found.isEmpty()) save();
        return found.size();
    }

    // Unsaved entities would be lost with their chunk, so it's kept loaded like the hub NPCs'
    private void add(Board board) {
        board.at.getChunk().addPluginChunkTicket(plugin);
        boards.add(board);
    }

    private void despawn(Board board) {
        if (board.top != null) board.top.remove();
        board.ownLines.values().forEach(TextDisplay::remove);
        board.ownLines.clear();
        boolean shared = boards.stream().anyMatch(other -> other != board && other.at.getChunk().equals(board.at.getChunk()));
        if (!shared) board.at.getChunk().removePluginChunkTicket(plugin);
    }

    private void update() {
        for (Board board : boards) {
            if (board.top == null || !board.top.isValid()) {
                board.top = spawn(board.at.clone().add(0, LINE_HEIGHT * configManager.getLeaderboardDisplayScale(), 0), true);
            }
            board.top.text(Messages.parse(topText(board.type)));

            List<Player> viewers = board.at.getWorld().getPlayers();
            board.ownLines.entrySet().removeIf(line -> {
                if (line.getValue().isValid() && viewers.stream().anyMatch(p -> p.getUniqueId().equals(line.getKey()))) return false;
                line.getValue().remove();
                return true;
            });
            for (Player viewer : viewers) {
                TextDisplay line = board.ownLines.computeIfAbsent(viewer.getUniqueId(), k -> spawn(board.at, false));
                // Also after a rejoin, which is a new player to show it to
                viewer.showEntity(plugin, line);
                int rank = leaderboardManager.getRank(board.type, viewer.getUniqueId());
                line.text(Messages.parse(entry("own-line", rank, viewer.getName(), board.type.format(playerDataManager.getData(viewer.getUniqueId())))));
            }
        }
    }

    private String topText(LeaderboardType type) {
        List<PlayerData> top = leaderboardManager.getBoard(type);
        List<String> lines = new ArrayList<>();
        lines.add(messages.getMessage("leaderboard.display.title-" + type.getConfigKey()));
        lines.add(messages.getMessage("leaderboard.display.subtitle"));
        for (int i = 0; i < configManager.getLeaderboardSize(); i++) {
            lines.add(i < top.size()
                    ? entry("line", i + 1, LeaderboardManager.nameOf(top.get(i)), type.format(top.get(i)))
                    : entry("line", i + 1, "-", "0"));
        }
        return String.join("<newline>", lines);
    }

    private String entry(String key, int rank, String name, String value) {
        return messages.getMessage("leaderboard.display." + key, "rank", String.valueOf(rank), "player_name", name, "value", value);
    }

    private TextDisplay spawn(Location at, boolean forEveryone) {
        return at.getWorld().spawn(at, TextDisplay.class, display -> {
            display.setPersistent(false);
            display.setVisibleByDefault(forEveryone);
            display.setBillboard(Display.Billboard.VERTICAL);
            display.setBackgroundColor(Color.fromARGB(0));
            display.setShadowed(true);
            display.setLineWidth(400);
            display.setBrightness(new Display.Brightness(15, 15));
            float scale = (float) configManager.getLeaderboardDisplayScale();
            display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
        });
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save leaderboards.yml", e);
        }
    }

    @Override
    public void shutdown() {
        if (task != null) task.cancel();
        boards.forEach(this::despawn);
        boards.clear();
    }
}
