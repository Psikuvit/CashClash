package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.gui.ReportGUI;
import me.psikuvit.cashClash.manager.player.ReportManager;
import me.psikuvit.cashClash.report.ReportCategory;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.view.AnvilView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The anvil an "Other" report's description is typed into. The client stops at 50 characters in
 * an anvil's bar, so a right-click on the result keeps what's typed and clears the bar for more,
 * up to {@code reports.max-description-characters}; a left click sends the report.
 */
public class ReportInputListener implements Listener {

    private static final int INPUT_SLOT = 0;
    private static final int BACK_SLOT = 1;
    private static final int RESULT_SLOT = 2;

    /**
     * @param written what the player has typed so far, without what's in the bar now
     */
    private record Draft(OfflinePlayer reported, String written, InventoryView view) {}

    private final ConfigManager configManager;
    private final ReportManager reportManager;
    private final Map<UUID, Draft> drafts = new HashMap<>();

    public ReportInputListener(ConfigManager configManager, ReportManager reportManager) {
        this.configManager = configManager;
        this.reportManager = reportManager;
    }

    public void open(Player player, OfflinePlayer reported, String written) {
        AnvilView view = MenuType.ANVIL.builder()
                .checkReachable(false)
                .title(Messages.parse(CashClashPlugin.getInstance().getMessagesConfig().getMessage("report.anvil-title")))
                .build(player);
        ItemStack paper = new ItemStack(Material.PAPER);
        paper.editMeta(meta -> meta.displayName(Component.empty()));
        drafts.put(player.getUniqueId(), new Draft(reported, written, view));
        view.getTopInventory().setItem(INPUT_SLOT, paper);
        view.getTopInventory().setItem(BACK_SLOT, ReportCategory.createItem(Material.BARRIER, "back"));
        player.openInventory(view);
    }

    @EventHandler
    public void onPrepare(PrepareAnvilEvent event) {
        Draft draft = draft(event.getView());
        if (draft == null) return;
        String text = text(draft);
        event.setResult(text.isEmpty() ? null : createSendItem(text));
        event.getView().setRepairCost(0);
    }

    private ItemStack createSendItem(String text) {
        ItemStack item = ReportCategory.createItem(Material.PAPER, "send",
                "description", MiniMessage.miniMessage().escapeTags(text));
        MessagesConfig messages = CashClashPlugin.getInstance().getMessagesConfig();
        List<Component> lore = new ArrayList<>(Objects.requireNonNullElse(item.lore(), List.of()));
        lore.add(Messages.parse(messages.getMessage("report.items.send.characters",
                "characters", String.valueOf(text.length()),
                "max", String.valueOf(configManager.getReportMaxDescriptionCharacters()))));
        lore.add(Messages.parse(messages.getMessage("report.items.send.more")));
        item.lore(lore);
        return item;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        Draft draft = draft(event.getView());
        if (draft == null || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);

        if (event.getRawSlot() == BACK_SLOT) {
            SchedulerUtils.runTask(() -> {
                player.closeInventory();
                ReportGUI.open(player, draft.reported());
            });
            return;
        }

        String text = text(draft);
        if (event.getRawSlot() != RESULT_SLOT || text.isEmpty()) return;
        // Closing a screen from inside its own click event leaves the client out of step
        SchedulerUtils.runTask(() -> {
            player.closeInventory();
            if (event.isRightClick()) {
                open(player, draft.reported(), text);
                return;
            }
            reportManager.submit(player, draft.reported(), ReportCategory.OTHER, text);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (draft(event.getView()) != null) event.setCancelled(true);
    }

    /**
     * Empties the anvil before it closes - what's left in one goes to the player.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onClose(InventoryCloseEvent event) {
        if (draft(event.getView()) == null) return;
        event.getView().getTopInventory().clear();
        drafts.remove(event.getPlayer().getUniqueId());
    }

    private Draft draft(InventoryView view) {
        Draft draft = drafts.get(view.getPlayer().getUniqueId());
        return draft != null && draft.view().getTopInventory().equals(view.getTopInventory()) ? draft : null;
    }

    private String text(Draft draft) {
        String typed = draft.view() instanceof AnvilView anvil ? anvil.getRenameText() : null;
        String text = (draft.written() + " " + (typed == null ? "" : typed.replace("§", ""))).trim();
        int max = configManager.getReportMaxDescriptionCharacters();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
