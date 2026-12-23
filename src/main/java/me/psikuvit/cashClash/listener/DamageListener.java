package me.psikuvit.cashClash.listener;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.manager.game.GameManager;
//import me.psikuvit.cashClash.manager.game.SpawnRoomManager;
import me.psikuvit.cashClash.manager.items.armor.BullseyePantsHandler;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.manager.items.armor.DeathmaulerSetHandler;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.manager.items.armor.FlamebringerSetHandler;
import me.psikuvit.cashClash.manager.items.armor.GuardianVestHandler;
import me.psikuvit.cashClash.manager.items.armor.InvestorSetHandler;
import me.psikuvit.cashClash.manager.items.armor.TectonicCapHandler;
import me.psikuvit.cashClash.manager.items.custom.BagOfPotatoesHandler;
import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.custom.HuntersMarkHandler;
import me.psikuvit.cashClash.manager.items.custom.IceFanHandler;
import me.psikuvit.cashClash.manager.items.custom.InvisCloakHandler;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.manager.items.custom.TotemOfHauntingHandler;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.CarlsBattleaxeHandler;
import me.psikuvit.cashClash.manager.items.mythic.ElectricEelHandler;
import me.psikuvit.cashClash.manager.items.mythic.GoblinSpearHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.items.mythic.WardenGlovesHandler;
import me.psikuvit.cashClash.manager.items.weapon.SoulKatanaHandler;
import me.psikuvit.cashClash.manager.items.weapon.WeaponItemManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.shop.items.CustomItem;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.shop.items.UtilityItem;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.Keys;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import me.psikuvit.cashClash.util.effects.ParticleUtils;
import me.psikuvit.cashClash.util.effects.SoundUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import me.psikuvit.cashClash.util.game.AbilityTargets;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Consolidated listener for all damage-related events.
 * Handles: game phase protection, respawn protection, bonus tracking, custom armor effects, mythic item effects.
 *
 * Event Processing Order:
 * 1. HIGH Priority: Main damage handling (protection, armor effects, tracking)
 * 2. HIGH Priority: PvP damage handling (custom items, mythic items, combat modifiers)
 * 3. MONITOR Priority: Post-damage effects (knockback immunity)
 * 4. NORMAL Priority: Health regain tracking
 */
public class DamageListener implements Listener {

    private final GameManager gameManager;
    private final CustomArmorManager armorManager;
    private final CustomItemManager customItemManager;
    private final MythicItemManager mythicManager;
    private final WeaponItemManager weaponItemManager;
    private final CooldownManager cooldownManager;
    private final ItemsConfig itemsConfig;
    private final ConfigManager configManager;
    // Spawn rooms are paused: pass a SpawnRoomManager in again to bring back their protection
    //private final SpawnRoomManager spawnRoomManager;

    public DamageListener(GameManager gameManager, CustomArmorManager armorManager, CustomItemManager customItemManager,
                         MythicItemManager mythicManager, WeaponItemManager weaponItemManager,
                         CooldownManager cooldownManager, ItemsConfig itemsConfig, ConfigManager configManager) {
        this.gameManager = gameManager;
        this.armorManager = armorManager;
        this.customItemManager = customItemManager;
        this.mythicManager = mythicManager;
        this.weaponItemManager = weaponItemManager;
        this.cooldownManager = cooldownManager;
        this.itemsConfig = itemsConfig;
        this.configManager = configManager;
        //this.spawnRoomManager = spawnRoomManager;
    }

    // ==================== MAIN DAMAGE HANDLER (EntityDamageEvent) ====================

    /**
     * Handles all damage events with high priority.
     * Processes: game phase protection, armor effects, and damage tracking.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Player player)) {
            return;
        }

        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            // Vanilla's void damage gets through spectator mode's invulnerability
            if (player.getGameMode() == GameMode.SPECTATOR) {
                event.setCancelled(true);
            } else {
                event.setDamage(1000.0);
            }
            return;
        }

        try {
            if (customItemManager.getHandler(TotemOfHauntingHandler.class).isTotemInvincible(player.getUniqueId())) {
                playInvincibleHitFeedbackIfEntity(event);
                // Zeroed, not cancelled: the hit still lands and knocks back, it just does nothing
                event.setDamage(0);
                noteInvincibleHit(player);
                Messages.debug(player, DebugCategory.COMBAT, "Damage zeroed - Totem of Haunting");
                return;
            }

            if (customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(player.getUniqueId())) {
                playInvincibleHitFeedbackIfEntity(event);
                event.setCancelled(true);
                noteInvincibleHit(player);
                Messages.debug(player, DebugCategory.COMBAT, "Damage cancelled - Overdrive Potion");
                return;
            }

            if (armorManager.getHandler(DragonSetHandler.class).isDragonRushInvincible(player.getUniqueId())) {
                playInvincibleHitFeedbackIfEntity(event);
                // Zeroed, not cancelled: the hit still knocks back, it just does no damage
                event.setDamage(0);
                noteInvincibleHit(player);
                Messages.debug(player, DebugCategory.COMBAT, "Damage zeroed - Dragon Rush");
                return;
            }

            if (handleGamePhaseProtection(event, player)) {
                return;
            }

            //if (spawnRoomManager.isInSpawnRoom(player)) {
            //    event.setCancelled(true);
            //    return;
            //}

            double vulnerability = customItemManager.getHandler(HuntersMarkHandler.class).getVulnerabilityMultiplier(player.getUniqueId());
            if (vulnerability > 1.0) {
                event.setDamage(event.getDamage() * vulnerability);
                Messages.debug(player, DebugCategory.COMBAT, "Hunter's Mark: damage x" + vulnerability + " -> " + event.getDamage());
            }

            if (mythicManager.getHandler(AlchemistWandHandler.class).isTaunting(player.getUniqueId())) {
                double increase = itemsConfig.getAlchemistTauntDamageIncreasePercent();
                event.setDamage(event.getDamage() * (1.0 + increase / 100.0));
                Messages.debug(player, DebugCategory.COMBAT, "Taunting: damage +" + increase + "% -> " + event.getDamage());
            }

            BloomingRoseHandler rose = customItemManager.getHandler(BloomingRoseHandler.class);
            double roseReduction = rose.getBloomingRoseDamageReduction(player);
            if (roseReduction > 0) {
                event.setDamage(event.getDamage() * (1.0 - roseReduction / 100.0));
                if (rose.isOnHealthFloor(player)) {
                    event.setDamage(0);
                    playInvincibleHitFeedbackIfEntity(event);
                    noteInvincibleHit(player);
                }
                Messages.debug(player, DebugCategory.COMBAT, "Blooming Rose: damage -" + roseReduction + "% -> " + event.getDamage());
            }

            handleArmorDefenseEffects(event, player);

            boolean byAlly = event instanceof EntityDamageByEntityEvent byEntity && resolveAttacker(byEntity) instanceof Player attacker
                    && AbilityTargets.isAlly(attacker, player);
            if (!byAlly && mythicManager.getHandler(AlchemistWandHandler.class).handleAlchemistBlinkProtection(player)) {
                playInvincibleHitFeedbackIfEntity(event);
                event.setCancelled(true);
                noteInvincibleHit(player);
                Messages.debug(player, DebugCategory.COMBAT, "Damage cancelled - Blink Swap protection used a hit");
            }

        } catch (Exception e) {
            logDamageError(player, e);
        }
    }

    /**
     * Log damage handling error - always, with its stack trace: it's a bug, not debug output.
     */
    private void logDamageError(Player player, Exception e) {
        CashClashPlugin.getInstance().getLogger().log(Level.WARNING, "Error handling damage for " + player.getName(), e);
    }

