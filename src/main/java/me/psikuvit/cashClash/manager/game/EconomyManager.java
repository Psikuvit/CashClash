package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
 
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.game.round.RoundData;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.player.Investment;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.RewardType;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages economy and transactions
 */
public class EconomyManager {

    /**
     * The round the economy is on: one more than the rounds decided so far. A draw doesn't count,
     * so the round after one pays and transfers as though the drawn round never happened.
     */
    public static int getEconomyRound(GameSession session) {
        return session.getRoundWins(1) + session.getRoundWins(2) + 1;
    }

    /**
     * The pool the economy round's buy phase pays out, or 0 if there's none. Past the last
     * configured round it's the last pool again.
     */
    public static long getRoundPool(GameSession session) {
        return CashClashPlugin.getInstance().getConfigManager().getRoundPool(getEconomyRound(session), gamemodeKey(session));
    }

    private static String gamemodeKey(GameSession session) {
        return session.getGamemode() != null ? session.getGamemode().getType().getConfigKey() : null;
    }

    /**
     * The pool a kill takes its money from: the next buy phase's. In the last configured round,
     * and any extra rounds after it, that's the last pool again.
     */
    private static long getNextRoundPool(GameSession session) {
        return CashClashPlugin.getInstance().getConfigManager().getRoundPool(getEconomyRound(session) + 1, gamemodeKey(session));
    }

    /**
     * What a player force-joined into a running game starts with: the standard share of every
     * pool paid out so far, this economy round's included. Kill transfers cancel out, so the
     * share is what a player made from each pool on average.
     */
    public static long averagePoolMoney(GameSession session) {
        long total = 0;
        for (int round = 1; round <= getEconomyRound(session); round++) {
            total += standardShare(CashClashPlugin.getInstance().getConfigManager().getRoundPool(round, gamemodeKey(session)));
        }
        return total;
    }

    private static long standardShare(long pool) {
        return pool / Math.max(1, CashClashPlugin.getInstance().getConfigManager().getRoundPoolSplit());
    }

    /**
     * Pays every player their part of the economy round's pool at the start of its buy phase, on
     * top of whatever they have left over: an equal share, plus the kill and assist transfers
     * they won in the round just played, minus the ones they lost (never below nothing). A player
     * who's away gets that payout when they come back instead ({@link #payMissedShares}), so a
     * kill credited when they left still costs them. Only the first buy phase announces the
     * share; later ones announce the total ({@link #sendRoundEarnings}).
     */
    public static void payRoundShare(GameSession session) {
        long pool = getRoundPool(session);
        if (pool <= 0) return;

        long share = standardShare(pool);
        RoundData previousRound = session.getPreviousRoundData();
        RejoinManager rejoinManager = CashClashPlugin.getInstance().getRejoinManager();
        List<UUID> everyone = new ArrayList<>(session.getPlayers());
        everyone.addAll(rejoinManager.getAwayPlayers(session));
        for (UUID uuid : everyone) {
            long transfers = previousRound != null ? previousRound.getPoolTransfers(uuid) : 0;
            if (rejoinManager.recordMissedShare(uuid, session, Math.max(0, share + transfers))) {
                Messages.debug(DebugCategory.ECONOMY, uuid + " is away - payout of share " + share + " + transfers " + transfers
                        + " kept for their rejoin");
                continue;
            }

            long paid = session.getRewardManager().grant(uuid, RewardType.ROUND_DISTRIBUTION, Math.max(0, share + transfers));
            session.getCurrentRoundData().setPoolPayout(uuid, paid);
            Player player = Bukkit.getPlayer(uuid);
            Messages.debug(player, DebugCategory.ECONOMY, "Buy phase payout " + paid + " (share " + share + ", transfers " + transfers + ")");
            if (previousRound == null && player != null) {
                Messages.send(player, "economy.round-share-paid",
                        "pool", String.format("%,d", pool),
                        "amount", String.format("%,d", paid));
            }
        }

        Messages.debug(DebugCategory.ECONOMY,"Round " + session.getCurrentRound() + " (economy round " + getEconomyRound(session)
                + ") pool " + pool + " - share " + share);
    }

