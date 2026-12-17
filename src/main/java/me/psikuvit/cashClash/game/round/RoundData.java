package me.psikuvit.cashClash.game.round;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks data for the current round.
 * Uses mutable stats objects for better performance during frequent updates.
 */
public class RoundData {

    private final Map<UUID, PlayerRoundStats> stats;
    private UUID firstBloodPlayer;

    /**
     * Mutable player stats for efficient updates during gameplay.
     * Avoids object creation overhead from immutable record pattern.
     */

    public RoundData(Collection<UUID> players) {
        this.stats = new HashMap<>(players.size());

        for (UUID uuid : players) {
            stats.put(uuid, new PlayerRoundStats());
        }
    }

    /**
     * A player's stats this round, started on the spot for someone who joined partway through it.
     */
    private PlayerRoundStats getStats(UUID player) {
        return stats.computeIfAbsent(player, uuid -> new PlayerRoundStats());
    }

    public void addKill(UUID player) {
        getStats(player).incrementKills();
    }

    public void addAssist(UUID player) {
        getStats(player).incrementAssists();
    }

    public void addDamage(UUID player, double damage) {
        getStats(player).addDamage(damage);
    }

    public void recordDeath(UUID player) {
        getStats(player).incrementDeaths();
    }

    public int getKills(UUID player) {
        return getStats(player).getKills();
    }

    public int getAssists(UUID player) {
        return getStats(player).getAssists();
    }

    public int getDeaths(UUID player) {
        return getStats(player).getDeaths();
    }

    public double getDamage(UUID player) {
        return getStats(player).getDamageDealt();
    }

    /**
     * Records what a player was paid from the pool at the start of this round's buy phase: their
     * share plus the last round's kill transfers.
     */
    public void setPoolPayout(UUID player, long amount) {
        getStats(player).setPoolPayout(amount);
    }

    public long getPoolPayout(UUID player) {
        return getStats(player).getPoolPayout();
    }

    /**
     * Records money a player gained (or, negative, lost) through a kill transfer this round - paid
     * at the next buy phase.
     */
    public void addPoolTransfer(UUID player, long amount) {
        getStats(player).addPoolTransfer(amount);
    }

    public long getPoolTransfers(UUID player) {
        return getStats(player).getPoolTransfers();
    }

    /**
     * Records money a player sent to teammates this round.
     */
    public void addMoneySent(UUID player, long amount) {
        getStats(player).addMoneySent(amount);
    }

    public long getMoneySent(UUID player) {
        return getStats(player).getMoneySent();
    }

    public void setFirstBloodPlayer(UUID player) {
        this.firstBloodPlayer = player;
    }

    public UUID getFirstBloodPlayer() {
        return firstBloodPlayer;
    }

    public UUID getMostKillsPlayer() {
        UUID best = null;
        int maxKills = -1;
        for (Map.Entry<UUID, PlayerRoundStats> entry : stats.entrySet()) {
            int kills = entry.getValue().getKills();
            if (kills > maxKills) {
                maxKills = kills;
                best = entry.getKey();
            }
        }
        return best;
    }

    public UUID getMostDamagePlayer() {
        UUID best = null;
        double maxDamage = -1.0;
        for (Map.Entry<UUID, PlayerRoundStats> entry : stats.entrySet()) {
            double damage = entry.getValue().getDamageDealt();
            if (damage > maxDamage) {
                maxDamage = damage;
                best = entry.getKey();
            }
        }
        return best;
    }
}
