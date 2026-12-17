package me.psikuvit.cashClash.gui.categories;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.gui.ShopGUI;
import me.psikuvit.cashClash.gui.builder.AbstractGui;
import me.psikuvit.cashClash.gui.builder.GuiButton;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.player.PurchaseRecord;
import me.psikuvit.cashClash.shop.ShopCategory;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.shop.items.Purchasable;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.items.ItemUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Abstract base class for shop category GUIs.
 * Provides common functionality for all shop categories.
 */
public abstract class AbstractShopCategoryGui extends AbstractGui {

    protected final ShopCategory category;

    protected AbstractShopCategoryGui(String guiId, Player viewer, ShopCategory category) {
        super(guiId, viewer);
        this.category = category;
        setTitle("<gold><bold>" + category.getDisplayName() + "</bold></gold>");
        setRows(6);
        setFillMaterial(Material.GRAY_STAINED_GLASS_PANE);
    }

    @Override
    protected void build() {
        populateItems();
        addBottomRow();
    }

    /**
     * Populate the category-specific items.
     * Subclasses must implement this to add their items.
     */
    protected abstract void populateItems();

    /**
     * Add the bottom row with back, undo, and coins display.
     */
    protected void addBottomRow() {
        // Back button
        setBackButton(45, p -> new ShopGUI(p).open());

        // Undo button
        setButton(49, GuiButton.of(CashClashPlugin.getInstance().getItemFactory().getGuiFactory().createUndoButton())
                .onClick(p -> handleUndoPurchase()));

        // Coins display
        long coins = getPlayerCoins();
        setButton(53, GuiButton.of(CashClashPlugin.getInstance().getItemFactory().getGuiFactory().createCoinDisplay(coins)));
    }

    /**
     * Get the player's current coin balance.
     */
    protected long getPlayerCoins() {
        CashClashPlayer ccp = getCashClashPlayer();
        return ccp != null ? ccp.getCoins() : 0;
    }

    /**
     * Get the CashClashPlayer for the viewer.
     */
    protected CashClashPlayer getCashClashPlayer() {
        return CashClashPlayer.from(viewer);
    }

    /**
     * Get the current game session.
     */
    protected GameSession getSession() {
        return CashClashPlugin.getInstance().getGameManager().getPlayerSession(viewer);
    }

    /**
     * Check if the player has a specific item in their inventory.
     */
    protected boolean hasItem(Material material) {
        for (ItemStack is : viewer.getInventory().getContents()) {
            if (is != null && is.getType() == material) {
                return true;
            }
        }
        for (ItemStack is : viewer.getInventory().getArmorContents()) {
            if (is != null && is.getType() == material) {
                return true;
            }
        }
        return false;
    }

