package me.psikuvit.cashClash.util.enums;

import java.util.Locale;

/**
 * The debug modes: each is switched on and off on its own (config.yml {@code debug.<mode>},
 * {@code /cc debug <mode>}) and logs under its own {@code [DEBUG:<MODE>]} tag.
 */
public enum DebugCategory {
    PLAYER, GAME, GAMEMODE, PAYLOAD, COMBAT, ITEMS, MYTHIC, ARMOR, COOLDOWN, ECONOMY, SHOP, GUI, ARENA, BLOCKS,
    SEQUENCE, LOBBY, PARTY, COMMAND, EFFECTS, CONFIG, STORAGE, SYSTEM;

    /**
     * The name it goes by in config.yml, messages.yml and the command.
     */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
