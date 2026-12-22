package me.psikuvit.cashClash.util;

import me.psikuvit.cashClash.CashClashPlugin;
import org.bukkit.NamespacedKey;

import java.util.List;

public class Keys {

    /**
     * Universal item identifier key - used for:
     * - Shop GUI items (to identify which item type they represent)
     * - Bought items in player inventory (to track origin)
     * - Custom items, mythic items, custom armor, food, etc.
     */
    public static final NamespacedKey ITEM_ID;

    /**
     * Flag to mark an item as maxed/owned (cannot be purchased again).
     * Value: byte (1 = maxed)
     */
    public static final NamespacedKey ITEM_MAXED;

    /**
     * UUID of the player who owns this item (for custom items like bounce pads).
     */
    public static final NamespacedKey ITEM_OWNER;

    /**
     * Remaining uses for items with limited durability.
     */
    public static final NamespacedKey ITEM_USES;

    /**
     * Key for shop NPC entities.
     */
    public static final NamespacedKey SHOP_NPC_KEY;

    /**
     * Amount value for supply drop emeralds.
     */
    public static final NamespacedKey SUPPLY_DROP_AMOUNT;

    /**
     * BlazeBite crossbow mode identifier.
     * "glacier" = Glacier Crossbow, "volcano" = Volcano Crossbow
     */
    public static final NamespacedKey BLAZEBITE_MODE;

    /**
     * BloodWrench crossbow mode identifier.
     * "rapid" = Rapid Fire mode, "supercharged" = Supercharged mode
     */
    public static final NamespacedKey BLOODWRENCH_MODE;

    /**
     * Key for arena NPC mannequins (opens arena selector GUI).
     */
    public static final NamespacedKey ARENA_NPC_KEY;

    /**
     * Key for "Coming Soon" mannequins (opens the coming-soon placeholder GUI).
     */
    public static final NamespacedKey COMING_SOON_NPC_KEY;
    public static final NamespacedKey SPECTATE_NPC_KEY;

    /**
     * Key for the practice range's target mobs - the only things items hit outside a game.
     */
    public static final NamespacedKey PRACTICE_MOB_KEY;

    /**
     * Key for the practice range's piglins, which item abilities treat as the user's teammates.
     */
    public static final NamespacedKey PRACTICE_TEAMMATE_KEY;

    /**
     * Key for the practice range's shop villager.
     */
    public static final NamespacedKey PRACTICE_SHOP_KEY;

    /**
     * Flag to mark a potion as a buff selection item (undrinkable).
     * Used in Protect the President gamemode.
     */
    public static final NamespacedKey BUFF_SELECTION_POTION;

    /**
     * Byte marker on arrows shot with full draw strength (force >= the configurable
     * {@code combat.fully-charged-threshold}).
     * Used by Orb of Gravitation's "destroyed by 4 fully-charged bow shots" mechanic.
     */
    public static final NamespacedKey FULLY_CHARGED_ARROW;

    /**
     * Byte marker on arrows a Bullseye Pants wearer shot as a storming arrow (rolled at shot time).
     */
    public static final NamespacedKey BULLSEYE_STORM_ARROW;

    /**
     * On the arrows a Bullseye storm bursts out with: the UUID of the entity whose hit set the
     * storm off, which they fly straight through.
     */
    public static final NamespacedKey BULLSEYE_STORM_SOURCE;

    /**
     * Byte marker on Wind Bow arrows that release a wind gust where they land (rolled at shot time).
     */
    public static final NamespacedKey WIND_BOW_GUST_ARROW;

    /**
     * Byte marker on Cash Blaster Profit Vortex arrows (1 = this arrow spawns a vortex on impact).
     */
    public static final NamespacedKey PROFIT_VORTEX_ARROW;

    /**
     * Seconds of glow a Profit Vortex applies to caught enemies (2 per spectral arrow consumed).
     * A value > 0 makes the vortex spectral.
     */
    public static final NamespacedKey PROFIT_VORTEX_GLOW_SECONDS;

