package me.psikuvit.cashClash.config;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;

/**
 * Manages shop.yml configuration for all shop item prices.
 */
public class ShopConfig {

    private FileConfiguration config;
    private final ConfigValidator validator;

    public ShopConfig() {
        this.validator = new ConfigValidator();
        loadConfig();
    }

    private void loadConfig() {
        File configFile = new File(CashClashPlugin.getInstance().getDataFolder(), "shop.yml");

        if (!configFile.exists()) {
            CashClashPlugin.getInstance().saveResource("shop.yml", false);
        }

        config = YamlConfiguration.loadConfiguration(configFile);

        // Validate and auto-add missing fields
        if (!validator.validateShopConfig(config, true)) {
            Messages.debug(DebugCategory.CONFIG, "Shop configuration has errors - check warnings above");
        }

        // Save if any fields were added
        if (validator.getAddedCount() > 0) {
            try {
                config.save(configFile);
                Messages.debug(DebugCategory.CONFIG, "Saved shop.yml with " + validator.getAddedCount() + " new default values");
            } catch (Exception e) {
                Messages.debug(DebugCategory.CONFIG, "Failed to save shop.yml: " + e.getMessage());
            }
        }
    }

    public void reload() {
        loadConfig();
        validator.logConfigDiff("shop.yml", 0); // TODO: track actual changes
    }

    public long getArmorPrice(String armorKey) {
        return config.getLong("armor." + armorKey, 0);
    }

    public long getWeaponPrice(String weaponKey) {
        return config.getLong("weapons." + weaponKey, 0);
    }

    public long getFoodPrice(String foodKey) {
        return config.getLong("food." + foodKey, 0);
    }

    public long getUtilityPrice(String utilityKey) {
        return config.getLong("utility." + utilityKey, 0);
    }

    public long getCustomItemPrice(String itemKey) {
        return config.getLong("custom-items." + itemKey, 0);
    }

    public long getCustomArmorPrice(String armorKey) {
        return config.getLong("custom-armor." + armorKey, 0);
    }

    public long getMythicItemPrice(String mythicKey) {
        return config.getLong("mythic-items." + mythicKey, 0);
    }

    public int getMiniShopMarkupPercent() {
        return config.getInt("mini-shop.markup-percent", 10);
    }

    /**
     * Whether a diamond sword is a trade-in for the Soul Katana (and gets taken by it), on top
     * of an iron sword.
     */
    public boolean isSoulKatanaDiamondSwordTradeIn() {
        return config.getBoolean("trade-ins.soul-katana-diamond-sword", true);
    }

    /**
     * How much of a traded-in item's cost comes off a non-mythic purchase, in percent.
     */
    public double getTradeInDiscountPercent() {
        return config.getDouble("trade-ins.discount-percent", 90);
    }

    public long getInvestmentCost(String investmentKey) {
        return config.getLong("investments." + investmentKey + ".cost", 0);
    }

    public long getInvestmentBonusReturn(String investmentKey) {
        return config.getLong("investments." + investmentKey + ".bonus-return", 0);
    }

    public long getInvestmentNegativeReturn(String investmentKey) {
        return config.getLong("investments." + investmentKey + ".negative-return", 0);
    }
}