    /**
     * Routes <em>vanilla</em> healing - natural regeneration, golden apples, Regeneration
     * potions - through {@link CashClashPlayer}'s healing system, so it obeys the same
     * healing-reduction debuffs as plugin heals. None of these sources call into the plugin on
     * their own, so without this the debuff zones left them entirely untouched.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerRegainHealth(EntityRegainHealthEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;

        double allowed = CashClashPlayer.resolveVanillaHeal(player, event.getAmount());
        if (allowed <= 0.0) {
            event.setCancelled(true);
        } else if (allowed < event.getAmount()) {
            event.setAmount(allowed);
        }
    }

    // ==================== MAIN PVP DAMAGE HANDLER (EntityDamageByEntityEvent) ====================

    /**
     * Handles player vs player damage with high priority.
     * Processes: lobby protection, respawn protection, invisibility, attacker effects, combat modifiers.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.isCancelled()) {
            return;
        }

        try {
            Player attacker = resolveAttacker(event);
            Player victim = event.getEntity() instanceof Player p ? p : null;
            LivingEntity target = victim != null ? victim : practiceTarget(event, attacker);

            if (onIceFanMeleeSuppression(event, attacker)) {
                return;
            }

            if (onOverdriveMeleeSuppression(event, attacker)) {
                return;
            }

            if (applyProtectionChecks(event, attacker, victim, target)) {
                return;
            }

            if (event.getEntity() instanceof LivingEntity hurt && redirectAlchemistTauntDamage(event, hurt)) {
                return;
            }

            if (attacker != null && target != null && weaponItemManager.getHandler(SoulKatanaHandler.class).isPhantomSliceDamage(attacker.getUniqueId())) {
                applyPhantomSliceDamageModifiers(event);
            }

            if (attacker != null && target != null) {
                applyMythicCrossbowDamageBonus(event);
                if (victim != null) processVictimDamageEffects(attacker, victim);
                handleAttackerEffects(event, attacker, target);
                handleAttackerArmorEffects(event, attacker, target);
            }

        } catch (Exception e) {
            logPvPDamageError(e);
        }
    }

    /**
     * A mob a player outside any game hit in the practice range - an enemy, or a piglin teammate
     * (only reachable through Tidy Up) - so the attacker's item effects apply to it like to a
     * player. Null for anything else.
     */
    private LivingEntity practiceTarget(EntityDamageByEntityEvent event, Player attacker) {
        if (attacker == null || gameManager.getPlayerSession(attacker) != null) return null;
        if (!(event.getEntity() instanceof LivingEntity entity)) return null;
        return PDCDetection.isPracticeMob(entity) || PDCDetection.isPracticeTeammate(entity) ? entity : null;
    }

    /**
     * Apply all protection checks (lobby, respawn, team damage)
     */
    private boolean applyProtectionChecks(EntityDamageByEntityEvent event, Player attacker, Player victim, LivingEntity target) {
        //if (handleSpawnRoomProtection(event, attacker, victim)) {
        //    return true;
        //}

        if (attacker != null && target != null
                && (victim == null || gameManager.getPlayerSession(attacker) != null)
                && mythicManager.getHandler(AlchemistWandHandler.class).isTidyUpActive(attacker.getUniqueId())
                && PDCDetection.getMythic(attacker.getInventory().getItemInMainHand()) == MythicItem.ALCHEMIST_WAND) {
            return false;
        }

        if (attacker != null && victim != null) {
            UUID attackerId = attacker.getUniqueId();
            UUID victimId = victim.getUniqueId();

            if (mythicManager.getHandler(GoblinSpearHandler.class).isGoblinSpearCharging(attackerId)) {
                UUID victimCharger = mythicManager.getHandler(GoblinSpearHandler.class).getGoblinChargerOf(victimId);
                if (attackerId.equals(victimCharger)) {
                    return false;
                }
            }

            if (mythicManager.getHandler(GoblinSpearHandler.class).isGoblinSpearCharging(victimId)) {
                return false;
            }

            if (isInvincible(attacker, victim)) {
                return true;
            }
        }

        if (handleLobbyProtection(event, attacker)) {
            Messages.debug(attacker, DebugCategory.COMBAT, "Hit on " + event.getEntity().getName() + " cancelled - not in a game");
            return true;
        }
        if (handleTeamDamage(event, attacker, victim)) {
            Messages.debug(attacker, DebugCategory.COMBAT, "Hit on " + victim.getName() + " cancelled - same team");
            return true;
        }
        return handleRespawnProtection(event, attacker, victim);
    }

    // Spawn rooms are paused. Nobody takes damage in a spawn room, and nobody standing in one deals
    // any - otherwise a room would be a safe spot to fight from.
    //private boolean handleSpawnRoomProtection(EntityDamageByEntityEvent event, Player attacker, Player victim) {
    //    if ((victim != null && spawnRoomManager.isInSpawnRoom(victim))
    //            || (attacker != null && spawnRoomManager.isInSpawnRoom(attacker))) {
    //        event.setCancelled(true);
    //        return true;
    //    }
    //    return false;
    //}

