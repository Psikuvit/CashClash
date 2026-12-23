package me.psikuvit.cashClash.config;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Manages items.yml configuration for all item-related constants.
 */
public class ItemsConfig {

    private FileConfiguration config;
    private final ConfigValidator validator;

    public ItemsConfig() {
        this.validator = new ConfigValidator();
        loadConfig();
    }

    private void loadConfig() {
        File configFile = new File(CashClashPlugin.getInstance().getDataFolder(), "items.yml");

        if (!configFile.exists()) {
            CashClashPlugin.getInstance().saveResource("items.yml", false);
        }

        config = YamlConfiguration.loadConfiguration(configFile);

        // Validate and auto-add missing fields
        if (!validator.validateItemsConfig(config, true)) {
            Messages.debug(DebugCategory.CONFIG, "Items configuration has errors - check warnings above");
        }

        // Save if any fields were added
        if (validator.getAddedCount() > 0) {
            try {
                config.save(configFile);
                Messages.debug(DebugCategory.CONFIG, "Saved items.yml with " + validator.getAddedCount() + " new default values");
            } catch (Exception e) {
                Messages.debug(DebugCategory.CONFIG, "Failed to save items.yml: " + e.getMessage());
            }
        }
    }

    public void reload() {
        loadConfig();
        validator.logConfigDiff("items.yml", 0); // TODO: track actual changes
    }

    // ==================== GENERAL COMBAT ====================

    /**
     * How far the attack-cooldown / bow-draw meter must have filled (0.0 - 1.0) for a hit to
     * count as fully charged. Shared by every "requires a fully charged hit" mechanic.
     */
    public double getFullyChargedThreshold() {
        return config.getDouble("combat.fully-charged-threshold", 0.99);
    }

    /**
     * How much bread every player starts round 1 with.
     */
    public int getStartingBread() {
        return config.getInt("starting-kit.bread", 8);
    }

    public float getInvincibleHitSoundVolume() {
        return (float) config.getDouble("combat.invincible-hit-sound-volume", 0.9);
    }

    /**
     * @param pair {@code chest-back} or {@code shoulders}
     */
    public boolean isInvincibilityStarsEnabled(String pair) {
        return config.getBoolean("combat.invincibility-stars." + pair + ".enabled", true);
    }

    public double getInvincibilityStarHeight(String pair) {
        return config.getDouble("combat.invincibility-stars." + pair + ".height", pair.equals("shoulders") ? 1.45 : 1.3);
    }

    public double getInvincibilityStarOffset(String pair) {
        return config.getDouble("combat.invincibility-stars." + pair + ".offset", pair.equals("shoulders") ? 0.42 : 0.32);
    }

    public float getInvincibilityStarSize(String pair) {
        return (float) config.getDouble("combat.invincibility-stars." + pair + ".size", pair.equals("shoulders") ? 0.28 : 0.45);
    }

    // ==================== UTILITIES ====================

    /** How many times a placed water or lava source steps outward. */
    public int getFluidFlowDistance(Material fluid) {
        return config.getInt(fluidPath(fluid) + "flow-distance", 3);
    }

    /** Ticks between each outward step; vanilla overworld rates by default. */
    public int getFluidFlowTicks(Material fluid) {
        return config.getInt(fluidPath(fluid) + "flow-ticks", fluid == Material.LAVA ? 30 : 5);
    }

    /** Ticks between each ring disappearing once the fluid drains, source first. */
    public int getFluidDrainTicks(Material fluid) {
        return config.getInt(fluidPath(fluid) + "drain-ticks", fluid == Material.LAVA ? 30 : 5);
    }

    public int getFluidDespawnSeconds(Material fluid) {
        return config.getInt(fluidPath(fluid) + "despawn-seconds", 10);
    }

    /** How far a placed fluid falls straight down to find solid ground before spreading outward. */
    public int getFluidFallMaxDepth(Material fluid) {
        return config.getInt(fluidPath(fluid) + "fall-max-depth", 16);
    }

    public int getLeafStartSeconds() {
        return config.getInt("utilities.leaves.start-seconds", 8);
    }

    public int getLeafBlocksPerStep() {
        return config.getInt("utilities.leaves.blocks-per-step", 25);
    }

    public int getLeafSecondsPerStep() {
        return config.getInt("utilities.leaves.seconds-per-step", 1);
    }

    public int getLeafMinimumSeconds() {
        return config.getInt("utilities.leaves.minimum-seconds", 1);
    }

    public int getFluidObsidianDespawnSeconds() {
        return config.getInt("utilities.fluids.obsidian-despawn-seconds", 5);
    }

    private static String fluidPath(Material fluid) {
        return "utilities.fluids." + (fluid == Material.LAVA ? "lava." : "water.");
    }

    // ==================== MYTHIC ITEMS ====================

    public int getLegendsPerGame() {
        return config.getInt("mythic-items.legendaries-per-game", 4);
    }

    // Carl's Battleaxe
    public int getCarlsSpinCooldown() {
        return config.getInt("mythic-items.carls-battleaxe.spin-attack.cooldown-seconds", 30);
    }

    public int getCarlsSpinDuration() {
        return config.getInt("mythic-items.carls-battleaxe.spin-attack.duration-ticks", 80); // 4 seconds
    }

    /**
     * The Slowness level the spin puts on its user (1 = Slowness I), or 0 for none.
     */
    public int getCarlsSpinSlownessLevel() {
        return config.getInt("mythic-items.carls-battleaxe.spin-attack.slowness-level", 2);
    }

    /**
     * A melee mythic's attack damage - the full value its tooltip shows, not a bonus on top.
     * Baked into each copy when it's created.
     */
    public double getMythicMeleeDamage(String mythicKey, double fallback) {
        return config.getDouble("mythic-items." + mythicKey + ".melee-damage", fallback);
    }

    public double getCarlsSpinDamage() {
        return config.getDouble("mythic-items.carls-battleaxe.spin-attack.damage", 6.0);
    }

    public double getCarlsSpinRadius() {
        return config.getDouble("mythic-items.carls-battleaxe.spin-attack.radius", 2.5);
    }

    public int getCarlsSpinHitInterval() {
        return config.getInt("mythic-items.carls-battleaxe.spin-attack.hit-interval-ticks", 10);
    }

    public int getCarlsCritCooldown() {
        return config.getInt("mythic-items.carls-battleaxe.critical-hit.cooldown-milliseconds", 10000);
    }

    public double getCarlsCritLaunchPower() {
        return config.getDouble("mythic-items.carls-battleaxe.critical-hit.launch-power", 1.2);
    }

    // Carl's Battleaxe - Throw (shift+right-click)
    public int getCarlsThrowCooldown() {
        return config.getInt("mythic-items.carls-battleaxe.throw.cooldown-seconds", 25);
    }

    public double getCarlsThrowDistance() {
        return config.getDouble("mythic-items.carls-battleaxe.throw.distance", 6.0);
    }

    public double getCarlsThrowSpeedPerTick() {
        return config.getDouble("mythic-items.carls-battleaxe.throw.speed-blocks-per-tick", 0.24);
    }

    public double getCarlsThrowDamage() {
        return config.getDouble("mythic-items.carls-battleaxe.throw.damage", 8.0);
    }

    public double getCarlsThrowCatchRadius() {
        return config.getDouble("mythic-items.carls-battleaxe.throw.catch-radius", 1.5);
    }

    public double getCarlsThrowReleaseDistance() {
        return config.getDouble("mythic-items.carls-battleaxe.throw.release-distance", 1.0);
    }

