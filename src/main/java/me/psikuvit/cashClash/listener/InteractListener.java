package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.BouncePadHandler;
import me.psikuvit.cashClash.manager.items.custom.BoomboxHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.custom.GrenadeHandler;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.manager.items.custom.IceFanHandler;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.custom.MedicPouchHandler;
import me.psikuvit.cashClash.manager.items.custom.OrbOfGravitationHandler;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.manager.items.custom.RadiatingLotusHandler;
import me.psikuvit.cashClash.manager.items.custom.TabletOfHackingHandler;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.CarlsBattleaxeHandler;
import me.psikuvit.cashClash.manager.items.mythic.ElectricEelHandler;
import me.psikuvit.cashClash.manager.items.mythic.GoblinSpearHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.items.mythic.WardenGlovesHandler;
import me.psikuvit.cashClash.manager.items.mythic.WindBowHandler;
import me.psikuvit.cashClash.manager.items.weapon.CashBlasterHandler;
import me.psikuvit.cashClash.manager.items.weapon.SoulKatanaHandler;
import me.psikuvit.cashClash.manager.items.weapon.WeaponItemManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.shop.items.WeaponItem;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.RewardType;
import me.psikuvit.cashClash.util.items.PDCDetection;
import me.psikuvit.cashClash.util.items.PDCSetter;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Shelf;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.UUID;

/**
 * Consolidated listener for all PlayerInteractEvent handling.
 * Handles: ender pearls, fire charges, supply drops, custom items, custom armor, mythic items, consumables.
 */
public class InteractListener implements Listener {

    private final GameManager gameManager;
    private final CustomItemManager customItemManager;
    private final MythicItemManager mythicManager;
    private final CustomArmorManager armorManager;
    private final WeaponItemManager weaponItemManager;

    public InteractListener(GameManager gameManager, CustomItemManager customItemManager, MythicItemManager mythicManager,
                           CustomArmorManager armorManager, WeaponItemManager weaponItemManager) {
        this.gameManager = gameManager;
        this.customItemManager = customItemManager;
        this.mythicManager = mythicManager;
        this.armorManager = armorManager;
        this.weaponItemManager = weaponItemManager;
    }

    // ==================== ENDER PEARL RESTRICTIONS ====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.isCancelled()) return;

        if (event.getEntity() instanceof EnderPearl pearl) {
            if (pearl.getShooter() instanceof Player player) {
                GameSession session = gameManager.getPlayerSession(player);
                if (session == null) return;

                CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
                if (ccp != null && ccp.isRespawnProtected()) {
                    event.setCancelled(true);
                    Messages.send(player, "listener.no-enderpearl-after-spawn");
                    return;
                }

                Team team = session.getPlayerTeam(player);
                if (team != null && team.isEnderPearlsDisabled()) {
                    event.setCancelled(true);
                    Messages.send(player, "listener.enderpearls-disabled");
                }
            }
        }

