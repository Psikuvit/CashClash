package me.psikuvit.cashClash.scoreboard.placeholder;

import me.psikuvit.cashClash.gamemode.impl.DuelGamemode;
import org.bukkit.entity.Player;

/**
 * Provides the duels' own placeholder: which duel it is.
 */
public class DuelPlaceholderProvider implements PlaceholderProvider {

    private final DuelGamemode gamemode;

    public DuelPlaceholderProvider(DuelGamemode gamemode) {
        this.gamemode = gamemode;
    }

    @Override
    public String getValue(String placeholder, Player player) {
        return handles(placeholder) ? gamemode.getMode().getDisplayName() : null;
    }

    @Override
    public boolean handles(String placeholder) {
        return placeholder.equals("duel");
    }
}