    /**
     * Mythic melee weapons' ATTACK_DAMAGE/ATTACK_SPEED modifier keys, applied once at item
     * creation in {@code MythicItemManager#applyMythicAttributes}.
     */
    public static final NamespacedKey MYTHIC_CARLS_BATTLEAXE_DAMAGE;
    public static final NamespacedKey MYTHIC_CARLS_BATTLEAXE_SPEED;
    public static final NamespacedKey MYTHIC_ELECTRIC_EEL_DAMAGE;
    public static final NamespacedKey MYTHIC_ELECTRIC_EEL_SPEED;
    public static final NamespacedKey MYTHIC_GOBLIN_SPEAR_DAMAGE;
    public static final NamespacedKey MYTHIC_GOBLIN_SPEAR_SPEED;
    public static final NamespacedKey MYTHIC_WARDEN_GLOVES_DAMAGE;
    public static final NamespacedKey MYTHIC_WARDEN_GLOVES_SPEED;
    public static final NamespacedKey SOUL_KATANA_DAMAGE;
    public static final NamespacedKey SOUL_KATANA_SPEED;
    public static final NamespacedKey SPEED_ONE_STRENGTH;
    public static final NamespacedKey MAP_BASE_SPEED;

    /**
     * Warden Gloves' Rising Fury reach-stack modifier keys (one per stack, up to 3).
     */
    public static final NamespacedKey WARDEN_REACH_STACK_1;
    public static final NamespacedKey WARDEN_REACH_STACK_2;
    public static final NamespacedKey WARDEN_REACH_STACK_3;

    /**
     * Marks the cosmetic paired-glove item placed in the off-hand while Warden Gloves' both-hands
     * mode is active. Lets reconciliation reliably tell "this is the cosmetic" apart from any
     * other item, regardless of in-memory bookkeeping state - see
     * {@code WardenGlovesHandler#reconcileBothHands}.
     */
    public static final NamespacedKey WARDEN_GLOVES_COSMETIC;

    /**
     * Byte marker set on a thrown Goblin Spear trident entity the first time its hit is
     * processed, so a second {@code ProjectileHitEvent} for the same throw (e.g. grazing an
     * entity then embedding in a block) can't double-apply the hit - without needing to remove
     * the entity, which would stop Loyalty from returning it to the owner.
     */
    public static final NamespacedKey GOBLIN_SPEAR_HIT_PROCESSED;

    /**
     * Byte marker on a thrown trident once its hit has charged a Dragon Scale, so one throw is
     * one hit however many damage events it makes.
     */
    public static final NamespacedKey DRAGON_SCALE_HIT;

    /**
     * What a bucket item was first bought or given as ({@code WATER_BUCKET} / {@code LAVA_BUCKET}),
     * carried over every time it's emptied or refilled - see {@code KitService#restoreBuckets}.
     */
    public static final NamespacedKey BUCKET_ORIGIN;

    /**
     * Electric Eel Sword's zap-dash slow AttributeModifier key.
     */
    public static final NamespacedKey EEL_SLOW;

    /**
     * Radiating Lotus's slow AttributeModifier key.
     */
    public static final NamespacedKey LOTUS_SLOW;

    /**
     * Overdrive Potion's speed-boost AttributeModifier key.
     */
    public static final NamespacedKey OVERDRIVE_SPEED;

    /**
     * BlazeBite's freeze-solid AttributeModifier keys (movement speed and jump strength to zero).
     */
    public static final NamespacedKey BLAZEBITE_FREEZE_SPEED;
    public static final NamespacedKey BLAZEBITE_FREEZE_JUMP;

    /**
     * Vanilla item cooldown groups (the use_cooldown component), one per item with an ability
     * cooldown, so the gray cooldown overlay lands on that item only and not on every item of
     * the same material.
     */
    public static final NamespacedKey SOUL_KATANA_COOLDOWN_GROUP;
    public static final NamespacedKey CASH_BLASTER_COOLDOWN_GROUP;
    public static final NamespacedKey INVIS_CLOAK_COOLDOWN_GROUP;
    public static final NamespacedKey ORB_OF_GRAVITATION_COOLDOWN_GROUP;
    public static final NamespacedKey BLOOMING_ROSE_COOLDOWN_GROUP;
    public static final NamespacedKey GOBLIN_SPEAR_COOLDOWN_GROUP;
    /** Every cooldown group above - the buy phase clears them all. */
    public static final List<NamespacedKey> COOLDOWN_GROUPS;

    /**
     * Flag marking an item as a kit item (round-start gear), so it can be identified and
     * cleared on kit reset independent of custom/shop item tags.
     */
    public static final NamespacedKey KIT_ITEM;

    /**
     * Flag marking the starting gear every player gets in round 1 (stone sword, wooden axe,
     * shears, water bucket, starter armor), which can't be dropped in a game.
     */
    public static final NamespacedKey STARTER_ITEM;

    /**
     * Identifies a lobby-only item (stats book, arena selector, layout configurator) by its
     * {@code LobbyItemType} id.
     */
    public static final NamespacedKey LOBBY_ITEM;

