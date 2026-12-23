package me.psikuvit.cashClash.gui.categories;

import me.psikuvit.cashClash.shop.ShopCategory;
import me.psikuvit.cashClash.shop.items.CustomItem;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Shop category GUI for custom items (grenades, bounce pads, etc.).
 */
public class CustomItemsCategoryGui extends AbstractShopCategoryGui {

    private static final String GUI_ID = "shop_custom_items";
    private static final int FIRST_SLOT = 20;
    private static final int ITEMS_PER_ROW = 5;

    public CustomItemsCategoryGui(Player viewer) {
        super(GUI_ID, viewer, ShopCategory.CUSTOM_ITEMS);
    }

    @Override
    protected void populateItems() {
        List<CustomItem> cheapestFirst = Stream.of(CustomItem.BLOOMING_ROSE, CustomItem.HUNTERS_MARK, CustomItem.TOTEM_OF_HAUNTING,
                        CustomItem.ICE_FAN, CustomItem.BOOMBOX, CustomItem.OVERDRIVE_POTION, CustomItem.BOUNCE_PAD,
                        CustomItem.RADIATING_LOTUS, CustomItem.INVIS_CLOAK, CustomItem.ORB_OF_GRAVITATION)
                .sorted(Comparator.comparingLong(CustomItem::getPrice)).toList();
        for (int i = 0; i < cheapestFirst.size(); i++) {
            setButton(FIRST_SLOT + i / ITEMS_PER_ROW * 9 + i % ITEMS_PER_ROW, createCustomItemButton(cheapestFirst.get(i)));
        }
    }
}
