package me.psikuvit.cashClash.manager.items.armor;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomArmorItem;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * Investor's Set - rewards the wearer's team coins on kills and objective completions.
 */
public class InvestorSetHandler extends ArmorSetHandler {

    public InvestorSetHandler(CustomArmorManager manager) {
        super(manager);
    }

    public int countInvestorsPieces(Player p) {
        int cnt = 0;
        for (CustomArmorItem ca : getEquippedCustomArmor(p)) {
            if (ca.isInvestorsSet()) cnt++;
        }
        return cnt;
    }

    /**
     * Balance tradeoff for the set's passive team income: melee damage dealt is reduced 5%
     * per Investor's Set piece worn (e.g. full 4-piece set = -20%).
     * @return melee damage multiplier, 1.0 if no pieces are worn
     */
    public double getMeleeDamageMultiplier(Player player) {
        int pieces = countInvestorsPieces(player);
        if (pieces <= 0) return 1.0;
        return 1.0 - (cfg.getInvestorMeleeDamageBonusPerPiece() * pieces) * CashClashPlugin.getInstance().getShopService().getShopRound(player);
    }

    /**
     * Calculate the price for an investor piece based on how many are already owned.
     */
    public long getInvestorPrice(CustomArmorItem armor, int piecesOwned) {
        if (!armor.isInvestorsSet()) return armor.getBasePrice();
        // Each piece increases price by 25%
        double multiplier = Math.pow(1.25, piecesOwned);
        return Math.round(armor.getBasePrice() * multiplier);
    }

    /**
     * Investor's Set: reward the wearer's team coins on a kill or objective completion
     * (CTF flag capture, Kill Confirm tag confirm - a Protect The President assassination
     * is just a kill). Routed through {@link me.psikuvit.cashClash.manager.player.RewardManager#grantKillOrObjective}
     * rather than called directly by gamemode code.
     */
    public void onInvestorReward(Player player, GameSession session) {
        rewardTeam(player, session, cfg.getInvestorKillObjectiveRewardPerPiece(), "armor.investor-reward");
    }

    /**
     * Investor's Set: reward the wearer's team coins when the wearer assists a kill. Routed
     * through {@link me.psikuvit.cashClash.manager.player.RewardManager#grantAssist}.
     */
    public void onInvestorAssist(Player player, GameSession session) {
        rewardTeam(player, session, cfg.getInvestorAssistRewardPerPiece(), "armor.investor-assist-reward");
    }

    /**
     * Investor's Set in the practice range: killing one of its enemy mobs pays the wearer what a
     * kill in a game would - only them, since the range has no teams, and silently, so it never
     * counts toward their lifetime coins earned.
     */
    public void onInvestorPracticeKill(Player player) {
        int pieces = countInvestorsPieces(player);
        if (pieces <= 0) return;

        long reward = cfg.getInvestorKillObjectiveRewardPerPiece() * pieces;
        CashClashPlayer wallet = CashClashPlayer.from(player);
        if (wallet != null) wallet.addCoinsSilently(reward);
        playInvestorRewardEffect(player, reward, "armor.investor-reward");
    }

    /**
     * Pays every player on the wearer's team {@code rewardPerPiece} for each Investor's piece
     * the wearer has on.
     */
    private void rewardTeam(Player player, GameSession session, long rewardPerPiece, String messageKey) {
        if (player == null || session == null) return;
        int pieces = countInvestorsPieces(player);
        if (pieces <= 0) return;

        Team team = session.getPlayerTeam(player);
        if (team == null) return;

        long reward = rewardPerPiece * pieces;
        Messages.debug(player, DebugCategory.ECONOMY,"InvestorSet: " + messageKey + " pieces=" + pieces + " reward=" + reward);
        for (UUID uuid : team.getPlayers()) {
            CashClashPlayer ccp = session.getCashClashPlayer(uuid);
            if (ccp != null) {
                ccp.addCoins(reward);
            }
            Player teammate = Bukkit.getPlayer(uuid);
            if (teammate != null && teammate.isOnline()) {
                playInvestorRewardEffect(teammate, reward, messageKey);
            }
        }
    }

    /**
     * Play the coin reward particle/sound effect for an investor reward recipient.
     */
    private void playInvestorRewardEffect(Player player, long reward, String messageKey) {
        SoundUtils.play(player, Sound.BLOCK_NOTE_BLOCK_BELL, 1.0f, 1.0f);
        Messages.send(player, messageKey, "reward", String.format("%,d", reward));
        ParticleUtils.emeraldRing(player, cfg.getInvestorRewardEmeraldCount());
    }

    @Override
    public void cleanup() {
        // No persistent state
    }

    @Override
    public void resetRoundTracking() {
        // No persistent state
    }
}