    // Wind Bow
    public int getWindBowBoostCooldown() {
        return config.getInt("mythic-items.wind-bow.boost.cooldown-seconds", 30);
    }

    public double getWindBowBoostPower() {
        return config.getDouble("mythic-items.wind-bow.boost.power", 2.0);
    }

    public int getWindBowPushRadius() {
        return config.getInt("mythic-items.wind-bow.arrow-push.radius", 3);
    }

    public double getWindBowPushBlocksPerSecondStep() {
        return config.getDouble("mythic-items.wind-bow.arrow-push.blocks-per-second-per-step", 60.0);
    }

    public double getWindBowPushPowerPerStep() {
        return config.getDouble("mythic-items.wind-bow.arrow-push.power-per-step", 1.5);
    }

    // Electric Eel
    public int getEelChainCooldown() {
        return config.getInt("mythic-items.electric-eel.chain-damage.cooldown-seconds", 1);
    }

    public double getEelChainDamage() {
        return config.getDouble("mythic-items.electric-eel.chain-damage.damage", 1.0);
    }

    public int getEelChainRadius() {
        return config.getInt("mythic-items.electric-eel.chain-damage.radius", 5);
    }

    // Electric Eel - 3-charge zap dash (replaces the old single-cooldown teleport)
    public int getEelDashMaxCharges() {
        return config.getInt("mythic-items.electric-eel.dash.max-charges", 3);
    }

    public int getEelDashRechargeSeconds() {
        return config.getInt("mythic-items.electric-eel.dash.recharge-seconds", 15);
    }

    public double getEelDashDistance() {
        return config.getDouble("mythic-items.electric-eel.dash.distance", 4.0);
    }

    public double getEelDashDamage() {
        return config.getDouble("mythic-items.electric-eel.dash.damage", 3.0);
    }

    public double getEelDashHitRadius() {
        return config.getDouble("mythic-items.electric-eel.dash.hit-radius", 1.2);
    }

    public int getEelDashSlowPercent() {
        return config.getInt("mythic-items.electric-eel.dash.slow-percent", 12);
    }

    public int getEelDashSlowDuration() {
        return config.getInt("mythic-items.electric-eel.dash.slow-duration-seconds", 2) * 20;
    }

    // Goblin Spear
    public double getGoblinSpearDamage() {
        return config.getDouble("mythic-items.goblin-spear.throw.damage", 9.0);
    }

    public double getGoblinVenomChancePercent() {
        return config.getDouble("mythic-items.goblin-spear.poison.chance-percent", 30);
    }

    public int getGoblinPoisonDuration() {
        return config.getInt("mythic-items.goblin-spear.poison.duration-seconds", 4) * 20;
    }

    public int getGoblinPoisonLevel() {
        return config.getInt("mythic-items.goblin-spear.poison.level", 2) - 1; // 0-indexed
    }

    public int getGoblinChargeCooldown() {
        return config.getInt("mythic-items.goblin-spear.charge.cooldown-seconds", 30);
    }

    public int getGoblinVoidThrowCooldown() {
        return config.getInt("mythic-items.goblin-spear.void.throw-cooldown-seconds", 5);
    }

    public int getGoblinVoidChargeCooldown() {
        return config.getInt("mythic-items.goblin-spear.void.charge-cooldown-seconds", 45);
    }

    public int getGoblinVoidChargeDeathWindow() {
        return config.getInt("mythic-items.goblin-spear.void.charge-death-window-seconds", 3);
    }

    public float getGoblinVoidThrowSoundVolume() {
        return (float) config.getDouble("mythic-items.goblin-spear.void.throw-sound-volume", 0.8);
    }

    public float getGoblinVoidChargeSoundVolume() {
        return (float) config.getDouble("mythic-items.goblin-spear.void.charge-sound-volume", 1.2);
    }

    public double getGoblinChargeSpeed() {
        return config.getDouble("mythic-items.goblin-spear.charge.speed", 1.5);
    }

    public int getGoblinChargeMaxDuration() {
        return config.getInt("mythic-items.goblin-spear.charge.max-duration-ticks", 60);
    }

    public double getGoblinChargeReachHorizontal() {
        return config.getDouble("mythic-items.goblin-spear.charge.hitbox.horizontal", 1.5);
    }

    public double getGoblinChargeReachVertical() {
        return config.getDouble("mythic-items.goblin-spear.charge.hitbox.vertical", 1.5);
    }

    /** 1 heart (2.0 hp) of recoil damage per second the charge ran before hitting a wall - dealt to the charger themselves. */
    public double getGoblinChargeRecoilDamagePerSecond() {
        return config.getDouble("mythic-items.goblin-spear.charge.recoil-damage-per-second", 2.0);
    }

    /** Damage per second the charge ran before hitting a wall - dealt to each caught enemy. */
    public double getGoblinChargeEnemyDamagePerSecond() {
        return config.getDouble("mythic-items.goblin-spear.charge.enemy-damage-per-second", 4.0);
    }

    public int getGoblinChargePoisonDuration() {
        return config.getInt("mythic-items.goblin-spear.charge.poison-duration-seconds", 3) * 20;
    }

    public int getGoblinChargePoisonLevel() {
        return config.getInt("mythic-items.goblin-spear.charge.poison-level", 1) - 1; // 0-indexed
    }

    // BloodWrench Crossbow - landed-hit cycle
    public long getMythicHudCooldownFlashMs() {
        return config.getLong("mythic-items.hud.cooldown-flash-ms", 1000);
    }

    public long getMythicHudFullCountDisplayMs() {
        return config.getLong("mythic-items.hud.full-count-display-ms", 1500);
    }

    public int getBloodwrenchBubbleOnHit() {
        return config.getInt("mythic-items.bloodwrench.bubble-on-hit", 3);
    }

    public int getBloodwrenchTornadoOnHit() {
        return config.getInt("mythic-items.bloodwrench.tornado-on-hit", 7);
    }

    public double getBloodwrenchDamageBonusPercent() {
        return config.getDouble("mythic-items.bloodwrench.damage-bonus-percent", 20);
    }

    // BloodWrench Crossbow - Blood Bubble
    public double getBloodwrenchSphereRadius() {
        return config.getDouble("mythic-items.bloodwrench.rapid.sphere-radius", 2.0);
    }

    public int getBloodwrenchSphereDuration() {
        return config.getInt("mythic-items.bloodwrench.rapid.sphere-duration-ticks", 60);
    }

    public double getBloodwrenchSphereDamage() {
        return config.getDouble("mythic-items.bloodwrench.rapid.sphere-burst-damage", 4.0);
    }

    public double getBloodwrenchSphereDamagePerSecond() {
        return config.getDouble("mythic-items.bloodwrench.rapid.sphere-damage-per-second", 2.0);
    }

    // BloodWrench Crossbow - Blood Tornado
    public double getBloodwrenchVortexRadius() {
        return config.getDouble("mythic-items.bloodwrench.supercharge.vortex-radius", 4.0);
    }

    public int getBloodwrenchVortexParticleStrands() {
        return config.getInt("mythic-items.bloodwrench.supercharge.vortex-particle-strands", 6);
    }

    public int getBloodwrenchVortexParticleDensity() {
        return config.getInt("mythic-items.bloodwrench.supercharge.vortex-particle-density", 30);
    }

    public double getBloodwrenchSphereParticleDensity() {
        return config.getDouble("mythic-items.bloodwrench.rapid.sphere-particle-density", 14);
    }

