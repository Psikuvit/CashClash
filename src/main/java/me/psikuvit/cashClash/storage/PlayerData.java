package me.psikuvit.cashClash.storage;

import me.psikuvit.cashClash.rank.Rank;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class PlayerData {

    private UUID uuid;
    private int wins;
    private int losses;
    private int deaths;
    private int kills;
    // Matches won in a row, now and at most
    private int winStreak;
    private int bestWinStreak;
    private int duelWins;
    private int duelLosses;
    private long totalCoinsInvested;
    private long totalCoinsEarned;
    private long playtimeMillis;
    // Session-only marker for playtime accumulation (never persisted)
    private transient long lastSeen;
    // Kit name -> (slot -> item identifier) for custom layouts
    private Map<String, Map<Integer, String>> kitLayouts;
    // Staff rank, or null for none
    private Rank rank;

    // No-arg constructor for Gson
    public PlayerData() {}

    public PlayerData(UUID uuid) {
        this.uuid = uuid;
        this.wins = 0;
        this.losses = 0;
        this.deaths = 0;
        this.kills = 0;
        this.totalCoinsInvested = 0L;
        this.totalCoinsEarned = 0L;
        this.playtimeMillis = 0L;
        this.lastSeen = 0L;
        this.kitLayouts = new HashMap<>();
    }

    public UUID getUuid() {
        return uuid;
    }

    public void setUuid(UUID uuid) {
        this.uuid = uuid;
    }

    public int getWins() {
        return wins;
    }

    public void setWins(int wins) {
        this.wins = wins;
    }

    public void incWins() {
        this.wins++;
    }

    public int getLosses() {
        return losses;
    }

    public void setLosses(int losses) {
        this.losses = losses;
    }

    public void incLosses() {
        this.losses++;
    }

    public int getBestWinStreak() {
        return bestWinStreak;
    }

    public int getDuelWins() {
        return duelWins;
    }

    public void incDuelWins() {
        this.duelWins++;
    }

    public int getDuelLosses() {
        return duelLosses;
    }

    public void incDuelLosses() {
        this.duelLosses++;
    }

    public int getDeaths() {
        return deaths;
    }

    public void setDeaths(int deaths) {
        this.deaths = deaths;
    }

    public void incDeaths() {
        this.deaths++;
    }

    public int getKills() {
        return kills;
    }

    public void setKills(int kills) {
        this.kills = kills;
    }

    public void incKills() {
        this.kills++;
    }

    public long getTotalCoinsInvested() {
        return totalCoinsInvested;
    }

    public void setTotalCoinsInvested(long totalCoinsInvested) {
        this.totalCoinsInvested = totalCoinsInvested;
    }

    public void addInvestedCoins(long amount) {
        this.totalCoinsInvested += amount;
    }

    public long getTotalCoinsEarned() {
        return totalCoinsEarned;
    }

    public void setTotalCoinsEarned(long totalCoinsEarned) {
        this.totalCoinsEarned = totalCoinsEarned;
    }

    public void addEarnedCoins(long amount) {
        this.totalCoinsEarned += amount;
    }

    public long getPlaytimeMillis() {
        return playtimeMillis;
    }

    public void setPlaytimeMillis(long playtimeMillis) {
        this.playtimeMillis = playtimeMillis;
    }

    public void addPlaytimeMillis(long amount) {
        this.playtimeMillis += amount;
    }

    /**
     * Adds what another copy counted, one match's stats, on top of these. Playtime isn't a match
     * stat and is left alone.
     */
    public void addMatchStats(PlayerData match) {
        wins += match.wins;
        losses += match.losses;
        duelWins += match.duelWins;
        duelLosses += match.duelLosses;
        if (match.losses > 0) winStreak = 0;
        winStreak += match.wins;
        bestWinStreak = Math.max(bestWinStreak, winStreak);
        deaths += match.deaths;
        kills += match.kills;
        totalCoinsInvested += match.totalCoinsInvested;
        totalCoinsEarned += match.totalCoinsEarned;
    }

    /**
     * Zeroes every stat - wins, losses, kills, deaths, coins and playtime. Kit layouts are
     * preferences, not stats, and are kept.
     */
    public void resetStats() {
        wins = 0;
        losses = 0;
        winStreak = 0;
        bestWinStreak = 0;
        duelWins = 0;
        duelLosses = 0;
        deaths = 0;
        kills = 0;
        totalCoinsInvested = 0;
        totalCoinsEarned = 0;
        playtimeMillis = 0;
    }

    public long getLastSeen() {
        return lastSeen;
    }

    public void setLastSeen(long lastSeen) {
        this.lastSeen = lastSeen;
    }

    public Map<String, Map<Integer, String>> getKitLayouts() {
        if (kitLayouts == null) kitLayouts = new HashMap<>();
        return kitLayouts;
    }

    public void setKitLayouts(Map<String, Map<Integer, String>> kitLayouts) {
        this.kitLayouts = kitLayouts;
    }

    public Map<Integer, String> getKitLayout(String kitName) {
        return kitLayouts.get(kitName);
    }

    public void setKitLayout(String kitName, Map<Integer, String> slotItemMap) {
        kitLayouts.put(kitName, slotItemMap);
    }

    public boolean hasKitLayout(String kitName) {
        return kitLayouts != null && kitLayouts.containsKey(kitName);
    }

    public Rank getRank() {
        return rank;
    }

    public void setRank(Rank rank) {
        this.rank = rank;
    }
}
