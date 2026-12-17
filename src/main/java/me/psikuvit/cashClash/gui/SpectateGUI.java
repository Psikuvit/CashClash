package me.psikuvit.cashClash.gui;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gui.builder.AbstractGui;
import me.psikuvit.cashClash.manager.game.SpectatorManager;
import me.psikuvit.cashClash.util.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The spectate villager's menu: one compass for each game being played, clicking it watches that
 * game.
 */
public class SpectateGUI extends AbstractGui {

    private static final String GUI_ID = "spectate";
    private static final int ROWS = 6;
    private static final int COLUMNS = 7;

    private SpectateGUI(Player viewer) {
        super(GUI_ID, viewer);
        setTitle(CashClashPlugin.getInstance().getMessagesConfig().getMessage("spectate.menu-title"));
        setRows(ROWS);
        setBorderMaterial(Material.GRAY_STAINED_GLASS_PANE);
    }

    public static void open(Player player) {
        new SpectateGUI(player).open();
    }

    @Override
    protected void build() {
        SpectatorManager spectatorManager = CashClashPlugin.getInstance().getSpectatorManager();
        List<GameSession> games = spectatorManager.getRunningGames();
        for (int i = 0; i < Math.min(games.size(), COLUMNS * (ROWS - 2)); i++) {
            GameSession game = games.get(i);
            int slot = 9 * (i / COLUMNS + 1) + i % COLUMNS + 1;
            setButton(slot, createCompass(spectatorManager, game), player -> {
                player.closeInventory();
                spectatorManager.watch(player, game);
            });
        }
    }

    private static ItemStack createCompass(SpectatorManager spectatorManager, GameSession game) {
        MessagesConfig messages = CashClashPlugin.getInstance().getMessagesConfig();
        String players = game.getPlayers().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .map(Player::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .collect(Collectors.joining(", "));

        List<Component> lore = new ArrayList<>();
        lore.add(Messages.parse(messages.getMessage("spectate.gamemode", "gamemode", game.getGamemode().getType().getDisplayName())));
        lore.addAll(Messages.wrapLines(messages.getMessage("spectate.players", "players", players)));

        ItemStack compass = new ItemStack(Material.COMPASS);
        compass.editMeta(meta -> {
            meta.displayName(Messages.parse(messages.getMessage("spectate.map", "map", spectatorManager.getMapName(game))));
            meta.lore(lore);
        });
        return compass;
    }
}