    public int getBloodwrenchVortexDuration() {
        return config.getInt("mythic-items.bloodwrench.supercharge.vortex-duration-ticks", 80);
    }

    public double getBloodwrenchVortexDamage() {
        return config.getDouble("mythic-items.bloodwrench.supercharge.vortex-damage-per-tick", 2.0);
    }

    public int getBloodwrenchVortexLevitationLevel() {
        return config.getInt("mythic-items.bloodwrench.supercharge.vortex-levitation-level", 3);
    }

    public int getBloodwrenchVortexSelfHealPercent() {
        return config.getInt("mythic-items.bloodwrench.supercharge.self-heal-percent", 10);
    }

    /** Shared by both the Rapid-Fire sphere and the Supercharge vortex heal-negation zones. */
    public int getBloodwrenchHealNegationDuration() {
        return config.getInt("mythic-items.bloodwrench.heal-negation-duration-seconds", 2);
    }

    // Warden Gloves
    public int getWardenShockwaveCooldown() {
        return config.getInt("mythic-items.warden-gloves.shockwave.cooldown-seconds", 41);
    }

    public double getWardenShockwaveDamage() {
        return config.getDouble("mythic-items.warden-gloves.shockwave.damage", 12.0);
    }

    public int getWardenShockwaveRange() {
        return config.getInt("mythic-items.warden-gloves.shockwave.range", 8);
    }

    public double getWardenKnockbackPower() {
        return config.getDouble("mythic-items.warden-gloves.shockwave.knockback-power", 2.5);
    }

    public double getWardenShockwaveVisualSpacing() {
        return Math.max(0.5, config.getDouble("mythic-items.warden-gloves.shockwave.visual-spacing", 2.0));
    }

    public double getWardenShockwaveVisualBlocksPerTick() {
        return Math.max(0.1, config.getDouble("mythic-items.warden-gloves.shockwave.visual-blocks-per-tick", 2.0));
    }

    // Warden Gloves - Rising Fury
    public double getWardenFuryIconHeight() {
        return config.getDouble("mythic-items.warden-gloves.rising-fury.icon.height", 1.0);
    }

    public double getWardenFuryIconScale() {
        return Math.max(0.05, config.getDouble("mythic-items.warden-gloves.rising-fury.icon.scale", 0.5));
    }

    public double getWardenFuryIconSideOffset() {
        return config.getDouble("mythic-items.warden-gloves.rising-fury.icon.glove-side-offset", 0.35);
    }

    public double getWardenFuryMarkSideOffset() {
        return config.getDouble("mythic-items.warden-gloves.rising-fury.icon.mark-side-offset", 0.35);
    }

    /**
     * The gap between two icons over a Protect the President buffie holder while the wielder's
     * glove is in the row.
     */
    public double getWardenFuryBuffieRowSpacing() {
        return config.getDouble("mythic-items.warden-gloves.rising-fury.icon.buffie-row-spacing", 0.45);
    }

    public int getWardenRisingFuryCooldown() {
        return config.getInt("mythic-items.warden-gloves.rising-fury.cooldown-seconds", 30);
    }

    public int getWardenRisingFuryNoHitTimeoutSeconds() {
        return config.getInt("mythic-items.warden-gloves.rising-fury.no-hit-timeout-seconds", 3);
    }

    public double getWardenRisingFuryReachPerStack() {
        return config.getDouble("mythic-items.warden-gloves.rising-fury.reach-per-stack", 0.25);
    }

    public int getWardenRisingFuryMaxStacks() {
        return config.getInt("mythic-items.warden-gloves.rising-fury.max-stacks", 3);
    }

    public int getWardenRisingFuryHitsPerStack() {
        return config.getInt("mythic-items.warden-gloves.rising-fury.hits-per-stack", 3);
    }

    public int getWardenRisingFuryActivationParticles() {
        return config.getInt("mythic-items.warden-gloves.rising-fury.activation-particles", 30);
    }

    // BlazeBite
    public double getBlazebiteDamageBonusPercent() {
        return config.getDouble("mythic-items.blazebite-crossbows.damage-bonus-percent", 20);
    }

    public int getBlazebiteFrostbiteDurationTicks() {
        return config.getInt("mythic-items.blazebite-crossbows.glacier.frostbite-duration-seconds", 5) * 20;
    }

    public int getBlazebiteFreezeDurationTicks() {
        return config.getInt("mythic-items.blazebite-crossbows.glacier.freeze-duration-seconds", 3) * 20;
    }

    public double getBlazebiteVolcanoDirectDamage() {
        return config.getDouble("mythic-items.blazebite-crossbows.volcano.direct-damage", 4.0);
    }

    public double getBlazebiteVolcanoSplashDamage() {
        return config.getDouble("mythic-items.blazebite-crossbows.volcano.splash-damage", 2.0);
    }

    public int getBlazebiteVolcanoRadius() {
        return config.getInt("mythic-items.blazebite-crossbows.volcano.explosion-radius", 3);
    }

    public int getBlazebiteFireDuration() {
        return config.getInt("mythic-items.blazebite-crossbows.volcano.fire-duration-seconds", 5) * 20;
    }

    // Alchemist Wand Blink Swap
    public int getAlchemistBlinkSwapCooldown() {
        return config.getInt("mythic-items.alchemist-wand.blink-swap.cooldown-seconds", 11);
    }

    public int getAlchemistBlinkProtectionHits() {
        return config.getInt("mythic-items.alchemist-wand.blink-swap.protection-hits", 2);
    }

    public int getAlchemistBlinkTeammateProtectionHits() {
        return config.getInt("mythic-items.alchemist-wand.blink-swap.teammate-protection-hits", 1);
    }

    public int getAlchemistBlinkProtectionSeconds() {
        return config.getInt("mythic-items.alchemist-wand.blink-swap.protection-seconds", 5);
    }

    public double getAlchemistBlinkSwapRange() {
        return config.getDouble("mythic-items.alchemist-wand.blink-swap.range", 10.0);
    }

    /**
     * How wide a teammate counts as when aiming Blink Swap at them: 1 as they are, 2 twice as wide.
     */
    public double getAlchemistBlinkSwapHitboxSize() {
        return config.getDouble("mythic-items.alchemist-wand.blink-swap.hitbox-size", 1.0);
    }

    // Alchemist Wand Tidy Up
    public int getAlchemistTidyUpIconsPerSide() {
        return config.getInt("mythic-items.alchemist-wand.tidy-up.icons.max-per-side", 3);
    }

    public double getAlchemistTidyUpIconHeight() {
        return config.getDouble("mythic-items.alchemist-wand.tidy-up.icons.height", 0.7);
    }

    public double getAlchemistTidyUpIconSideOffset() {
        return config.getDouble("mythic-items.alchemist-wand.tidy-up.icons.side-offset", 0.55);
    }

    public double getAlchemistTidyUpIconPracticeSideOffset() {
        return config.getDouble("mythic-items.alchemist-wand.tidy-up.icons.practice-side-offset", 1.0);
    }

    public double getAlchemistTidyUpIconSpacing() {
        return config.getDouble("mythic-items.alchemist-wand.tidy-up.icons.spacing", 0.35);
    }

    public int getAlchemistTidyUpDuration() {
        return config.getInt("mythic-items.alchemist-wand.tidy-up.duration-seconds", 10);
    }

    public int getAlchemistTidyUpCooldown() {
        return config.getInt("mythic-items.alchemist-wand.tidy-up.cooldown-seconds", 24);
    }

