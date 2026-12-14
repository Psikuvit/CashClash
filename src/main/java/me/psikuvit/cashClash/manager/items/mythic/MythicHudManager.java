package me.psikuvit.cashClash.manager.items.mythic;

import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.GameState;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.items.armor.ArmorSetHandler;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.shop.items.MythicItem;
import me.psikuvit.cashClash.util.ActionBarQueue;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.game.TimerDisplayUtils;
import me.psikuvit.cashClash.util.items.PDCDetection;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * The action bar above the hotbar. While a mythic is held in either hand: the cooldowns of its
 * abilities that aren't ready (nothing once they all are), plus Electric Eel's charges,
 * BlazeBite's next-shot mode and BloodWrench's hit counter - flashing red after an ability is
 * tried on cooldown and staying red while the holder is silenced. After those, the worn armor's
 * cooldowns and the Dragon set's scales ({@link ArmorSetHandler#hudSegments}). It steps aside
 * while another action-bar display (a countdown, the Blooming Rose HP reveal) has the bar. In a
 * game's buy phase it shows how many of each team are ready instead, and nothing during buff
 * selection.
 */
public class MythicHudManager implements Shutdownable {

    private static final long UPDATE_TICKS = 2L;
    // Action-bar text fades out unless it's sent again
    private static final long RESEND_MS = 1000L;

    private final GameManager gameManager;
    private final MythicItemManager mythicItemManager;
    private final CustomArmorManager armorManager;
    private final MessagesConfig messagesConfig;
    private final Map<UUID, String> shownLine;
    private final Map<UUID, Long> shownAt;
    private BukkitTask task;

    public MythicHudManager(GameManager gameManager, MythicItemManager mythicItemManager, CustomArmorManager armorManager,
                            MessagesConfig messagesConfig) {
        this.gameManager = gameManager;
        this.mythicItemManager = mythicItemManager;
        this.armorManager = armorManager;
        this.messagesConfig = messagesConfig;
        this.shownLine = new HashMap<>();
        this.shownAt = new HashMap<>();
    }

    public void start() {
        task = SchedulerUtils.runTaskTimer(this::tick, UPDATE_TICKS, UPDATE_TICKS);
    }

    /**
     * Every online player, not just those in a game - mythics work in the practice range too.
     */
    private void tick() {
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
            for (ArmorSetHandler handler : armorManager.getHandlers()) handler.tickHud(player);
            update(gameManager.getPlayerSession(player), player);
        }
        shownLine.keySet().retainAll(online);
        shownAt.keySet().retainAll(online);
    }

    private void update(GameSession session, Player player) {
        UUID uuid = player.getUniqueId();
        if (TimerDisplayUtils.hasTimer(uuid) || ActionBarQueue.get().hasDisplay(uuid)) {
            shownLine.remove(uuid);
            return;
        }

        String line = buildLine(session, player);
        String previous = shownLine.get(uuid);
        if (line == null) {
            if (previous != null) {
                ActionBarQueue.get().sendRaw(uuid, "");
                shownLine.remove(uuid);
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (!line.equals(previous) || now - shownAt.getOrDefault(uuid, 0L) >= RESEND_MS) {
            ActionBarQueue.get().sendRaw(uuid, line);
            shownLine.put(uuid, line);
            shownAt.put(uuid, now);
        }
    }

    private String buildLine(GameSession session, Player player) {
        if (session != null && session.getState() == GameState.SHOPPING) {
            if (session.isSequenceLocked()) return null;
            if (session.isBuffSelectionPhase()) return buffSelectionLine(session, player);
            return session.isShoppingRunning() ? readyLine(session) : null;
        }

        StringJoiner line = new StringJoiner(MythicItemHandler.hudText("separator"));
        addMythicSegments(line, session, player);
        for (ArmorSetHandler handler : armorManager.getHandlers()) {
            for (HudSegment segment : handler.hudSegments(player)) {
                line.add(colored(segment, false));
            }
        }
        return line.length() == 0 ? null : line.toString();
    }

    /**
     * The held mythic's part of the line. The red flash only colours these, not the armor's;
     * being silenced only colours the abilities silence actually blocks.
     */
    private void addMythicSegments(StringJoiner line, GameSession session, Player player) {
        MythicItem mythic = PDCDetection.getMythic(player.getInventory().getItemInMainHand());
        if (mythic == null) mythic = PDCDetection.getMythic(player.getInventory().getItemInOffHand());
        if (mythic == null) return;

        MythicItemHandler handler = mythicItemManager.getHandler(mythic);
        List<HudSegment> segments = handler.hudSegments(player);
        boolean silenced = session != null && session.getGamemode() instanceof CaptureTheFlagGamemode ctf
                && ctf.isSilenced(player.getUniqueId());
        if (silenced && segments.isEmpty() && handler.hasSilencedAbility()) {
            segments = List.of(new HudSegment(MythicItemHandler.hudText("silenced"), true));
        }

        boolean flashing = mythicItemManager.isCooldownFlashing(player.getUniqueId());
        for (HudSegment segment : segments) {
            line.add(colored(segment, flashing || (silenced && segment.silenceable())));
        }
    }

    /**
     * The buy phase's bar, in place of the item segments: how many of each team have readied up.
     */
    private String readyLine(GameSession session) {
        Team red = session.getTeamRed();
        Team blue = session.getTeamBlue();
        return messagesConfig.getMessage("round.ready-bar",
                "red_ready", String.valueOf(red.getReadyCount()), "red_total", String.valueOf(red.getPlayers().size()),
                "blue_ready", String.valueOf(blue.getReadyCount()), "blue_total", String.valueOf(blue.getPlayers().size()));
    }

    /**
     * PTP's buff selection: presidents are told to pick a potion, everyone else to wait for theirs.
     */
    private String buffSelectionLine(GameSession session, Player player) {
        boolean president = session.getGamemode() instanceof ProtectThePresidentGamemode ptp
                && !ptp.isNotPresident(player.getUniqueId());
        return messagesConfig.getRaw(president ? "round.buff-selection-bar-president" : "round.buff-selection-bar-wait");
    }

    private static String colored(HudSegment segment, boolean forceRed) {
        String color = forceRed || segment.alert() ? "red" : "white";
        return "<" + color + ">" + segment.text() + "</" + color + ">";
    }

    @Override
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        shownLine.clear();
        shownAt.clear();
    }
}
