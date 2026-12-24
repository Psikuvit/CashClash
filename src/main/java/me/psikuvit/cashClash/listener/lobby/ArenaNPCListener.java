package me.psikuvit.cashClash.listener.lobby;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.gui.ArenaSelectionGUI;
import me.psikuvit.cashClash.gui.ComingSoonGui;
import me.psikuvit.cashClash.gui.DuelsGUI;
import me.psikuvit.cashClash.gui.SpectateGUI;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;

/**
 * Listener for handling arena NPC (mannequin) interactions.
 * When a player right-clicks an arena NPC, it opens the arena selection GUI.
 */
public class ArenaNPCListener implements Listener {

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (event.isCancelled()) return;
        if (!(event.getRightClicked() instanceof Villager mannequin)) return;

        if (PDCDetection.isComingSoonNPC(mannequin)) {
            event.setCancelled(true);
            ComingSoonGui.open(event.getPlayer());
            return;
        }

        if (PDCDetection.isSpectateNPC(mannequin)) {
            event.setCancelled(true);
            SpectateGUI.open(event.getPlayer());
            return;
        }

        if (PDCDetection.isDuelsNPC(mannequin)) {
            event.setCancelled(true);
            DuelsGUI.open(event.getPlayer());
            return;
        }

        // Check if this is an arena NPC
        if (!PDCDetection.isArenaNPC(mannequin)) return;

        event.setCancelled(true);
        Player player = event.getPlayer();

        // Don't open GUI if player is already in a game
        if (CashClashPlugin.getInstance().getGameManager().getPlayerSession(player) != null) return;

        // Open the arena selection GUI
        ArenaSelectionGUI.openArenaGUI(player);
    }

    /**
     * Hub NPCs stay villagers - lightning would turn one into a witch, a zombie into a zombie
     * villager.
     */
    @EventHandler(ignoreCancelled = true)
    public void onNpcTransform(EntityTransformEvent event) {
        if (PDCDetection.isHubNPC(event.getEntity())) {
            event.setCancelled(true);
        }
    }
}