    /**
     * Tidy Up removes an effect with at most this many seconds left, and halves the time left
     * on a longer one.
     */
    public int getAlchemistTidyUpRemoveMaxSeconds() {
        return config.getInt("mythic-items.alchemist-wand.tidy-up.remove-max-seconds", 10);
    }

    // Alchemist Wand Taunt
    public int getAlchemistTauntDuration() {
        return config.getInt("mythic-items.alchemist-wand.taunt.duration-seconds", 7);
    }

    public double getAlchemistTauntInvincibleHitCutSeconds() {
        return config.getDouble("mythic-items.alchemist-wand.taunt.invincible-hit-cut-seconds", 1.0);
    }

    public boolean isAlchemistTauntInvincibleHitDebug() {
        return config.getBoolean("mythic-items.alchemist-wand.taunt.invincible-hit-debug", false);
    }

    public int getAlchemistTauntCooldown() {
        return config.getInt("mythic-items.alchemist-wand.taunt.cooldown-seconds", 26);
    }

    public double getAlchemistTauntChainRadius() {
        return config.getDouble("mythic-items.alchemist-wand.taunt.chain-radius", 6.5);
    }

    public double getAlchemistTauntDamageIncreasePercent() {
        return config.getDouble("mythic-items.alchemist-wand.taunt.wielder-damage-increase-percent", 15);
    }

    public boolean isAlchemistTauntTestModeAllPlayers() {
        return config.getBoolean("mythic-items.alchemist-wand.taunt.test-mode-all-players", false);
    }

    // ==================== CUSTOM ITEMS ====================

    // Grenade
    public int getGrenadeFuseSeconds() {
        return config.getInt("custom-items.grenade.fuse-seconds", 3);
    }

    public double getGrenadeInnerRadius() {
        return config.getDouble("custom-items.grenade.damage.inner-radius", 4);
    }

    public double getGrenadeInnerDamage() {
        return config.getDouble("custom-items.grenade.damage.inner-damage", 8.0);
    }

    public double getGrenadeOuterRadius() {
        return config.getDouble("custom-items.grenade.damage.outer-radius", 6);
    }

    public double getGrenadeOuterDamage() {
        return config.getDouble("custom-items.grenade.damage.outer-damage", 2.0);
    }

    public double getGrenadeThrowVelocity() {
        return config.getDouble("custom-items.grenade.throw-velocity", 1.2);
    }

    // Smoke Cloud Grenade
    public int getSmokeGrenadeFuseSeconds() {
        return config.getInt("custom-items.smoke-grenade.fuse-seconds", 3);
    }

    public int getSmokeGrenadeCloudDurationSeconds() {
        return config.getInt("custom-items.smoke-grenade.cloud-duration-seconds", 8);
    }

    public double getSmokeGrenadeRadius() {
        return config.getDouble("custom-items.smoke-grenade.radius", 5);
    }

    public int getSmokeGrenadePoisonLevel() {
        return config.getInt("custom-items.smoke-grenade.poison-level", 0);
    }

    public int getSmokeGrenadePoisonDurationSeconds() {
        return config.getInt("custom-items.smoke-grenade.poison-duration-seconds", 3);
    }

    public int getSmokeGrenadeBlindnessDurationSeconds() {
        return config.getInt("custom-items.smoke-grenade.blindness-duration-seconds", 3);
    }

    // Bounce Pad
    public double getBouncePadForwardVelocity() {
        return config.getDouble("custom-items.bounce-pad.forward-velocity", 1.2);
    }

    public double getBouncePadUpwardVelocity() {
        return config.getDouble("custom-items.bounce-pad.upward-velocity", 0.85);
    }

    public int getBouncePadLifetimeSeconds() {
        return config.getInt("custom-items.bounce-pad.lifetime-seconds", 5);
    }

    public double getBouncePadWallMountUpwardScale() {
        return config.getDouble("custom-items.bounce-pad.wall-mount-upward-scale", 0.2);
    }

    public double getBouncePadWallTouchThreshold() {
        return config.getDouble("custom-items.bounce-pad.wall-touch-threshold", 0.35);
    }

    // Medic Pouch
    public int getMedicPouchCooldown() {
        return config.getInt("custom-items.medic-pouch.cooldown-seconds", 10);
    }

    public double getMedicPouchSelfHeal() {
        return config.getDouble("custom-items.medic-pouch.self-heal", 6.0);
    }

    public double getMedicPouchAllyHeal() {
        return config.getDouble("custom-items.medic-pouch.ally-heal", 10.0);
    }

    // Boombox
    public int getBoomboxPulseInterval() {
        return config.getInt("custom-items.boombox.pulse-interval-seconds", 3);
    }

    public int getBoomboxDuration() {
        return config.getInt("custom-items.boombox.total-duration-seconds", 12);
    }

    public double getBoomboxRadius() {
        return config.getDouble("custom-items.boombox.radius", 5);
    }

    // Tablet of Hacking
    public long getTabletOfHackingCost() {
        return config.getLong("custom-items.tablet-of-hacking.cost", 2000L);
    }

    public int getBoomboxSpeedAmplifier() {
        return config.getInt("custom-items.boombox.speed-amplifier", 1);
    }

    public int getSpeedCarrotBurstAmplifier() {
        return config.getInt("custom-items.speed-carrot.burst-amplifier", 2);
    }

    public int getSpeedCarrotBurstDurationSeconds() {
        return config.getInt("custom-items.speed-carrot.burst-duration-seconds", 3);
    }

    public int getSpeedCarrotFollowupAmplifier() {
        return config.getInt("custom-items.speed-carrot.followup-amplifier", 0);
    }

    public int getSpeedCarrotFollowupDurationSeconds() {
        return config.getInt("custom-items.speed-carrot.followup-duration-seconds", 9);
    }

    public int getGoldenChickenAmplifier() {
        return config.getInt("custom-items.golden-chicken.amplifier", 1);
    }

    public int getGoldenChickenDurationSeconds() {
        return config.getInt("custom-items.golden-chicken.duration-seconds", 11);
    }

    public int getCookieOfLifeAmplifier() {
        return config.getInt("custom-items.cookie-of-life.amplifier", 0);
    }

    public int getCookieOfLifeDurationSeconds() {
        return config.getInt("custom-items.cookie-of-life.duration-seconds", 11);
    }

    /**
     * Saturation a Cookie of Life adds on top of what the eater already has.
     */
    public double getCookieOfLifeSaturation() {
        return config.getDouble("custom-items.cookie-of-life.saturation", 8.0);
    }

    public int getSunscreenAmplifier() {
        return config.getInt("custom-items.sunscreen.amplifier", 0);
    }

    public int getSunscreenDurationSeconds() {
        return config.getInt("custom-items.sunscreen.duration-seconds", 11);
    }

    public int getCanOfSpinachAmplifier() {
        return config.getInt("custom-items.can-of-spinach.amplifier", 0);
    }

    /**
     * How long a custom food takes to eat, in ticks (vanilla food takes 32).
     */
    public int getFoodConsumeTicks(String foodKey) {
        return config.getInt("custom-items." + foodKey + ".consume-ticks", 32);
    }

    public int getCanOfSpinachDurationSeconds() {
        return config.getInt("custom-items.can-of-spinach.duration-seconds", 11);
    }

    public int getEnchantedGoldenAppleEffectDurationSeconds() {
        return config.getInt("custom-items.enchanted-golden-apple.effect-duration-seconds", 45);
    }

