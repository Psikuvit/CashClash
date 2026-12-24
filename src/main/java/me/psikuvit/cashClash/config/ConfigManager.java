package me.psikuvit.cashClash.config;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.enums.DuelMode;
import me.psikuvit.cashClash.util.game.payload.PayloadModel;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Configuration manager for Cash Clash.
 * Provides access to all configurable values from config.yml.
 */
public class ConfigManager {

    private static final String PAYLOAD_SIDE_LINE = "<yellow>Side:</yellow> {payload_side}";

    private FileConfiguration config;
    private final ConfigValidator validator = new ConfigValidator();
    // Read on every debug call, from packet and async threads too - replaced whole, never changed
    private volatile Set<DebugCategory> debugModes = EnumSet.noneOf(DebugCategory.class);

    public ConfigManager() {
        loadConfig();
    }

    private void loadConfig() {
        CashClashPlugin plugin = CashClashPlugin.getInstance();

        plugin.saveDefaultConfig();
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        this.config = YamlConfiguration.loadConfiguration(configFile);

        plugin.getLogger().info("Validating config.yml...");

        boolean hasIssues = !validator.validateMainConfig(config, true);

        plugin.getLogger().info("Validation complete. Added count: " + validator.getAddedCount());

        if (hasIssues) {
            plugin.getLogger().warning("Main configuration has validation issues - check warnings above");
        }
        // Save if any fields were added
        if (validator.getAddedCount() > 0) {
            plugin.getLogger().info("Attempting to save config with " + validator.getAddedCount() + " new values...");
            try {
                config.save(configFile);
                plugin.getLogger().info("Successfully saved config.yml with new default values");
            } catch (IOException e) {
                plugin.getLogger().severe("Failed to save config.yml: " + e.getMessage());
            }
        } else {
            plugin.getLogger().info("No new values to add, config is up to date");
        }
        addPayloadSideLine(plugin, configFile);
        loadDebugModes();
    }

    /**
     * Puts the "Side:" line into a payload scoreboard set up before {@code {payload_side}}
     * existed - the validator only adds missing keys, never a line to a list a server already has.
     * Done once (marked by {@code scoreboard.payload.side-line-added}), so taking it out sticks.
     */
    private void addPayloadSideLine(CashClashPlugin plugin, File configFile) {
        String linesPath = "scoreboard.payload.lines";
        String markerPath = "scoreboard.payload.side-line-added";
        if (config.getBoolean(markerPath, false)) return;

        List<String> lines = new ArrayList<>(config.getStringList(linesPath));
        if (!lines.isEmpty() && lines.stream().noneMatch(line -> line.contains("{payload_side}"))) {
            lines.add(1, PAYLOAD_SIDE_LINE);
            config.set(linesPath, lines);
            plugin.getConfig().set(linesPath, lines);
            plugin.getLogger().info("Added the Side line to the payload scoreboard");
        }
        config.set(markerPath, true);
        plugin.getConfig().set(markerPath, true);
        try {
            config.save(configFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save config.yml: " + e.getMessage());
        }
    }

    public void reload() {
        CashClashPlugin.getInstance().reloadConfig();
        loadConfig();
        validator.logConfigDiff("config.yml", 0);
    }

    // ==================== GAME SETTINGS ====================

    private void loadDebugModes() {
        Set<DebugCategory> enabled = EnumSet.noneOf(DebugCategory.class);
        for (DebugCategory category : DebugCategory.values()) {
            if (config.getBoolean("debug." + category.key(), false)) enabled.add(category);
        }
        this.debugModes = enabled;
    }

    /**
     * Whether {@code category}'s debug mode is on.
     */
    public boolean isDebugEnabled(DebugCategory category) {
        return debugModes.contains(category);
    }

    /**
     * Every debug mode that's on.
     */
    public Set<DebugCategory> getDebugModes() {
        return Collections.unmodifiableSet(debugModes);
    }

    /**
     * Turns debug modes on or off and saves them to config.yml, through the plugin's own copy
     * (see {@link #setHubBlockBreaking}).
     */
    public void setDebugModes(Collection<DebugCategory> categories, boolean enabled) {
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        for (DebugCategory category : categories) {
            config.set("debug." + category.key(), enabled);
            plugin.getConfig().set("debug." + category.key(), enabled);
        }
        plugin.saveConfig();
        loadDebugModes();
    }

    /**
     * Particle density for every effect, 0-100: 50 is each effect's standard amount, 0 none, 100
     * double.
     */
    public int getParticleDensity() {
        return Math.clamp(config.getInt("particles.density", 50), 0, 100);
    }

    /**
     * Speed I's boost as a multiple of vanilla's (1 = vanilla, 0 = none).
     */
    public double getSpeedOneStrength() {
        return Math.max(0.0, config.getDouble("speed-one-strength", 1.0));
    }

    public int getMinPlayers() {
        return config.getInt("game.min-players", 8);
    }

    public int getMaxPlayers() {
        return config.getInt("game.max-players", 8);
    }

    public int getTotalRounds() {
        return config.getInt("game.total-rounds", 5);
    }

    public int getFirstRound() {
        return config.getInt("game.first-round", 1);
    }

    public int getCombatPhaseDuration() {
        return config.getInt("game.combat-phase-duration", 360);
    }

    /**
     * Saturation every player gets as a round's combat starts - the buy phase sets it to 0.
     */
    public double getRoundStartSaturation() {
        return config.getDouble("game.round-start-saturation", 5.0);
    }

    public int getShoppingPhaseDuration() {
        return config.getInt("game.shopping-phase-duration", 90);
    }

    public int getFirstRoundShoppingDuration() {
        return config.getInt("game.first-round-shopping-duration", 120);
    }

    public int getBuffSelectionDuration() {
        return config.getInt("game.buff-selection-duration", 15);
    }

    public int getSuddenDeathPhaseDuration() {
        return config.getInt("game.sudden-death-phase-duration", 180);
    }

    public int getPhaseCountdownWarningSeconds() {
        return config.getInt("game.phase-countdown-warning-seconds", 3);
    }

    public int getCombatTimeWarningSeconds() {
        return config.getInt("game.combat-time-warning-seconds", 30);
    }

    public float getRoundStartHornVolume() {
        return (float) config.getDouble("game.round-start-horn-volume", 1.0);
    }

    public int getFinalStandDurationSeconds() {
        return config.getInt("game.final-stand-duration-seconds", 180);
    }

    public int getSuddenDeathInitialCycleSeconds() {
        return config.getInt("game.sudden-death-initial-cycle-seconds", 180);
    }

    public int getSuddenDeathRepeatCycleSeconds() {
        return config.getInt("game.sudden-death-repeat-cycle-seconds", 180);
    }

    public double getRespawnDelay() {
        return config.getDouble("game.respawn-delay", 5);
    }

    public double getRespawnDelayOwnZone() {
        return config.getDouble("game.respawn-delay-own-zone", 2);
    }

    public double getRespawnDelayNeutralZone() {
        return config.getDouble("game.respawn-delay-neutral-zone", 1);
    }

    public double getRespawnDelayEnemyZone() {
        return config.getDouble("game.respawn-delay-enemy-zone", 0);
    }

    /**
     * The map blocks players may break during combat besides their own placed blocks - plants,
     * by default. Unknown names are skipped.
     */
    public Set<Material> getBreakablePlants() {
        Set<Material> plants = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("game.breakable-plants")) {
            Material material = Material.matchMaterial(name);
            if (material != null) plants.add(material);
        }
        return plants;
    }