    /**
     * Tells a player entering a buy phase about the pool it just paid out and what they got from
     * it: their share plus the kill and assist transfers from the round just played. Transfers
     * cancel out, so everyone's amounts add up to the pool.
     */
    public static void sendRoundEarnings(GameSession session, Player player) {
        if (session.getPreviousRoundData() == null) return;

        long pool = getRoundPool(session);
        if (pool <= 0) return;

        Messages.send(player, "economy.round-money-earned",
                "pool", String.format("%,d", pool),
                "amount", String.format("%,d", session.getCurrentRoundData().getPoolPayout(player.getUniqueId())));
    }

    /**
     * Pays a player coming back from a disconnect the standard share of every buy phase they
     * missed - what they'd have got with no kills and no deaths. Coming back during combat, the
     * share of that round's buy phase isn't paid.
     */
    public static void payMissedShares(GameSession session, Player player, List<RejoinData.MissedShare> missed) {
        boolean inCombat = session.getState() == GameState.COMBAT;
        long total = 0;
        int count = 0;
        for (RejoinData.MissedShare share : missed) {
            if (inCombat && share.round() == session.getCurrentRound()) continue;
            total += share.amount();
            count++;
        }
        if (count == 0) return;

        long paid = session.getRewardManager().grant(player.getUniqueId(), RewardType.ROUND_DISTRIBUTION, total);
        Messages.send(player, "economy.missed-shares-paid",
                "amount", String.format("%,d", paid),
                "count", String.valueOf(count));
    }

    /**
     * The killer's teammates who assisted on a kill: they hit the victim within
     * {@code assist-window-seconds} before it.
     */
    public static List<UUID> getAssisters(GameSession session, Player victim, Player killer) {
        Team killerTeam = session.getPlayerTeam(killer);
        if (killerTeam == null) return List.of();
        long windowMs = CashClashPlugin.getInstance().getConfigManager().getAssistWindowSeconds(gamemodeKey(session)) * 1000L;
        return session.getAssistTracker().getRecentAttackers(victim.getUniqueId(), killer.getUniqueId(), windowMs)
                .stream()
                .filter(killerTeam::hasPlayer)
                .toList();
    }

    /**
     * Moves the kill transfer off the victim's payout at the next buy phase and onto the killer's
     * and any assisting teammates': a percentage of that buy phase's pool. Nobody's balance
     * changes during the round, and a kill never creates money. The victim can't lose more than
     * that payout; each assist takes its configured share and the killer keeps the rest. A duel
     * has no next buy phase, so nothing moves in one.
     */
    public static void transferKillMoney(GameSession session, Player victim, Player killer) {
        if (session.isDuel()) return;
        Team killerTeam = session.getPlayerTeam(killer);
        if (session.getCashClashPlayer(victim.getUniqueId()) == null || killerTeam == null
                || killerTeam == session.getPlayerTeam(victim)) return;

        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        RoundData roundData = session.getCurrentRoundData();
        long nextPool = getNextRoundPool(session);
        double percent = killTransferPercent(session, killerTeam, nextPool);
        long idealTransfer = Math.round(nextPool * percent / 100.0);
        long victimPayout = standardShare(nextPool) + roundData.getPoolTransfers(victim.getUniqueId());
        long transfer = Math.max(0, Math.min(victimPayout, idealTransfer));

        List<UUID> assisters = getAssisters(session, victim, killer);
        long assistShare = assisters.isEmpty() ? 0
                : Math.min((long) (transfer * cfg.getKillTransferAssistSharePercent(gamemodeKey(session)) / 100.0), transfer / assisters.size());
        long killerShare = transfer - assistShare * assisters.size();

        roundData.addPoolTransfer(victim.getUniqueId(), -transfer);
        Messages.send(victim, "economy.kill-transfer-lost",
                "amount", String.format("%,d", transfer),
                "killer", killer.getName());

        roundData.addPoolTransfer(killer.getUniqueId(), killerShare);
        Messages.send(killer, "economy.kill-transfer-received",
                "amount", String.format("%,d", killerShare),
                "victim", victim.getName());
        session.getRewardManager().grantKillOrObjective(killer, RewardType.KILL, 0);

        for (UUID assister : assisters) {
            roundData.addPoolTransfer(assister, assistShare);
            Player assistPlayer = Bukkit.getPlayer(assister);
            if (assistPlayer != null) {
                Messages.send(assistPlayer, "economy.kill-transfer-assist",
                        "amount", String.format("%,d", assistShare),
                        "victim", victim.getName());
            }
            session.getRewardManager().grantAssist(assister, 0);
        }

        Messages.debug(DebugCategory.ECONOMY,victim.getName() + " killed by " + killer.getName() + " - transfer " + transfer
                + " (" + percent + "% of next pool " + nextPool + ", victim had " + victimPayout + " coming; killer " + killerShare + ", " + assisters.size() + " assist(s) at " + assistShare + ")");
    }

