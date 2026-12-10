package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.kit.Kit;
import me.psikuvit.cashClash.player.PurchaseRecord;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Queue;
import java.util.UUID;

/**
 * Stores all data needed to restore a player who disconnected during a game.
 *
 * @param playerUuid      The UUID of the disconnected player
 * @param sessionId       The session they were playing in
 * @param teamNumber      The team number (1 or 2)
 * @param kit             The kit they were using
 * @param coins           Their coin balance at disconnect
 * @param lives           Their remaining lives
 * @param killStreak      Their current kill streak
 * @param totalKills      Their total kills in the game
 * @param inventoryContents Their inventory contents (cloned)
 * @param armorContents   Their armor contents (cloned)
 * @param offhandItem     Their offhand item (cloned)
 * @param purchaseHistory Their purchase history
 * @param disconnectTime  When they disconnected (System.currentTimeMillis())
 * @param missedShares    The buy-phase shares paid out while they were away, added as each buy
 *                        phase starts and paid when they come back
 * @param leftRound       The round they left in mid-combat, or -1 if they left outside combat
 * @param leftAt          Where they were when they left
 * @param respawnAt       When the respawn timer they left with runs out (on the session's {@code GameSession#now}), or 0 if
 *                        they weren't waiting on one
 */
public record RejoinData(
        UUID playerUuid,
        UUID sessionId,
        int teamNumber,
        Kit kit,
        long coins,
        int lives,
        int killStreak,
        int totalKills,
        ItemStack[] inventoryContents,
        ItemStack[] armorContents,
        ItemStack offhandItem,
        Queue<PurchaseRecord> purchaseHistory,
        long disconnectTime,
        List<MissedShare> missedShares,
        int leftRound,
        Location leftAt,
        long respawnAt
) {

    /**
     * The standard share of one buy phase's pool a disconnected player didn't receive.
     *
     * @param round  the round whose buy phase paid it
     * @param amount the share
     */
    public record MissedShare(int round, long amount) {}

    /**
     * Check if this rejoin data has expired.
     *
     * @param timeoutSeconds The timeout in seconds
     * @return true if expired
     */
    public boolean isExpired(int timeoutSeconds) {
        return System.currentTimeMillis() - disconnectTime > (timeoutSeconds * 1000L);
    }

    /**
     * Get how many seconds remaining before this data expires.
     *
     * @param timeoutSeconds The timeout in seconds
     * @return Seconds remaining, or 0 if expired
     */
    public int getSecondsRemaining(int timeoutSeconds) {
        long elapsed = System.currentTimeMillis() - disconnectTime;
        long remaining = (timeoutSeconds * 1000L) - elapsed;
        return Math.max(0, (int) (remaining / 1000L));
    }
}

