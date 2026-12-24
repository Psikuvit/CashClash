package me.psikuvit.cashClash.kit;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.shop.items.FoodItem;
import me.psikuvit.cashClash.util.enums.DuelMode;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.Map;

/**
 * The fixed kits of the duels without a buy phase.
 */
public final class DuelKits {

    private DuelKits() {
        throw new AssertionError("Nope.");
    }

    public static void give(Player player, DuelMode mode) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        if (mode == DuelMode.SWORD) {
            giveSword(inventory);
        } else {
            giveUhc(inventory);
        }
    }

    private static void giveSword(PlayerInventory inventory) {
        inventory.setHelmet(enchanted(Material.DIAMOND_HELMET, Map.of(Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3)));
        inventory.setChestplate(enchanted(Material.DIAMOND_CHESTPLATE, Map.of(Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3)));
        inventory.setLeggings(enchanted(Material.DIAMOND_LEGGINGS, Map.of(Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3)));
        inventory.setBoots(enchanted(Material.DIAMOND_BOOTS, Map.of(Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3)));
        inventory.setItem(0, enchanted(Material.DIAMOND_SWORD, Map.of(Enchantment.UNBREAKING, 3)));
    }

    private static void giveUhc(PlayerInventory inventory) {
        Map<Enchantment, Integer> protection = Map.of(Enchantment.PROTECTION, 2);
        inventory.setHelmet(enchanted(Material.DIAMOND_HELMET, protection));
        inventory.setChestplate(enchanted(Material.DIAMOND_CHESTPLATE, protection));
        inventory.setLeggings(enchanted(Material.DIAMOND_LEGGINGS, protection));
        inventory.setBoots(enchanted(Material.DIAMOND_BOOTS, protection));
        inventory.setItemInOffHand(new ItemStack(Material.OAK_PLANKS, 64));

        ItemStack cookies = CashClashPlugin.getInstance().getItemFactory().createGameplayItem(FoodItem.COOKIE_OF_LIFE);
        cookies.setAmount(2);
        inventory.setItem(0, cookies);
        inventory.setItem(1, new ItemStack(Material.WATER_BUCKET));
        inventory.setItem(2, new ItemStack(Material.LAVA_BUCKET));
        inventory.setItem(3, enchanted(Material.DIAMOND_SWORD, Map.of(Enchantment.SHARPNESS, 3)));
        inventory.setItem(4, enchanted(Material.IRON_AXE, Map.of(Enchantment.EFFICIENCY, 2)));
        inventory.setItem(5, enchanted(Material.BOW, Map.of(Enchantment.POWER, 2)));
        inventory.setItem(6, new ItemStack(Material.COBWEB, 8));
        inventory.setItem(7, new ItemStack(Material.GOLDEN_APPLE, 6));
        inventory.setItem(8, new ItemStack(Material.COBBLESTONE, 64));
        inventory.setItem(9, new ItemStack(Material.ARROW, 15));
        inventory.setItem(11, new ItemStack(Material.WATER_BUCKET));
        inventory.setItem(29, new ItemStack(Material.WATER_BUCKET));
        inventory.setItem(34, enchanted(Material.IRON_PICKAXE, Map.of(Enchantment.EFFICIENCY, 2)));
        inventory.setItem(35, new ItemStack(Material.LAVA_BUCKET));
    }

    private static ItemStack enchanted(Material material, Map<Enchantment, Integer> enchantments) {
        ItemStack item = new ItemStack(material);
        item.addEnchantments(enchantments);
        return item;
    }
}
