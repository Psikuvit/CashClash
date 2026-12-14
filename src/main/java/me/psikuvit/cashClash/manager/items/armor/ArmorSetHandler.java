package me.psikuvit.cashClash.manager.items.armor;

import me.psikuvit.cashClash.CashClashPlugin;

import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.manager.items.mythic.HudSegment;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Base class for per-set armor handlers.
 */
public abstract class ArmorSetHandler {

    protected final CustomArmorManager manager;
    protected final ItemsConfig cfg;
    protected final CooldownManager cooldownManager;

    protected ArmorSetHandler(CustomArmorManager manager) {
        this.manager = manager;
        this.cfg = manager.getCfg();
        this.cooldownManager = manager.getCooldownManager();
    }

    protected List<CustomArmorItem> getEquippedCustomArmor(Player player) {
        List<CustomArmorItem> found = new ArrayList<>();
        for (ItemStack is : player.getInventory().getArmorContents()) {
            if (is == null) continue;

            CustomArmorItem armor = PDCDetection.getCustomArmor(is);
            if (armor == null) continue;
            found.add(armor);
        }
        return found;
    }

    /**
     * Check if player is silenced (carrying enemy flag in CTF or dead)
     */
    protected boolean isSilenced(Player player) {
        // Dead players are silenced for all items
        if (CashClashPlayer.isPlayerDead(player)) {
            return true;
        }

        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session == null || session.getGamemode() == null) return false;
        if (!(session.getGamemode() instanceof CaptureTheFlagGamemode gamemode)) return false;
        return gamemode.isSilenced(player.getUniqueId());
    }

    /**
     * Whether the player is in a phase where custom armor abilities must not fire - the
     * shopping phase, or a sequence that mirrors its restrictions.
     */
    protected boolean isInShoppingPhase(Player player) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        return session != null && (session.getState() == GameState.SHOPPING || session.isActionsRestricted());
    }

    /**
     * Sends the correct denial message for {@link #isInShoppingPhase} - the real
     * "...during the shopping phase!" wording when actually shopping, or a generic
     * "The round is over!" when the restriction is really a round-end sequence lock.
     */
    protected void sendShoppingPhaseRestriction(Player player, String duringShoppingKey) {
        GameSession session = CashClashPlugin.getInstance().getGameManager().getPlayerSession(player);
        if (session != null) {
            Messages.sendPhaseRestriction(player, session, duringShoppingKey);
        }
    }

    /**
     * Check if the player's melee attack is fully charged, against the configurable
     * {@code combat.fully-charged-threshold}. {@code getAttackCooldown()} is a generic
     * attack-strength attribute that recovers to ~1.0 after any pause in swinging - including
     * firing a bow, or an empty hand - so it reads as "fully charged" for non-melee damage too
     * unless the held item is actually checked first.
     */
    protected boolean isFullyChargedMelee(Player attacker) {
        if (!isMeleeWeapon(attacker.getInventory().getItemInMainHand().getType())) return false;

        // Bukkit exposes attack cooldown directly
        try {
            return attacker.getAttackCooldown() >= cfg.getFullyChargedThreshold();
        } catch (NoSuchMethodError ignored) {
            return true;
        }
    }

    private boolean isMeleeWeapon(Material material) {
        return material == Material.TRIDENT || Tag.ITEMS_SWORDS.isTagged(material) || Tag.ITEMS_AXES.isTagged(material);
    }

    /**
     * What this armor shows on the action bar while it's worn: the cooldowns of its abilities
     * that aren't ready, and any counter. Empty when there's nothing to show.
     */
    public List<HudSegment> hudSegments(Player player) {
        return List.of();
    }

    /**
     * Run for every online player on each HUD update, for armor with reminders of its own.
     */
    public void tickHud(Player player) {
    }

    /**
     * Adds a piece's cooldown to the HUD if it's on cooldown.
     */
    protected void addCooldownSegment(List<HudSegment> segments, UUID uuid, String cooldownKey, String pieceKey) {
        long remainingMs = cooldownManager.getRemainingCooldownMs(uuid, cooldownKey);
        if (remainingMs <= 0) return;
        segments.add(new HudSegment(hudText("cooldown",
                "piece", hudText("piece." + pieceKey),
                "seconds", String.valueOf(ceilSeconds(remainingMs))), false));
    }

    /**
     * An {@code armor-hud.*} message from messages.yml.
     */
    protected static String hudText(String key, String... placeholders) {
        return CashClashPlugin.getInstance().getMessagesConfig().getMessage("armor-hud." + key, placeholders);
    }

    protected static long ceilSeconds(long ms) {
        return ms / 1000L + (ms % 1000L > 0 ? 1 : 0);
    }

    public abstract void cleanup();

    public abstract void resetRoundTracking();
}
