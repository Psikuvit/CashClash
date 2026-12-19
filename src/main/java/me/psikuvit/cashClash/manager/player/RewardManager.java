package me.psikuvit.cashClash.manager.player;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.manager.game.EconomyManager;
import me.psikuvit.cashClash.manager.items.armor.InvestorSetHandler;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.RewardType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Single funnel for every achievement-style coin reward (kills, assists, bonuses, objective
 * completions, the buy-phase round share, weapon rewards, supply drops).
 * Shop refunds/purchases, money transfers, admin coin grants, and investment payouts are
 * transactions rather than earned rewards and don't go through here.
 *
 * <p>Centralizes three things that used to be duplicated at each call site: the coin
 * multiplier (the comeback percent on gamemode money bonuses), the {@code messages.yml} key to announce a reward with (via
 * {@link RewardType}), and the Investor's Set kill/objective bonus trigger.</p>
 */
public class RewardManager {

    private static final Set<RewardType> GAMEMODE_BONUSES = EnumSet.of(
            RewardType.CTF_CARRIER_KILL_BONUS, RewardType.KC_CONFIRM_BONUS, RewardType.PTP_KILL_STREAK_BONUS);

    private final GameSession session;

    public RewardManager(GameSession session) {
        this.session = session;
    }

    /**
     * Grant a reward: applies the multiplier, adds the coins, and sends the type's
     * {@code messages.yml} announcement if it has one.
     *
     * @param player the recipient
     * @param type the reward type (resolves the message key)
     * @param amount the base amount, before the multiplier
     * @param placeholders alternating key/value pairs forwarded to {@link Messages#send}
     */
    public void grant(Player player, RewardType type, long amount, String... placeholders) {
        if (player == null) return;
        grant(player.getUniqueId(), type, amount, placeholders);
    }

    /**
     * Same as {@link #grant(Player, RewardType, long, String...)}, but works from a UUID so
     * a disconnected-but-still-in-session player still gets credited (e.g. the buy-phase round
     * share) - the message is simply skipped if they're not online to see it.
     *
     * @return the coins actually added, after the multiplier (0 if the player isn't in the game)
     */
    public long grant(UUID playerUuid, RewardType type, long amount, String... placeholders) {
        CashClashPlayer ccp = session.getCashClashPlayer(playerUuid);
        if (ccp == null) return 0;

        long finalAmount = applyMultiplier(playerUuid, type, amount);
        Messages.debug(ccp.getPlayer(), DebugCategory.ECONOMY, "Reward " + type + ": " + finalAmount
                + (finalAmount != amount ? " (base " + amount + ")" : ""));
        ccp.addCoins(finalAmount);

        if (type.getMessageKey() == null) return finalAmount;

        Player player = Bukkit.getPlayer(playerUuid);
        if (player != null && player.isOnline()) {
            Messages.send(player, type.getMessageKey(), withAmount(placeholders, amount, finalAmount));
        }
        return finalAmount;
    }

    /**
     * The placeholders with {@code amount} showing what was actually paid.
     */
    private static String[] withAmount(String[] placeholders, long base, long paid) {
        if (base == paid) return placeholders;
        String[] copy = placeholders.clone();
        for (int i = 0; i + 1 < copy.length; i += 2) {
            if (copy[i].equals("amount")) copy[i + 1] = String.format("%,d", paid);
        }
        return copy;
    }

    /**
     * Kill / objective completion: grants {@code amount} (if positive, via {@link #grant})
     * and, for investor-eligible types, always runs the Investor's Set bonus check -
     * replaces direct {@code InvestorSetHandler} calls from gamemode/listener code.
     */
    public void grantKillOrObjective(Player player, RewardType type, long amount, String... placeholders) {
        if (player == null) return;

        if (amount > 0) {
            grant(player, type, amount, placeholders);
        }

        if (type.isInvestorEligible()) {
            Messages.debug(player, DebugCategory.ECONOMY, "Investor's objective check for " + type);
            CashClashPlugin.getInstance().getCustomArmorManager().getHandler(InvestorSetHandler.class)
                    .onInvestorReward(player, session);
        }
    }

    /**
     * Kill assist: grants the assister's share of a kill transfer (if positive) and always runs
     * the Investor's Set assist bonus check.
     */
    public void grantAssist(UUID playerUuid, long amount, String... placeholders) {
        if (amount > 0) {
            grant(playerUuid, RewardType.KILL_ASSIST, amount, placeholders);
        }

        Player player = Bukkit.getPlayer(playerUuid);
        if (player != null) {
            CashClashPlugin.getInstance().getCustomArmorManager().getHandler(InvestorSetHandler.class)
                    .onInvestorAssist(player, session);
        }
    }

    /**
     * Gamemode money bonuses pay a team that's behind on this round's kill transfers its
     * comeback percent more ({@link EconomyManager#gamemodeBonusComebackPercent}).
     */
    private long applyMultiplier(UUID playerUuid, RewardType type, long amount) {
        if (!GAMEMODE_BONUSES.contains(type)) return amount;
        Team team = session.getPlayerTeam(playerUuid);
        if (team == null) return amount;
        double percent = EconomyManager.gamemodeBonusComebackPercent(session, team);
        return Math.round(amount * (1 + percent / 100.0));
    }
}