    /**
     * Marks a gamemode guide book, so dropping it throws it away instead of leaving it on the
     * ground.
     */
    public static final NamespacedKey GUIDE_BOOK;

    /**
     * Marks a CTF flag banner entity, so a banner left behind anywhere can be found and removed.
     */
    public static final NamespacedKey CTF_FLAG_BANNER;

    /**
     * Marks an entity a Payload game has taken over as part of its payload, so nobody can hurt,
     * leash, harness or ride it.
     */
    public static final NamespacedKey PAYLOAD_PART;

    /**
     * Marks something drawn in a payload template to set it up by, which is never part of the
     * payload itself.
     */
    public static final NamespacedKey PAYLOAD_GUIDE;

    /**
     * On the red concrete {@code /cc template setpayload set attackersspawn} hands out: the
     * checkpoint (1-4) whose attackers' spawn the blocks placed with it wall in.
     */
    public static final NamespacedKey PAYLOAD_BARRIER;

    /**
     * On the water bucket {@code /cc template set <id> respawning water source} hands out: water
     * placed with it in a template is a source that comes back every round.
     */
    public static final NamespacedKey RESPAWNING_WATER;

    /**
     * Marks a projectile already stopped by a game's payload, so it isn't stopped twice.
     */
    public static final NamespacedKey PAYLOAD_HIT;

    /**
     * On a payload collision part: how far each of its hitbox's sides reaches, set with
     * {@code /cc modify collisionhitboxsize}.
     */
    public static final NamespacedKey PAYLOAD_SIDE_SCALES;

