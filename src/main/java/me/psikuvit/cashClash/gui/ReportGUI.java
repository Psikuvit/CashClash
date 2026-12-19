package me.psikuvit.cashClash.gui;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.gui.builder.AbstractGui;
import me.psikuvit.cashClash.report.ReportCategory;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * The /report menus: what kind of report it is, then either the gameplay reasons, a confirmation
 * (text chat) or the anvil a description is typed into (other).
 */
public class ReportGUI extends AbstractGui {

    private static final String GUI_ID = "report";
    private static final int FIRST_SLOT = 11;
    private static final int MIDDLE_SLOT = 13;
    private static final int BACK_SLOT = 18;
    private static final ReportCategory[] GAMEPLAY = {ReportCategory.CHEATING, ReportCategory.FEEDING,
            ReportCategory.BUG_ABUSE, ReportCategory.ATTIRE, ReportCategory.BOOSTING};

    private enum Screen { MAIN, GAMEPLAY, CONFIRM_TEXT_CHAT }

    private final OfflinePlayer reported;
    private final Screen screen;

    private ReportGUI(Player viewer, OfflinePlayer reported, Screen screen) {
        super(GUI_ID, viewer);
        this.reported = reported;
        this.screen = screen;
        setTitle(CashClashPlugin.getInstance().getMessagesConfig().getMessage("report.menu-title",
                "player", String.valueOf(reported.getName())));
        setRows(3);
        setFillMaterial(Material.GRAY_STAINED_GLASS_PANE);
    }

    public static void open(Player player, OfflinePlayer reported) {
        new ReportGUI(player, reported, Screen.MAIN).open();
    }

    @Override
    protected void build() {
        switch (screen) {
            case MAIN -> {
                setButton(FIRST_SLOT, ReportCategory.createItem(Material.DIAMOND_SWORD, "gameplay"),
                        player -> new ReportGUI(player, reported, Screen.GAMEPLAY).open());
                setItem(MIDDLE_SLOT - 1, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
                setButton(MIDDLE_SLOT, ReportCategory.TEXT_CHAT.createIcon(),
                        player -> new ReportGUI(player, reported, Screen.CONFIRM_TEXT_CHAT).open());
                setItem(MIDDLE_SLOT + 1, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
                setButton(MIDDLE_SLOT + 2, ReportCategory.OTHER.createIcon(),
                        player -> CashClashPlugin.getInstance().getReportInputListener().open(player, reported, ""));
            }
            case GAMEPLAY -> {
                for (int i = 0; i < GAMEPLAY.length; i++) {
                    ReportCategory category = GAMEPLAY[i];
                    setButton(FIRST_SLOT + i, category.createIcon(), player -> submit(player, category));
                }
            }
            case CONFIRM_TEXT_CHAT -> {
                setButton(MIDDLE_SLOT - 1, ReportCategory.createItem(Material.GREEN_WOOL, "confirm"),
                        player -> submit(player, ReportCategory.TEXT_CHAT));
                setItem(MIDDLE_SLOT, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
                setButton(MIDDLE_SLOT + 1, ReportCategory.createItem(Material.RED_WOOL, "cancel"), Player::closeInventory);
            }
        }
        if (screen != Screen.MAIN) {
            setButton(BACK_SLOT, ReportCategory.createItem(Material.BARRIER, "back"), player -> open(player, reported));
        }
    }

    private void submit(Player player, ReportCategory category) {
        player.closeInventory();
        CashClashPlugin.getInstance().getReportManager().submit(player, reported, category, "");
    }
}
