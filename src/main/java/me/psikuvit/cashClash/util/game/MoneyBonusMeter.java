package me.psikuvit.cashClash.util.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * A gamemode's progress toward its money bonus: kill credit per key (a CTF carrier, a PTP team)
 * that pays the bonus each time it reaches the threshold, never carrying past it - a kill at 1.5
 * of 2 only fills it. Shown as a boss bar to whoever earns it, green, or red while the bonus pays
 * hearts (sudden death). A full bar stays full while the payout's visual plays, unless more credit
 * comes in first.
 *
 * @param <K> what the credit is counted for
 */
public final class MoneyBonusMeter<K> {

    private final GameSession session;
    private final double threshold;
    private final Supplier<Map<Player, K>> viewers;
    private final BooleanSupplier hearts;
    private final Map<K, Double> credit = new HashMap<>();
    private final Map<K, Long> fullUntil = new HashMap<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private BukkitTask task;

    /**
     * @param viewers who sees a bar right now, and whose credit it shows
     * @param hearts  whether the bonus pays hearts instead of money at the moment
     */
    public MoneyBonusMeter(GameSession session, double threshold, Supplier<Map<Player, K>> viewers, BooleanSupplier hearts) {
        this.session = session;
        this.threshold = Math.max(0.5, threshold);
        this.viewers = viewers;
        this.hearts = hearts;
    }

    public void start() {
        if (task != null) return;
        task = SchedulerUtils.runTaskTimer(this::refresh, 0L, 2L);
    }

    /**
     * Adds kill credit; true when it fills the meter, which then starts again from empty.
     */
    public boolean add(K key, double amount) {
        fullUntil.remove(key);
        double after = Math.min(threshold, credit.getOrDefault(key, 0.0) + amount);
        if (after < threshold) {
            credit.put(key, after);
            return false;
        }
        credit.put(key, 0.0);
        fullUntil.put(key, session.now() + CashClashPlugin.getInstance().getConfigManager().getMoneyBonusVisualMillis());
        return true;
    }

    /**
     * Empties every meter - the counts are per round.
     */
    public void reset() {
        credit.clear();
        fullUntil.clear();
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        reset();
        bars.forEach((uuid, bar) -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) player.hideBossBar(bar);
        });
        bars.clear();
    }

    private void refresh() {
        Map<Player, K> shown = viewers.get();
        boolean red = hearts.getAsBoolean();
        long now = session.now();

        bars.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && shown.containsKey(player)) return false;
            if (player != null) player.hideBossBar(entry.getValue());
            return true;
        });

        shown.forEach((player, key) -> {
            boolean full = fullUntil.getOrDefault(key, 0L) > now;
            double kills = full ? threshold : credit.getOrDefault(key, 0.0);
            float progress = (float) Math.min(1.0, kills / threshold);
            BossBar bar = bars.computeIfAbsent(player.getUniqueId(),
                    id -> BossBar.bossBar(Component.empty(), 0f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS));
            bar.color(red ? BossBar.Color.RED : BossBar.Color.GREEN);
            MessagesConfig messages = CashClashPlugin.getInstance().getMessagesConfig();
            bar.name(Messages.parse(messages.getMessage(red ? "money-bonus.heart-bar" : "money-bonus.bar")
                    + messages.getMessage("money-bonus.bar-kills", "kills", formatKills(kills), "needed", formatKills(threshold))));
            bar.progress(progress);
            player.showBossBar(bar);
        });
    }

    private static String formatKills(double kills) {
        return kills == Math.floor(kills) ? String.valueOf((int) kills) : String.valueOf(kills);
    }
}
