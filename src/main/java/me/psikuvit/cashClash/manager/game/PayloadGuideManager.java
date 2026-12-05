package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.arena.PayloadPoint;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.game.payload.PayloadCart;
import me.psikuvit.cashClash.util.game.payload.PayloadGuide;
import me.psikuvit.cashClash.util.game.payload.PayloadGuides;
import me.psikuvit.cashClash.util.game.payload.PayloadOutline;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the payload's hitbox and the {@link PayloadGuides setup guides} drawn in every payload
 * template someone is in, and up to date as it's being set up.
 */
public class PayloadGuideManager implements Shutdownable {

    private static final long REFRESH_TICKS = 10L;

    private static final class Drawn {
        private final World world;
        private final PayloadOutline outline;
        private final Map<PayloadGuide, Entity> guides = new HashMap<>();

        private Drawn(World world) {
            this.world = world;
            this.outline = new PayloadOutline(world);
        }

        private void remove() {
            outline.remove();
            guides.values().forEach(Entity::remove);
            guides.clear();
        }
    }

    private final ArenaManager arenaManager;
    private final ConfigManager configManager;
    private final MessagesConfig messagesConfig;
    private final Map<String, Drawn> drawn = new HashMap<>();
    private final Map<World, PayloadCart> previews = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();
    private BukkitTask refreshTask;
    private BukkitTask previewTask;

    public PayloadGuideManager(CashClashPlugin plugin) {
        this.arenaManager = plugin.getArenaManager();
        this.configManager = plugin.getConfigManager();
        this.messagesConfig = plugin.getMessagesConfig();
    }

    public void start() {
        refreshTask = SchedulerUtils.runTaskTimer(this::refresh, 20L, REFRESH_TICKS);
        previewTask = SchedulerUtils.runTaskTimer(this::followPreviews, 20L, 1L);
    }

    /**
     * Shows a template's guides, or hides them.
     *
     * @return whether they're showing now
     */
    public boolean toggle(String templateId) {
        boolean showing = hidden.remove(templateId);
        if (!showing) hidden.add(templateId);
        refresh();
        return showing;
    }

    /**
     * Draws the hitbox around a preview's payload instead of the built one, until it ends.
     */
    public void followPreview(World world, PayloadCart cart) {
        previews.put(world, cart);
    }

    public void endPreview(World world, PayloadCart cart) {
        previews.remove(world, cart);
    }

    private void refresh() {
        Set<String> showing = new HashSet<>();
        for (Map.Entry<String, TemplateWorld> entry : arenaManager.getAllTemplates().entrySet()) {
            TemplateWorld template = entry.getValue();
            if (template == null || hidden.contains(entry.getKey())) continue;
            if (!template.isPayloadMap() && template.getPayloadCheckpoint(1).getStart() == null) continue;
            World world = template.getWorld();
            if (world == null || world.getPlayers().isEmpty()) continue;
            showing.add(entry.getKey());
            draw(entry.getKey(), template, world);
        }
        drawn.entrySet().removeIf(entry -> {
            if (showing.contains(entry.getKey())) return false;
            entry.getValue().remove();
            return true;
        });
    }

    private void draw(String templateId, TemplateWorld template, World world) {
        Drawn own = drawn.get(templateId);
        if (own == null || !own.world.equals(world)) {
            if (own != null) own.remove();
            own = new Drawn(world);
            drawn.put(templateId, own);
        }

        PayloadPoint origin = template.getPayloadCheckpoint(1).getStart();
        PayloadCart payload = origin != null && origin.direction() != null && origin.location() != null
                ? PayloadCart.discover(world, origin.location(), origin.direction().getYaw(),
                        PayloadCart.Settings.from(configManager), PayloadCart.Use.INSPECT, null)
                : null;
        if (!previews.containsKey(world)) own.outline.draw(payload != null ? payload.getHitboxes() : List.of());

        Set<PayloadGuide> guides = PayloadGuides.of(template, payload, messagesConfig);
        own.guides.entrySet().removeIf(entry -> {
            if (guides.contains(entry.getKey()) && entry.getValue().isValid()) return false;
            entry.getValue().remove();
            return true;
        });
        for (PayloadGuide guide : guides) {
            Vector at = guide.at();
            if (own.guides.containsKey(guide) || !world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) continue;
            own.guides.put(guide, guide.spawn(world));
        }
    }

    private void followPreviews() {
        for (Drawn own : drawn.values()) {
            PayloadCart cart = previews.get(own.world);
            if (cart != null) own.outline.draw(cart.getHitboxes());
        }
    }

    @Override
    public void shutdown() {
        if (refreshTask != null) refreshTask.cancel();
        if (previewTask != null) previewTask.cancel();
        drawn.values().forEach(Drawn::remove);
        drawn.clear();
        previews.clear();
    }
}