    /**
     * Handle purchasing a standard purchasable item.
     */
    protected void handlePurchasableClick(Purchasable item, ClickType clickType) {
        if (!CashClashPlugin.getInstance().getShopService().canShop(viewer)) {
            Messages.send(viewer, "shop.must-be-in-game");
            viewer.closeInventory();
            return;
        }

        // Prevent purchases during buff selection phase
        GameSession sess = getSession();
        if (sess != null && sess.getState() == GameState.BUFF_SELECTION) {
            Messages.send(viewer, "gamestate.cannot-purchase-during-buff");
            SoundUtils.play(viewer, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        CashClashPlayer ccp = getCashClashPlayer();
        if (ccp == null) return;

        int qty = item.getInitialAmount();
        if (item.getCategory() == ShopCategory.UTILITY || item.getCategory() == ShopCategory.FOOD) {
            if (clickType.isShiftClick()) {
                qty = 10;
            }
        }

        long totalPrice = CashClashPlugin.getInstance().getShopService().calculateTotalPrice(viewer, item, qty);

        if (!CashClashPlugin.getInstance().getShopService().canAfford(viewer, totalPrice)) {
            Messages.send(viewer, "shop.not-enough-coins", "cost", String.format("%,d", totalPrice));
            SoundUtils.play(viewer, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        CashClashPlugin.getInstance().getShopService().processPurchase(viewer, item, qty, totalPrice);
        refresh();
    }

    /**
     * Undoes this round's most recent purchase from this category, whatever was bought from the
     * other categories since. A purchase whose item has since gone is passed over: a mythic can
     * take the weapon it was discounted by, so refunding that weapon would pay for it twice.
     */
    protected void handleUndoPurchase() {
        if (!CashClashPlugin.getInstance().getShopService().canShop(viewer)) {
            Messages.send(viewer, "generic.player-not-in-game");
            viewer.closeInventory();
            return;
        }

        CashClashPlayer ccp = getCashClashPlayer();
        if (ccp == null) return;

        PurchaseRecord rec = ccp.findLastPurchase(category, CashClashPlugin.getInstance().getShopService().getShopRound(viewer),
                purchase -> purchase.isSetPurchase() || ItemUtils.hasShopItem(viewer, purchase.item().name()));
        if (rec == null) {
            Messages.send(viewer, "shop.no-purchase-undo-category");
            SoundUtils.play(viewer, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        CashClashPlugin.getInstance().getShopService().processRefund(viewer, rec);
        refresh();
    }

    /**
     * Refresh this GUI (rebuild and reopen).
     */
    public void refresh() {
        open();
    }

    /**
     * Get the shop category for this GUI.
     */
    public ShopCategory getCategory() {
        return category;
    }

    /**
     * Create a purchasable button with click handler.
     */
    protected GuiButton createPurchasableButtonMaxed(Purchasable item, boolean maxed) {
        return createPurchasableButtonMaxed(item, maxed, "shop.max-tier-reached");
    }

    protected GuiButton createPurchasableButtonMaxed(Purchasable item, boolean maxed, String maxedMessageKey) {
        ItemStack itemStack = CashClashPlugin.getInstance().getItemFactory().createUpgradableGuiItem(item, maxed);
        return GuiButton.of(itemStack).onClick((p, clickType) -> {
            if (maxed) {
                Messages.send(p, maxedMessageKey);
                SoundUtils.play(p, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                return;
            }
            handlePurchasableClick(item, clickType);
        });
    }

    /**
     * Create a shop item button with click handler.
     */
    protected GuiButton createPurchasableButton(Purchasable item, int quantity) {
        ItemStack itemStack = CashClashPlugin.getInstance().getItemFactory().createGuiItem(viewer, item, quantity);
        return GuiButton.of(itemStack).onClick((p, clickType) -> handlePurchasableClick(item, clickType));
    }

    /**
     * Create a button for a custom item with its unique purchase flow.
     */
    protected GuiButton createCustomItemButton(CustomItem item) {
        ItemStack itemStack = CashClashPlugin.getInstance().getItemFactory().getGuiFactory().createCustomItemIcon(item);
        return GuiButton.of(itemStack).onClick(p -> handleCustomItemPurchase(item));
    }

    /**
     * Handle purchasing a custom item (owner-tracked, limit checks).
     */
    protected void handleCustomItemPurchase(CustomItem type) {
        if (!CashClashPlugin.getInstance().getShopService().canShop(viewer)) {
            Messages.send(viewer, "shop.must-be-in-game");
            viewer.closeInventory();
            return;
        }

        CashClashPlayer ccp = getCashClashPlayer();
        if (ccp == null) return;

        // Check if trying to buy more than 1 invisibility cloak per round
        if (type == CustomItem.INVIS_CLOAK) {
            // Check if player already has an invis cloak in inventory
            int cloakCount = 0;
            for (ItemStack item : viewer.getInventory().getContents()) {
                if (item != null && PDCDetection.getCustomItem(item) == CustomItem.INVIS_CLOAK) {
                    cloakCount++;
                }
            }
            if (cloakCount > 0) {
                Messages.send(viewer, "customitem.max-one-cloak");
                SoundUtils.play(viewer, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                return;
            }
        }

        // Totem of Haunting shares its combined-cap-of-2 with regular totems (UtilityItem.TOTEM)
        // - that check lives in ShopService since it also gates the regular totem's own purchase
        // path (processPurchase), which this custom-item flow doesn't go through.
        if (type == CustomItem.TOTEM_OF_HAUNTING && CashClashPlugin.getInstance().getShopService().isTotemCapReached(viewer)) {
            return;
        }
        if (type == CustomItem.OVERDRIVE_POTION && CashClashPlugin.getInstance().getShopService().isOverdriveCapReached(viewer)) {
            return;
        }

        long price = type.getPrice();
        if (!CashClashPlugin.getInstance().getShopService().canAfford(viewer, price)) {
            Messages.send(viewer, "shop.not-enough-coins", "cost", String.format("%,d", price));
            SoundUtils.play(viewer, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        ItemStack customItem = CashClashPlugin.getInstance().getItemFactory().createCustomItem(type, viewer);
        ccp.addPurchase(new PurchaseRecord(type, 1, price, CashClashPlugin.getInstance().getShopService().getShopRound(viewer)));

        CashClashPlugin.getInstance().getShopService().deductCoins(viewer, price);
        viewer.getInventory().addItem(customItem);

        Messages.send(viewer, "shop.purchased", "item_name", type.getDisplayName(), "price", String.format("%,d", price));
        SoundUtils.play(viewer, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);

        refresh();
    }
}