    static {
        ITEM_ID = new NamespacedKey(CashClashPlugin.getInstance(), "item_id");
        ITEM_MAXED = new NamespacedKey(CashClashPlugin.getInstance(), "item_maxed");
        ITEM_OWNER = new NamespacedKey(CashClashPlugin.getInstance(), "item_owner");
        ITEM_USES = new NamespacedKey(CashClashPlugin.getInstance(), "item_uses");
        SHOP_NPC_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "shop_npc");
        SUPPLY_DROP_AMOUNT = new NamespacedKey(CashClashPlugin.getInstance(), "supply_amount");
        BLAZEBITE_MODE = new NamespacedKey(CashClashPlugin.getInstance(), "blazebite_mode");
        BLOODWRENCH_MODE = new NamespacedKey(CashClashPlugin.getInstance(), "bloodwrench_mode");
        ARENA_NPC_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "arena_npc");
        COMING_SOON_NPC_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "coming_soon_npc");
        SPECTATE_NPC_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "spectate_npc");
        PRACTICE_MOB_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "practice_mob");
        PRACTICE_TEAMMATE_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "practice_teammate");
        PRACTICE_SHOP_KEY = new NamespacedKey(CashClashPlugin.getInstance(), "practice_shop");
        BUFF_SELECTION_POTION = new NamespacedKey(CashClashPlugin.getInstance(), "buff_selection_potion");
        FULLY_CHARGED_ARROW = new NamespacedKey(CashClashPlugin.getInstance(), "fully_charged_arrow");
        BULLSEYE_STORM_ARROW = new NamespacedKey(CashClashPlugin.getInstance(), "bullseye_storm_arrow");
        BULLSEYE_STORM_SOURCE = new NamespacedKey(CashClashPlugin.getInstance(), "bullseye_storm_source");
        WIND_BOW_GUST_ARROW = new NamespacedKey(CashClashPlugin.getInstance(), "wind_bow_gust_arrow");
        PROFIT_VORTEX_ARROW = new NamespacedKey(CashClashPlugin.getInstance(), "profit_vortex_arrow");
        PROFIT_VORTEX_GLOW_SECONDS = new NamespacedKey(CashClashPlugin.getInstance(), "profit_vortex_glow_seconds");
        MYTHIC_CARLS_BATTLEAXE_DAMAGE = new NamespacedKey(CashClashPlugin.getInstance(), "carls_battleaxe_damage");
        MYTHIC_CARLS_BATTLEAXE_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "carls_battleaxe_speed");
        MYTHIC_ELECTRIC_EEL_DAMAGE = new NamespacedKey(CashClashPlugin.getInstance(), "electric_eel_sword_damage");
        MYTHIC_ELECTRIC_EEL_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "electric_eel_sword_speed");
        MYTHIC_GOBLIN_SPEAR_DAMAGE = new NamespacedKey(CashClashPlugin.getInstance(), "goblin_spear_damage");
        MYTHIC_GOBLIN_SPEAR_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "goblin_spear_speed");
        MYTHIC_WARDEN_GLOVES_DAMAGE = new NamespacedKey(CashClashPlugin.getInstance(), "warden_gloves_damage");
        MYTHIC_WARDEN_GLOVES_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "warden_gloves_speed");
        SOUL_KATANA_DAMAGE = new NamespacedKey(CashClashPlugin.getInstance(), "soul_katana_damage");
        SOUL_KATANA_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "soul_katana_speed");
        SPEED_ONE_STRENGTH = new NamespacedKey(CashClashPlugin.getInstance(), "speed_one_strength");
        MAP_BASE_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "map_base_speed");
        WARDEN_REACH_STACK_1 = new NamespacedKey(CashClashPlugin.getInstance(), "warden_reach_stack_1");
        WARDEN_REACH_STACK_2 = new NamespacedKey(CashClashPlugin.getInstance(), "warden_reach_stack_2");
        WARDEN_REACH_STACK_3 = new NamespacedKey(CashClashPlugin.getInstance(), "warden_reach_stack_3");
        WARDEN_GLOVES_COSMETIC = new NamespacedKey(CashClashPlugin.getInstance(), "warden_gloves_cosmetic");
        GOBLIN_SPEAR_HIT_PROCESSED = new NamespacedKey(CashClashPlugin.getInstance(), "goblin_spear_hit_processed");
        DRAGON_SCALE_HIT = new NamespacedKey(CashClashPlugin.getInstance(), "dragon_scale_hit");
        BUCKET_ORIGIN = new NamespacedKey(CashClashPlugin.getInstance(), "bucket_origin");
        EEL_SLOW = new NamespacedKey(CashClashPlugin.getInstance(), "electric_eel_dash_slow");
        LOTUS_SLOW = new NamespacedKey(CashClashPlugin.getInstance(), "radiating_lotus_slow");
        OVERDRIVE_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "overdrive_speed");
        BLAZEBITE_FREEZE_SPEED = new NamespacedKey(CashClashPlugin.getInstance(), "blazebite_freeze_speed");
        BLAZEBITE_FREEZE_JUMP = new NamespacedKey(CashClashPlugin.getInstance(), "blazebite_freeze_jump");
        SOUL_KATANA_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "soul_katana");
        CASH_BLASTER_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "cash_blaster");
        INVIS_CLOAK_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "invis_cloak");
        ORB_OF_GRAVITATION_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "orb_of_gravitation");
        BLOOMING_ROSE_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "blooming_rose");
        GOBLIN_SPEAR_COOLDOWN_GROUP = new NamespacedKey(CashClashPlugin.getInstance(), "goblin_spear");
        COOLDOWN_GROUPS = List.of(SOUL_KATANA_COOLDOWN_GROUP, CASH_BLASTER_COOLDOWN_GROUP, INVIS_CLOAK_COOLDOWN_GROUP,
                ORB_OF_GRAVITATION_COOLDOWN_GROUP, BLOOMING_ROSE_COOLDOWN_GROUP, GOBLIN_SPEAR_COOLDOWN_GROUP);
        KIT_ITEM = new NamespacedKey(CashClashPlugin.getInstance(), "kit_item");
        STARTER_ITEM = new NamespacedKey(CashClashPlugin.getInstance(), "starter_item");
        LOBBY_ITEM = new NamespacedKey(CashClashPlugin.getInstance(), "lobby_item");
        GUIDE_BOOK = new NamespacedKey(CashClashPlugin.getInstance(), "guide_book");
        CTF_FLAG_BANNER = new NamespacedKey(CashClashPlugin.getInstance(), "ctf_flag_banner");
        PAYLOAD_PART = new NamespacedKey(CashClashPlugin.getInstance(), "payload_part");
        PAYLOAD_GUIDE = new NamespacedKey(CashClashPlugin.getInstance(), "payload_guide");
        PAYLOAD_BARRIER = new NamespacedKey(CashClashPlugin.getInstance(), "payload_barrier");
        RESPAWNING_WATER = new NamespacedKey(CashClashPlugin.getInstance(), "respawning_water");
        PAYLOAD_HIT = new NamespacedKey(CashClashPlugin.getInstance(), "payload_hit");
        PAYLOAD_SIDE_SCALES = new NamespacedKey(CashClashPlugin.getInstance(), "payload_side_scales");
    }

    private Keys() {
        throw new AssertionError("Nope.");
    }
}
