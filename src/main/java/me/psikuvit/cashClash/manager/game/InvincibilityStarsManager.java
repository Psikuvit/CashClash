package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.manager.items.armor.DragonSetHandler;
import me.psikuvit.cashClash.manager.items.custom.BloomingRoseHandler;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.custom.OverdriveHandler;
import me.psikuvit.cashClash.manager.items.custom.TotemOfHauntingHandler;
import me.psikuvit.cashClash.manager.items.mythic.AlchemistWandHandler;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.player.CashClashPlayer;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Nether stars on every invincible player - on the chest and back, and a smaller pair on the
 * shoulders - so everyone can see who can't be hurt right now. Item displays moved with the
 * player every tick (displays riding a player wouldn't turn with them), hidden from the player
 * themselves so the chest star never sits in their view. Configured under
 * {@code combat.invincibility-stars} in items.yml.
 */
public class InvincibilityStarsManager implements Shutdownable {

    private static final String CHEST_BACK = "chest-back";
    private static final String SHOULDERS = "shoulders";
    private static final double STANDING_HEIGHT = 1.8;
    private static final float MAX_HEAD_TURN = 50;
    private static final float BODY_TURN_RATE = 0.3f;
    private static final double MOVING_SQUARED = 0.0025;
    private static final double TELEPORTED_SQUARED = 16;

    private final ItemsConfig itemsConfig;
    private final CustomItemManager customItemManager;
    private final CustomArmorManager customArmorManager;
    private final MythicItemManager mythicItemManager;
    private final Map<UUID, ItemDisplay[]> stars = new HashMap<>();
    private final Map<UUID, Body> bodies = new HashMap<>();
    private BukkitTask task;

    /**
     * Where a player's body faces as their client draws it, and where they stood last tick.
     */
    private static final class Body {
        private double x;
        private double z;
        private float yaw;

        private Body(Location at) {
            x = at.getX();
            z = at.getZ();
            yaw = at.getYaw();
        }
    }

    public InvincibilityStarsManager(ItemsConfig itemsConfig, CustomItemManager customItemManager,
                                     CustomArmorManager customArmorManager, MythicItemManager mythicItemManager) {
        this.itemsConfig = itemsConfig;
        this.customItemManager = customItemManager;
        this.customArmorManager = customArmorManager;
        this.mythicItemManager = mythicItemManager;
    }

    public void start() {
        task = SchedulerUtils.runTaskTimer(this::tick, 1L, 1L);
    }

    private void tick() {
        stars.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && showsStars(player)) return false;
            removeAll(entry.getValue());
            return true;
        });
        bodies.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);

        for (Player player : Bukkit.getOnlinePlayers()) {
            // every body is followed all the time, so a star appearing already faces the right way
            float bodyYaw = turnBody(player);
            if (!showsStars(player)) continue;
            ItemDisplay[] displays = stars.computeIfAbsent(player.getUniqueId(), id -> new ItemDisplay[4]);
            if (displays[0] == null && displays[2] == null) {
                Messages.debug(player, DebugCategory.COMBAT,"Invincibility stars on: head yaw " + player.getYaw()
                        + ", body yaw " + bodyYaw + " (server's own body yaw " + player.getBodyYaw() + ")");
            }
            double scale = player.getHeight() / STANDING_HEIGHT;

            boolean chestBack = itemsConfig.isInvincibilityStarsEnabled(CHEST_BACK);
            boolean shoulders = itemsConfig.isInvincibilityStarsEnabled(SHOULDERS);
            place(player, displays, 0, chestBack, CHEST_BACK, bodyYaw, 0, scale);
            place(player, displays, 1, chestBack, CHEST_BACK, bodyYaw, 180, scale);
            place(player, displays, 2, shoulders, SHOULDERS, bodyYaw, 90, scale);
            place(player, displays, 3, shoulders, SHOULDERS, bodyYaw, -90, scale);
        }
    }

    /**
     * Turns a player's body the way the vanilla client does: toward where they're walking (the
     * other way round when they walk backwards), easing 30% a tick, and never more than 50
     * degrees from where they look. The server's own body yaw for a player doesn't follow this,
     * which left the stars facing a fixed way.
     */
    private float turnBody(Player player) {
        Location at = player.getLocation();
        Body body = bodies.computeIfAbsent(player.getUniqueId(), id -> new Body(at));
        double dx = at.getX() - body.x;
        double dz = at.getZ() - body.z;
        body.x = at.getX();
        body.z = at.getZ();

        float head = at.getYaw();
        if (dx * dx + dz * dz > TELEPORTED_SQUARED) {
            body.yaw = head;
            return head;
        }
        float target = body.yaw;
        if (dx * dx + dz * dz > MOVING_SQUARED) {
            float walking = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
            target = Math.abs(Location.normalizeYaw(head - walking)) > 95 ? walking + 180 : walking;
        }
        body.yaw += Location.normalizeYaw(target - body.yaw) * BODY_TURN_RATE;
        float headTurn = Location.normalizeYaw(head - body.yaw);
        if (Math.abs(headTurn) > MAX_HEAD_TURN) body.yaw += headTurn - Math.signum(headTurn) * MAX_HEAD_TURN;
        body.yaw = Location.normalizeYaw(body.yaw);
        return body.yaw;
    }

    /**
     * Puts one star {@code offset} out from the body in the direction {@code turn} degrees from
     * where the body faces, its flat side facing that way.
     */
    private void place(Player player, ItemDisplay[] displays, int index, boolean enabled, String pair,
                       float bodyYaw, float turn, double scale) {
        ItemDisplay display = displays[index];
        if (display != null && (!enabled || !display.isValid() || display.getWorld() != player.getWorld())) {
            display.remove();
            display = displays[index] = null;
        }
        if (!enabled) return;

        float yaw = bodyYaw + turn;
        double radians = Math.toRadians(yaw);
        Vector out = new Vector(-Math.sin(radians), 0, Math.cos(radians)).multiply(itemsConfig.getInvincibilityStarOffset(pair));
        Location at = player.getLocation().add(out).add(0, itemsConfig.getInvincibilityStarHeight(pair) * scale, 0);
        at.setYaw(yaw);
        at.setPitch(0);

        if (display == null) {
            displays[index] = spawn(player, at, itemsConfig.getInvincibilityStarSize(pair));
        } else {
            display.teleport(at);
        }
    }

    private static ItemDisplay spawn(Player owner, Location at, float size) {
        ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, star -> {
            star.setItemStack(new ItemStack(Material.NETHER_STAR));
            star.setPersistent(false);
            star.setTeleportDuration(1);
            star.setBillboard(Display.Billboard.FIXED);
            star.setBrightness(new Display.Brightness(15, 15));
            star.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(size, size, size), new AxisAngle4f()));
        });
        owner.hideEntity(CashClashPlugin.getInstance(), display);
        return display;
    }

    private boolean showsStars(Player player) {
        if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return false;
        UUID id = player.getUniqueId();
        CashClashPlayer ccp = CashClashPlayer.from(player);
        return (ccp != null && ccp.isRespawnProtected())
                || customItemManager.getHandler(TotemOfHauntingHandler.class).isTotemInvincible(id)
                || customItemManager.getHandler(OverdriveHandler.class).isOverdriveInvincible(id)
                || customArmorManager.getHandler(DragonSetHandler.class).isDragonRushInvincible(id)
                || mythicItemManager.getHandler(AlchemistWandHandler.class).isBlinkProtected(id)
                || customItemManager.getHandler(BloomingRoseHandler.class).isOnHealthFloor(player);
    }

    private static void removeAll(ItemDisplay[] displays) {
        for (ItemDisplay display : displays) {
            if (display != null) display.remove();
        }
    }

    @Override
    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
        stars.values().forEach(InvincibilityStarsManager::removeAll);
        stars.clear();
        bodies.clear();
    }
}