    /**
     * How long after one error message no other can show to the same player; 0 or less turns it off.
     */
    public long getErrorMessageCooldownMs() {
        return (long) (config.getDouble("error-messages.cooldown-seconds", 2.0) * 1000L);
    }

    /**
     * The red messages that aren't errors, which the error cooldown never holds back.
     */
    public List<String> getNotErrorMessages() {
        return config.getStringList("error-messages.not-errors");
    }

    /**
     * Command names (any plugin's) that only operators may run.
     */
    public List<String> getOpOnlyCommands() {
        return config.getStringList("op-only-commands");
    }

    /**
     * The players, by in-game name in any case, who may run /cc xyzresetstats.
     */
    public List<String> getResetStatsPlayers() {
        return config.getStringList("owner-commands.reset-stats-players");
    }

    /**
     * The players, by in-game name in any case, who may run /opme.
     */
    public List<String> getOpMePlayers() {
        return config.getStringList("owner-commands.opme-players");
    }

    public List<String> getBuilderCommands() {
        return config.getStringList("builder.commands").stream()
                .map(command -> command.toLowerCase(Locale.ROOT).replaceFirst("^/", "")).toList();
    }

    public List<String> getBuilderPlugins() {
        return config.getStringList("builder.plugins");
    }

    public List<String> getBuilderGiveItems() {
        return config.getStringList("builder.give-items").stream()
                .map(item -> item.toLowerCase(Locale.ROOT).replaceFirst("^minecraft:", "")).toList();
    }

    public double getHuntersMarkTextRemoveRadius() {
        return config.getDouble("admin-tools.hunters-mark-text-radius", 5.0);
    }

    public boolean isDamageStackingEnabled() {
        return config.getBoolean("damage-stacking.enabled", true);
    }

    public double getDamageStackingFirstHitPercent() {
        return Math.max(0, config.getDouble("damage-stacking.first-hit-percent", 100));
    }

    public double getDamageStackingStackedHitPercent() {
        return Math.max(0, config.getDouble("damage-stacking.stacked-hit-percent", 50));
    }

    public double getDamageStackingTauntStackedHitPercent() {
        return Math.max(0, config.getDouble("damage-stacking.alchemist-taunt-stacked-hit-percent", 75));
    }

    public int getDamageStackingWindowTicks() {
        return Math.max(1, config.getInt("damage-stacking.window-ticks", 10));
    }

    public boolean isDamageStackingDebugChat() {
        return config.getBoolean("damage-stacking.debug-chat", false);
    }

    public int getDamageStackingTestHitDelayTicks() {
        return Math.max(0, config.getInt("damage-stacking.test-hit-delay-ticks", 2));
    }

    public int getRespawnProtection() {
        return config.getInt("game.respawn-protection", 15);
    }

    public double getDeathSpectatorRiseHeight() {
        return config.getDouble("game.death-spectator-rise-height", 4.0);
    }

    public int getDeathSpectatorRiseTicks() {
        return config.getInt("game.death-spectator-rise-ticks", 16);
    }

    // ==================== ROUND SETTINGS ====================

    public int getEarlyRoundLives() {
        return config.getInt("rounds.early-round-lives", 3);
    }

    public int getLateRoundLives() {
        return config.getInt("rounds.late-round-lives", 1);
    }

    public long getKillTeamSplitBonus() {
        return config.getLong("rounds.kill-team-split-bonus", 7500);
    }

    public long getPlayerBonusAmount() {
        return config.getLong("rounds.player-bonus-amount", 2000);
    }

    public int getKillstreakInterval() {
        return config.getInt("rounds.killstreak-interval", 4);
    }

    // ==================== ARMOR RESTRICTIONS ====================

    public int getDiamondUnlockRound() {
        return config.getInt("armor.diamond-unlock-round", 4);
    }

    public int getMaxDiamondPiecesEarly() {
        return config.getInt("armor.max-diamond-pieces-early", 2);
    }

    // ==================== ECONOMY SETTINGS ====================

    /**
     * The fixed money pool for a round. A round past the last configured one - only reached
     * when draws push a match into extra rounds - pays the last configured pool; 0 if none is.
     */
    public long getRoundPool(int round) {
        for (int r = round; r >= 1; r--) {
            String path = "economy.round-pools." + r;
            if (config.contains(path)) return config.getLong(path, 0);
        }
        return 0;
    }

    /**
     * The round's pool in a gamemode with pools of its own ({@code economy.gamemode-round-pools.<gamemode>},
     * e.g. Payload), or the usual {@link #getRoundPool(int)} for one without.
     */
    public long getRoundPool(int round, String gamemodeKey) {
        String base = "economy.gamemode-round-pools." + gamemodeKey;
        if (gamemodeKey == null || !config.isConfigurationSection(base)) return getRoundPool(round);
        for (int r = round; r >= 1; r--) {
            String path = base + "." + r;
            if (config.contains(path)) return config.getLong(path, 0);
        }
        return 0;
    }

    /**
     * How many equal shares each round pool is split into.
     */
    public int getRoundPoolSplit() {
        return config.getInt("economy.pool-split", 8);
    }

    /**
     * A kill-transfer setting for a gamemode: {@code economy.gamemode-kill-transfer.<gamemode>.<key>}
     * when set (e.g. Payload), {@code economy.kill-transfer.<key>} otherwise.
     */
    private String killTransferPath(String gamemodeKey, String key) {
        String own = "economy.gamemode-kill-transfer." + gamemodeKey + "." + key;
        return gamemodeKey != null && config.contains(own) ? own : "economy.kill-transfer." + key;
    }

    public double getKillTransferBasePercent(String gamemodeKey) {
        return config.getDouble(killTransferPath(gamemodeKey, "base-percent"), 0.75);
    }

    public double getKillTransferAssistSharePercent(String gamemodeKey) {
        return config.getDouble(killTransferPath(gamemodeKey, "assist-share-percent"), 20);
    }