    /**
     * The kill-transfer rate for a kill made by {@code killerTeam}: the base rate, or a comeback
     * rate when that team is behind on this round's kills by one of the configured tiers. Both
     * teams start every round level, at half of the next pool each, so the comeback rates reset
     * every round.
     */
    private static double killTransferPercent(GameSession session, Team killerTeam, long nextPool) {
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        long killerTeamMoney = nextPool / 2 + teamTransfers(session, killerTeam);
        long otherTeamMoney = nextPool / 2 + teamTransfers(session, session.getOpposingTeam(killerTeam));
        String key = gamemodeKey(session);
        if (otherTeamMoney <= killerTeamMoney) return cfg.getKillTransferBasePercent(key);

        double deficitPercent = (otherTeamMoney - killerTeamMoney) * 100.0 / otherTeamMoney;
        Map.Entry<Double, Double> tier = cfg.getComebackTransferPercents(key).floorEntry(deficitPercent);
        return tier != null ? tier.getValue() : cfg.getKillTransferBasePercent(key);
    }

    /**
     * The extra percent a gamemode money bonus pays {@code team}: its {@code gamemode-bonus-comeback-tiers}
     * rate while it's behind on this round's kill transfers, measured as for the comeback kill rates.
     */
    public static double gamemodeBonusComebackPercent(GameSession session, Team team) {
        long nextPool = getNextRoundPool(session);
        long teamMoney = nextPool / 2 + teamTransfers(session, team);
        long otherMoney = nextPool / 2 + teamTransfers(session, session.getOpposingTeam(team));
        if (otherMoney <= teamMoney) return 0;

        double deficitPercent = (otherMoney - teamMoney) * 100.0 / otherMoney;
        Map.Entry<Double, Double> tier = CashClashPlugin.getInstance().getConfigManager()
                .getGamemodeBonusComebackPercents().floorEntry(deficitPercent);
        return tier != null ? tier.getValue() : 0;
    }

    private static long teamTransfers(GameSession session, Team team) {
        RoundData roundData = session.getCurrentRoundData();
        long total = 0;
        for (UUID uuid : team.getPlayers()) {
            total += roundData.getPoolTransfers(uuid);
        }
        return total;
    }

    public static double getTransferFee(GameSession session) {
        int round = getEconomyRound(session);
        ConfigManager cfg = CashClashPlugin.getInstance().getConfigManager();
        return switch (round) {
            case 1 -> cfg.getRound1TransferFee();
            case 2, 3 -> cfg.getRound23TransferFee();
            case 4, 5 -> cfg.getRound45TransferFee();
            case 6, 7 -> cfg.getLateRoundStealPercentage();
            default -> 0.0;
        };
    }

