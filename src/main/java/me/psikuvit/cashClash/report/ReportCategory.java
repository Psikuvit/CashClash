package me.psikuvit.cashClash.report;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.util.Messages;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * What a player can be reported for with /report. The title and description are messages.yml's
 * {@code report.items.<key>}.
 */
public enum ReportCategory {
    TEXT_CHAT("text-chat", Material.PAPER),
    OTHER("other", Material.DRAGON_EGG),
    CHEATING("cheating", Material.IRON_SWORD),
    FEEDING("feeding", Material.COBWEB),
    BUG_ABUSE("bug-abuse", Material.EMERALD),
    ATTIRE("attire", Material.NAME_TAG),
    BOOSTING("boosting", Material.BEACON);

    private final String key;
    private final Material icon;

    ReportCategory(String key, Material icon) {
        this.key = key;
        this.icon = icon;
    }

    public String getDisplayName() {
        return CashClashPlugin.getInstance().getMessagesConfig().getMessage("report.items." + key + ".title");
    }

    public ItemStack createIcon() {
        return createItem(icon, key);
    }

    /**
     * A report menu item, named and described by {@code report.items.<key>}.
     */
    public static ItemStack createItem(Material material, String key, String... args) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            var messages = CashClashPlugin.getInstance().getMessagesConfig();
            meta.displayName(Messages.parse(messages.getMessage("report.items." + key + ".title", args)));
            meta.lore(Messages.wrapLines(messages.getMessage("report.items." + key + ".description", args)));
        });
        return item;
    }
}
