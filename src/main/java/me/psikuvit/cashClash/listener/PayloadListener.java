package me.psikuvit.cashClash.listener;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.PayloadCheckpoint;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.game.payload.PayloadObstacles;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BlockVector;

import java.util.HashSet;
import java.util.Set;

/**
 * Payload's world rules: the attackers'-spawn red concrete being placed and broken in a template,
 * a game's payload parts being left alone - no damage, leashing, harnessing or riding - and nothing
 * placed inside the payload.
 */
public class PayloadListener implements Listener {

    private final ArenaManager arenaManager;
    private final GameManager gameManager;
    private final Set<String> pendingSaves = new HashSet<>();

    public PayloadListener(ArenaManager arenaManager, GameManager gameManager) {
        this.arenaManager = arenaManager;
        this.gameManager = gameManager;
    }

    /**
     * Red concrete from {@code /cc template setpayload set attackersspawn} placed in a template
     * becomes that checkpoint's, and the stack it came from is topped back up.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBarrierPlace(BlockPlaceEvent event) {
        ItemStack item = event.getItemInHand();
        if (!item.hasItemMeta()) return;
        Integer checkpoint = item.getItemMeta().getPersistentDataContainer().get(Keys.PAYLOAD_BARRIER, PersistentDataType.INTEGER);
        if (checkpoint == null) return;

        Player player = event.getPlayer();
        TemplateWorld tpl = templateFor(event.getBlock().getWorld());
        if (tpl == null) {
            event.setCancelled(true);
            Messages.send(player, "template.payload-barrier-outside-template");
            return;
        }

        tpl.getPayloadCheckpoint(checkpoint).addBarrierBlock(blockVector(event.getBlock()));
        saveSoon(tpl.getId());

        EquipmentSlot hand = event.getHand();
        ItemStack refill = item.clone();
        refill.setAmount(item.getMaxStackSize());
        SchedulerUtils.runTask(() -> player.getInventory().setItem(hand, refill));
    }

    /**
     * Water placed with the respawning water bucket in a template is saved as a source that
     * comes back every round. The bucket stays full.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRespawningWaterPlace(PlayerBucketEmptyEvent event) {
        Player player = event.getPlayer();
        ItemStack bucket = player.getInventory().getItem(event.getHand());
        if (!bucket.hasItemMeta() || !bucket.getItemMeta().getPersistentDataContainer().has(Keys.RESPAWNING_WATER)) return;

        TemplateWorld tpl = templateFor(event.getBlock().getWorld());
        if (tpl == null) {
            event.setCancelled(true);
            Messages.send(player, "template.respawning-water-outside-template");
            return;
        }

        tpl.addRespawningWater(blockVector(event.getBlock()));
        saveSoon(tpl.getId());
        event.setItemStack(bucket.clone());
        Messages.send(player, "template.respawning-water-added", "template_id", tpl.getId(),
                "count", String.valueOf(tpl.getRespawningWater().size()));
    }

    /**
     * Scooping up a respawning water source in its template takes it off the template.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRespawningWaterScoop(PlayerBucketFillEvent event) {
        TemplateWorld tpl = templateFor(event.getBlockClicked().getWorld());
        if (tpl == null || !tpl.removeRespawningWater(blockVector(event.getBlockClicked()))) return;
        saveSoon(tpl.getId());
        Messages.send(event.getPlayer(), "template.respawning-water-removed", "template_id", tpl.getId(),
                "count", String.valueOf(tpl.getRespawningWater().size()));
    }

    /**
     * Breaking a checkpoint's red concrete in its template takes it off that checkpoint.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBarrierBreak(BlockBreakEvent event) {
        TemplateWorld tpl = templateFor(event.getBlock().getWorld());
        if (tpl == null) return;

        BlockVector pos = blockVector(event.getBlock());
        boolean removed = false;
        for (int c = 1; c <= TemplateWorld.PAYLOAD_CHECKPOINTS; c++) {
            PayloadCheckpoint checkpoint = tpl.getPayloadCheckpoint(c);
            removed |= checkpoint.removeBarrierBlock(pos);
        }
        if (removed) saveSoon(tpl.getId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPartDamage(EntityDamageEvent event) {
        if (isPart(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPartInteract(PlayerInteractEntityEvent event) {
        if (isPart(event.getRightClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPartLeash(PlayerLeashEntityEvent event) {
        if (isPart(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPartMount(EntityMountEvent event) {
        if (isPart(event.getMount())) event.setCancelled(true);
    }

    /**
     * Nobody in a game rides a happy ghast, payload part or not.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHappyGhastMount(EntityMountEvent event) {
        if (!(event.getMount() instanceof HappyGhast) || !(event.getEntity() instanceof Player player)) return;
        if (gameManager.getPlayerSession(player) != null) event.setCancelled(true);
    }

    /**
     * Nothing is placed inside a game's payload: it's solid to everyone, though the server has
     * nothing there.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceInPayload(BlockPlaceEvent event) {
        if (!PayloadObstacles.isInside(event.getBlock())) return;
        event.setCancelled(true);
        Messages.send(event.getPlayer(), "gamemode-payload.cannot-place-in-payload");
    }

    private static boolean isPart(Entity entity) {
        return entity.getPersistentDataContainer().has(Keys.PAYLOAD_PART, PersistentDataType.BYTE);
    }

    private TemplateWorld templateFor(World world) {
        for (TemplateWorld tpl : arenaManager.getAllTemplates().values()) {
            if (tpl != null && world.getName().equals(tpl.getWorldName())) return tpl;
        }
        return null;
    }

    /**
     * Saves the template a moment from now, once however many blocks are being placed in a row
     * have all gone in - not once per block.
     */
    private void saveSoon(String templateId) {
        if (!pendingSaves.add(templateId)) return;
        SchedulerUtils.runTaskLater(() -> {
            pendingSaves.remove(templateId);
            arenaManager.saveTemplate(templateId);
        }, 20L);
    }

    private static BlockVector blockVector(Block block) {
        return new BlockVector(block.getX(), block.getY(), block.getZ());
    }
}
