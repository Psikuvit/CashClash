package me.psikuvit.cashClash.gui;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.gui.builder.AbstractGui;
import me.psikuvit.cashClash.gui.builder.GuiButton;
import me.psikuvit.cashClash.manager.lobby.DuelManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DuelMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * The duels villager's menu: the two kit duels on the left, the two shop duels on the right.
 * Clicking one queues for it, or leaves its queue.
 */
public class DuelsGUI extends AbstractGui {

    private static final String GUI_ID = "duels";

    public DuelsGUI(Player viewer) {
        super(GUI_ID, viewer);
        setTitle(CashClashPlugin.getInstance().getMessagesConfig().getMessage("duels.menu.title"));
        setRows(3);
        setFillMaterial(Material.GRAY_STAINED_GLASS_PANE);
    }

    public static void open(Player player) {
        new DuelsGUI(player).open();
    }

    @Override
    protected void build() {
        setButton(11, createDuelButton(DuelMode.SWORD, Material.DIAMOND_SWORD));
        setButton(12, createDuelButton(DuelMode.UHC, Material.GOLDEN_APPLE));
        setItem(13, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
        setButton(14, createDuelButton(DuelMode.STANDARD, Material.IRON_AXE));
        setButton(15, createDuelButton(DuelMode.OP, Material.NETHERITE_AXE));
    }

    private GuiButton createDuelButton(DuelMode mode, Material material) {
        MessagesConfig messages = CashClashPlugin.getInstance().getMessagesConfig();
        DuelManager duels = CashClashPlugin.getInstance().getDuelManager();
        boolean queued = duels.getQueuedMode(viewer) == mode;

        ItemStack icon = new ItemStack(material);
        icon.editMeta(meta -> {
            meta.displayName(Messages.parse(messages.getMessage("duels.menu." + mode.getConfigKey() + "-name")));
            meta.lore(List.of(
                    Messages.parse(messages.getMessage("duels.menu." + mode.getConfigKey() + "-lore")),
                    Messages.parse(messages.getMessage("duels.menu.queued",
                            "current", String.valueOf(duels.getQueuedCount(mode)), "max", String.valueOf(mode.getPlayers()))),
                    Messages.parse(messages.getMessage(queued ? "duels.menu.click-leave" : "duels.menu.click-join"))));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return GuiButton.of(icon).onClick(player -> {
            player.closeInventory();
            duels.join(player, mode);
        });
    }
}