    public int getBoomboxSpeedBoostDuration() {
        return config.getInt("custom-items.boombox.speed-boost-duration-seconds", 5);
    }

    // Invis Cloak
    public int getInvisCloakCostPerSecond() {
        return config.getInt("custom-items.invis-cloak.cost-per-second", 100);
    }

    public int getInvisCloakCooldown() {
        return config.getInt("custom-items.invis-cloak.cooldown-seconds", 15);
    }

    public int getInvisCloakMaxInvisibleSeconds() {
        return config.getInt("custom-items.invis-cloak.max-invisible-seconds", 30);
    }

    // Cash Blaster
    public int getCashBlasterVortexCooldown() {
        return config.getInt("weapons.cash-blaster.vortex-cooldown-seconds", 10);
    }

    public double getCashBlasterVortexRadius() {
        return config.getDouble("weapons.cash-blaster.vortex-radius", 3.5);
    }

    public int getCashBlasterVortexDurationTicks() {
        return config.getInt("weapons.cash-blaster.vortex-duration-ticks", 80);
    }

    public int getCashBlasterVortexEmeraldCount() {
        return Math.max(0, config.getInt("weapons.cash-blaster.vortex-emerald-count", 6));
    }

    public int getCashBlasterVortexKillReward() {
        return config.getInt("weapons.cash-blaster.vortex-kill-reward", 400);
    }

    public int getCashBlasterVortexArrowCost() {
        return config.getInt("weapons.cash-blaster.vortex-arrow-cost", 4);
    }

    public int getCashBlasterVortexSlownessAmplifier() {
        return config.getInt("weapons.cash-blaster.vortex-slowness-amplifier", 0);
    }

    public double getCashBlasterArrowDamageMultiplier() {
        return config.getDouble("weapons.cash-blaster.arrow-damage-multiplier", 1.1);
    }

    // Respawn Anchor
    public int getRespawnAnchorDuration() {
        return config.getInt("custom-items.respawn-anchor.revive-duration-seconds", 10);
    }

    public int getRespawnAnchorMaxDistance() {
        return config.getInt("custom-items.respawn-anchor.max-distance", 5);
    }

    // Totem of Haunting
    public int getTotemInvincibilitySeconds() {
        return config.getInt("custom-items.totem-of-haunting.invincibility-seconds", 2);
    }

    public double getTotemDebuffRadius() {
        return config.getDouble("custom-items.totem-of-haunting.debuff-radius", 6);
    }

    public int getTotemDebuffDurationSeconds() {
        return config.getInt("custom-items.totem-of-haunting.debuff-duration-seconds", 6);
    }

    public double getTotemRevivalHealth() {
        return config.getDouble("custom-items.totem-of-haunting.revive-health", 1.0);
    }

    // Radiating Lotus
    public int getLotusMaxChargeSeconds() {
        return config.getInt("custom-items.radiating-lotus.max-charge-seconds", 2);
    }

    public int getLotusGraceSeconds() {
        return config.getInt("custom-items.radiating-lotus.grace-seconds", 1);
    }

    public double getLotusKnockbackDistance() {
        return config.getDouble("custom-items.radiating-lotus.knockback-distance", 3.0);
    }

    public double getLotusHealRadiusPerSecond() {
        return config.getDouble("custom-items.radiating-lotus.heal-radius-per-second", 2.5);
    }

    public double getLotusHealAmount() {
        return config.getDouble("custom-items.radiating-lotus.heal-amount", 4.0);
    }

    public int getLotusSlowPercentWhileCharging() {
        return config.getInt("custom-items.radiating-lotus.slow-percent-while-charging", 80);
    }

    // Ice Fan
    public int getIceFanMaxUses() {
        return config.getInt("custom-items.ice-fan.max-uses", 3);
    }

    public double getIceFanBurstDamage() {
        return config.getDouble("custom-items.ice-fan.burst-damage", 4.5);
    }

    public double getIceFanVanillaFreezeSeconds() {
        return config.getDouble("custom-items.ice-fan.vanilla-freeze-seconds", 3.0);
    }

    public long getIceFanFreezeDurationMs() {
        return config.getLong("custom-items.ice-fan.freeze-duration-ms", 1500L);
    }

    public long getIceFanMaxFreezeMs() {
        return config.getLong("custom-items.ice-fan.max-freeze-ms", 6000L);
    }

    public int getIceFanFreezePumpIntervalTicks() {
        return config.getInt("custom-items.ice-fan.freeze-pump-interval-ticks", 1);
    }

    public int getIceFanCooldownSeconds() {
        return config.getInt("custom-items.ice-fan.cooldown-seconds", 1);
    }

    public double getIceFanRange() {
        return config.getDouble("custom-items.ice-fan.range", 3.5);
    }

    public int getIceFanParticleWhitePercent() {
        return Math.clamp(config.getInt("custom-items.ice-fan.particle-white-percent", 50), 0, 100);
    }

    public double getIceFanParticleHeight() {
        return config.getDouble("custom-items.ice-fan.particle-height", 1.0);
    }

    public int getIceFanParticleDensity() {
        return config.getInt("custom-items.ice-fan.particle-density", 6);
    }

    public double getIceFanParticleStartDistance() {
        return config.getDouble("custom-items.ice-fan.particle-start-distance", 1.0);
    }

    // Overdrive Potion
    public int getOverdriveInvincibilitySeconds() {
        return config.getInt("custom-items.overdrive-potion.invincibility-seconds", 4);
    }

    public int getOverdriveSpeedPercent() {
        return config.getInt("custom-items.overdrive-potion.speed-boost-percent", 25);
    }

    public int getOverdriveMaxCarried() {
        return config.getInt("custom-items.overdrive-potion.max-carried", 2);
    }

    // Hunter's Mark
    public double getHuntersMarkRange() {
        return config.getDouble("custom-items.hunters-mark.range", 1);
    }

    public int getHuntersMarkDurationSeconds() {
        return config.getInt("custom-items.hunters-mark.duration-seconds", 8);
    }

    public int getHuntersMarkBaseVulnerabilityPercent() {
        return config.getInt("custom-items.hunters-mark.base-vulnerability-percent", 15);
    }

    /**
     * How far above the marked target's eyes the floating vulnerability % sits, in blocks.
     */
    public double getHuntersMarkPercentTextHeight() {
        return config.getDouble("custom-items.hunters-mark.percent-text-height", 0.7);
    }

    // Blooming Rose
    public double getBloomingRoseZoneRadius() {
        return config.getDouble("custom-items.blooming-rose.zone-radius", 3);
    }

    public int getBloomingRoseZoneDurationSeconds() {
        return config.getInt("custom-items.blooming-rose.zone-duration-seconds", 6);
    }

    public int getBloomingRoseDamageReductionPercent() {
        return config.getInt("custom-items.blooming-rose.damage-reduction-percent", 25);
    }

    public double getBloomingRoseMinHealthFloor() {
        return config.getDouble("custom-items.blooming-rose.min-health-floor", 4.0);
    }

    public int getBloomingRoseRegenDurationSeconds() {
        return config.getInt("custom-items.blooming-rose.regen-duration-seconds", 5);
    }

    public int getBloomingRosePracticeMaxPlaced() {
        return config.getInt("custom-items.blooming-rose.practice-max-placed", 3);
    }

    public int getBloomingRoseCooldownSeconds() {
        return config.getInt("custom-items.blooming-rose.cooldown-seconds", 13);
    }

