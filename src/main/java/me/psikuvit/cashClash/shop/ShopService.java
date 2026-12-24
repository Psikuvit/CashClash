package me.psikuvit.cashClash.shop;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.kit.KitService;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.player.PurchaseRecord;
import me.psikuvit.cashClash.shop.items.ArmorItem;
import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.shop.items.Purchasable;
import me.psikuvit.cashClash.shop.items.WeaponItem;
import me.psikuvit.cashClash.shop.items.UtilityItem;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.ArmorSlot;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.items.ItemFactory;
import me.psikuvit.cashClash.util.items.ItemSelectionUtils;
import me.psikuvit.cashClash.util.items.ItemUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Service class for handling shop-related operations.
 */
public class ShopService {

    private final GameManager gameManager;
    private final ItemFactory itemFactory;

    public ShopService(GameManager gameManager, ItemFactory itemFactory) {
        this.gameManager = gameManager;
        this.itemFactory = itemFactory;
    }

    public long calculateTotalPrice(Player player, Purchasable item, int quantity) {
        return DiscountService.getFinalPrice(player, item, quantity);
    }

    public void processPurchase(Player player, Purchasable item, int quantity, long totalPrice) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp == null) return;

        // Block fully-capped utility items before coins ever get deducted, so a blocked
        // purchase doesn't also show a "Purchase successful" receipt that just gets refunded
        if (item instanceof UtilityItem utilityItem && isUtilityCapReached(player, utilityItem)) {
            return;
        }

        // Regular totems and Totems of Haunting share one combined cap of 2 - buying either
        // counts against both.
        if ((item == UtilityItem.TOTEM || item == CustomItem.TOTEM_OF_HAUNTING) && isTotemCapReached(player)) {
            return;
        }

        if (item instanceof CustomArmorItem customArmor && isCustomArmorAlreadyOwned(player, customArmor)) {
            return;
        }

        deductCoins(player, totalPrice);
        giveItemToPlayer(player, ccp, item, quantity, totalPrice);
    }

    /**
     * Check (and message/sound) the 8-web cap - the only hard-capped utility item. Every other
     * UtilityItem (leaves, water/lava buckets, arrows, wind charges, ...) is freely repurchasable
     * and has no ownership cap here. Bulk purchases that straddle the cap are still handled in
     * giveItemToPlayer.
     */
    private boolean isUtilityCapReached(Player player, UtilityItem utilityItem) {
        if (utilityItem != UtilityItem.COBWEB) return false;
        if (countMaterial(player, utilityItem.getMaterial()) < 8) return false;

        Messages.send(player, "listener.max-webs-reached");
        SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
        return true;
    }

    /**
     * Mini totems (UtilityItem.TOTEM) and Totems of Haunting (CustomItem.TOTEM_OF_HAUNTING)
     * share one combined cap of 2 owned at once - owning one counts against the other. Counted
     * by PDC identity, not material: UtilityItem.TOTEM is a plain FEATHER (so the pack's
     * "mini_totem" texture applies), the same base material CustomItem.HUNTERS_MARK uses, so a
     * raw material count would double-count against an unrelated item. Public because CustomItem
     * purchases (Totem of Haunting) go through AbstractShopCategoryGui#handleCustomItemPurchase,
     * a separate path from processPurchase() above that needs to check this itself rather than
     * going through it.
     */
    public boolean isTotemCapReached(Player player) {
        int combined = countUtilityItem(player, UtilityItem.TOTEM)
                + countCustomItem(player, CustomItem.TOTEM_OF_HAUNTING);
        if (combined < 2) return false;

        Messages.send(player, "listener.max-totems-reached");
        SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
        return true;
    }

    /**
     * Whether the player already carries as many Overdrive Potions as they're allowed
     * ({@code custom-items.overdrive-potion.max-carried}), telling them so if they do.
     */
    public boolean isOverdriveCapReached(Player player) {
        int max = CashClashPlugin.getInstance().getItemsConfig().getOverdriveMaxCarried();
        if (countCustomItem(player, CustomItem.OVERDRIVE_POTION) < max) return false;

        Messages.send(player, "customitem.max-overdrive", "max", String.valueOf(max));
        SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
        return true;
    }

    /**
     * A player may only ever own one of a given custom armor piece/set - same cap as
     * {@code CustomItem.INVIS_CLOAK} (see {@code AbstractShopCategoryGui
     * #handleCustomItemPurchase}). Public because full-set purchases go through
     * {@code ArmorCategoryGui#handleArmorSetPurchase}, a separate path from processPurchase()
     * above that needs to check this itself, same reason {@link #isTotemCapReached} is public.
     */
    public boolean isCustomArmorAlreadyOwned(Player player, CustomArmorItem item) {
        if (item.isPartOfSet()) {
            for (CustomArmorItem piece : item.getArmorSet().getPieces()) {
                if (ownsCustomArmorPiece(player, piece)) {
                    Messages.send(player, "customitem.max-one-armor-set");
                    SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                    return true;
                }
            }
            return false;
        }

        if (ownsCustomArmorPiece(player, item)) {
            Messages.send(player, "customitem.max-one-armor-piece");
            SoundUtils.play(player, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return true;
        }
        return false;
    }

    private boolean ownsCustomArmorPiece(Player player, CustomArmorItem piece) {
        for (ItemStack is : player.getInventory().getContents()) {
            if (is != null && PDCDetection.getCustomArmor(is) == piece) return true;
        }
        for (ItemStack is : player.getInventory().getArmorContents()) {
            if (is != null && PDCDetection.getCustomArmor(is) == piece) return true;
        }
        return false;
    }

    private int countMaterial(Player player, Material material) {
        int count = 0;
        for (ItemStack is : player.getInventory().getContents()) {
            if (is != null && is.getType() == material) {
                count += is.getAmount();
            }
        }
        return count;
    }

    private int countUtilityItem(Player player, UtilityItem item) {
        int count = 0;
        for (ItemStack is : player.getInventory().getContents()) {
            if (is != null && PDCDetection.getUtility(is) == item) {
                count += is.getAmount();
            }
        }
        return count;
    }

    private int countCustomItem(Player player, CustomItem item) {
        int count = 0;
        for (ItemStack is : player.getInventory().getContents()) {
            if (is != null && PDCDetection.getCustomItem(is) == item) {
                count += is.getAmount();
            }
        }
        return count;
    }

    public void refund(Player player, long amount) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp != null) {
            ccp.addCoinsSilently(amount);
            Messages.send(player, "shop.refunded",
                "amount", String.format("%,d", amount));
            SoundUtils.play(player, Sound.ENTITY_VILLAGER_YES, 1.0f, 1.0f);
        }
    }

    public void processRefund(Player player, PurchaseRecord record) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp == null) return;

        ccp.removePurchase(record);
        Messages.debug(player, DebugCategory.SHOP, "Undo " + record.quantity() + "x " + record.item().name() + " for $" + record.price()
                + (record.isSetPurchase() ? " (whole set)" : "")
                + (record.replacedItem() != null ? ", giving back " + record.replacedItem().getType() : "")
                + (record.displacedItem() != null ? ", giving back " + record.displacedItem().getType() : ""));

        refund(player, record.price());

        // Handle set purchase refunds
        if (record.isSetPurchase()) {
            PlayerInventory inv = player.getInventory();
            for (CustomArmorItem piece : record.getSetItemsSafe()) {
                removeSetPiece(player, inv, piece);
            }

            // Restore all replaced set items
            // Custom armor pieces were moved to inventory during purchase, so we need to:
            // 1. Find them in inventory
            // 2. Remove from inventory
            // 3. Re-equip them
            restoreReplacedSetItemsFromInventory(player, record.getReplacedSetItemsSafe());
            Messages.send(player, "shop.set-purchase-undone",
                "amount", String.format("%,d", record.price()));
        } else {
            boolean removed = ItemUtils.removeItemFromPlayer(player, record.item().name(), record.quantity());

            if (record.replacedItem() != null) {
                // Restore the previous purchased item
                restoreReplacedItem(player, record);
                Messages.send(player, "shop.purchase-undone",
                    "amount", String.format("%,d", record.price()));
            } else if (record.displacedItem() != null) {
                player.getInventory().addItem(record.displacedItem());
                Messages.send(player, "shop.purchase-undone",
                    "amount", String.format("%,d", record.price()));
                if (!removed) {
                    Messages.send(player, "shop.purchase-undone-item-not-found");
                }
            } else {
                // No purchased item to restore - restore round 1 starter gear if applicable
                restoreStarterGear(player, record.item());
                Messages.send(player, "shop.purchase-undone",
                    "amount", String.format("%,d", record.price()));
                if (!removed) {
                    Messages.send(player, "shop.purchase-undone-item-not-found");
                }
            }
        }

        KitService.restoreStarterArmor(player);

        SoundUtils.play(player, Sound.ENTITY_ITEM_PICKUP, 1.0f, 0.5f);
    }

    /**
     * Restore replaced set items from inventory (for custom armor) or directly equip (for vanilla armor).
     * Custom armor was moved to inventory during purchase, so we find it there.
     * Vanilla armor was tracked but not in inventory, so we equip it directly.
     */
    private void restoreReplacedSetItemsFromInventory(Player player, Map<ArmorSlot, ItemStack> replacedItems) {
        PlayerInventory inv = player.getInventory();

        for (Map.Entry<ArmorSlot, ItemStack> entry : replacedItems.entrySet()) {
            ItemStack item = entry.getValue();
            if (item == null || item.getType() == Material.AIR) continue;

            ArmorSlot slot = entry.getKey();

            if (PDCDetection.isCustomArmorItem(item)) {
                // Custom armor is in player's inventory - find and remove it, then equip
                String itemId = PDCDetection.getAnyShopTag(item);

                // Find and remove from inventory
                findAndRemove(inv, itemId);
            }

            // Equip the armor (either custom from inventory or vanilla)
            switch (slot) {
                case HELMET -> inv.setHelmet(item);
                case CHESTPLATE -> inv.setChestplate(item);
                case LEGGINGS -> inv.setLeggings(item);
                case BOOTS -> inv.setBoots(item);
            }
        }
    }

    /**
     * Takes one piece of a refunded set off the player wherever it is - its armor slot, the
     * hotbar, the rest of the inventory or the off hand.
     */
    private void removeSetPiece(Player player, PlayerInventory inv, CustomArmorItem piece) {
        ArmorSlot slot = ItemUtils.getArmorSlot(piece.getMaterial());
        ItemStack worn = slot == null ? null : switch (slot) {
            case HELMET -> inv.getHelmet();
            case CHESTPLATE -> inv.getChestplate();
            case LEGGINGS -> inv.getLeggings();
            case BOOTS -> inv.getBoots();
        };
        if (worn != null && PDCDetection.getCustomArmor(worn) == piece) {
            switch (slot) {
                case HELMET -> inv.setHelmet(null);
                case CHESTPLATE -> inv.setChestplate(null);
                case LEGGINGS -> inv.setLeggings(null);
                case BOOTS -> inv.setBoots(null);
            }
            return;
        }
        for (int i = 0; i < inv.getSize(); i++) {
            if (PDCDetection.getCustomArmor(inv.getItem(i)) != piece) continue;
            inv.setItem(i, null);
            Messages.debug(player, DebugCategory.SHOP,"Set refund took " + piece.name() + " from inventory slot " + i);
            return;
        }
        Messages.debug(player, DebugCategory.SHOP,"Set refund couldn't find " + piece.name() + " on " + player.getName());
    }

    private void findAndRemove(PlayerInventory inv, String itemId) {
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack invItem = inv.getItem(i);
            if (invItem == null || invItem.getType().isAir()) continue;

            String invItemId = PDCDetection.getAnyShopTag(invItem);
            if (itemId != null && itemId.equals(invItemId)) {
                inv.setItem(i, null);
                break;
            }
        }
    }

    private void restoreStarterGear(Player player, Purchasable item) {
        Material material = item.getMaterial();
        String matName = material.name();

        // Check if this was an armor piece - restore round 1 starter armor
        if (matName.endsWith("HELMET")) {
            ItemStack starterHelmet = new ItemStack(Material.LEATHER_HELMET);
            ItemMeta meta = starterHelmet.getItemMeta();
            if (meta != null) {
                meta.setUnbreakable(true);
                starterHelmet.setItemMeta(meta);
            }
            player.getInventory().setHelmet(starterHelmet);
        } else if (matName.endsWith("CHESTPLATE")) {
            player.getInventory().setChestplate(new ItemStack(Material.GOLDEN_CHESTPLATE));
        } else if (matName.endsWith("LEGGINGS")) {
            player.getInventory().setLeggings(new ItemStack(Material.GOLDEN_LEGGINGS));
        } else if (matName.endsWith("BOOTS")) {
            player.getInventory().setBoots(new ItemStack(Material.GOLDEN_BOOTS));
        }
        // Check if this was a sword/axe - restore the starting tools
        else if (matName.contains("SWORD")) {
            player.getInventory().addItem(new ItemStack(Material.STONE_SWORD));
        } else if (matName.contains("AXE") && !matName.contains("PICKAXE")) {
            player.getInventory().addItem(new ItemStack(Material.WOODEN_AXE));
        }
    }

    /**
     * Check if a player can afford a purchase.
     *
     * @param player The player making the purchase.
     * @param cost   The cost of the purchase.
     * @return True if the player can afford the purchase, false otherwise.
     */
    public boolean canAfford(Player player, long cost) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        return ccp != null && ccp.getCoins() >= cost;
    }

    /**
     * Whether a player can buy from the shop: in a game, or in the practice range.
     */
    public boolean canShop(Player player) {
        return gameManager.getPlayerSession(player) != null
                || CashClashPlugin.getInstance().getPracticeRangeManager().isPracticing(player);
    }

    /**
     * The round a purchase counts toward: the game's current round, or in the practice range and
     * duels the final round, so nothing is still locked behind an earlier one.
     */
    public int getShopRound(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session != null && !session.isDuel()) return session.getCurrentRound();
        return CashClashPlugin.getInstance().getConfigManager().getTotalRounds();
    }

    /**
     * Whether a player's shop sells every mythic, one of each per player: in the practice range
     * and in OP duels.
     */
    public boolean sellsEveryMythic(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        return session != null ? session.isDuel() && session.getDuelMode().sellsMythics()
                : CashClashPlugin.getInstance().getPracticeRangeManager().isPracticing(player);
    }

    /**
     * The mythics a player has bought where the shop {@link #sellsEveryMythic}.
     */
    public Set<MythicItem> getBoughtMythics(Player player) {
        Set<MythicItem> bought = EnumSet.noneOf(MythicItem.class);
        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp == null) return bought;
        for (PurchaseRecord record : ccp.getPurchaseHistory()) {
            if (record.item() instanceof MythicItem mythic) bought.add(mythic);
        }
        return bought;
    }

    private void restoreReplacedItem(Player player, PurchaseRecord record) {
        Purchasable item = record.item();
        ItemStack replacedItem = record.replacedItem();

        if (item instanceof ArmorItem || item instanceof CustomArmorItem) {
            // If the replaced item was custom armor, it's in inventory - find and remove it first
            if (PDCDetection.isCustomArmorItem(replacedItem)) {
                String itemId = PDCDetection.getAnyShopTag(replacedItem);
                PlayerInventory inv = player.getInventory();

                // Find and remove from inventory
                findAndRemove(inv, itemId);
            }
            // Now equip the replaced item
            ItemUtils.equipArmorOrReplace(player, replacedItem);
        } else if (item.getCategory() == ShopCategory.WEAPONS) {
            ItemUtils.replaceBestMatchingTool(player, record.replacedItem());
        } else {
            player.getInventory().addItem(record.replacedItem());
        }
    }

    private void giveItemToPlayer(Player player, CashClashPlayer ccp, Purchasable item, int quantity, long totalPrice) {
        int giveQty = Math.max(1, quantity);

        int round = getShopRound(player);
        Messages.debug(player, DebugCategory.SHOP, "Bought " + giveQty + "x " + item.name() + " for $" + totalPrice + " in round " + round);

        switch (item) {
            case UtilityItem utilityItem when utilityItem == UtilityItem.COBWEB -> {
                // The fully-capped case is blocked earlier in processPurchase(); this only
                // handles a bulk purchase that straddles the 8-web cap.
                int currentWebs = countMaterial(player, Material.COBWEB);
                int canGive = Math.min(giveQty, 8 - currentWebs);
                ItemStack stack = itemFactory.createGameplayItem(item);
                stack.setAmount(canGive);
                player.getInventory().addItem(stack);
                ccp.addPurchase(new PurchaseRecord(item, canGive, totalPrice, round));

                if (canGive < giveQty) {
                    long refundAmount = (totalPrice / giveQty) * (giveQty - canGive);
                    refund(player, refundAmount);
                }
            }
            case CustomArmorItem customArmor -> {
                // Check if this is part of a set (Deathmauler, Dragon, Flamebringer, Investor)
                if (customArmor.isPartOfSet()) {
                    // Handle full set purchase - track all replaced items
                    List<CustomArmorItem> setPieces = customArmor.getArmorSet().getPieces();
                    Map<ArmorSlot, ItemStack> replacedSetItems = new EnumMap<>(ArmorSlot.class);

                    for (CustomArmorItem piece : setPieces) {
                        // Get replaced item before equipping
                        ArmorSlot slot = ItemUtils.getArmorSlot(piece.getMaterial());
                        ItemStack currentArmor = ItemUtils.getCurrentArmorInSlot(player, slot);

                        if (currentArmor != null && currentArmor.getType() != Material.AIR) {
                            // Check if it's custom armor (purchased item with custom armor tag)
                            if (PDCDetection.isCustomArmorItem(currentArmor)) {
                                // Custom armor goes to inventory
                                replacedSetItems.put(slot, currentArmor.clone());
                                ItemUtils.returnItemToInventoryOrDrop(player, currentArmor.clone());
                            } else if (PDCDetection.getAnyShopTag(currentArmor) != null) {
                                if (DiscountService.keptOverSetPiece(currentArmor, piece)) {
                                    // Better than the set piece: kept, not traded in
                                    ItemUtils.returnItemToInventoryOrDrop(player, currentArmor.clone());
                                } else {
                                    // Purchased vanilla armor (iron/diamond) - track but don't return to inventory
                                    replacedSetItems.put(slot, currentArmor.clone());
                                }
                            }
                        }

                        // Equip the set piece
                            itemFactory.createAndEquipCustomArmor(player, piece);
                    }

                    // Create set purchase record with all replaced items
                    ccp.addPurchase(new PurchaseRecord(setPieces.getFirst(), totalPrice, round, replacedSetItems, setPieces));

                    SoundUtils.play(player, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
                } else {
                    // Individual custom armor piece (Bunny Shoes, Bullseye Pants, Guardian's Vest)
                    ArmorSlot slot = ItemUtils.getArmorSlot(customArmor.getMaterial());
                    ItemStack currentArmor = ItemUtils.getCurrentArmorInSlot(player, slot);
                    ItemStack replacedItem = null;

                    if (currentArmor != null && currentArmor.getType() != Material.AIR) {
                        // Check if it's custom armor - return to inventory
                        if (PDCDetection.isCustomArmorItem(currentArmor)) {
                            replacedItem = currentArmor;
                            ItemUtils.returnItemToInventoryOrDrop(player, currentArmor.clone());
                        } else if (PDCDetection.getAnyShopTag(currentArmor) != null) {
                            if (ItemSelectionUtils.rankMaterial(currentArmor.getType()) > ItemSelectionUtils.rankMaterial(customArmor.getMaterial())) {
                                // A better piece than the one bought is kept, not traded in
                                ItemUtils.returnItemToInventoryOrDrop(player, currentArmor.clone());
                            } else {
                                // Purchased vanilla armor - track but don't return (disappears)
                                replacedItem = currentArmor;
                            }
                        }
                    }

                    // Equip the custom armor
                    itemFactory.createAndEquipCustomArmor(player, customArmor);

                    cachePurchase(player, ccp, new PurchaseRecord(item, 1, totalPrice, replacedItem, round));
                }
            }
            case ArmorItem ignored -> {
                // Normal/upgradable armor (Iron, Diamond)
                ItemStack armorItem = itemFactory.createGameplayItem(item);

                // Get current armor before replacing
                ArmorSlot slot = ItemUtils.getArmorSlot(armorItem.getType());
                ItemStack currentArmor = ItemUtils.getCurrentArmorInSlot(player, slot);
                ItemStack replacedItem = null;

                // Track replaced item if it was a purchased item
                if (currentArmor != null && currentArmor.getType() != Material.AIR &&
                        PDCDetection.getAnyShopTag(currentArmor) != null) {
                    replacedItem = currentArmor.clone();

                    // If replacing custom armor piece with normal armor, return it to inventory
                    if (PDCDetection.isCustomArmorItem(currentArmor)) {
                        ItemUtils.returnItemToInventoryOrDrop(player, replacedItem);
                    }
                }

                // Equip the armor
                ItemUtils.equipArmorOrReplace(player, armorItem);

                cachePurchase(player, ccp, new PurchaseRecord(item, 1, totalPrice, replacedItem, round));
            }
            case WeaponItem ignored -> {
                ItemStack weaponItem = itemFactory.createGameplayItem(item);

                if (ItemSelectionUtils.isSpecialWeapon(weaponItem)) {
                    Material highestTaken = item == WeaponItem.SOUL_KATANA && DiscountService.soulKatanaTakesDiamondSword()
                            ? Material.DIAMOND_SWORD : weaponItem.getType();
                    ItemStack displacedItem = ItemSelectionUtils.removeOutclassedMatches(player.getInventory(), weaponItem, highestTaken);
                    player.getInventory().addItem(weaponItem);
                    cachePurchase(player, ccp, PurchaseRecord.displacing(item, totalPrice, round, displacedItem));
                } else {
                    ItemStack replacedItem = replaceWeaponInInventory(player, weaponItem);
                    cachePurchase(player, ccp, new PurchaseRecord(item, 1, totalPrice, replacedItem, round));
                }
            }
            default -> {
                // Skip mythic items - they are handled by MythicCategoryGui
                if (item instanceof me.psikuvit.cashClash.shop.items.MythicItem) {
                    ccp.addPurchase(new PurchaseRecord(item, giveQty, totalPrice, round));
                    return; // MythicCategoryGui will handle giving the actual item
                }

                // Other items - just add to inventory
                ItemStack stack = itemFactory.createGameplayItem(item);
                stack.setAmount(giveQty);
                player.getInventory().addItem(stack);
                ccp.addPurchase(new PurchaseRecord(item, giveQty, totalPrice, round));

                Messages.send(player, "shop.purchased-quantity",
                    "item_name", item.getDisplayName(),
                    "quantity", String.valueOf(giveQty),
                    "price", String.format("%,d", totalPrice));
                SoundUtils.play(player, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
            }
        }

        KitService.restoreStarterArmor(player);
    }

    private void cachePurchase(Player player, CashClashPlayer ccp, PurchaseRecord record) {
        ccp.addPurchase(record);

        Messages.send(player, "shop.purchased",
            "item_name", record.item().getDisplayName(),
            "price", String.format("%,d", record.price()));
        SoundUtils.play(player, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
    }

    /**
     * Replace an ordinary weapon in the player's inventory with a new one.
     * Finds the matching weapon category (sword/axe) and replaces it.
     * The old weapon is discarded (not returned to inventory).
     *
     * @param player The player
     * @param newWeapon The new weapon to give
     * @return The replaced item (for PurchaseRecord tracking), null if nothing was replaced
     */
    private ItemStack replaceWeaponInInventory(Player player, ItemStack newWeapon) {
        PlayerInventory inv = player.getInventory();
        Material newType = newWeapon.getType();

        // Find matching weapon slot
        int bestSlot = ItemSelectionUtils.findBestMatchingToolSlot(inv, newType);

        if (bestSlot != -1) {
            ItemStack existing = inv.getItem(bestSlot);
            if (existing != null) {
                ItemStack oldItem = existing.clone();
                inv.setItem(bestSlot, newWeapon);
                return oldItem;
            }
        }

        // No matching weapon found, just add to inventory
        inv.addItem(newWeapon);
        return null;
    }

    public void deductCoins(Player player, long cost) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        if (ccp != null) {
            ccp.deductCoins(cost);
            Messages.debug(player, DebugCategory.SHOP, "Coins deducted: -" + cost + " (new balance=" + ccp.getCoins() + ")");
            SoundUtils.play(player, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        }
    }
}
