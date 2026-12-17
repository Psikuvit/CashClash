package me.psikuvit.cashClash.scoreboard.placeholder;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.gamemode.impl.PayloadGamemode;
import org.bukkit.entity.Player;

import java.util.Set;

/**
 * Provides Payload specific placeholders
 */
public class PayloadPlaceholderProvider implements PlaceholderProvider {

    private static final Set<String> SUPPORTED_PLACEHOLDERS = Set.of(
            "payload_checkpoint", "payload_checkpoints", "payload_progress", "payload_time_label", "payload_time",
            "payload_side");

    private final PayloadGamemode gamemode;

    public PayloadPlaceholderProvider(PayloadGamemode gamemode) {
        this.gamemode = gamemode;
    }

    @Override
    public String getValue(String placeholder, Player player) {
        return switch (placeholder) {
            case "payload_checkpoint" -> String.valueOf(gamemode.getCheckpoint());
            case "payload_checkpoints" -> String.valueOf(TemplateWorld.PAYLOAD_CHECKPOINTS);
            case "payload_progress" -> String.valueOf(gamemode.getProgressPercent());
            case "payload_time_label" -> CashClashPlugin.getInstance().getMessagesConfig().getRaw(
                    gamemode.isOvertime() ? "gamemode-payload.overtime-label" : "gamemode-payload.time-label");
            case "payload_time" -> gamemode.getTimerText();
            case "payload_side" -> CashClashPlugin.getInstance().getMessagesConfig().getRaw(
                    CashClashPlugin.getInstance().getGameManager().getPlayerSession(player) == null ? "gamemode-payload.side-spectator"
                            : gamemode.isAttacker(player) ? "gamemode-payload.side-attacker" : "gamemode-payload.side-defender");
            default -> null;
        };
    }

    @Override
    public boolean handles(String placeholder) {
        return SUPPORTED_PLACEHOLDERS.contains(placeholder);
    }
}