        if (event.getEntity() instanceof Trident trident) {
            if (trident.getShooter() instanceof Player player) {
                GameSession session = gameManager.getPlayerSession(player);
                if (session != null) {
                    if (CashClashPlayer.isPlayerDead(player)) {
                        event.setCancelled(true);
                        return;
                    }

                    CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
                    if (ccp != null && ccp.isRespawnProtected()) {
                        event.setCancelled(true);
                        Messages.send(player, "listener.no-throw-respawn-protection");
                        return;
                    }
                }

                MythicItem mythic = PDCDetection.getMythic(trident.getItemStack());

                if (mythic == MythicItem.GOBLIN_SPEAR) {
                    GoblinSpearHandler goblinSpear = mythicManager.getHandler(GoblinSpearHandler.class);
                    if (goblinSpear.isGoblinSpearCharging(player.getUniqueId()) || goblinSpear.isVoidCooldown(player.getUniqueId())) {
                        event.setCancelled(true);
                        return;
                    }

                    PDCSetter.of(trident).set(Keys.ITEM_ID, PersistentDataType.STRING, mythic.getConfigKey()).apply();
                    mythicManager.getHandler(GoblinSpearHandler.class).attachThrownSpearDisplay(trident);
                }
            }
        }
    }

    // ==================== ALCHEMIST WAND TIDY UP ====================

    /**
     * Left-click activation for Alchemist Wand's Tidy Up ability - uses a PlayerAnimationEvent
     * trigger since mythic item right-clicks are handled separately in handleMythicItem, which
     * never sees left-clicks.
     */
    /**
     * Chests, barrels, pots (decorated and flower), shelves and crafting tables can't be opened or filled
     * outside creative mode, in a game or in the hub. Only the block's own use is refused, so an
     * item held while clicking one still works.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLockedContainerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) return;

        Material type = event.getClickedBlock().getType();
        boolean locked = type == Material.CHEST || type == Material.TRAPPED_CHEST || type == Material.BARREL
                || type == Material.DECORATED_POT || type == Material.CRAFTING_TABLE
                || Tag.COPPER_CHESTS.isTagged(type) || Tag.FLOWER_POTS.isTagged(type)
                || event.getClickedBlock().getBlockData() instanceof Shelf;
        if (locked) {
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    /**
     * Only operators can edit signs, by clicking one or on placing it. Signs the plugin opens
     * itself (the transfer amount) still open for everyone.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSignEdit(PlayerOpenSignEvent event) {
        if (!event.getPlayer().isOp() && event.getCause() != PlayerOpenSignEvent.Cause.PLUGIN) {
            event.setCancelled(true);
        }
    }

    /**
     * Axes can't strip logs, wood, stems or bamboo blocks outside creative mode. Only the axe's
     * own use on the block is refused, so its abilities still go off.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onStripWood(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null || event.getItem() == null) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE || !Tag.ITEMS_AXES.isTagged(event.getItem().getType())) return;

        Material type = event.getClickedBlock().getType();
        boolean strippable = (Tag.LOGS.isTagged(type) || Tag.BAMBOO_BLOCKS.isTagged(type)) && !type.name().startsWith("STRIPPED_");
        if (strippable) {
            event.setUseItemInHand(Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onAlchemistWandSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;

        Player player = event.getPlayer();
        if (PDCDetection.getMythic(player.getInventory().getItemInMainHand()) != MythicItem.ALCHEMIST_WAND) return;
        if (isInShoppingPhase(player)) return;

        mythicManager.getHandler(AlchemistWandHandler.class).useAlchemistTidyUp(player);
    }

    // ==================== OVERDRIVE POTION HOTBAR LOCK ====================

    /**
     * Whether the player's hotbar and inventory are locked: while Overdrive Potion invincibility
     * is active, and while they're spinning with Carl's Battleaxe.
     */
    private boolean inventoryLocked(Player player) {
        UUID uuid = player.getUniqueId();
        return customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(uuid)
                || mythicManager.getHandler(CarlsBattleaxeHandler.class).isSpinning(uuid)
                || weaponItemManager.getHandler(SoulKatanaHandler.class).isDashing(uuid);
    }

    /**
     * Blocks hotbar slot switching while the inventory is locked ({@link #inventoryLocked}),
     * matching Overdrive's "cannot use any inventory item" restriction (see onPlayerInteract).
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onOverdriveHotbarSwitch(PlayerItemHeldEvent event) {
        if (inventoryLocked(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Blocks opening a container/GUI while the inventory is locked.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOverdriveInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player) || !inventoryLocked(player)) return;

        event.setCancelled(true);
        UUID uuid = player.getUniqueId();
        String key = customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(uuid) ? "customitem.overdrive-inventory-locked"
                : weaponItemManager.getHandler(SoulKatanaHandler.class).isDashing(uuid) ? "customitem.soul-katana-inventory-locked"
                : "mythic.carls-battleaxe-inventory-locked";
        Messages.send(player, key);
    }

    /**
     * Same lock for the player's own inventory screen, which fires no
     * {@code InventoryOpenEvent} - a click is the first the server hears of it.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOverdriveInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !inventoryLocked(player)) return;

        event.setCancelled(true);
        player.closeInventory();
    }

    /**
     * @see #onOverdriveInventoryClick
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOverdriveInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && inventoryLocked(player)) {
            event.setCancelled(true);
        }
    }

    // ==================== INVIS CLOAK ARMOR LOCK ====================

    private boolean isInvisible(Player player) {
        return customItemManager.getHandler(InvisCloakHandler.class).isInvisActive(player.getUniqueId());
    }

    private static boolean isArmor(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        EquipmentSlot slot = item.getType().getEquipmentSlot();
        return slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET;
    }

    /**
     * No putting armor on while the Invis Cloak is on - it would float in the air where the
     * player is. Covers clicking into an armor slot (and the number keys) and shift-clicking a
     * piece on.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInvisArmorClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !isInvisible(player)) return;
        boolean intoArmorSlot = event.getSlotType() == InventoryType.SlotType.ARMOR;
        boolean shiftEquip = event.isShiftClick() && isArmor(event.getCurrentItem());
        if (!intoArmorSlot && !shiftEquip) return;

        event.setCancelled(true);
        Messages.send(player, "customitem.invis-no-armor");
    }

    /**
     * @see #onInvisArmorClick
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInvisArmorDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !isInvisible(player)) return;
        if (event.getRawSlots().stream().noneMatch(raw -> event.getView().getSlotType(raw) == InventoryType.SlotType.ARMOR)) return;

        event.setCancelled(true);
        Messages.send(player, "customitem.invis-no-armor");
    }

    /**
     * @see #onInvisArmorClick - right-clicking with a piece in hand.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInvisArmorRightClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isArmor(event.getItem()) || !isInvisible(event.getPlayer())) return;

        event.setUseItemInHand(Event.Result.DENY);
        Messages.send(event.getPlayer(), "customitem.invis-no-armor");
    }

    /**
     * No attacking while spinning with Carl's Battleaxe or dashing with the Soul Katana - the spin
     * and the dash's strike do the hitting. This stops the player's own swing only, so those
     * hits (dealt by the abilities themselves) still land.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpinningAttack(PrePlayerAttackEntityEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (mythicManager.getHandler(CarlsBattleaxeHandler.class).isSpinning(uuid)
                || weaponItemManager.getHandler(SoulKatanaHandler.class).isDashing(uuid)) {
            event.setCancelled(true);
        }
    }

    // ==================== WARDEN GLOVES BOTH-HANDS TRACKING ====================

    /**
     * Tracks main-hand slot switches for Warden Gloves' both-hands off-hand stash and Rising
     * Fury's weapon-swap cancel - see {@link WardenGlovesHandler#onHandSwitch}.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWardenGlovesHandSwitch(PlayerItemHeldEvent event) {
        mythicManager.getHandler(WardenGlovesHandler.class).onHandSwitch(event.getPlayer());
    }

    /**
     * Blocks the vanilla F-key hand swap while Warden Gloves' both-hands mode is active - see
     * {@link WardenGlovesHandler#isBothHandsActive}. Without this, swapping hands moves the
     * real (PDC-tagged) gloves into the off-hand and the untagged cosmetic glove into the main
     * hand, silently breaking the gloves' mythic dispatch on every subsequent melee hit.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onWardenGlovesSwapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (mythicManager.getHandler(WardenGlovesHandler.class).isBothHandsActive(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /**
     * Moving the Soul Katana to the off hand mid Phantom Slice, or Carl's Battleaxe mid spin,
     * ends the ability - the swap itself goes through.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAbilityWeaponToOffhand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        ItemStack toOffhand = event.getOffHandItem();
        if (PDCDetection.getWeapon(toOffhand) == WeaponItem.SOUL_KATANA) {
            SoulKatanaHandler soulKatana = weaponItemManager.getHandler(SoulKatanaHandler.class);
            if (soulKatana.isDashing(player.getUniqueId())) soulKatana.interruptDash(player);
        }
        if (PDCDetection.getMythic(toOffhand) == MythicItem.CARLS_BATTLEAXE) {
            mythicManager.getHandler(CarlsBattleaxeHandler.class).stopSpin(player);
        }
    }

    /**
     * The paired off-hand glove can't be moved at all. Taking it out of the off-hand left the
     * gloves held with nothing paired, so the reconcile put a fresh one back - and the one taken
     * was a working netherite sword. Blocks clicking it, clicking with it, number-key swapping
     * it, and the F-key swap onto the off-hand while it's there.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onWardenCosmeticClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        WardenGlovesHandler handler = mythicManager.getHandler(WardenGlovesHandler.class);

        boolean touchesCosmetic = handler.isCosmeticGlove(event.getCurrentItem())
                || handler.isCosmeticGlove(event.getCursor())
                || (event.getClick() == ClickType.NUMBER_KEY
                    && handler.isCosmeticGlove(player.getInventory().getItem(event.getHotbarButton())))
                || (event.getClick() == ClickType.SWAP_OFFHAND && handler.isBothHandsActive(player.getUniqueId()));
        if (touchesCosmetic) {
            event.setCancelled(true);
        }
    }

    /**
     * Reconciles Warden Gloves' both-hands state after any inventory click that could have
     * moved the real gloves or the cosmetic glove without going through
     * {@link #onWardenGlovesHandSwitch} - shift-click, drag-into-slot, or a number-key
     * hotbar-swap performed while a GUI is open all mutate the inventory without firing
     * {@code PlayerItemHeldEvent}. Deferred a tick since the click's actual item movement hasn't
     * applied yet at event time (cancelling here would just undo it, not read the result).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWardenGlovesInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        WardenGlovesHandler handler = mythicManager.getHandler(WardenGlovesHandler.class);
        if (!handler.isBothHandsActive(player.getUniqueId())
                && PDCDetection.getMythic(player.getInventory().getItemInMainHand()) != MythicItem.WARDEN_GLOVES) {
            return;
        }
        SchedulerUtils.runTask(() -> {
            if (player.isOnline()) handler.reconcileBothHands(player);
        });
    }

    /**
     * Same reconciliation as {@link #onWardenGlovesInventoryClick}, for drag-to-move actions.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWardenGlovesInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        WardenGlovesHandler handler = mythicManager.getHandler(WardenGlovesHandler.class);
        if (!handler.isBothHandsActive(player.getUniqueId())
                && PDCDetection.getMythic(player.getInventory().getItemInMainHand()) != MythicItem.WARDEN_GLOVES) {
            return;
        }
        SchedulerUtils.runTask(() -> {
            if (player.isOnline()) handler.reconcileBothHands(player);
        });
    }

    /**
     * Same reconciliation as {@link #onWardenGlovesInventoryClick}, for the Q-key item drop
     * (drops the real gloves out of the main hand without any hand-switch event).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWardenGlovesDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        WardenGlovesHandler handler = mythicManager.getHandler(WardenGlovesHandler.class);
        if (!handler.isBothHandsActive(player.getUniqueId())) return;
        SchedulerUtils.runTask(() -> {
            if (player.isOnline()) handler.reconcileBothHands(player);
        });
    }

    // ==================== MAIN INTERACT HANDLER ====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        CustomItem offhandItem = event.getHand() == EquipmentSlot.OFF_HAND ? PDCDetection.getCustomItem(event.getItem()) : null;
        boolean worksFromOffhand = offhandItem == CustomItem.HUNTERS_MARK || offhandItem == CustomItem.RADIATING_LOTUS
                || offhandItem == CustomItem.BOUNCE_PAD || offhandItem == CustomItem.BOOMBOX;
        if (event.getHand() != EquipmentSlot.HAND && !worksFromOffhand) return;

        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        // Other plugins can cancel a click before we see it - VoxelSniper claims gunpowder as its
        // tool item, which the gunpowder-based custom items fall victim to. A shop custom item is
        // still honoured when the event arrives pre-denied, in a match or in the hub.
        boolean customItem = item != null && PDCDetection.getCustomItem(item) != null;
        if (event.useItemInHand() == Event.Result.DENY && !customItem) return;
        Block block = event.getClickedBlock();
        Action action = event.getAction();

        // Check for ready-up sign clicks FIRST, before item checks
        if (block != null && action.name().contains("RIGHT_CLICK")) {
            handleReadyUp(event, player, block);
        }

        if (CashClashPlayer.isPlayerDead(player)) {
            // Exceptions for dead players (if any)
            if (block != null && block.getType().name().contains("SIGN")) return;

            event.setCancelled(true);
            Messages.send(player, "listener.cannot-use-items-dead");
            return;
        }

        // Overdrive Potion: while invincible the player cannot use ANY inventory item except
        // the Overdrive Potion itself (which only says one is already active). Left-clicks
        // (block breaking, melee) are untouched.
        if (action.isRightClick() && customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(player.getUniqueId())) {
            CustomItem inHand = item != null ? PDCDetection.getCustomItem(item) : null;
            if (inHand != CustomItem.OVERDRIVE_POTION) {
                event.setCancelled(true);
                return;
            }
        }

        HuntersMarkHandler huntersMark = customItemManager.getHandler(HuntersMarkHandler.class);
        if (event.getHand() == EquipmentSlot.HAND && action.isRightClick() && huntersMark.takesRightClick(player)
                && huntersMark.useFromOffHand(player)) {
            event.setUseItemInHand(Event.Result.DENY);
            return;
        }

        if (item != null) {

            // Check various item types and delegate
            if (handleEnderPearl(event, player, item)) return;
            if (handleFireCharge(event, player, item)) return;
            if (handleSupplyDrop(event, player, item, action)) return;
            if (handleCustomItem(event, player, item, action)) return;
            if (handleWeaponItem(event, player, item, action)) return;
            handleMythicItem(event, player, item, action);
        }
    }

    private void handleReadyUp(PlayerInteractEvent event, Player player, Block block) {
        if (!block.getType().name().contains("SIGN")) return;
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null) return;

        if (session.isSequenceLocked() || session.isActionsRestricted()) {
            event.setCancelled(true);
            return;
        }

        if (session.getState() == GameState.COMBAT && session.isLateJoiner(player.getUniqueId())) {
            event.setCancelled(true);
            session.sendLateJoinerToCombat(player);
            return;
        }

        if (session.getState() != GameState.SHOPPING) {
            event.setCancelled(true);
            return;
        }

        if (session.isBuffSelectionPhase()) {
            event.setCancelled(true);
            Messages.send(player, "listener.ready-during-buff-selection");
            return;
        }

        Team team = session.getPlayerTeam(player);
        if (team == null) return;

        team.toggleReadyStatus(player.getUniqueId());
        Messages.send(player, "listener.ready-state",
                "state", team.isPlayerReady(player.getUniqueId()) ? "<green>READY</green>" : "<red>NOT READY</red>");
        Messages.debug(DebugCategory.GAME, "Player " + player.getName() + " toggled ready status to " + team.isPlayerReady(player.getUniqueId()));
        event.setCancelled(true);

    }

    // ==================== ENDER PEARL ====================
    private boolean handleEnderPearl(PlayerInteractEvent event, Player player, ItemStack item) {
        if (item.getType() != Material.ENDER_PEARL) return false;

        GameSession session = gameManager.getPlayerSession(player);
        if (session == null) return false;

        CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
        if (ccp != null && ccp.isRespawnProtected()) {
            event.setCancelled(true);
            Messages.send(player, "listener.no-enderpearl-after-spawn");
            return true;
        }

        Team team = session.getPlayerTeam(player);
        if (team != null && team.isEnderPearlsDisabled()) {
            event.setCancelled(true);
            Messages.send(player, "listener.enderpearls-disabled");
            return true;
        }

        return false;
    }

    // ==================== FIRE CHARGE ====================

    private boolean handleFireCharge(PlayerInteractEvent event, Player player, ItemStack item) {
        if (item.getType() != Material.FIRE_CHARGE) return false;
        if (PDCDetection.getAnyShopTag(item) == null) {
            // Prevent dead players from using fire charges
            if (CashClashPlayer.isPlayerDead(player)) {
                event.setCancelled(true);
                Messages.send(player, "listener.cannot-use-items-dead");
                return true;
            }

            Fireball fireball = player.launchProjectile(Fireball.class);
            fireball.setIsIncendiary(true);
            fireball.setYield(0f);

            item.setAmount(item.getAmount() - 1);
            event.setCancelled(true);
            return true;
        }
        return false;
    }

    // ==================== SUPPLY DROP ====================

    private boolean handleSupplyDrop(PlayerInteractEvent event, Player player, ItemStack item, Action action) {
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return false;
        if (item.getType() != Material.EMERALD) return false;

        Integer amount = PDCDetection.getSupplyDropAmount(item);
        if (amount == null) return false;

        GameSession session = gameManager.getPlayerSession(player);
        if (session == null) return false;

        CashClashPlayer ccp = session.getCashClashPlayer(player.getUniqueId());
        if (ccp == null) return false;

        // Consume one from hand
        int left = item.getAmount() - 1;
        if (left > 0) {
            item.setAmount(left);
            player.getInventory().setItemInMainHand(item);
        } else {
            player.getInventory().setItemInMainHand(null);
        }

        session.getRewardManager().grant(player, RewardType.SUPPLY_DROP, amount,
                "amount", String.format("%,d", amount));
        SoundUtils.play(player, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
        event.setCancelled(true);
        return true;
    }

    // ==================== CUSTOM ITEMS ====================

    private boolean handleCustomItem(PlayerInteractEvent event, Player player, ItemStack item, Action action) {
        CustomItem type = PDCDetection.getCustomItem(item);
        if (type == null) return false;

        // Tablet of Hacking is ONLY usable in shopping phase
        if (type == CustomItem.TABLET_OF_HACKING) {
            if (action.isRightClick()) {
                event.setCancelled(true);
                if (isInShoppingPhase(player)) {
                    customItemManager.getHandler(TabletOfHackingHandler.class).useTabletOfHacking(player);
                } else {
                    Messages.send(player, "listener.tablet-shopping-only");
                }
                return true;
            }
            return false;
        }

        // All other custom items cannot be used during shopping
        if (isInShoppingPhase(player)) return false;

        // Flag holder cannot use invisibility cloak
        if (type == CustomItem.INVIS_CLOAK) {
            GameSession session = gameManager.getPlayerSession(player);
            if (session != null && session.getGamemode() instanceof CaptureTheFlagGamemode ctf) {
                if (ctf.isSilenced(player.getUniqueId())) {
                    event.setCancelled(true);
                    Messages.send(player, "gamemode-ctf.cannot-use-invis-with-flag");
                    return true;
                }
            }
        }

        switch (type) {
            case GRENADE -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    customItemManager.getHandler(GrenadeHandler.class).throwGrenade(player, item, false);
                    return true;
                }
            }
            case SMOKE_CLOUD_GRENADE -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    customItemManager.getHandler(GrenadeHandler.class).throwGrenade(player, item, true);
                    return true;
                }
            }
            case MEDIC_POUCH -> {
                if (action == Action.RIGHT_CLICK_AIR) {
                    event.setCancelled(true);
                    customItemManager.getHandler(MedicPouchHandler.class).useMedicPouchSelf(player, item);
                    return true;
                }
            }
            case INVIS_CLOAK -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    customItemManager.getHandler(InvisCloakHandler.class).handleInvisCloakRightClick(player);
                    return true;
                }
            }
            case BOUNCE_PAD -> {
                if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                    if (isSilenced(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "listener.cannot-use-items-while-silenced");
                        return true;
                    }
                    event.setCancelled(true);
                    customItemManager.getHandler(BouncePadHandler.class).placeBouncePad(player, item, event.getClickedBlock(), event.getBlockFace(), event.getHand());
                    return true;
                }
            }
            case BOOMBOX -> {
                if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                    event.setCancelled(true);
                    customItemManager.getHandler(BoomboxHandler.class).placeBoombox(player, item, event.getClickedBlock(), event.getHand());
                    return true;
                }
            }
            case RADIATING_LOTUS -> {
                if (action.isRightClick()) {
                    if (isSilenced(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "gamemode-ctf.cannot-use-while-carrying-flag");
                        return true;
                    }
                    event.setCancelled(true);
                    customItemManager.getHandler(RadiatingLotusHandler.class).startRadiatingLotusCharge(player, item, event.getHand());
                    return true;
                }
            }
            case ICE_FAN -> {
                if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                    // Ice Fan is a right-click-only ability tool; just suppress its own vanilla
                    // block interaction on left-click.
                    event.setCancelled(true);
                    return true;
                } else if (action.isRightClick()) {
                    event.setCancelled(true);
                    customItemManager.getHandler(IceFanHandler.class).handleIceFanRightClick(player, item);
                    return true;
                }
            }
            case OVERDRIVE_POTION -> {
                if (action.isRightClick()) {
                    // One at a time, and it always runs its full duration
                    if (customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(player.getUniqueId())) {
                        event.setCancelled(true);
                        Messages.send(player, "customitem.overdrive-already-active");
                        return true;
                    }
                    if (isSilenced(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "gamemode-ctf.cannot-use-while-carrying-flag");
                        return true;
                    }
                    event.setCancelled(true);
                    customItemManager.getHandler(OverdriveHandler.class).useOverdrivePotion(player, item);
                    return true;
                }
            }
            case HUNTERS_MARK -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    customItemManager.getHandler(HuntersMarkHandler.class).useHuntersMark(player, item,
                            event.getHand() != null ? event.getHand() : EquipmentSlot.HAND);
                    return true;
                }
            }
            case BLOOMING_ROSE -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    Location loc = event.getClickedBlock() != null
                            ? event.getClickedBlock().getLocation()
                            : player.getLocation();
                    customItemManager.getHandler(BloomingRoseHandler.class).placeBloomingRose(player, item, loc);
                    return true;
                }
            }
            case ORB_OF_GRAVITATION -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    if (customItemManager.getHandler(OrbOfGravitationHandler.class).hasLiveOrb(player)) {
                        customItemManager.getHandler(OrbOfGravitationHandler.class).activateOrbByOwner(player);
                    } else {
                        customItemManager.getHandler(OrbOfGravitationHandler.class).throwOrbOfGravitation(player);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    // ==================== WEAPONS ====================

    private boolean handleWeaponItem(PlayerInteractEvent event, Player player, ItemStack item, Action action) {
        WeaponItem weapon = PDCDetection.getWeapon(item);
        if (weapon == null) return false;

        switch (weapon) {
            case CASH_BLASTER -> {
                if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                    event.setCancelled(true);
                    if (blockCustomWeaponInShoppingPhase(player)) return true;
                    weaponItemManager.getHandler(CashBlasterHandler.class).onCashBlasterToggle(player);
                    return true;
                }

                // About to draw the bow. Supercharged mode needs enough arrows to actually land
                // the vortex shot (see hasEnoughArrowsToCharge); block the draw itself instead of
                // letting the player nock an arrow that gets wasted when the shot is refused on
                // release.
                if (action.isRightClick()) {
                    CashBlasterHandler handler = weaponItemManager.getHandler(CashBlasterHandler.class);
                    if (handler.isSupercharged(player) && !handler.hasEnoughArrowsToCharge(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "customitem.cash-blaster-vortex-need-arrows");
                        return true;
                    }
                }
            }
            case SOUL_KATANA -> {
                if (action.isRightClick()) {
                    event.setCancelled(true);
                    if (blockCustomWeaponInShoppingPhase(player)) return true;
                    if (isSilenced(player)) {
                        Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                        return true;
                    }
                    weaponItemManager.getHandler(SoulKatanaHandler.class).usePhantomSlice(player);
                    return true;
                }
            }
            default -> {
                // No special interaction for standard weapons
            }
        }
        return false;
    }

    /**
     * Custom weapon abilities are shopping-phase-locked like mythic ones. Checked per ability
     * rather than for the whole weapon so a plain swing/shot is still untouched.
     *
     * @return true if the ability must not run
     */
    private boolean blockCustomWeaponInShoppingPhase(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null || !(session.getState() == GameState.SHOPPING || session.isActionsRestricted())) return false;
        Messages.sendPhaseRestriction(player, session, "gamestate.cannot-use-custom-weapons-shopping");
        return true;
    }

    /**
     * Prevents "fake consumable" items (used only to leverage the vanilla hand-raise/use
     * animation for hold-to-charge abilities) from ever actually being eaten.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCustomItemConsumeCancel(PlayerItemConsumeEvent event) {
        CustomItem type = PDCDetection.getCustomItem(event.getItem());
        if (type == CustomItem.RADIATING_LOTUS) {
            event.setCancelled(true);
        }
    }

    // ==================== MYTHIC ITEMS ====================

    private boolean handleMythicItem(PlayerInteractEvent event, Player player, ItemStack item, Action action) {
        MythicItem mythic = PDCDetection.getMythic(item);
        if (mythic == null) return false;

        boolean windBowBoost = mythic == MythicItem.WIND_BOW
                && (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK);
        if (!action.isRightClick() && !windBowBoost) return false;

        GameSession mythicSession = gameManager.getPlayerSession(player);
        if (mythicSession != null && (mythicSession.getState() == GameState.SHOPPING || mythicSession.isActionsRestricted())) {
            event.setCancelled(true);
            Messages.sendPhaseRestriction(player, mythicSession, "gamestate.cannot-use-abilities-shopping");
            return true;
        }

        if (windBowBoost) {
            event.setCancelled(true);
            if (isSilenced(player)) {
                Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                return true;
            }
            mythicManager.getHandler(WindBowHandler.class).useWindBowBoost(player);
            return true;
        }

        switch (mythic) {
            case CARLS_BATTLEAXE -> {
                event.setCancelled(true);
                armorManager.lockMythicShift(player);
                CarlsBattleaxeHandler carls = mythicManager.getHandler(CarlsBattleaxeHandler.class);
                if (player.isSneaking()) {
                    carls.activateCarlsSpinAttack(player);
                } else {
                    carls.useCarlsThrow(player);
                }
                return true;
            }
            case ELECTRIC_EEL_SWORD -> {
                if (isSilenced(player)) {
                    event.setCancelled(true);
                    Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                    return true;
                }
                event.setCancelled(true);
                mythicManager.getHandler(ElectricEelHandler.class).useElectricEelDash(player);
                return true;
            }
            case GOBLIN_SPEAR -> {
                // Allow normal throws; only cancel when activating charge (sneaking)
                if (player.isSneaking()) {
                    if (isSilenced(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                        return true;
                    }
                    event.setCancelled(true);
                    armorManager.lockMythicShift(player);
                    mythicManager.getHandler(GoblinSpearHandler.class).startGoblinSpearCharge(player);
                    return true;
                }
            }
            case WARDEN_GLOVES -> {
                if (player.isSneaking()) {
                    if (isSilenced(player)) {
                        event.setCancelled(true);
                        Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                        return true;
                    }
                    event.setCancelled(true);
                    armorManager.lockMythicShift(player);
                    mythicManager.getHandler(WardenGlovesHandler.class).useRisingFury(player);
                    return true;
                }
                event.setCancelled(true);
                mythicManager.getHandler(WardenGlovesHandler.class).useWardenShockwave(player);
                return true;
            }
            case ALCHEMIST_WAND -> {
                event.setCancelled(true);

                if (player.isSneaking()) {
                    armorManager.lockMythicShift(player);
                    mythicManager.getHandler(AlchemistWandHandler.class).useAlchemistTaunt(player);
                } else if (isSilenced(player)) {
                    Messages.send(player, "listener.cannot-use-abilities-while-silenced");
                } else {
                    mythicManager.getHandler(AlchemistWandHandler.class).useAlchemistBlinkSwap(player);
                }
                return true;
            }
        }
        return false;
    }

    // ==================== GAMEMODE SPECIFIC HANDLERS ====================

    /**
     * Handle Protect the President buff selection
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPresidentBuffSelection(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        GameSession session = gameManager.getPlayerSession(player);
        
        if (session == null || session.getGamemode() == null) return;
        if (!(session.getGamemode() instanceof ProtectThePresidentGamemode gamemode)) return;

        // Check if in selection phase
        if (!gamemode.isInBuffSelectionPhase()) return;

        // Check if this is a right-click and main hand
        if (event.getAction().name().contains("LEFT")) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType() == Material.AIR) return;

        int slot = player.getInventory().getHeldItemSlot();
        
        // Only handle slots 1, 3, 5, 7 (buff selection slots)
        if (slot != 1 && slot != 3 && slot != 5 && slot != 7) return;
        
        if (gamemode.handlePresidentBuffSelection(player, slot)) {
            event.setCancelled(true);
        }
    }

    // ==================== UTILITIES ====================

    private boolean isInShoppingPhase(Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        return session != null && (session.getState() == GameState.SHOPPING || session.isActionsRestricted());
    }

    private boolean isRespawnProtected(Player player) {
        CashClashPlayer ccp = CashClashPlayer.from(player);
        return ccp != null && ccp.isRespawnProtected();
    }

    private boolean isSilenced(Player player) {
        if (CashClashPlayer.isPlayerDead(player)) {
            return true;
        }
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null || session.getGamemode() == null) return false;
        if (!(session.getGamemode() instanceof CaptureTheFlagGamemode gamemode)) return false;
        return gamemode.isSilenced(player.getUniqueId());
    }
}

