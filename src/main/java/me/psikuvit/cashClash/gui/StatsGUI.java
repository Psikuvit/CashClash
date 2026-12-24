package me.psikuvit.cashClash.gui;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.gui.builder.AbstractGui;
import me.psikuvit.cashClash.gui.builder.GuiButton;
import me.psikuvit.cashClash.storage.PlayerData;
import me.psikuvit.cashClash.util.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * GUI for displaying player statistics.
 * Fetches data from the database via PlayerDataManager.
 * Extends AbstractGui for consistent GUI implementation.
 */
public class StatsGUI extends AbstractGui {

    private static final String GUI_ID = "player_stats";
    private static final int[] SEPARATOR_SLOTS = {21, 23, 30, 32};
    private final Player target;
    private final PlayerData data;

    public StatsGUI(Player viewer, Player target) {
        super(GUI_ID, viewer);
        this.target = target;
        this.data = CashClashPlugin.getInstance().getPlayerDataManager().getData(target.getUniqueId());
        setTitle("<gold><bold>Player Statistics</bold></gold>");
        setRows(6);
        setFillMaterial(Material.GRAY_STAINED_GLASS_PANE);
    }

    /**
     * Open the stats GUI for a player, showing their own statistics.
     */
    public static void openStatsGUI(Player player) {
        openStatsGUI(player, player);
    }

    /**
     * Open the stats GUI showing another player's statistics.
     */
    public static void openStatsGUI(Player viewer, Player target) {
        new StatsGUI(viewer, target).open();
    }

    @Override
    protected void build() {
        setButton(4, createOverviewButton());

        setButton(20, createStatButton(Material.IRON_SWORD, "red", "Kills", data.getKills(),
                "Total enemies eliminated", "in all games played."));
        setButton(22, createStatButton(Material.EMERALD, "green", "Wins", data.getWins(),
                "Total games won", "with your team."));
        setButton(24, createStatButton(Material.EXPERIENCE_BOTTLE, "aqua", "Duel Wins", data.getDuelWins(),
                "Total duels won"));

        setButton(29, createStatButton(Material.SKELETON_SKULL, "dark_red", "Deaths", data.getDeaths(),
                "Total times eliminated", "in all games played."));
        setButton(31, createStatButton(Material.REDSTONE, "red", "Losses", data.getLosses(),
                "Total games lost", "against opponents."));
        setButton(33, createStatButton(Material.GLISTERING_MELON_SLICE, "gold", "Duel Losses", data.getDuelLosses(),
                "Total duels lost"));

        for (int slot : SEPARATOR_SLOTS) {
            setItem(slot, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
        }

        setCloseButton(49);
    }

    private GuiButton createOverviewButton() {
        ItemStack skull = CashClashPlugin.getInstance().getItemFactory().getGuiFactory().createPlayerHead(target,
                "<gold><bold>" + target.getName() + "'s Stats</bold></gold>",
                List.of(
                        "<gray>Total Games: <white>" + (data.getWins() + data.getLosses()) + "</white></gray>",
                        "",
                        "<yellow>View detailed stats below!</yellow>"));
        return GuiButton.of(skull);
    }

    private static GuiButton createStatButton(Material icon, String color, String name, int value, String... description) {
        List<Component> lore = Stream.concat(Stream.of(Component.<Component>empty()),
                Arrays.stream(description).map(line -> Messages.parse("<gray>" + line + "</gray>"))).toList();
        return GuiButton.of(icon, Messages.parse("<" + color + "><bold>" + name + ":</bold> <white>" + value + "</white></" + color + ">"), lore);
    }
}