    /**
     * What a player can still transfer this round, out of {@code economy.max-transfer-per-round}.
     */
    public static long getTransferLeft(GameSession session, UUID player) {
        long limit = CashClashPlugin.getInstance().getConfigManager().getMaxTransferPerRound();
        RoundData roundData = session.getCurrentRoundData();
        long sent = roundData == null ? 0 : roundData.getMoneySent(player);
        return Math.max(0, limit - sent);
    }

    /**
     * Whether a transfer would take the player over this round's limit, telling them so if it would.
     */
    public static boolean refuseOverTransferLimit(GameSession session, Player sender, long amount) {
        long left = getTransferLeft(session, sender.getUniqueId());
        if (amount <= left) return false;

        Messages.send(sender, "transfer.over-round-limit", "amount", String.format("%,d", left));
        SoundUtils.play(sender, Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
        return true;
    }

    /**
     * The receiver gets the whole amount; the fee is charged to the sender on top of it.
     *
     * @return false if the sender can't cover the amount plus the fee
     */
    public static boolean transferMoney(CashClashPlayer sender, CashClashPlayer receiver, long amount, GameSession session) {
        long fee = (long) (amount * getTransferFee(session));
        if (!sender.canAfford(amount + fee)) {
            return false;
        }

        Messages.debug(DebugCategory.ECONOMY,"Transfer: " + sender.getPlayer().getName() + " -> " + receiver.getPlayer().getName() + " Amount: " + amount + " Fee: " + fee);

        sender.deductCoins(amount + fee);
        receiver.addCoins(amount);
        session.getCurrentRoundData().addMoneySent(sender.getUuid(), amount);

        return true;
    }

    /**
     * Resolves all player investments at end of round.
     * Awards bonus, breaks even, or applies penalty based on deaths this round.
     * Called at end of each combat phase, not at game end.
     */
    public static void resolveRoundInvestments(GameSession session) {
        for (CashClashPlayer ccp : session.getCashClashPlayers()) {
            Investment investment = ccp.getCurrentInvestment();
            if (investment == null) continue;

            Player p = Bukkit.getPlayer(ccp.getUuid());
            long returnAmount = investment.calculateReturn();
            String typeName = investment.getType().name().replace("_", " ");
            Messages.debug(p, DebugCategory.ECONOMY, "Investment " + typeName + " returns " + returnAmount);

            if (investment.isProfitable()) {
                // 0-1 deaths: Bonus
                ccp.addCoins(returnAmount);
                if (p != null && p.isOnline()) {
                    Messages.send(p, "round.investment-success");
                    Messages.send(p, "round.investment-success-detail",
                            "type_name", typeName,
                            "amount", String.format("%,d", returnAmount));
                    Messages.send(p, "round.investment-success-deaths",
                            "deaths", String.valueOf(investment.getDeaths()));
                    SoundUtils.play(p, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                }
            } else if (investment.isBreakEven()) {
                // 2 deaths: Break even
                ccp.addCoins(returnAmount);
                if (p != null && p.isOnline()) {
                    Messages.send(p, "round.investment-breakeven");
                    Messages.send(p, "round.investment-breakeven-detail",
                            "type_name", typeName,
                            "amount", String.format("%,d", returnAmount));
                    Messages.send(p, "round.investment-breakeven-deaths",
                            "deaths", String.valueOf(investment.getDeaths()));
                    SoundUtils.play(p, Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.0f);
                }
            } else {
                // 3+ deaths: Loss
                long penalty = investment.getType().getNegativeReturn();
                ccp.deductCoins(penalty);
                if (p != null && p.isOnline()) {
                    Messages.send(p, "round.investment-failed");
                    Messages.send(p, "round.investment-failed-detail",
                            "type_name", typeName,
                            "amount", String.format("%,d", penalty));
                    Messages.send(p, "round.investment-failed-deaths",
                            "deaths", String.valueOf(investment.getDeaths()));
                    SoundUtils.play(p, Sound.ENTITY_VILLAGER_NO, 1.0f, 0.8f);
                }
            }

            // Clear the investment after resolution
            ccp.setCurrentInvestment(null);
            ccp.setInvestedCoins(0);
        }
    }
}