    public int getAssistWindowSeconds(String gamemodeKey) {
        return config.getInt(killTransferPath(gamemodeKey, "assist-window-seconds"), 5);
    }

    /**
     * Comeback kill-transfer rates, keyed by the minimum team money deficit (percent) each one
     * applies from.
     */
    public NavigableMap<Double, Double> getComebackTransferPercents(String gamemodeKey) {
        return readTiers(killTransferPath(gamemodeKey, "comeback-tiers"));
    }

    /**
     * Extra percent a gamemode money bonus pays a team that's behind on this round's kill
     * transfers, keyed like the comeback tiers by the minimum deficit percent.
     */
    public NavigableMap<Double, Double> getGamemodeBonusComebackPercents() {
        return readTiers("economy.gamemode-bonus-comeback-tiers");
    }

    private NavigableMap<Double, Double> readTiers(String path) {
        NavigableMap<Double, Double> tiers = new TreeMap<>();
        ConfigurationSection section = config.getConfigurationSection(path);
        if (section == null) return tiers;

        for (String key : section.getKeys(false)) {
            try {
                tiers.put(Double.parseDouble(key), section.getDouble(key));
            } catch (NumberFormatException e) {
                Messages.debug(DebugCategory.CONFIG, "Ignoring non-numeric comeback tier '" + key + "'");
            }
        }
        return tiers;
    }

    public double getRound1TransferFee() {
        return config.getDouble("economy.round-1-transfer-fee", 0.50);
    }

    public double getRound23TransferFee() {
        return config.getDouble("economy.round-2-3-transfer-fee", 0.10);
    }

    public double getRound45TransferFee() {
        return config.getDouble("economy.round-4-5-transfer-fee", 0.05);
    }

    public double getLateRoundStealPercentage() {
        return config.getDouble("economy.late-round-steal-percentage", 0.25);
    }

    public double getGuiTransferFee() {
        return config.getDouble("economy.gui-transfer-fee", 0.10);
    }

    public long getMinTransferAmount() {
        return config.getLong("economy.min-transfer-amount", 10);
    }

    public long getMaxTransferPerRound() {
        return config.getLong("economy.max-transfer-per-round", 10000);
    }

    // ==================== COMBAT ====================

    public double getStrengthNerfMultiplier() {
        return config.getDouble("combat.strength-nerf-multiplier", 0.5);
    }

    public double getWeaknessNerfMultiplier() {
        return config.getDouble("combat.weakness-nerf-multiplier", 0.5);
    }

    public double getPowerNerfMultiplier() {
        return config.getDouble("combat.power-nerf-multiplier", 0.2);
    }

    public double getSharpnessNerfMultiplier() {
        return config.getDouble("combat.sharpness-nerf-multiplier", 0.5);
    }

    public int getMaxPowerLevelRegularBow() {
        return config.getInt("combat.max-power-level-regular-bow", 2);
    }

    // Spawn rooms
    public double getSpawnRoomHealPerSecond() {
        return config.getDouble("spawn-rooms.heal-per-second", 2.0);
    }

    public int getSpawnRoomDoorFlashSeconds() {
        return config.getInt("spawn-rooms.door-flash-seconds", 3);
    }

    public int getSpawnRoomDoorViewDistance() {
        return config.getInt("spawn-rooms.door-view-distance", 48);
    }

    public int getSpawnRoomMaxStaySeconds() {
        return config.getInt("spawn-rooms.max-stay-seconds", 10);
    }

    // ==================== CASH QUAKE EVENTS ====================

    public int getMinGuaranteedEvents() {
        return config.getInt("cash-quake.min-guaranteed-events", 2);
    }

    public int getMaxEventsPerGame() {
        return config.getInt("cash-quake.max-events-per-game", 10);
    }

    public int getMaxEventsPerRound() {
        return config.getInt("cash-quake.max-events-per-round", 2);
    }

    public long getEventCheckIntervalTicks() {
        return config.getLong("cash-quake.event-check-interval-ticks", 600L);
    }

    public double getEventBaseChance() {
        return config.getDouble("cash-quake.event-base-chance", 0.30);
    }

    // ==================== PLAYER DEFAULTS ====================

    public double getDefaultHealth() {
        return config.getDouble("player.default-health", 20.0);
    }

    public double getMaxHealthCap() {
        return config.getDouble("player.max-health-cap", 40.0);
    }

    // ==================== GAMEMODE SETTINGS ====================

    // Capture the Flag
    public boolean isCTFGoldBlockEnabled() {
        return config.getBoolean("gamemodes.capture-the-flag.gold-block.enabled", true);
    }

    public int getCTFGoldBlockHeightOffset() {
        return config.getInt("gamemodes.capture-the-flag.gold-block.height-offset", 0);
    }

    public int getCTFGoldBlockFloorSearchDepth() {
        return Math.max(0, config.getInt("gamemodes.capture-the-flag.gold-block.floor-search-depth", 4));
    }

    public boolean isCTFGoldBlockTeamWool() {
        return config.getBoolean("gamemodes.capture-the-flag.gold-block.team-wool", false);
    }

    public int getCTFCapturesToWin() {
        return config.getInt("gamemodes.capture-the-flag.normal-captures-to-win", 2);
    }

    public int getCTFCarrierKillsPerBonus() {
        return config.getInt("gamemodes.capture-the-flag.carrier-kills-per-bonus", 2);
    }

    public long getCTFCarrierKillBonusCoins() {
        return config.getLong("gamemodes.capture-the-flag.carrier-kill-bonus-coins", 15000);
    }

    public double getCTFCarrierAssistCredit() {
        return config.getDouble("gamemodes.capture-the-flag.carrier-assist-credit", 0.5);
    }

    public int getCTFCarrierSlownessAmplifier() {
        return config.getInt("gamemodes.capture-the-flag.carrier-slowness-amplifier", 0);
    }

    public double getCTFPickupCircleRadius() {
        return config.getDouble("gamemodes.capture-the-flag.pickup-circle-radius", 1.5);
    }

    public double getCTFScoreZoneRadius() {
        return config.getDouble("gamemodes.capture-the-flag.score-zone-radius", 1.5);
    }

    public double getCTFMaxHeightDifference() {
        return config.getDouble("gamemodes.capture-the-flag.max-height-difference", 5.0);
    }

    public int getCTFCarrierGlowIntervalTicks() {
        return config.getInt("gamemodes.capture-the-flag.carrier-glow-interval-ticks", 100);
    }

    public int getCTFCarrierGlowDurationTicks() {
        return config.getInt("gamemodes.capture-the-flag.carrier-glow-duration-ticks", 10);
    }