    /**
     * BlazeBite and BloodWrench arrows hit harder than a plain crossbow bolt, by their configured
     * damage bonus.
     */
    private void applyMythicCrossbowDamageBonus(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow)) return;

        double bonusPercent;
        if (PDCDetection.getArrowBlazebiteMode(arrow) != null) {
            bonusPercent = itemsConfig.getBlazebiteDamageBonusPercent();
        } else if (PDCDetection.getArrowBloodwrenchMode(arrow) != null) {
            bonusPercent = itemsConfig.getBloodwrenchDamageBonusPercent();
        } else {
            return;
        }
        event.setDamage(event.getDamage() * (1.0 + bonusPercent / 100.0));
    }

    /**
     * Process damage effects on victim
     */
    private void processVictimDamageEffects(Player attacker, Player victim) {
        handleInvisibilityRemoval(attacker, victim);
    }

    /**
     * Soul Katana Phantom Slice: zeroes the ARMOR/MAGIC/RESISTANCE/ABSORPTION damage modifiers
     * and pins BASE to the flat strike damage so armor and active effects on both sides are
     * ignored. All calls are guarded by
     * {@link EntityDamageEvent#isApplicable(EntityDamageEvent.DamageModifier)} before modifying a
     * modifier.
     */
    private void applyPhantomSliceDamageModifiers(EntityDamageByEntityEvent event) {
        for (EntityDamageEvent.DamageModifier modifier : new EntityDamageEvent.DamageModifier[]{
                EntityDamageEvent.DamageModifier.ARMOR,
                EntityDamageEvent.DamageModifier.MAGIC,
                EntityDamageEvent.DamageModifier.RESISTANCE,
                EntityDamageEvent.DamageModifier.ABSORPTION}) {
            if (event.isApplicable(modifier)) {
                event.setDamage(modifier, 0);
            }
        }
        if (event.isApplicable(EntityDamageEvent.DamageModifier.BASE)) {
            event.setDamage(EntityDamageEvent.DamageModifier.BASE,
                    itemsConfig.getSoulKatanaStrikeDamage());
        }
    }

    /**
     * Log PvP damage error
     */
    private void logPvPDamageError(Exception e) {
        CashClashPlugin.getInstance().getLogger().log(Level.WARNING, "Error handling PvP damage", e);
    }

    /**
     * Alchemist Wand Taunt: if the victim is currently chained to a Taunt wielder, only the
     * damage moves - the hit still lands on the victim with no damage, so they take its
     * knockback, and the equivalent (raw, unamplified) amount goes to the wielder instead.
     * See AlchemistWandHandler#redirectTauntDamage for the re-entrancy guard around that call,
     * and the "1b2" check in onEntityDamage for where the wielder's own damage increase applies.
     */
    private boolean redirectAlchemistTauntDamage(EntityDamageByEntityEvent event, LivingEntity victim) {
        AlchemistWandHandler handler = mythicManager.getHandler(AlchemistWandHandler.class);
        UUID wielderUuid = handler.getTauntRedirectTarget(victim.getUniqueId());
        if (wielderUuid == null) return false;

        Player wielder = Bukkit.getPlayer(wielderUuid);
        if (wielder == null || !wielder.isOnline() || handler.isRedirecting(wielderUuid)) return false;

        double redirected = event.getFinalDamage();
        event.setDamage(0);
        Messages.debug(wielder, DebugCategory.COMBAT, "Taunt: takes " + redirected + " damage meant for " + victim.getName());
        handler.redirectTauntDamage(wielder, redirected, event.getDamager());
        if (resolveAttacker(event) != null) {
            SoundUtils.playAt(victim.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1.0f, 0.7f);
            ParticleUtils.spawnForOthers(victim instanceof Player player ? player : null, Particle.WAX_ON,
                    victim.getLocation().add(0, 1, 0), 40, 0.3, 0.5, 0.3, 0.05);
        }
        return true;
    }

    /**
     * Resolves the actual attacker from a damage event.
     * Handles both direct player damage and projectile damage (arrows, tridents, etc.)
     */
    private Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
            return player;
        }
        if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    // ==================== TRUE DAMAGE ====================

    /**
     * True damage (Electric Eel's dash and chain, the Blood Sphere's ticks) ignores armor through
     * its damage type; this clears what's left - Protection and Resistance. HIGHEST so nothing
     * after it rescales the damage and brings them back.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTrueDamage(EntityDamageEvent event) {
        if (!mythicManager.isTakingTrueDamage(event.getEntity().getUniqueId())) return;

        for (EntityDamageEvent.DamageModifier modifier : new EntityDamageEvent.DamageModifier[]{
                EntityDamageEvent.DamageModifier.ARMOR,
                EntityDamageEvent.DamageModifier.MAGIC,
                EntityDamageEvent.DamageModifier.RESISTANCE}) {
            if (event.isApplicable(modifier)) {
                event.setDamage(modifier, 0);
            }
        }
    }

    // ==================== KILL ASSISTS ====================

    /**
     * Remembers who landed damage on whom, so a kill can credit assisting teammates, and counts
     * the damage for the round's stats and the Most Damage bonus. Runs at MONITOR so only hits
     * that actually went through count, at what they ended up dealing.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageRecordAssist(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        if (event.getFinalDamage() <= 0) return;

        Player attacker = resolveAttacker(event);
        if (attacker == null || attacker.equals(victim)) return;

        GameSession session = gameManager.getPlayerSession(victim);
        if (session == null || session != gameManager.getPlayerSession(attacker)) return;

        session.getAssistTracker().recordDamage(attacker.getUniqueId(), victim.getUniqueId());
        if (session.getCurrentRoundData() != null && session.getPlayerTeam(attacker) != session.getPlayerTeam(victim)) {
            session.getCurrentRoundData().addDamage(attacker.getUniqueId(), event.getFinalDamage());
        }
        armorManager.getHandler(DeathmaulerSetHandler.class).recordHit(attacker, victim);
    }

    // ==================== TOTEM OF HAUNTING ====================

    /**
     * Cancels a would-be-lethal hit from another player - or, in the practice range, one of its
     * enemy mobs - when the victim holds a Totem of Haunting, triggering its death-save instead.
     * Runs at HIGHEST (after the main HIGH-priority handlers have applied their damage
     * modifiers) so the lethality check reflects final damage.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLethalDamageTotemCheck(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Entity source = event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter
                ? shooter : event.getDamager();
        if (!(source instanceof Player) && !PDCDetection.isPracticeMob(source)) {
            return;
        }
        if (victim.getHealth() - event.getFinalDamage() > 0) {
            return;
        }

        ItemStack main = victim.getInventory().getItemInMainHand();
        ItemStack off = victim.getInventory().getItemInOffHand();
        ItemStack totem;
        if (PDCDetection.getCustomItem(main) == CustomItem.TOTEM_OF_HAUNTING) {
            totem = main;
        } else if (PDCDetection.getCustomItem(off) == CustomItem.TOTEM_OF_HAUNTING) {
            totem = off;
        } else {
            return;
        }

        event.setCancelled(true);
        customItemManager.getHandler(TotemOfHauntingHandler.class).triggerTotemOfHaunting(victim, totem);
    }

    // ==================== MINI TOTEM (shop utility item) ====================

    /**
     * Cancels any would-be-lethal damage when the victim holds the shop's "Mini totem". It's a
     * FEATHER (see {@link UtilityItem#TOTEM}), not a real totem of undying, so
     * {@code EntityResurrectEvent} never fires for it - this replicates a real totem's save by
     * hand: health drops to 1, the totem is consumed, and the same nerfed Regen/Fire
     * Res/Absorption effects apply that a real totem's own effects used to be overridden with.
     * Runs on the base {@code EntityDamageEvent} (not just by-entity) so fall/fire/lava deaths are
     * covered too, matching what a real totem would have saved from. Not the void - a real totem
     * doesn't save from it either, nor does the Totem of Haunting - in either hand.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLethalDamageMiniTotemCheck(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        if (CashClashPlayer.from(victim) == null || event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            return;
        }
        if (victim.getHealth() - event.getFinalDamage() > 0) {
            return;
        }

        ItemStack main = victim.getInventory().getItemInMainHand();
        ItemStack off = victim.getInventory().getItemInOffHand();
        ItemStack totem;
        if (PDCDetection.getUtility(main) == UtilityItem.TOTEM) {
            totem = main;
        } else if (PDCDetection.getUtility(off) == UtilityItem.TOTEM) {
            totem = off;
        } else {
            return;
        }

        event.setCancelled(true);
        consumeMiniTotem(victim, totem);
        CashClashPlayer.setHealth(victim, 1.0);

        SoundUtils.playAt(victim.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 1.0f);
        ParticleUtils.totem(victim.getLocation().add(0, 1, 0), 30, 0.5);

        SchedulerUtils.runTaskLater(() -> {
            if (!victim.isOnline()) return;
            CashClashPlayer.applyEffect(victim, PotionEffectType.REGENERATION, 10 * 20, 1); // 10s Regen II
            CashClashPlayer.applyEffect(victim, PotionEffectType.FIRE_RESISTANCE, 10 * 20, 0); // 10s Fire Res
            CashClashPlayer.applyEffect(victim, PotionEffectType.ABSORPTION, 10 * 20, 0); // 10s Absorption I (2 hearts)
        }, 1L);
    }

    /**
     * Removes one Mini totem from whichever hand held it (main or off hand).
     */
    private void consumeMiniTotem(Player player, ItemStack totem) {
        if (totem.getAmount() > 1) {
            totem.setAmount(totem.getAmount() - 1);
            return;
        }
        if (player.getInventory().getItemInMainHand().equals(totem)) {
            player.getInventory().setItemInMainHand(null);
        } else {
            player.getInventory().setItemInOffHand(null);
        }
    }

    /**
     * Cancels vanilla melee damage from Ice Fan (a pure ability-tool - its own burst hits flow
     * through {@link IceFanHandler#isIceFanAbilityDamage(UUID)} and are let through).
     */
    private boolean onIceFanMeleeSuppression(EntityDamageByEntityEvent event, Player attacker) {
        if (attacker == null) return false;
        if (PDCDetection.getCustomItem(attacker.getInventory().getItemInMainHand()) != CustomItem.ICE_FAN) return false;
        if (customItemManager.getHandler(IceFanHandler.class).isIceFanAbilityDamage(attacker.getUniqueId())) return false;

        event.setCancelled(true);
        return true;
    }

    /**
     * Overdrive Potion buys total invincibility by giving up all offence: while the window is
     * up the drinker's own melee lands for nothing, the same all-or-nothing trade Warden Gloves
     * make outside Rising Fury. Projectiles they already had in the air are untouched - this
     * only suppresses a direct swing.
     */
    private boolean onOverdriveMeleeSuppression(EntityDamageByEntityEvent event, Player attacker) {
        if (attacker == null || !(event.getDamager() instanceof Player)) return false;
        if (!customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(attacker.getUniqueId())) return false;

        event.setCancelled(true);
        return true;
    }

    // ==================== KNOCKBACK IMMUNITY (Monitor Priority) ====================

    /**
     * Checks fall damage for the Tectonic Cap and Dragon Outrage landings in a game. Runs at
     * NORMAL priority so the final damage reflects all modifiers while still being cancellable.
     * Outside a game there's no fall damage to go by, so {@code MoveListener} detects those
     * landings instead.
     */
    /**
     * Nothing knocks a player off course mid Dragon Outrage flight - a hit there used to throw
     * the landing, and the scales with it.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOutrageKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Player player
                && armorManager.getHandler(DragonSetHandler.class).isInDragonOutrage(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onIceFanFreezeDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FREEZE
                && customItemManager.getHandler(IceFanHandler.class).isVanillaFrozen(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onFall(EntityDamageEvent event) {
        if (event.isCancelled()) return;
        if (!(event.getEntity() instanceof Player player)) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) return;

        // Wind Bow: always-on fall damage negation while held, no cooldown/charge gate.
        if (PDCDetection.getMythic(player.getInventory().getItemInMainHand()) == MythicItem.WIND_BOW) {
            SoundUtils.play(player, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.0f, 1.0f);
            event.setCancelled(true);
            return;
        }
        if (gameManager.getPlayerSession(player) == null) return;

        armorManager.getHandler(DragonSetHandler.class).onDragonOutrageLanding(event, player);
        armorManager.getHandler(TectonicCapHandler.class).onTectonicCapFall(event, player, player.getFallDistance());
    }

    /**
     * Handle post-damage effects with MONITOR priority (after all damage modifications).
     * Processes: Flamebringer fire KB immunity.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPostDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }

        // Wind Charge Fall Damage Fix
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            // Check if player recently used or was hit by a wind charge
            if (cooldownManager.getRemainingCooldownMs(player.getUniqueId(), "WIND_CHARGE_PROTECTION") > 0) {
                event.setCancelled(true);
                return;
            }
        }

        // Flamebringer: Negate knockback from fire damage
        if ((event.getCause() == EntityDamageEvent.DamageCause.FIRE ||
             event.getCause() == EntityDamageEvent.DamageCause.FIRE_TICK ||
             event.getCause() == EntityDamageEvent.DamageCause.LAVA) &&
            armorManager.getHandler(FlamebringerSetHandler.class).hasFlamebringerNoFireKb(player)) {

            CashClashPlugin.getInstance().getClientMotionManager().holdVelocity(player, player.getVelocity());
        }
    }

    // ==================== PROTECTION HANDLERS ====================

    /**
     * Whether an enemy's hit is on a victim who is currently untouchable (Totem of Haunting,
     * Overdrive Potion, Dragon Rush), so none of its effects go off. {@link #onEntityDamage}
     * stops the hit itself and plays the cue: both handlers see every hit, in no set order, so
     * doing either here as well plays it twice or not at all.
     */
    private boolean isInvincible(Player attacker, Player victim) {
        // A zeroed hit still knocks back, so teammates are left to the team damage check
        if (AbilityTargets.isAlly(attacker, victim)) return false;
        UUID victimId = victim.getUniqueId();
        return customItemManager.getHandler(TotemOfHauntingHandler.class).isTotemInvincible(victimId)
                || armorManager.getHandler(DragonSetHandler.class).isDragonRushInvincible(victimId)
                || customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(victimId);
    }

    /**
     * An invincible player took nothing from a hit - a taunting Alchemist's Taunt gets shorter
     * when that hit was moved onto them.
     */
    private void noteInvincibleHit(Player player) {
        mythicManager.getHandler(AlchemistWandHandler.class).onInvincibleRedirectedHit(player);
    }

    /**
     * The shared "you hit someone who can't be hurt right now" cue, at
     * {@code combat.invincible-hit-sound-volume} - not for hitting a teammate.
     */
    private void playInvincibleHitFeedback(Player attacker, Entity victim) {
        if (AbilityTargets.isAlly(attacker, victim)) return;
        SoundUtils.play(attacker, Sound.ITEM_SHIELD_BLOCK, itemsConfig.getInvincibleHitSoundVolume(), 0.6f);
    }

    /**
     * Same cue as {@link #playInvincibleHitFeedback}, for a hit {@link #onEntityDamage} stops -
     * nothing to play for damage no player dealt.
     */
    private void playInvincibleHitFeedbackIfEntity(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            Player attacker = resolveAttacker(byEntity);
            if (attacker != null) playInvincibleHitFeedback(attacker, byEntity.getEntity());
        }
    }

    /**
     * Handle lobby protection - cancel PvP outside game sessions.
     * @return true if damage was cancelled
     */
    private boolean handleLobbyProtection(EntityDamageByEntityEvent event, Player attacker) {
        if (attacker == null) {
            return false;
        }

        GameSession attackerSession = gameManager.getPlayerSession(attacker);
        if (attackerSession != null) {
            return false;
        }

        // Outside a game the practice range's mobs are the only thing a player can hurt.
        if (PDCDetection.isPracticeMob(event.getEntity())) {
            double vulnerability = customItemManager.getHandler(HuntersMarkHandler.class)
                    .getVulnerabilityMultiplier(event.getEntity().getUniqueId());
            if (vulnerability > 1.0) event.setDamage(event.getDamage() * vulnerability);
            return false;
        }

        event.setCancelled(true);
        return true;
    }

    /**
     * Handle team damage - prevent players from damaging teammates.
     * @return true if damage was cancelled
     */
    private boolean handleTeamDamage(EntityDamageByEntityEvent event, Player attacker, Player victim) {
        if (attacker == null || victim == null) {
            return false;
        }

        GameSession session = gameManager.getPlayerSession(attacker);
        if (session == null) {
            return false;
        }

        if (session.getTeamRed().hasPlayer(attacker.getUniqueId()) &&
            session.getTeamRed().hasPlayer(victim.getUniqueId())) {
            event.setCancelled(true);
            return true;
        }

        if (session.getTeamBlue().hasPlayer(attacker.getUniqueId()) &&
            session.getTeamBlue().hasPlayer(victim.getUniqueId())) {
            event.setCancelled(true);
            return true;
        }

        return false;
    }

    /**
     * Handle respawn protection - cancel damage to protected players.
     * @return true if damage was cancelled
     */
    private boolean handleRespawnProtection(EntityDamageByEntityEvent event, Player attacker, Player victim) {
        if (victim == null || attacker == null) {
            return false;
        }

        GameSession session = gameManager.getPlayerSession(victim);
        if (session == null) {
            return false;
        }

        CashClashPlayer attackerCcp = session.getCashClashPlayer(attacker.getUniqueId());
        if (attackerCcp != null && attackerCcp.isRespawnProtected()) {
            Messages.debug(attacker, DebugCategory.COMBAT,attacker.getName() + " (attacker) is respawn-protected - hit on "
                    + victim.getName() + " ignored, protection expires at " + attackerCcp.getRespawnProtectionUntil());
            return false;
        }

        CashClashPlayer victimCcp = session.getCashClashPlayer(victim.getUniqueId());
        if (victimCcp != null && victimCcp.isRespawnProtected()) {
            if (mythicManager.getHandler(GoblinSpearHandler.class).isGoblinSpearCharging(victim.getUniqueId())) {
                return false;
            }

            Messages.debug(victim, DebugCategory.COMBAT,victim.getName() + " (victim) is respawn-protected - hit from "
                    + attacker.getName() + " cancelled, protection expires at " + victimCcp.getRespawnProtectionUntil()
                    + " (now=" + System.currentTimeMillis() + ")");
            event.setCancelled(true);
            playInvincibleHitFeedback(attacker, victim);
            return true;
        }
        return false;
    }

    /**
     * Handle game phase protection - cancel damage during waiting/shopping.
     * @return true if damage was cancelled
     */
    private boolean handleGamePhaseProtection(EntityDamageEvent event, Player player) {
        GameSession session = gameManager.getPlayerSession(player);
        if (session == null) {
            return false;
        }

        GameState state = session.getState();
        if (state == GameState.WAITING || state == GameState.SHOPPING || state == GameState.ENDING
                || session.isActionsRestricted() || session.isDamageDisabled() || session.isRoundEnding()) {
            event.setCancelled(true);
            Messages.debug(player, DebugCategory.COMBAT,"Damage cancelled - state=" + state
                    + " actionsRestricted=" + session.isActionsRestricted()
                    + " damageDisabled=" + session.isDamageDisabled()
                    + " roundEnding=" + session.isRoundEnding()
                    + " sequenceLocked=" + session.isSequenceLocked());
            return true;
        }
        return false;
    }

    // ==================== ARMOR EFFECTS ====================

    /**
     * Handle custom armor defensive effects - in a game, or in the practice range.
     */
    private void handleArmorDefenseEffects(EntityDamageEvent event, Player player) {
        if (CashClashPlayer.from(player) == null) {
            return;
        }

        double healthAfter = Math.max(0, player.getHealth() - event.getFinalDamage());
        EntityDamageEvent.DamageCause cause = event.getCause();

        armorManager.getHandler(GuardianVestHandler.class).onPlayerDamaged(player, healthAfter);
        armorManager.getHandler(DeathmaulerSetHandler.class).onDeathmaulerDamageTaken(player);

        if (cause == EntityDamageEvent.DamageCause.LAVA) {
            armorManager.getHandler(FlamebringerSetHandler.class).onFlamebringerLavaDamage(player);
        }
    }

    /**
     * Handle armor-based attack effects.
     */
    private void handleAttackerArmorEffects(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim) {
        Trident landingSpear = mythicManager.getHandler(GoblinSpearHandler.class).getLandingSpear(attacker.getUniqueId());
        armorManager.getHandler(DragonSetHandler.class).handleDragonHit(attacker, landingSpear != null ? landingSpear : event.getDamager());
        armorManager.getHandler(DragonSetHandler.class).onDragonRushHit(event);
        handleBullseyePantsEffect(event, attacker, victim);
        armorManager.getHandler(DeathmaulerSetHandler.class).tryDeathmaulerSoulBurst(attacker, victim);
    }

    /**
     * Handle Bullseye Pants "Storming arrow" passive.
     * Headshots always trigger a storm. Otherwise only arrows tagged as storming arrows when they
     * were shot (see {@code GameListener#onBullseyeShot}) deal the damage boost and the AOE burst.
     * A storm's own arrows never set off another, headshot or not.
     */
    private void handleBullseyePantsEffect(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim) {
        if (!(event.getDamager() instanceof AbstractArrow arrow) || arrow instanceof Trident) {
            return;
        }
        if (arrow.getPersistentDataContainer().has(Keys.BULLSEYE_STORM_SOURCE, PersistentDataType.STRING)) {
            event.setDamage(event.getDamage()
                    * armorManager.getHandler(BullseyePantsHandler.class).stormHitMultiplier(arrow.getUniqueId(), victim.getUniqueId()));
            return;
        }

        if (!armorManager.getHandler(BullseyePantsHandler.class).hasBullseyePants(attacker)) {
            return;
        }

        double damageMultiplier = 1.0 + itemsConfig.getBullseyeDamageBoost();
        double headY = victim.getLocation().getY() + victim.getEyeHeight();
        boolean isHeadshot = Math.abs(arrow.getLocation().getY() - headY) <= itemsConfig.getBullseyeHeadshotTolerance();

        if (isHeadshot) {
            SoundUtils.playAt(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.4f);
            triggerStorm(attacker, victim, event.getDamage() * damageMultiplier);
            return;
        }

        if (arrow.getPersistentDataContainer().has(Keys.BULLSEYE_STORM_ARROW, PersistentDataType.BYTE)) {
            double originalDamage = event.getDamage();
            event.setDamage(originalDamage * damageMultiplier);
            triggerStorm(attacker, victim, originalDamage);
        }
    }

    /**
     * Spawn the storm arrow burst: impact particles, wind burst sound, and a ring of AOE arrows
     * firing outward (uncolored so they read as normal arrows).
     */
    private void triggerStorm(Player attacker, LivingEntity victim, double aoeBaseDamage) {
        org.bukkit.Location impact = victim.getLocation().add(0, 1, 0);
        ParticleUtils.bullseyeStorm(impact);
        SoundUtils.playAt(impact, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.1f, 1.2f);

        double aoeDamage = aoeBaseDamage * itemsConfig.getBullseyeAoeDamageMultiplier();
        int arrowCount = itemsConfig.getBullseyeAoeArrowsCount();
        BullseyePantsHandler bullseye = armorManager.getHandler(BullseyePantsHandler.class);
        List<UUID> stormArrows = new ArrayList<>();
        for (int i = 0; i < arrowCount; i++) {
            double angle = 2 * Math.PI * i / arrowCount;
            Vector direction = new Vector(Math.cos(angle), 0.2, Math.sin(angle)).normalize();

            Arrow aoeArrow = attacker.getWorld().spawn(impact, Arrow.class);
            aoeArrow.getPersistentDataContainer().set(Keys.BULLSEYE_STORM_SOURCE, PersistentDataType.STRING,
                    victim.getUniqueId().toString());
            aoeArrow.setShooter(attacker);
            aoeArrow.setVelocity(direction.multiply(1.5));
            aoeArrow.setCritical(true);
            aoeArrow.setDamage(aoeDamage);
            aoeArrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            stormArrows.add(aoeArrow.getUniqueId());
            SchedulerUtils.runTaskLater(() -> {
                aoeArrow.remove();
                bullseye.forgetStormArrow(aoeArrow.getUniqueId());
            }, 40L);
        }
        bullseye.trackStorm(stormArrows);
    }

    // ==================== ATTACKER EFFECTS ====================

    /**
     * Handle invisibility cloak removal when dealing or taking damage.
     */
    private void handleInvisibilityRemoval(Player attacker, Player victim) {
        // Remove invisibility from attacker when they deal damage
        if (customItemManager.getHandler(InvisCloakHandler.class).isInvisActive(attacker.getUniqueId())) {
            customItemManager.getHandler(InvisCloakHandler.class).toggleInvisCloak(attacker, false);
            Messages.send(attacker, "listener.invisibility-lost-attacker");
        }

        // Remove invisibility from victim when they take damage
        if (customItemManager.getHandler(InvisCloakHandler.class).isInvisActive(victim.getUniqueId())) {
            customItemManager.getHandler(InvisCloakHandler.class).toggleInvisCloak(victim, false);
            Messages.send(victim, "listener.invisibility-lost-victim");
        }
    }

    /**
     * Handle attacker-side effects (mythic items, custom items, combat modifiers).
     */
    private void handleAttackerEffects(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim) {
        GameSession session = gameManager.getPlayerSession(attacker);
        ItemStack weapon = attacker.getInventory().getItemInMainHand();

        handleCustomItemEffects(attacker, weapon, session);
        handleMythicItemEffects(event, attacker, victim, weapon);
        applyCombatModifiers(event, attacker, weapon);
    }

    /**
     * Handle custom item effects (e.g., Bag of Potatoes).
     */
    private void handleCustomItemEffects(Player attacker, ItemStack weapon, GameSession session) {
        if (!isValidWeapon(weapon)) {
            return;
        }

        CustomItem customType = PDCDetection.getCustomItem(weapon);
        if (customType == CustomItem.BAG_OF_POTATOES) {
            customItemManager.getHandler(BagOfPotatoesHandler.class).handleBagOfPotatoesHit(attacker, weapon, session);
        }
    }

    private boolean isValidWeapon(ItemStack weapon) {
        return weapon.hasItemMeta();
    }

    /**
     * Handle mythic item effects (legendary weapons and abilities).
     */
    private void handleMythicItemEffects(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim, ItemStack weapon) {
        if (!isValidWeapon(weapon)) {
            return;
        }

        MythicItem mythic = PDCDetection.getMythic(weapon);
        if (mythic == null) {
            return;
        }

        processMythicDamageEffects(event, attacker, victim, mythic);
    }

    /**
     * Process damage effects for specific mythic items
     */
    private void processMythicDamageEffects(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim, MythicItem mythic) {
        switch (mythic) {
            case CARLS_BATTLEAXE -> applyMythicCriticalEffect(event, attacker, victim, mythicManager.getHandler(CarlsBattleaxeHandler.class)::handleCarlsCriticalHit);
            case ELECTRIC_EEL_SWORD -> applyMythicCriticalEffect(event, attacker, victim, mythicManager.getHandler(ElectricEelHandler.class)::handleElectricEelChain);
            case WARDEN_GLOVES -> mythicManager.getHandler(WardenGlovesHandler.class).onMeleeHit(attacker);
            case GOBLIN_SPEAR -> applyGoblinSpearEffect(event, attacker, victim);
            case ALCHEMIST_WAND -> applyAlchemistWandMelee(event, attacker, victim);
            default -> { /* No special handling */ }
        }
    }

    /**
     * Apply mythic critical hit effect
     */
    private void applyMythicCriticalEffect(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim, MythicEffectHandler handler) {
        if (event.isCritical()) {
            handler.apply(attacker, victim);
        }
    }

    /**
     * A Tidy Up hit from a player whose attack does no damage at all - Weakness taking the wand's
     * small attack damage to nothing - never becomes a damage event, so it's resolved on the
     * swing instead, dealing nothing. Any other Tidy Up hit goes through
     * {@link #applyAlchemistWandMelee} as usual.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onZeroDamageTidyUpHit(PrePlayerAttackEntityEvent event) {
        Player attacker = event.getPlayer();
        if (!event.willAttack() || !(event.getAttacked() instanceof LivingEntity victim)) return;
        if (PDCDetection.getMythic(attacker.getInventory().getItemInMainHand()) != MythicItem.ALCHEMIST_WAND) return;

        AttributeInstance attackDamage = attacker.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attackDamage == null || attackDamage.getValue() > 0) return;
        mythicManager.getHandler(AlchemistWandHandler.class).onAlchemistMeleeHit(attacker, victim);
    }

    /**
     * The Alchemist Wand is a pure ability tool, like Warden Gloves: it carries real attack
     * damage only so vanilla resolves the swing into a damage event at all (a 0-damage weapon
     * is skipped outright by vanilla's attack path, so none of this would run). Outside an
     * active Tidy Up window the hit is therefore dropped entirely - Tidy Up remains the one
     * state in which a wand swing does anything.
     */
    private void applyAlchemistWandMelee(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim) {
        AlchemistWandHandler handler = mythicManager.getHandler(AlchemistWandHandler.class);
        if (!handler.isTidyUpActive(attacker.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        handler.onAlchemistMeleeHit(attacker, victim);
    }

    /**
     * Apply Goblin Spear melee effect
     */
    private void applyGoblinSpearEffect(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim) {
        if (event.getDamager() instanceof Player) {
            mythicManager.getHandler(GoblinSpearHandler.class).handleGoblinSpearHit(attacker, victim, true);
        }
    }


    /**
     * Functional interface for mythic effect handlers
     */
    @FunctionalInterface
    private interface MythicEffectHandler {
        void apply(Player attacker, LivingEntity victim);
    }

    /**
     * Apply combat modifiers (strength nerf, power enchantment nerf/cap). Never to true damage:
     * it never had the Strength or Sharpness bonus they take part of back off.
     */
    private void applyCombatModifiers(EntityDamageByEntityEvent event, Player attacker, ItemStack weapon) {
        if (mythicManager.isTakingTrueDamage(event.getEntity().getUniqueId())
                || weaponItemManager.getHandler(SoulKatanaHandler.class).isPhantomSliceDamage(attacker.getUniqueId())) return;

        applyStrengthNerf(event, attacker);
        applyWeaknessNerf(event, attacker);
        applySharpnessNerf(event, attacker, weapon);
        applyPowerNerf(event, attacker, weapon);
        applyInvestorMeleeNerf(event, attacker);
    }

    /**
     * Sharpness nerf, the same way as {@link #applyStrengthNerf}: the melee weapon's Sharpness
     * bonus (0.5 per level + 0.5) only counts for {@code sharpness-nerf-multiplier} of itself.
     */
    private void applySharpnessNerf(EntityDamageByEntityEvent event, Player attacker, ItemStack weapon) {
        if (!(event.getDamager() instanceof Player)) return;
        int level = weapon.getEnchantmentLevel(Enchantment.SHARPNESS);
        if (level <= 0) return;

        double sharpnessBonus = 0.5 * level + 0.5;
        double damageReduction = sharpnessBonus * (1.0 - configManager.getSharpnessNerfMultiplier());
        event.setDamage(Math.max(0, event.getDamage() - damageReduction));
    }

    /**
     * Investor's Set reduces the wearer's melee damage 5% per piece worn (e.g. full set =
     * -20%), as a tradeoff for the set's passive team income on kills/objectives. Melee only -
     * projectile damage (bows/crossbows) is untouched.
     */
    private void applyInvestorMeleeNerf(EntityDamageByEntityEvent event, Player attacker) {
        if (!(event.getDamager() instanceof Player)) return;

        double multiplier = armorManager.getHandler(InvestorSetHandler.class).getMeleeDamageMultiplier(attacker);
        if (multiplier >= 1.0) return;

        event.setDamage(event.getDamage() * multiplier);
        Messages.debug(DebugCategory.ARMOR,"InvestorSet: Reduced melee damage from " + event.getDamage() / multiplier + " to " + event.getDamage());
    }

    /**
     * Apply strength potion nerf (50% damage reduction).
     */
    private void applyStrengthNerf(EntityDamageByEntityEvent event, Player attacker) {
        if (!CashClashPlayer.hasEffect(attacker, PotionEffectType.STRENGTH)) {
            return;
        }

        PotionEffect strength = CashClashPlayer.getEffect(attacker, PotionEffectType.STRENGTH);
        if (strength == null || strength.getAmplifier() < 0) {
            return;
        }

        double currentDamage = event.getDamage();
        double strengthBonus = (strength.getAmplifier() + 1) * 3.0;
        double nerfedStrengthBonus = strengthBonus * configManager.getStrengthNerfMultiplier();
        double damageReduction = strengthBonus - nerfedStrengthBonus;
        double newDamage = Math.max(0, currentDamage - damageReduction);

        event.setDamage(newDamage);
        Messages.debug(attacker, DebugCategory.COMBAT, "STRENGTH_NERF: Reduced damage from " + currentDamage + " to " + newDamage +
                      " (strength level " + (strength.getAmplifier() + 1) + ")");
    }

    /**
     * Apply weakness potion nerf, mirroring {@link #applyStrengthNerf} - restores part of the
     * damage Weakness already subtracted, scaled by the same kind of multiplier.
     */
    private void applyWeaknessNerf(EntityDamageByEntityEvent event, Player attacker) {
        if (!CashClashPlayer.hasEffect(attacker, PotionEffectType.WEAKNESS)) {
            return;
        }

        PotionEffect weakness = CashClashPlayer.getEffect(attacker, PotionEffectType.WEAKNESS);
        if (weakness == null || weakness.getAmplifier() < 0) {
            return;
        }

        double currentDamage = event.getDamage();
        double weaknessPenalty = (weakness.getAmplifier() + 1) * 4.0;
        double nerfedWeaknessPenalty = weaknessPenalty * configManager.getWeaknessNerfMultiplier();
        double damageRestored = weaknessPenalty - nerfedWeaknessPenalty;
        double newDamage = currentDamage + damageRestored;

        event.setDamage(newDamage);
        Messages.debug(attacker, DebugCategory.COMBAT, "WEAKNESS_NERF: Restored damage from " + currentDamage + " to " + newDamage +
                      " (weakness level " + (weakness.getAmplifier() + 1) + ")");
    }

    /**
     * Apply power enchantment nerf (50% reduction) and cap (max level 2 for non-legendary bows).
     */
    private void applyPowerNerf(EntityDamageByEntityEvent event, Player attacker, ItemStack weapon) {
        Material weaponType = weapon.getType();
        if (weaponType != Material.BOW && weaponType != Material.CROSSBOW) {
            return;
        }

        if (!weapon.containsEnchantment(Enchantment.POWER)) {
            return;
        }

        int powerLevel = weapon.getEnchantmentLevel(Enchantment.POWER);
        if (powerLevel <= 0) {
            return;
        }

        MythicItem mythic = PDCDetection.getMythic(weapon);
        boolean isLegendary = mythic == MythicItem.WIND_BOW;

        double currentDamage = event.getDamage();
        double originalMultiplier = 1.0 + (powerLevel * 0.5);
        double baseDamage = currentDamage / originalMultiplier;

        int maxPowerLevelRegularBow = configManager.getMaxPowerLevelRegularBow();
        if (!isLegendary && powerLevel > maxPowerLevelRegularBow) {
            double cappedMultiplier = 1.0 + (maxPowerLevelRegularBow * 0.5);
            double cappedDamage = baseDamage * cappedMultiplier;
            event.setDamage(cappedDamage);
            Messages.debug(attacker, DebugCategory.COMBAT, "POWER_CAP: Reduced from power " + powerLevel + " to power " + maxPowerLevelRegularBow +
                          " (damage " + currentDamage + " -> " + cappedDamage + ")");
        } else {
            double nerfedMultiplier = 1.0 + (powerLevel * (0.5 * configManager.getPowerNerfMultiplier()));
            double nerfedDamage = baseDamage * nerfedMultiplier;
            event.setDamage(nerfedDamage);
            Messages.debug(attacker, DebugCategory.COMBAT, "POWER_NERF: Reduced damage from " + currentDamage + " to " + nerfedDamage +
                          " (power level " + powerLevel + ", legendary: " + isLegendary + ")");
        }
    }
}
