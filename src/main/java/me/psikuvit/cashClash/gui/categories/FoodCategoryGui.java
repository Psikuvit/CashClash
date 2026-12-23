package me.psikuvit.cashClash.gui.categories;

import me.psikuvit.cashClash.shop.ShopCategory;
import me.psikuvit.cashClash.shop.items.FoodItem;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Shop category GUI for food items.
 */
public class FoodCategoryGui extends AbstractShopCategoryGui {

    private static final String GUI_ID = "shop_food";

    // Separator column base slot
    private static final int SEPARATOR_COLUMN_BASE_SLOT = 24;

    public FoodCategoryGui(Player viewer) {
        super(GUI_ID, viewer, ShopCategory.FOOD);
    }

    @Override
    protected void populateItems() {
        // Special food
        setRowByPrice(19, 2, FoodItem.SPEED_CARROT, FoodItem.GOLDEN_CHICKEN, FoodItem.COOKIE_OF_LIFE,
                FoodItem.SUNSCREEN, FoodItem.CAN_OF_SPINACH);

        // Standard food
        setButton(25, createPurchasableButton(FoodItem.GOLDEN_APPLE, 1));
        setRowByPrice(29, 4, FoodItem.BREAD, FoodItem.STEAK, FoodItem.GOLDEN_CARROT);
        setButton(34, createPurchasableButton(FoodItem.ENCHANTED_GOLDEN_APPLE, 1));

        // Separator
        for (int i = 0; i < 2; i++) {
            setItem(SEPARATOR_COLUMN_BASE_SLOT + i * 9, createPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
        }
    }

    /**
     * Puts the items side by side from {@code firstSlot}, cheapest on the left.
     */
    private void setRowByPrice(int firstSlot, int quantity, FoodItem... items) {
        Arrays.sort(items, Comparator.comparingLong(FoodItem::getPrice));
        for (int i = 0; i < items.length; i++) setButton(firstSlot + i, createPurchasableButton(items[i], quantity));
    }
}
