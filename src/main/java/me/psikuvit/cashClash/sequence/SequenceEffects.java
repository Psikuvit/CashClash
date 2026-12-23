package me.psikuvit.cashClash.sequence;

import me.psikuvit.cashClash.CashClashPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import me.psikuvit.cashClash.player.CashClashPlayer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.time.Duration;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Reusable presentation helpers for {@link Sequence} steps: title display and temporary
 * blindness. Movement lock itself is enforced via {@code GameSession#isSequenceLocked()}
 * checked in {@code MoveListener}, not a potion effect.
 */
public final class SequenceEffects {

    private SequenceEffects() {
        throw new AssertionError("Nope.");
    }

    private static Title.Times defaultTimes() {
        var cfg = CashClashPlugin.getInstance().getConfigManager();
        return Title.Times.times(
                Duration.ofMillis(cfg.getDefaultTitleFadeInMs()),
                Duration.ofMillis(cfg.getDefaultTitleStayMs()),
                Duration.ofMillis(cfg.getDefaultTitleFadeOutMs()));
    }

    public static void showTitle(Collection<UUID> players, Component title, Component subtitle) {
        showTitle(players, title, subtitle, defaultTimes());
    }

    public static void showTitle(Collection<UUID> players, Component title, Component subtitle, Title.Times times) {
        Title displayTitle = Title.title(title, subtitle == null ? Component.empty() : subtitle, times);
        forEachOnline(players, p -> p.showTitle(displayTitle));
    }

    public static void clearTitle(Collection<UUID> players) {
        forEachOnline(players, Player::clearTitle);
    }

    /**
     * Blinds for as long as the sequence runs - it clears the blindness itself when it's over.
     */
    public static void applyBlindness(Collection<UUID> players) {
        forEachOnline(players, p -> CashClashPlayer.applyEffect(p, PotionEffectType.BLINDNESS, PotionEffect.INFINITE_DURATION, 0, false, false));
    }

    public static void clearBlindness(Collection<UUID> players) {
        forEachOnline(players, p -> CashClashPlayer.removeEffect(p, PotionEffectType.BLINDNESS));
    }

    private static void forEachOnline(Collection<UUID> players, Consumer<Player> action) {
        for (UUID uuid : players) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                action.accept(p);
            }
        }
    }
}