    // Orb of Gravitation
    public double getOrbThrowSpeed() {
        return config.getDouble("custom-items.orb-of-gravitation.throw-speed", 0.35);
    }

    public double getOrbPullRadius() {
        return config.getDouble("custom-items.orb-of-gravitation.pull-radius", 4);
    }

    public int getOrbPullDurationTicks() {
        return config.getInt("custom-items.orb-of-gravitation.pull-duration-ticks", 40);
    }

    public int getOrbSlownessDurationSeconds() {
        return config.getInt("custom-items.orb-of-gravitation.slowness-duration-seconds", 5);
    }

    public int getOrbHitsToDestroy() {
        return config.getInt("custom-items.orb-of-gravitation.hits-to-destroy", 4);
    }

    /**
     * Time after throwing an orb before another can be thrown.
     */
    public int getOrbCooldownSeconds() {
        return config.getInt("custom-items.orb-of-gravitation.cooldown-seconds", 7);
    }

    public double getOrbPullBeamParticleSize() {
        return config.getDouble("custom-items.orb-of-gravitation.pull-beam-particle-size", 0.5);
    }

    public double getOrbPullCenterParticleSize() {
        return config.getDouble("custom-items.orb-of-gravitation.pull-center-particle-size", 1.6);
    }

    // Soul Katana
    public double getSoulKatanaLeapDistance() {
        return config.getDouble("weapons.soul-katana.leap-distance", 3);
    }

    public double getSoulKatanaStrikeDamage() {
        return config.getDouble("weapons.soul-katana.strike-damage", 6.0);
    }

    public double getSoulKatanaMeleeDamage() {
        return config.getDouble("weapons.soul-katana.melee-damage", 7.0);
    }

    public int getSoulKatanaHealingReductionPercent() {
        return config.getInt("weapons.soul-katana.healing-reduction-percent", 30);
    }

    public double getSoulKatanaHealingMarkSpread() {
        return Math.max(0, config.getDouble("weapons.soul-katana.healing-mark-spread", 0.35));
    }

    public int getSoulKatanaHealingMarkParticleCount() {
        return Math.max(0, config.getInt("weapons.soul-katana.healing-mark-particle-count", 1));
    }

    public int getSoulKatanaHealingReductionDurationSeconds() {
        return config.getInt("weapons.soul-katana.healing-reduction-duration-seconds", 3);
    }

    /**
     * How long a Phantom Slice may stay on the ground before it counts as over.
     */
    public int getSoulKatanaTakeoffTicks() {
        return config.getInt("weapons.soul-katana.takeoff-ticks", 20);
    }

    public int getSoulKatanaCooldownSeconds() {
        return config.getInt("weapons.soul-katana.cooldown-seconds", 18);
    }

    public double getSoulKatanaStrikeRadius() {
        return config.getDouble("weapons.soul-katana.strike-radius", 4);
    }

    // ==================== CUSTOM ARMOR ====================

    // Deathmauler
    public int getDeathmaulerAbsorptionDelay() {
        return config.getInt("custom-armor.deathmauler.absorption.no-damage-delay-seconds", 8);
    }

    public int getDeathmaulerAbsorptionLevel() {
        return config.getInt("custom-armor.deathmauler.absorption.absorption-level", 0);
    }

    public int getDeathmaulerAbsorptionDurationSeconds() {
        return config.getInt("custom-armor.deathmauler.absorption.absorption-duration-seconds", 60);
    }

    public double getDeathmaulerKillHealAmount() {
        return config.getDouble("custom-armor.deathmauler.kill-heal-amount", 8.0);
    }

    public double getDeathmaulerAssistHealAmount() {
        return config.getDouble("custom-armor.deathmauler.assist-heal-amount", 2.0);
    }

    public int getDeathmaulerSoulBurstCooldown() {
        return config.getInt("custom-armor.deathmauler.soul-burst.cooldown-seconds", 35);
    }

    /**
     * Soul Burst only goes off while the wearer is at or below this percent of their max health.
     */
    public double getDeathmaulerSoulBurstLowHealthPercent() {
        return config.getDouble("custom-armor.deathmauler.soul-burst.low-health-percent", 50.0);
    }

    public double getDeathmaulerSoulBurstRadius() {
        return config.getDouble("custom-armor.deathmauler.soul-burst.radius", 5.5);
    }

    public double getDeathmaulerSoulBurstDrainPerEnemy() {
        return config.getDouble("custom-armor.deathmauler.soul-burst.drain-per-enemy", 3.0);
    }

    public double getDeathmaulerSoulBurstHealPerEnemy() {
        return config.getDouble("custom-armor.deathmauler.soul-burst.heal-per-enemy", 3.0);
    }

    /**
     * How long after a wearer's hit a death still counts as their kill.
     */
    public int getDeathmaulerKillCreditWindowSeconds() {
        return config.getInt("custom-armor.deathmauler.kill-credit-window-seconds", 5);
    }

    // Bunny Shoes
    public int getBunnyShoesDuration() {
        return config.getInt("custom-armor.bunny-shoes.duration-seconds", 15);
    }

    public int getBunnyShoesCooldown() {
        return config.getInt("custom-armor.bunny-shoes.cooldown-seconds", 25);
    }

    // Tectonic Cap
    public int getTectonicCapRechargeSeconds() {
        return config.getInt("custom-armor.tectonic-cap.recharge-seconds", 22);
    }

    public double getTectonicCapDamage() {
        return config.getDouble("custom-armor.tectonic-cap.base-damage", 4.0);
    }

    public double getTectonicCapRadius() {
        return config.getDouble("custom-armor.tectonic-cap.radius", 4.0);
    }

    public float getTectonicCapFallWarningMinDistance() {
        return (float) config.getDouble("custom-armor.tectonic-cap.fall-warning-min-distance", 3.0);
    }

    /**
     * Every this many blocks fallen adds {@link #getTectonicCapDamageScalePercent()} to the slam's
     * base damage, pro rata.
     */
    public double getTectonicCapDamageScaleBlocks() {
        return config.getDouble("custom-armor.tectonic-cap.damage-scale-blocks", 5.0);
    }

    public double getTectonicCapDamageScalePercent() {
        return config.getDouble("custom-armor.tectonic-cap.damage-scale-percent", 10.0);
    }

    public double getTectonicCapKnockbackUpward() {
        return config.getDouble("custom-armor.tectonic-cap.knockback-upward", 0.25);
    }

    public double getTectonicCapKnockbackHorizontal() {
        return config.getDouble("custom-armor.tectonic-cap.knockback-horizontal", 0.7);
    }

    public double getTectonicCapSlowRadius() {
        return config.getDouble("custom-armor.tectonic-cap.slow-radius", 2.0);
    }

    public int getTectonicCapSlowDurationSeconds() {
        return config.getInt("custom-armor.tectonic-cap.slow-duration-seconds", 4);
    }

    public int getTectonicCapSlowAmplifier() {
        return config.getInt("custom-armor.tectonic-cap.slow-amplifier", 1);
    }

    public int getTectonicCapParticleDensity() {
        return config.getInt("custom-armor.tectonic-cap.particle-density", 6);
    }

    // Bullseye Pants
    public double getBullseyeStormChancePercent() {
        return config.getDouble("custom-armor.bullseye-pants.storm-chance-percent", 25);
    }

    public double getBullseyeDamageBoost() {
        return config.getDouble("custom-armor.bullseye-pants.damage-boost", 0.3);
    }

