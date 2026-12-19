package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.report.Report;
import me.psikuvit.cashClash.report.ReportCategory;
import me.psikuvit.cashClash.util.FormatUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Player reports (/report), saved to reports.yml. Every operator gets a chat message for each one:
 * online ones at once, the rest when they next join, and the ones who hid them (/hide reports)
 * once they unhide them.
 */
public class ReportManager implements Listener {

    private static final long JOIN_DELAY_TICKS = 40L;

    private final ConfigManager configManager;
    private final File file;
    private final List<Report> reports = new ArrayList<>();
    // How many of the reports each operator has been shown
    private final Map<UUID, Integer> seen = new HashMap<>();
    private final Set<UUID> hidden = new HashSet<>();

    public ReportManager(ConfigManager configManager) {
        this.configManager = configManager;
        this.file = new File(CashClashPlugin.getInstance().getDataFolder(), "reports.yml");
        load();
    }

    /**
     * Seconds until the player can report someone again, 0 when they can.
     */
    public int getCooldownSeconds(Player reporter) {
        long last = reports.stream()
                .filter(report -> report.reporter().equals(reporter.getUniqueId()))
                .mapToLong(Report::time)
                .max().orElse(0L);
        long left = last + configManager.getReportCooldownSeconds() * 1000L - System.currentTimeMillis();
        return left <= 0 ? 0 : (int) Math.ceil(left / 1000.0);
    }

    /**
     * Tells the player how long they still have to wait, if they do. Returns whether they do.
     */
    public boolean refuseOnCooldown(Player reporter) {
        int seconds = getCooldownSeconds(reporter);
        if (seconds <= 0) return false;
        Messages.send(reporter, "report.cooldown", "time", FormatUtils.formatTime(seconds));
        return true;
    }

    public void submit(Player reporter, OfflinePlayer reported, ReportCategory category, String description) {
        if (refuseOnCooldown(reporter)) return;

        String reportedName = reported.getName() == null ? reported.getUniqueId().toString() : reported.getName();
        reports.add(new Report(System.currentTimeMillis(), reporter.getUniqueId(), reporter.getName(),
                reported.getUniqueId(), reportedName, category, description));
        Messages.debug(reporter, DebugCategory.PLAYER, "reported " + reportedName + " for " + category);
        Messages.send(reporter, "report.sent", "player", reportedName, "category", category.getDisplayName());

        Bukkit.getOnlinePlayers().forEach(this::showNew);
        save();
    }

    /**
     * Flips whether the operator gets report messages; unhiding shows the ones they missed.
     */
    public void toggleHidden(Player operator) {
        boolean nowHidden = hidden.add(operator.getUniqueId());
        if (!nowHidden) hidden.remove(operator.getUniqueId());
        Messages.send(operator, nowHidden ? "report.hidden" : "report.unhidden");
        showNew(operator);
        save();
    }

    /**
     * Shows the latest reports, oldest first, so the newest ends up at the bottom of the chat.
     */
    public void showLatest(CommandSender sender) {
        if (reports.isEmpty()) {
            Messages.send(sender, "report.none");
            return;
        }
        Messages.send(sender, "report.latest-header");
        for (int i = Math.max(0, reports.size() - configManager.getReportsShown()); i < reports.size(); i++) {
            send(sender, i);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        SchedulerUtils.runTaskLater(() -> {
            if (player.isOnline() && showNew(player)) save();
        }, JOIN_DELAY_TICKS);
    }

    /**
     * Shows an operator the reports they haven't been shown yet. Returns whether there were any.
     */
    private boolean showNew(Player player) {
        if (!player.isOp() || hidden.contains(player.getUniqueId())) return false;
        int from = seen.getOrDefault(player.getUniqueId(), 0);
        for (int i = from; i < reports.size(); i++) {
            send(player, i);
        }
        seen.put(player.getUniqueId(), reports.size());
        return from < reports.size();
    }

    private void send(CommandSender sender, int index) {
        Report report = reports.get(index);
        List<Report> against = reports.subList(0, index + 1).stream()
                .filter(other -> other.reported().equals(report.reported()))
                .toList();
        long inCategory = against.stream().filter(other -> other.category() == report.category()).count();

        Messages.send(sender, "report.message",
                "reporter", report.reporterName(),
                "player", report.reportedName(),
                "category", report.category().getDisplayName(),
                "total", ordinal(against.size()),
                "category_total", ordinal((int) inCategory));
        if (!report.description().isEmpty()) {
            Messages.send(sender, "report.message-description",
                    "description", MiniMessage.miniMessage().escapeTags(report.description()));
        }
    }

    private static String ordinal(int number) {
        int lastTwo = number % 100;
        if (lastTwo >= 11 && lastTwo <= 13) return number + "th";
        return number + switch (number % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> entry : data.getMapList("reports")) {
            try {
                reports.add(new Report(((Number) entry.get("time")).longValue(),
                        UUID.fromString((String) entry.get("reporter")), (String) entry.get("reporter-name"),
                        UUID.fromString((String) entry.get("reported")), (String) entry.get("reported-name"),
                        ReportCategory.valueOf((String) entry.get("category")), (String) entry.get("description")));
            } catch (RuntimeException e) {
                CashClashPlugin.getInstance().getLogger().warning("Skipped an unreadable report in reports.yml: " + entry);
            }
        }
        ConfigurationSection seenSection = data.getConfigurationSection("seen");
        if (seenSection != null) {
            seenSection.getKeys(false).forEach(id -> seen.put(UUID.fromString(id), Math.min(seenSection.getInt(id), reports.size())));
        }
        data.getStringList("hidden").forEach(id -> hidden.add(UUID.fromString(id)));
    }

    private void save() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("reports", reports.stream().map(report -> Map.of(
                "time", report.time(),
                "reporter", report.reporter().toString(),
                "reporter-name", report.reporterName(),
                "reported", report.reported().toString(),
                "reported-name", report.reportedName(),
                "category", report.category().name(),
                "description", report.description())).toList());
        seen.forEach((id, count) -> data.set("seen." + id, count));
        data.set("hidden", hidden.stream().map(UUID::toString).toList());
        try {
            data.save(file);
        } catch (IOException e) {
            CashClashPlugin.getInstance().getLogger().severe("Failed to save reports.yml: " + e.getMessage());
        }
    }
}
