package me.psikuvit.cashClash.game.round;

public class PlayerRoundStats {

    private int kills;
    private double damageDealt;
    private int deaths;
    private long poolPayout;
    private long poolTransfers;
    private int assists;
    private long moneySent;

    public PlayerRoundStats() {
        this.kills = 0;
        this.damageDealt = 0.0;
    }

    public int getKills() {
        return kills;
    }

    public void incrementKills() {
        kills++;
    }

    public double getDamageDealt() {
        return damageDealt;
    }

    public void addDamage(double damage) {
        damageDealt += damage;
    }

    public int getDeaths() {
        return deaths;
    }

    public void incrementDeaths() {
        deaths++;
    }

    public long getPoolPayout() {
        return poolPayout;
    }

    public void setPoolPayout(long amount) {
        poolPayout = amount;
    }

    public long getPoolTransfers() {
        return poolTransfers;
    }

    public void addPoolTransfer(long amount) {
        poolTransfers += amount;
    }

    public int getAssists() {
        return assists;
    }

    public void incrementAssists() {
        assists++;
    }

    public long getMoneySent() {
        return moneySent;
    }

    public void addMoneySent(long amount) {
        moneySent += amount;
    }
}