    public double getBullseyeAoeDamageMultiplier() {
        return config.getDouble("custom-armor.bullseye-pants.aoe-damage-multiplier", 0.35);
    }

    public double getBullseyeStormArrowFalloffPercent() {
        return config.getDouble("custom-armor.bullseye-pants.storm-arrow-falloff-percent", 15);
    }

    public double getBullseyeStormArrowMaxFalloffPercent() {
        return config.getDouble("custom-armor.bullseye-pants.storm-arrow-max-falloff-percent", 90);
    }

    public int getBullseyeAoeArrowsCount() {
        return config.getInt("custom-armor.bullseye-pants.aoe-arrows-count", 6);
    }

    public double getBullseyeHeadshotTolerance() {
        return config.getDouble("custom-armor.bullseye-pants.headshot-tolerance", 0.25);
    }

    // Investor's Set
    public double getInvestorMeleeDamageBonusPerPiece() {
        return config.getDouble("custom-armor.investors.melee-damage-bonus-per-piece", 0.05);
    }

    public long getInvestorKillObjectiveRewardPerPiece() {
        return config.getLong("custom-armor.investors.kill-objective-reward-per-piece", 400);
    }

    public int getInvestorRewardEmeraldCount() {
        return Math.max(0, config.getInt("custom-armor.investors.reward-emerald-count", 6));
    }

    public long getInvestorAssistRewardPerPiece() {
        return config.getLong("custom-armor.investors.assist-reward-per-piece", 200);
    }

    // Guardian's Vest
    public double getGuardianVestRingHeight() {
        return config.getDouble("custom-armor.guardians-vest.ring-height", 1.5);
    }

    // Dragon Set
    public int getDragonHitsForScale() {
        return config.getInt("custom-armor.dragon.hits-for-scale", 5);
    }

    public int getDragonMaxScales() {
        return config.getInt("custom-armor.dragon.max-scales", 3);
    }

    public double getDragonOutrageParticleDensity() {
        return Math.max(0, config.getDouble("custom-armor.dragon.outrage-particle-density", 1.0));
    }

    public int getDragonRushRange() {
        return config.getInt("custom-armor.dragon.rush-range", 5);
    }

    /**
     * How wide a target counts as when aiming Dragon Rush at them: 1 as they are, 2 twice as wide.
     */
    public double getDragonRushHitboxSize() {
        return config.getDouble("custom-armor.dragon.rush-hitbox-size", 1.0);
    }

    /**
     * Whether ranged hits - fully drawn bow shots, crossbow bolts and thrown tridents - count
     * toward a Dragon Scale as well as melee hits.
     */
    public boolean isDragonBowHitsEnabled() {
        return config.getBoolean("custom-armor.dragon.bow-hits-count", true);
    }

    /** Damage Dragon Outrage's landing explosion deals to each enemy it catches. */
    public double getDragonOutrageDamage() {
        return config.getDouble("custom-armor.dragon.outrage-damage", 18.0);
    }

    public double getDragonRushDamagePercent() {
        return config.getDouble("custom-armor.dragon.rush-damage-percentage", 0.25);
    }

    public int getDragonRushBuffSeconds() {
        return config.getInt("custom-armor.dragon.rush-buff-seconds", 3);
    }

    public int getDragonRushTeammateInvincibilitySeconds() {
        return config.getInt("custom-armor.dragon.rush-teammate-invincibility-seconds", 1);
    }

    public int getDragonKillStrengthLevel() {
        return config.getInt("custom-armor.dragon.kill-strength-level", 0);
    }

    public int getDragonKillStrengthDuration() {
        return config.getInt("custom-armor.dragon.kill-strength-duration-seconds", 4);
    }

    public double getDragonAssistStrengthPercent() {
        return config.getDouble("custom-armor.dragon.assist-strength-duration-percent", 50);
    }

    // Flamebringer Set
    public boolean getFlamebringerNoFireKb() {
        return config.getBoolean("custom-armor.flamebringer.no-fire-kb", true);
    }

    public int getFlamebringerSpeedLevel() {
        return config.getInt("custom-armor.flamebringer.speed-level", 0);
    }

    public int getFlamebringerSpeedDuration() {
        // Flamebringer speed effect lasts 12 seconds by default
        return config.getInt("custom-armor.flamebringer.speed-duration-seconds", 12);
    }

    public double getFlamebringerPullRadius() {
        return config.getDouble("custom-armor.flamebringer.pull-radius", 6.0);
    }

    public double getFlamebringerPullDuration() {
        return config.getDouble("custom-armor.flamebringer.pull-duration-seconds", 1.5);
    }

    public double getFlamebringerPullStrength() {
        return config.getDouble("custom-armor.flamebringer.pull-strength", 0.4);
    }

    public int getFlamebringerPullFireSeconds() {
        return config.getInt("custom-armor.flamebringer.pull-fire-seconds", 3);
    }

    public int getFlamebringerKillsForPull() {
        return config.getInt("custom-armor.flamebringer.kills-for-pull", 2);
    }

    public double getFlamebringerAssistKillCredit() {
        return config.getDouble("custom-armor.flamebringer.assist-kill-credit", 0.5);
    }

    public int getFlamebringerAbilityCooldownSeconds() {
        return config.getInt("custom-armor.flamebringer.ability-cooldown-seconds", 15);
    }

    public long getFlamebringerIndicatorIntervalMs() {
        return Math.round(Math.max(1.0, config.getDouble("custom-armor.flamebringer.indicators.interval-seconds", 10.0)) * 1000);
    }

    public float getFlamebringerPullIndicatorVolume() {
        return (float) Math.max(0.0, config.getDouble("custom-armor.flamebringer.indicators.pull-sound-volume", 0.8));
    }

    public long getFlamebringerPullFadeMs() {
        return Math.round(Math.max(0.0, config.getDouble("custom-armor.flamebringer.indicators.pull-fade-seconds", 1.0)) * 1000);
    }

    public float getFlamebringerFurnaceIndicatorVolume() {
        return (float) Math.max(0.0, config.getDouble("custom-armor.flamebringer.indicators.furnace-sound-volume", 1.0));
    }

    public long getFlamebringerFurnaceGlintTicks() {
        return Math.round(Math.max(0.0, config.getDouble("custom-armor.flamebringer.indicators.furnace-glint-seconds", 1.0)) * 20);
    }

    public long getFlamebringerIndicatorOverlapMs() {
        return Math.round(Math.max(0.0, config.getDouble("custom-armor.flamebringer.indicators.overlap-offset-seconds", 2.0)) * 1000);
    }

    // ==================== PERMANENT ENCHANTS ====================

    /**
     * Enchants built into an item when it's created, from {@code permanent-enchants.<itemKey>}
     * (Minecraft enchantment id -> level). Unknown ids and levels of 0 or less are skipped.
     */
    public Map<Enchantment, Integer> getPermanentEnchants(String itemKey) {
        Map<Enchantment, Integer> enchants = new LinkedHashMap<>();
        ConfigurationSection section = config.getConfigurationSection("permanent-enchants." + itemKey);
        if (section == null) return enchants;

        Registry<Enchantment> registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        for (String key : section.getKeys(false)) {
            int level = section.getInt(key);
            if (level <= 0) continue;

            Enchantment enchantment = registry.get(NamespacedKey.minecraft(key.toLowerCase(Locale.ROOT)));
            if (enchantment == null) {
                Messages.debug(DebugCategory.CONFIG, "Unknown permanent enchant '" + key + "' on " + itemKey);
                continue;
            }
            enchants.put(enchantment, level);
        }
        return enchants;
    }