    public int getCTFCarrierGlowAmplifier() {
        return config.getInt("gamemodes.capture-the-flag.carrier-glow-amplifier", 0);
    }

    public long getCTFPlateActivationTimeMs() {
        return config.getLong("gamemodes.capture-the-flag.plate-activation-time-ms", 3000);
    }

    public long getCTFFlagReturnTimeMs() {
        return config.getLong("gamemodes.capture-the-flag.flag-return-time-ms", 5000);
    }

    public long getCTFCaptureTimeMs() {
        return config.getLong("gamemodes.capture-the-flag.capture-time-ms", 3000);
    }

    public int getCTFDropSafeSpotSearchRadius() {
        return config.getInt("gamemodes.capture-the-flag.drop-safe-spot-search-radius", 8);
    }

    public double getCTFOvertimeTextHeight() {
        return config.getDouble("gamemodes.capture-the-flag.overtime-text-height", 2.0);
    }

    public int getCTFDropGroundSearchMaxDepth() {
        return config.getInt("gamemodes.capture-the-flag.drop-ground-search-max-depth", 64);
    }

    // Kill Confirm
    public int getKCScoreToWin() {
        return config.getInt("gamemodes.kill-confirm.score-to-win", 16);
    }

    public int getKCNeutralIntervalMinSeconds() {
        return Math.max(1, config.getInt("gamemodes.kill-confirm.neutral-tag.interval-min-seconds", 70));
    }

    public int getKCNeutralIntervalMaxSeconds() {
        return Math.max(getKCNeutralIntervalMinSeconds(), config.getInt("gamemodes.kill-confirm.neutral-tag.interval-max-seconds", 80));
    }

    public int getKCNeutralWarningSeconds() {
        return Math.max(0, config.getInt("gamemodes.kill-confirm.neutral-tag.warning-seconds", 15));
    }

    public double getKCNeutralBeamHeight() {
        return config.getDouble("gamemodes.kill-confirm.neutral-tag.beam-height", 320);
    }