    // ==================== CONSUMABLES ====================

    /**
     * Global cooldown for special effect consumables (speed carrot, golden chicken, etc.)
     * Prevents spam-eating. Default: 2 seconds.
     */
    public int getConsumableCooldown() {
        return config.getInt("consumables.effect-cooldown-seconds", 2);
    }

    // ==================== LOBBY ITEMS ====================

    // Stats Item
    public String getLobbyStatsMaterial() {
        return config.getString("lobby-items.stats.material", "PAPER");
    }

    public String getLobbyStatsName() {
        return config.getString("lobby-items.stats.name", "<gold><bold>Your Statistics</bold></gold>");
    }

    public java.util.List<String> getLobbyStatsLore() {
        return config.getStringList("lobby-items.stats.lore");
    }

    public int getLobbyStatsSlot() {
        return config.getInt("lobby-items.stats.slot", 0);
    }

    // Any other lobby item, by its key under lobby-items (leave-queue, practice-range, ...)
    // ==================== GUIDE BOOKS ====================

    public int getGuideBookSlot() {
        return config.getInt("guide-books.slot", 8);
    }

    /**
     * @param modeKey the gamemode's config key, e.g. {@code capture-the-flag}
     */
    public String getGuideBookName(String modeKey) {
        return config.getString("guide-books." + modeKey + ".name", "<gold>Guide</gold>");
    }

    public String getGuideBookTitle(String modeKey) {
        return config.getString("guide-books." + modeKey + ".title", "Guide");
    }

    public List<String> getGuideBookPages(String modeKey) {
        return config.getStringList("guide-books." + modeKey + ".pages");
    }

    public String getLobbyItemMaterial(String id) {
        return config.getString("lobby-items." + id + ".material", "BARRIER");
    }

    public String getLobbyItemName(String id) {
        return config.getString("lobby-items." + id + ".name", id);
    }

    public java.util.List<String> getLobbyItemLore(String id) {
        return config.getStringList("lobby-items." + id + ".lore");
    }

    public int getLobbyItemSlot(String id) {
        return config.getInt("lobby-items." + id + ".slot", 4);
    }

    /**
     * A lobby item's slot somewhere other than its usual one, e.g. {@code queue-slot}.
     */
    public int getLobbyItemSlot(String id, String key, int def) {
        return config.getInt("lobby-items." + id + "." + key, def);
    }

    // Layout Configurator Item
    public String getLobbyLayoutConfiguratorMaterial() {
        return config.getString("lobby-items.layout-configurator.material", "ANVIL");
    }

    public String getLobbyLayoutConfiguratorName() {
        return config.getString("lobby-items.layout-configurator.name", "<yellow><bold>Layout Configurator</bold></yellow>");
    }

    public java.util.List<String> getLobbyLayoutConfiguratorLore() {
        return config.getStringList("lobby-items.layout-configurator.lore");
    }

    public int getLobbyLayoutConfiguratorSlot() {
        return config.getInt("lobby-items.layout-configurator.slot", 8);
    }

    // ==================== ITEM LORE CONFIGURATION ====================

    /**
     * Get lore lines for an item by category and key.
     * Returns empty list if not configured.
     *
     * @param category The item category (e.g., "weapons", "armor", "food", etc.)
     * @param itemKey The item key (enum name or config key)
     * @return List of lore lines as strings, or empty list if none configured
     */
    public List<String> getItemLore(String category, String itemKey) {
        if (category == null || itemKey == null) {
            return Collections.emptyList();
        }

        for (String resolvedCategory : resolveLoreCategories(category)) {
            for (String resolvedKey : resolveLoreKeys(itemKey)) {
                String path = "item-lore." + resolvedCategory + "." + resolvedKey + ".lore";
                List<String> lore = config.getStringList(path);
                if (!lore.isEmpty()) {
                    return lore;
                }

                // Backward compatibility: allow direct list under item key.
                path = "item-lore." + resolvedCategory + "." + resolvedKey;
                lore = config.getStringList(path);
                if (!lore.isEmpty()) {
                    return lore;
                }
            }
        }

        return Collections.emptyList();
    }

    /**
     * The name a shop icon shows for an item: {@code item-lore.{category}.{item-key}.name}, with
     * {@code {item_name}} replaced by the item's own name, or just its own name if none is set.
     * Looked up the same way as {@link #getItemLore}, so a set-level entry covers its pieces.
     */
    public String getItemName(String category, String itemKey, String displayName) {
        if (category == null || itemKey == null) {
            return displayName;
        }

        for (String resolvedCategory : resolveLoreCategories(category)) {
            for (String resolvedKey : resolveLoreKeys(itemKey)) {
                String name = config.getString("item-lore." + resolvedCategory + "." + resolvedKey + ".name");
                if (name != null && !name.isBlank()) {
                    return name.replace("{item_name}", displayName);
                }
            }
        }

        return displayName;
    }

    /**
     * Get configurable hover lore for main shop category icons.
     */
    public List<String> getCategoryLore(String categoryKey) {
        if (categoryKey == null || categoryKey.isBlank()) {
            return Collections.emptyList();
        }
        return config.getStringList("item-lore.categories." + categoryKey.toLowerCase(Locale.ROOT) + ".lore");
    }

    /**
     * Get optional configurable display name for a main shop category icon.
     */
    public String getCategoryName(String categoryKey, String fallback) {
        if (categoryKey == null || categoryKey.isBlank()) {
            return fallback;
        }
        return config.getString("item-lore.categories." + categoryKey.toLowerCase(Locale.ROOT) + ".name", fallback);
    }

    private List<String> resolveLoreCategories(String category) {
        String normalized = category.toLowerCase(Locale.ROOT);
        Set<String> values = new LinkedHashSet<>();
        values.add(normalized);

        if (normalized.equals("mythic")) {
            values.add("mythic-items");
        }
        if (normalized.equals("legendaries")) {
            values.add("mythic-items");
        }
        if (normalized.equals("mythic-items")) {
            values.add("mythic");
        }

        return new ArrayList<>(values);
    }

    private List<String> resolveLoreKeys(String itemKey) {
        String normalized = itemKey.toLowerCase(Locale.ROOT);
        Set<String> values = new LinkedHashSet<>();
        values.add(normalized);
        values.add(normalized.replace("_", "-"));

        if (normalized.equals("arrow")) values.add("arrows");
        if (normalized.equals("arrows")) values.add("arrow");

        if (normalized.equals("tax-evasion-pants")) values.add("tax-evasion");
        if (normalized.equals("electric-eel-sword")) values.add("electric-eel");
        if (normalized.equals("bloodwrench-crossbow")) values.add("bloodwrench");

        if (normalized.startsWith("investors-")) values.add("investors");
        if (normalized.startsWith("deathmauler-")) values.add("deathmauler");
        if (normalized.startsWith("flamebringer-")) values.add("flamebringer");
        if (normalized.startsWith("dragon-")) values.add("dragon");
        if (normalized.equals("dragon-head")) values.add("dragon");

        return new ArrayList<>(values);
    }

    /**
     * Get description for an item by category and key.
     * Returns null or empty string if not configured.
     *
     * @param category The item category
     * @param itemKey The item key
     * @return Description string, or empty string if none configured
     */
    public String getItemDescription(String category, String itemKey) {
        if (category == null || itemKey == null) {
            return "";
        }

        String path = "item-lore." + category + "." + itemKey + ".description";
        return config.getString(path, "");
    }
}