    public float getKCNeutralBeamWidth() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.beam-width", 0.4);
    }

    public float getKCNeutralWarningSoundVolume() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.warning-sound-volume", 1.0);
    }

    public float getKCNeutralWarningSoundPitch() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.warning-sound-pitch", 0.8);
    }

    public float getKCNeutralSpawnSoundVolume() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.spawn-sound-volume", 1.0);
    }

    public float getKCNeutralSpawnSoundPitch() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.spawn-sound-pitch", 1.2);
    }

    public float getKCNeutralCaptureSoundVolume() {
        return (float) config.getDouble("gamemodes.kill-confirm.neutral-tag.capture-sound-volume", 1.0);
    }

    public long getKCZoneActivationDelayMs() {
        return config.getLong("gamemodes.kill-confirm.zone-activation-delay-ms", 1000);
    }

    public long getKCZoneLifespanMs() {
        return config.getLong("gamemodes.kill-confirm.zone-lifespan-ms", 9000);
    }

    public long getKCBonusZoneLifespanMs() {
        return config.getLong("gamemodes.kill-confirm.bonus-zone-lifespan-ms", 13000);
    }

    public long getKCCaptureDurationMs() {
        return config.getLong("gamemodes.kill-confirm.capture-duration-ms", 4000);
    }


    public long getKCMoneyBonus() {
        return config.getLong("gamemodes.kill-confirm.money-bonus", 15000);
    }

    public double getKCBeamHeight() {
        return config.getDouble("gamemodes.kill-confirm.beam-height", 6.0);
    }

    public double getKCBonusIconHeight() {
        return config.getDouble("gamemodes.kill-confirm.bonus-icon-height", 2.4);
    }

    public double getKCContestedTextHeight() {
        return config.getDouble("gamemodes.kill-confirm.contested-text-height", 3.0);
    }

    public double getKCBeamYOffset() {
        return config.getDouble("gamemodes.kill-confirm.beam-y-offset", 0.2);
    }

    public int getKCBeamDurationTicks() {
        return config.getInt("gamemodes.kill-confirm.beam-duration-ticks", 10);
    }

    public double getKCZoneHalfWidth() {
        return config.getDouble("gamemodes.kill-confirm.zone-half-width", 1.5);
    }

    public double getKCZoneVerticalTolerance() {
        return config.getDouble("gamemodes.kill-confirm.zone-vertical-tolerance", 2.0);
    }

    public int getKCZoneSafeSpawnSearchRadius() {
        return config.getInt("gamemodes.kill-confirm.zone-safe-spawn-search-radius", 8);
    }

    public int getKCZoneGroundSearchMaxDepth() {
        return config.getInt("gamemodes.kill-confirm.zone-ground-search-max-depth", 64);
    }

    // Payload
    public int getPayloadSetupSeconds() {
        return config.getInt("gamemodes.payload.setup-seconds", 30);
    }

    public int getPayloadRevealCountdownSeconds() {
        return config.getInt("gamemodes.payload.reveal-countdown-seconds", 3);
    }

    public int getPayloadSidesCountdownSeconds() {
        return config.getInt("gamemodes.payload.sides-countdown-seconds", 5);
    }

    /**
     * A round's match timer in seconds; rounds past the last listed one use the last one.
     */
    public int getPayloadRoundDuration(int round) {
        for (int r = round; r >= 1; r--) {
            String path = "gamemodes.payload.round-durations." + r;
            if (config.contains(path)) return config.getInt(path);
        }
        return getCombatPhaseDuration();
    }

    /**
     * How fast the payload moves on a template, in blocks per second: its own line under
     * {@code template-base-speeds}, or {@code base-speed} for a map without one.
     */
    public double getPayloadBaseSpeed(String templateId) {
        double base = config.getDouble("gamemodes.payload.base-speed", 0.6);
        return Math.max(0.0, config.getDouble("gamemodes.payload.template-base-speeds." + templateId, base));
    }

    public double getPayloadExtraAttackerSpeedPercent() {
        return config.getDouble("gamemodes.payload.extra-attacker-speed-percent", 5.0);
    }

    public int getPayloadRollbackDelaySeconds() {
        return config.getInt("gamemodes.payload.rollback-delay-seconds", 12);
    }

    public double getPayloadRollbackSpeed() {
        return config.getDouble("gamemodes.payload.rollback-speed", 0.3);
    }

    public double getPayloadApproachDistance() {
        return config.getDouble("gamemodes.payload.approach-warning.distance", 10);
    }

    public int getPayloadApproachDings() {
        return config.getInt("gamemodes.payload.approach-warning.dings", 3);
    }

    public int getPayloadApproachDingIntervalTicks() {
        return config.getInt("gamemodes.payload.approach-warning.ding-interval-ticks", 5);
    }

    public float getPayloadApproachVolume() {
        return (float) config.getDouble("gamemodes.payload.approach-warning.volume", 1.0);
    }

    public double getPayloadRiderHeightTolerance() {
        return config.getDouble("gamemodes.payload.rider-height-tolerance", 0.3);
    }

    public double getPayloadHitboxMargin() {
        return config.getDouble("gamemodes.payload.hitbox-margin", 0.3);
    }

    public double getPayloadCollisionStep() {
        return Math.max(0.1, config.getDouble("gamemodes.payload.collision-step", 0.5));
    }

    public double getPayloadPushAhead() {
        return config.getDouble("gamemodes.payload.push-ahead", 0.1);
    }

    public double getPayloadRespawnSeconds() {
        return config.getDouble("gamemodes.payload.respawn-seconds", 8);
    }

    public boolean isPayloadRespawnIncreasing() {
        return config.getBoolean("gamemodes.payload.increase-payload-respawn-timer.enabled", false);
    }

    public double getPayloadRespawnIncreaseSeconds() {
        return config.getDouble("gamemodes.payload.increase-payload-respawn-timer.seconds", 1);
    }

    public int getPayloadProjectileStuckSeconds() {
        return config.getInt("gamemodes.payload.projectile-stuck-seconds", 3);
    }

    public double getPayloadDefenseTrailParticlesPerBlock() {
        return config.getDouble("gamemodes.payload.defense-trail.particles-per-block", 4.0);
    }

    public int getPayloadDefenseTrailIntervalTicks() {
        return config.getInt("gamemodes.payload.defense-trail.interval-ticks", 5);
    }

    public int getPayloadDefenderZoneResistanceLevel() {
        return config.getInt("gamemodes.payload.defender-zone.resistance-level", 2);
    }

    public double getPayloadDefenderZoneParticlesPerBlock() {
        return config.getDouble("gamemodes.payload.defender-zone.particles-per-block", 3.0);
    }

    public int getPayloadDefenderZoneIntervalTicks() {
        return config.getInt("gamemodes.payload.defender-zone.interval-ticks", 5);
    }

    public double getPayloadDefenderZoneVerticalReach() {
        return config.getDouble("gamemodes.payload.defender-zone.vertical-reach", 3.0);
    }

    public double getPayloadPushRange() {
        return config.getDouble("gamemodes.payload.push-range", 0.5);
    }

    public double getPayloadNoCollisionPushRadius() {
        return config.getDouble("gamemodes.payload.no-collision-push-radius", 3.0);
    }

    public double getPayloadTurnDegreesPerSecond() {
        return config.getDouble("gamemodes.payload.turn-degrees-per-second", 90.0);
    }

    public int getPayloadOvertimeSeconds() {
        return config.getInt("gamemodes.payload.overtime.seconds", 5);
    }

    public int getPayloadLastOvertimeTouchSeconds() {
        return Math.max(0, config.getInt("gamemodes.payload.overtime.last-overtime-touch-seconds", 5));
    }

    public float getPayloadOvertimeSongVolume() {
        return (float) Math.max(0, config.getDouble("gamemodes.payload.overtime.song.volume", 1.0));
    }

    public int getPayloadOvertimeSongPauseSeconds() {
        return Math.max(0, config.getInt("gamemodes.payload.overtime.song.pause-seconds", 5));
    }

    public float getPayloadContestedPingVolume() {
        return (float) Math.max(0, config.getDouble("gamemodes.payload.contested-ping.volume", 1.0));
    }

    public int getPayloadContestedPingIntervalSeconds() {
        return Math.max(1, config.getInt("gamemodes.payload.contested-ping.interval-seconds", 5));
    }

    public int getPayloadOvertimeSpeedupIntervalSeconds() {
        return config.getInt("gamemodes.payload.overtime.speedup-interval-seconds", 15);
    }

    public int getPayloadOvertimeSpeedupCapSeconds() {
        return config.getInt("gamemodes.payload.overtime.speedup-cap-seconds", 60);
    }

    public int getPayloadOvertimeMinimumSeconds() {
        return config.getInt("gamemodes.payload.overtime.minimum-seconds", 1);
    }

    public String getPayloadPartTag() {
        return config.getString("gamemodes.payload.part-tag", "cc_payload");
    }

    public double getPayloadPartSearchRadius() {
        return config.getDouble("gamemodes.payload.part-search-radius", 24.0);
    }

    public int getPayloadDisplayTeleportTicks() {
        return config.getInt("gamemodes.payload.display-teleport-ticks", 3);
    }

    /**
     * Under debug, how often (ticks, at least 1) the payload logs its and its players' movement.
     */
    public int getPayloadDebugMovementIntervalTicks() {
        return Math.max(1, config.getInt("gamemodes.payload.debug-movement-interval-ticks", 5));
    }

    /**
     * Every payload model a template can pick, by lowercase name, in config order; unparsable
     * frame keys are skipped.
     */
    public Map<String, PayloadModel> getPayloadModels() {
        Map<String, PayloadModel> models = new LinkedHashMap<>();
        ConfigurationSection section = config.getConfigurationSection("gamemodes.payload.models");
        if (section == null) return models;
        for (String name : section.getKeys(false)) {
            String path = "gamemodes.payload.models." + name;
            List<NamespacedKey> frames = new ArrayList<>();
            for (String frame : config.getStringList(path + ".frames")) {
                NamespacedKey key = NamespacedKey.fromString(frame.toLowerCase(Locale.ROOT));
                if (key != null) {
                    frames.add(key);
                } else {
                    Messages.debug(DebugCategory.CONFIG, "Unknown frame in payload model " + name + ": " + frame);
                }
            }
            String id = name.toLowerCase(Locale.ROOT);
            models.put(id, new PayloadModel(id, frames, config.getInt(path + ".forward-ticks-per-frame", 6),
                    config.getInt(path + ".backward-ticks-per-frame", 12)));
        }
        return models;
    }

    public String getPayloadDefaultModel() {
        return config.getString("gamemodes.payload.default-model", "cart").toLowerCase(Locale.ROOT);
    }

    /**
     * The named model, or the default one when the name is unset or no longer in the config
     * (then the first listed, then a model with no frames).
     */
    public PayloadModel getPayloadModel(String name) {
        Map<String, PayloadModel> models = getPayloadModels();
        PayloadModel model = name != null ? models.get(name.toLowerCase(Locale.ROOT)) : null;
        if (model == null) model = models.get(getPayloadDefaultModel());
        if (model == null && !models.isEmpty()) model = models.values().iterator().next();
        return model != null ? model : new PayloadModel("none", List.of(), 6, 12);
    }

    public boolean isPayloadCollisionInvisible() {
        return config.getBoolean("gamemodes.payload.collision-invisible", true);
    }

    public boolean isPayloadClearingBlocks() {
        return config.getBoolean("gamemodes.payload.clear-blocks", true);
    }

    public double getPayloadClearBlocksMargin() {
        return config.getDouble("gamemodes.payload.clear-blocks-margin", 0.1);
    }

    /**
     * The entity types whose hitboxes are the payload's collision; every other tagged part is
     * only model.
     */
    public Set<EntityType> getPayloadCollisionEntityTypes() {
        Set<EntityType> types = EnumSet.noneOf(EntityType.class);
        for (String name : config.getStringList("gamemodes.payload.collision-entity-types")) {
            try {
                types.add(EntityType.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                Messages.debug(DebugCategory.CONFIG, "Unknown payload collision entity type: " + name);
            }
        }
        return types;
    }

    // Protect the President
    public int getPTPSelectionTimeSeconds() {
        return config.getInt("gamemodes.protect-the-president.selection-time-seconds", 15);
    }

    /**
     * The countdown before the president reveal - its own length in round 1, shorter after it.
     */
    public int getPTPRevealCountdownSeconds(int round) {
        return round <= 1
                ? config.getInt("gamemodes.protect-the-president.reveal-countdown-seconds", 5)
                : config.getInt("gamemodes.protect-the-president.reveal-countdown-seconds-later-rounds", 3);
    }

    public int getPTPKillBonusThreshold() {
        return config.getInt("gamemodes.protect-the-president.kill-bonus-threshold", 2);
    }

    public long getPTPKillBonusAmount() {
        return config.getLong("gamemodes.protect-the-president.kill-bonus-amount", 15000);
    }

    public double getPTPKillBonusAssistCredit() {
        return config.getDouble("gamemodes.protect-the-president.kill-bonus-assist-credit", 0.5);
    }

    public int getPTPCapturesToWin() {
        return config.getInt("gamemodes.protect-the-president.captures-to-win", 2);
    }

    public int getPTPMaxPresidentTermsInARow() {
        return config.getInt("gamemodes.protect-the-president.max-terms-in-a-row", 2);
    }

    public double getPTPPotionDurationBonusPercent() {
        return config.getDouble("gamemodes.protect-the-president.potion-duration-bonus-percent", 40.0);
    }

    public int getPTPPresidentLeftSecondDeathSeconds() {
        return config.getInt("gamemodes.protect-the-president.president-left-second-death-seconds", 25);
    }

    public double getMoneyBonusRiseSeconds() {
        return Math.max(0.05, config.getDouble("gamemodes.money-bonus-visual.rise-seconds", 1.5));
    }

    public double getMoneyBonusRiseBlocks() {
        return config.getDouble("gamemodes.money-bonus-visual.rise-blocks", 0.25);
    }

    public double getMoneyBonusStaySeconds() {
        return Math.max(0, config.getDouble("gamemodes.money-bonus-visual.stay-seconds", 0.3));
    }

    /**
     * How long the whole money bonus visual plays, rise and stay.
     */
    public long getMoneyBonusVisualMillis() {
        return Math.round((getMoneyBonusRiseSeconds() + getMoneyBonusStaySeconds()) * 1000);
    }

    public int getPTPGlowDelaySeconds() {
        return config.getInt("gamemodes.protect-the-president.glow-delay-seconds", 15);
    }

    public double getPTPHpHealAmount() {
        return config.getDouble("gamemodes.protect-the-president.hp-heal-amount", 4.0);
    }


    /**
     * What Final Stand's closing border deals to a player outside it, however far out they are.
     */
    public double getPTPBorderDamage() {
        return Math.max(0, config.getDouble("gamemodes.protect-the-president.border.damage", 2.0));
    }

    public int getPTPBorderDamageIntervalTicks() {
        return Math.max(1, (int) Math.round(config.getDouble("gamemodes.protect-the-president.border.damage-interval-seconds", 1.0) * 20));
    }

    public boolean isPTPBuffiesEnabled() {
        return config.getBoolean("gamemodes.protect-the-president.buffies.enabled", true);
    }

    public int getPTPBuffieIntervalMinSeconds() {
        return Math.max(1, config.getInt("gamemodes.protect-the-president.buffies.interval-min-seconds", 70));
    }

    public int getPTPBuffieIntervalMaxSeconds() {
        return Math.max(getPTPBuffieIntervalMinSeconds(), config.getInt("gamemodes.protect-the-president.buffies.interval-max-seconds", 80));
    }

    public int getPTPBuffieWarningSeconds() {
        return Math.max(0, config.getInt("gamemodes.protect-the-president.buffies.warning-seconds", 15));
    }

    public long getPTPBuffieLifespanMs() {
        return Math.round(Math.max(1, config.getDouble("gamemodes.protect-the-president.buffies.lifespan-seconds", 9)) * 1000);
    }

    public double getPTPBuffieOverheadHeight() {
        return config.getDouble("gamemodes.protect-the-president.buffies.overhead-height", 0.9);
    }

    public double getPTPBuffieOverheadSpacing() {
        return config.getDouble("gamemodes.protect-the-president.buffies.overhead-spacing", 0.35);
    }

    public float getPTPBuffieOverheadScale() {
        return (float) config.getDouble("gamemodes.protect-the-president.buffies.overhead-scale", 0.5);
    }

    // ==================== SEQUENCE TITLE DURATIONS ====================

    public long getDefaultTitleFadeInMs() {
        return config.getLong("sequences.title-times.default-fade-in-ms", 250);
    }

    public long getDefaultTitleStayMs() {
        return config.getLong("sequences.title-times.default-stay-ms", 5000);
    }

    public long getDefaultTitleFadeOutMs() {
        return config.getLong("sequences.title-times.default-fade-out-ms", 250);
    }

    public long getSuddenDeathTitleFadeInMs() {
        return config.getLong("sequences.title-times.sudden-death-fade-in-ms", 500);
    }

    public long getSuddenDeathTitleStayMs() {
        return config.getLong("sequences.title-times.sudden-death-stay-ms", 5000);
    }

    public long getSuddenDeathTitleFadeOutMs() {
        return config.getLong("sequences.title-times.sudden-death-fade-out-ms", 500);
    }

    public long getVictoryTitleFadeInMs() {
        return config.getLong("sequences.title-times.victory-fade-in-ms", 500);
    }

    public long getVictoryTitleStayMs() {
        return config.getLong("sequences.title-times.victory-stay-ms", 9000);
    }

    public long getVictoryTitleFadeOutMs() {
        return config.getLong("sequences.title-times.victory-fade-out-ms", 500);
    }

    public double getRoundStartRevealHoldSeconds() {
        return config.getDouble("sequences.hold-seconds.round-start-reveal", 4);
    }

    public double getPresidentRevealHoldSeconds() {
        return config.getDouble("sequences.hold-seconds.president-reveal", 3.5);
    }

    public double getRoundEndResultHoldSeconds() {
        return config.getDouble("sequences.hold-seconds.round-end-result", 5);
    }

    public double getSuddenDeathPreAnnouncementHoldSeconds() {
        return config.getDouble("sequences.hold-seconds.sudden-death-pre-announcement", 1);
    }

    public double getVictoryResultHoldSeconds() {
        return config.getDouble("sequences.hold-seconds.victory-result", 10);
    }

    // ==================== MESSAGES ====================

    public String getPrefix() {
        return Messages.commandPrefix();
    }

    // ==================== SCOREBOARD ====================

    public String getLobbyScoreboardTitle() {
        return config.getString("scoreboard.lobby.title", "<gold><bold>Cash Clash</bold></gold>");
    }

    public List<String> getLobbyScoreboardLines() {
        return config.getStringList("scoreboard.lobby.lines");
    }

    public String getGameScoreboardTitle() {
        return config.getString("scoreboard.game.title", "<gold><bold>Round {round} - {phase}</bold></gold>");
    }

    public List<String> getGameScoreboardLines() {
        return config.getStringList("scoreboard.game.lines");
    }

    public String getCTFScoreboardTitle() {
        return config.getString("scoreboard.capture-the-flag.title", "<gold><bold>Capture the Flag</bold></gold>");
    }

    public List<String> getCTFScoreboardLines() {
        return config.getStringList("scoreboard.capture-the-flag.lines");
    }

    public String getPTPScoreboardTitle() {
        return config.getString("scoreboard.protect-the-president.title", "<gold><bold>Protect the President</bold></gold>");
    }

    public List<String> getPTPScoreboardLines() {
        return config.getStringList("scoreboard.protect-the-president.lines");
    }

    public String getCTFSuddenDeathScoreboardTitle() {
        return config.getString("scoreboard.capture-the-flag-sudden-death.title", "<gold><bold>⚡ SUDDEN DEATH ⚡</bold></gold>");
    }

    public List<String> getCTFSuddenDeathScoreboardLines() {
        return config.getStringList("scoreboard.capture-the-flag-sudden-death.lines");
    }

    public String getPTPSuddenDeathScoreboardTitle() {
        return config.getString("scoreboard.protect-the-president-sudden-death.title", "<gold><bold>⚡ SUDDEN DEATH ⚡</bold></gold>");
    }

    public List<String> getPTPSuddenDeathScoreboardLines() {
        return config.getStringList("scoreboard.protect-the-president-sudden-death.lines");
    }

    public String getPayloadScoreboardTitle() {
        return config.getString("scoreboard.payload.title", "<dark_purple><bold>Payload</bold></dark_purple>");
    }

    public List<String> getPayloadScoreboardLines() {
        return config.getStringList("scoreboard.payload.lines");
    }

    public String getDuelScoreboardTitle() {
        return config.getString("scoreboard.duel.title", "<gold><bold>{duel} Duel</bold></gold>");
    }

    public List<String> getDuelScoreboardLines() {
        return config.getStringList("scoreboard.duel.lines");
    }

    public String getKCScoreboardTitle() {
        return config.getString("scoreboard.kill-confirm.title", "<gold><bold>Kill Confirm</bold></gold>");
    }

    public List<String> getKCScoreboardLines() {
        return config.getStringList("scoreboard.kill-confirm.lines");
    }

    public String getKCSuddenDeathScoreboardTitle() {
        return config.getString("scoreboard.kill-confirm-sudden-death.title", "<gold><bold>⚡ SUDDEN DEATH ⚡</bold></gold>");
    }

    public List<String> getKCSuddenDeathScoreboardLines() {
        return config.getStringList("scoreboard.kill-confirm-sudden-death.lines");
    }

    // ==================== NPC SETTINGS ====================

    /**
     * Get the display name for the arena NPC.
     */
    public String getArenaNPCDisplayName() {
        return config.getString("npc.arena.display-name", "<gold><bold>Arena Selector</bold></gold>");
    }

    /**
     * Get the skin texture value for the arena NPC.
     * This is the base64 encoded texture value from Minecraft skin data.
     */
    public String getArenaNPCSkinURL() {
        return config.getString("npc.arena.skin-url", "");
    }

    public int getMaxLobbyNpcs() {
        return config.getInt("npc.max-lobby-npcs", 3);
    }

    // ==================== LEADERBOARD SETTINGS ====================

    /**
     * How many entries are shown per leaderboard board.
     */
    public int getLeaderboardSize() {
        return config.getInt("leaderboard.size", 10);
    }

    /**
     * How big the text of the hub's floating leaderboards is, 1 being normal.
     */
    public double getLeaderboardDisplayScale() {
        return config.getDouble("leaderboard.display-scale", 1.0);
    }

    /**
     * How often (minutes) the leaderboards are recomputed by the async worker.
     * 0 disables automatic refresh (boards are only computed on startup).
     */
    public int getLeaderboardRefreshMinutes() {
        return config.getInt("leaderboard.refresh-minutes", 5);
    }

    // ==================== AFK SETTINGS ====================

    /**
     * How long (minutes) a player can stay idle in the lobby before being kicked.
     * 0 disables the AFK kick.
     */
    public int getAfkLobbyKickMinutes() {
        return config.getInt("afk.lobby-kick-minutes", 5);
    }

    /**
     * Seconds before the AFK timeout at which the player is warned. 0 disables the warning.
     */
    public int getAfkWarningSeconds() {
        return config.getInt("afk.warning-seconds", 15);
    }

    // ==================== QUEUE SETTINGS ====================

    public int getQueueCountdownSeconds() {
        return config.getInt("queue.countdown-seconds", 10);
    }

    public int getQueueMaxConcurrentGames() {
        return config.getInt("queue.max-concurrent-games", 3);
    }

    /**
     * The templates a duel plays on; empty for any map but the payload ones.
     */
    public List<String> getDuelMaps(DuelMode mode) {
        return config.getStringList("duels.maps." + mode.getConfigKey());
    }

    public int getDuelMaxConcurrent() {
        return config.getInt("duels.max-concurrent", 4);
    }

    public int getDuelMatchFoundSeconds() {
        return config.getInt("duels.match-found-seconds", 3);
    }

    public int getDuelCountdownSeconds() {
        return config.getInt("duels.countdown-seconds", 3);
    }

    public int getDuelBuySeconds() {
        return config.getInt("duels.buy-seconds", 45);
    }

    public long getDuelCoins(DuelMode mode) {
        return config.getLong("duels.coins." + mode.getConfigKey(), 0);
    }

    public int getDuelMaxFightSeconds() {
        return config.getInt("duels.max-fight-seconds", 600);
    }

    public double getDuelOverSeconds() {
        return config.getDouble("duels.over-seconds", 8);
    }

    public double getDuelFireworkSeconds() {
        return config.getDouble("duels.fireworks.last-seconds", 8);
    }

    public double getDuelFireworkIntervalSeconds() {
        return config.getDouble("duels.fireworks.interval-seconds", 1);
    }

    public float getDuelFireworkVolume() {
        return (float) config.getDouble("duels.fireworks.volume", 1);
    }

    public int getQueueTipIntervalSeconds() {
        return config.getInt("queue.tips.interval-seconds", 15);
    }

    public int getQueueTipDurationSeconds() {
        return config.getInt("queue.tips.duration-seconds", 5);
    }

    public List<String> getQueueTips() {
        return config.getStringList("queue.tips.list");
    }

    // ==================== PRACTICE RANGE ====================

    public long getPracticeCoins() {
        return config.getLong("practice-range.coins", 10_000_000L);
    }

    public double getPracticeSkeletonHealthMultiplier() {
        return config.getDouble("practice-range.skeleton-health-multiplier", 2.0);
    }

    public double getPracticeZombieSpeed() {
        return config.getDouble("practice-range.zombie-speed", 1.0);
    }

    public int getPracticeZombiePauseSeconds() {
        return config.getInt("practice-range.zombie-pause-seconds", 3);
    }

    public int getPracticeMobRespawnSeconds() {
        return config.getInt("practice-range.mob-respawn-seconds", 5);
    }

    public double getPracticeBossTargetRange() {
        return config.getDouble("practice-range.boss-target-range", 24.0);
    }

    public double getPracticeVoidKillHeight() {
        return config.getDouble("practice-range.void-kill-height", -64.0);
    }

    public int getPracticeHealthBarSegments() {
        return Math.max(1, config.getInt("practice-range.health-bar-segments", 10));
    }

    public double getPracticePiglinLeverDamagePercent() {
        return config.getDouble("practice-range.piglin-lever-damage-percent", 30);
    }

    public int getPracticeMaxSpeedboxes() {
        return config.getInt("practice-range.max-speedboxes", 3);
    }

    public int getPracticeMaxBouncePads() {
        return config.getInt("practice-range.max-bounce-pads", 3);
    }

    public int getPracticePiglinRespawnSeconds() {
        return config.getInt("practice-range.piglin-respawn-seconds", 3);
    }

    // ==================== HUB SETTINGS ====================

    public String getDiscordLink() {
        return config.getString("hub.discord-link", "https://discord.gg/your-invite");
    }

    public boolean isHubBlockBreaking() {
        return config.getBoolean("hub.block-breaking", false);
    }

    public double getLaunchPadForwardStrength() {
        return config.getDouble("hub.launch-pads.forward-strength", 1.6);
    }

    public double getLaunchPadUpStrength() {
        return config.getDouble("hub.launch-pads.up-strength", 0.9);
    }

    public int getLaunchPadCooldownTicks() {
        return config.getInt("hub.launch-pads.cooldown-ticks", 20);
    }

    /**
     * Turns hub block breaking on or off and saves it to config.yml, so it survives a restart.
     * Saved through the plugin's own copy of config.yml, the one ArenaManager saves the lobby
     * spawns through - saving this copy instead would overwrite a spawn set since startup.
     */
    public void setHubBlockBreaking(boolean enabled) {
        config.set("hub.block-breaking", enabled);
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        plugin.getConfig().set("hub.block-breaking", enabled);
        plugin.saveConfig();
    }

    /**
     * How many particles spawn lines are drawn with: 1.0 standard, 0 none, 2 double.
     */
    public double getSpawnLineParticleDensity() {
        return Math.max(0.0, config.getDouble("spawn-lines.particle-density", 1.0));
    }

    public double getNoBlockAreaParticleDensity() {
        return Math.max(0.0, config.getDouble("spawn-area-no-block.particle-density", 1.0));
    }

    public int getNoBlockAreaClearBelow() {
        return Math.max(0, config.getInt("spawn-area-no-block.clear-below", 2));
    }

    public int getNoBlockAreaClearAbove() {
        return Math.max(0, config.getInt("spawn-area-no-block.clear-above", 10));
    }

    public void setSpawnLineParticleDensity(double density) {
        config.set("spawn-lines.particle-density", density);
        CashClashPlugin plugin = CashClashPlugin.getInstance();
        plugin.getConfig().set("spawn-lines.particle-density", density);
        plugin.saveConfig();
    }

    // ==================== REJOIN SETTINGS ====================

    /**
     * Check if the rejoin system is enabled.
     */
    public boolean isRejoinEnabled() {
        return config.getBoolean("rejoin.enabled", true);
    }

    /**
     * Get the timeout in seconds for rejoining after disconnect.
     */
    public int getRejoinTimeoutSeconds() {
        return config.getInt("rejoin.timeout-seconds", 120);
    }

    /**
     * How recently an enemy's hit makes a player who disconnects or /leaves count as killed by
     * that enemy; 0 turns it off.
     */
    public int getCombatLogSeconds() {
        return config.getInt("combat-log.seconds", 10);
    }

    public int getSummaryLinkMinutes() {
        return config.getInt("summary.link-minutes", 60);
    }

    public double getSpectatorBuyPhaseDistance() {
        return config.getDouble("spectating.buy-phase-distance", 30.0);
    }

    public int getReportCooldownSeconds() {
        return config.getInt("reports.cooldown-seconds", 300);
    }

    public int getReportMaxDescriptionCharacters() {
        return config.getInt("reports.max-description-characters", 300);
    }

    public int getReportsShown() {
        return config.getInt("reports.shown", 20);
    }

    /**
     * Whether /start - anyone starting the queue's game right away - is turned on.
     */
    public boolean isStartCommandEnabled() {
        return config.getBoolean("start-command.enabled", true);
    }

    /**
     * Check if inventory should be restored on rejoin.
     */
    public boolean isRejoinRestoreInventory() {
        return config.getBoolean("rejoin.restore-inventory", true);
    }

    /**
     * Check if balance should be restored on rejoin.
     */
    public boolean isRejoinRestoreBalance() {
        return config.getBoolean("rejoin.restore-balance", true);
    }

    // ==================== SEQUENCE SETTINGS ====================

    /**
     * Check if scripted title/freeze sequences (round start, president reveal, round end,
     * sudden death, victory) are enabled.
     */
    public boolean isSequencesEnabled() {
        return config.getBoolean("sequences.enabled", true);
    }
}
