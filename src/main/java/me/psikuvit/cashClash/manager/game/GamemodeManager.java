package me.psikuvit.cashClash.manager.game;

import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.impl.CaptureTheFlagGamemode;
import me.psikuvit.cashClash.gamemode.impl.DuelGamemode;
import me.psikuvit.cashClash.gamemode.impl.KillConfirmGamemode;
import me.psikuvit.cashClash.gamemode.impl.PayloadGamemode;
import me.psikuvit.cashClash.gamemode.impl.ProtectThePresidentGamemode;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;

/**
 * Manages gamemode selection and tracking for game sessions. Concrete {@link Gamemode}
 * construction is a registry ({@link GamemodeType} -> factory function) rather than a switch, so
 * adding a gamemode is one registration line here instead of a switch case that's easy to forget.
 */
public class GamemodeManager implements Shutdownable {

    private final Map<UUID, Gamemode> sessionGamemodes = new HashMap<>();
    private final Map<UUID, GamemodeType> nextGamemode = new HashMap<>();
    private final Map<GamemodeType, Function<GameSession, Gamemode>> registry = new EnumMap<>(GamemodeType.class);
    private final Random random = new Random();

    public GamemodeManager() {
        registry.put(GamemodeType.PROTECT_THE_PRESIDENT, ProtectThePresidentGamemode::new);
        registry.put(GamemodeType.CAPTURE_THE_FLAG, CaptureTheFlagGamemode::new);
        registry.put(GamemodeType.KILL_CONFIRM, KillConfirmGamemode::new);
        registry.put(GamemodeType.PAYLOAD, PayloadGamemode::new);
        registry.put(GamemodeType.DUEL, DuelGamemode::new);
    }

    /**
     * Set the next gamemode for a session
     */
    public void setNextGamemode(UUID sessionId, GamemodeType type) {
        nextGamemode.put(sessionId, type);
    }

    /**
     * Create and select the session's gamemode: a duel's own, Payload on a payload map, whatever was asked for
     * otherwise, or a random one. A gamemode with maps of its own is never picked for another map.
     */
    public Gamemode selectGamemode(GameSession session) {
        TemplateWorld template = session.getArenaTemplate();
        boolean payloadMap = template != null && template.isPayloadMap();
        GamemodeType requested = nextGamemode.remove(session.getSessionId());

        Gamemode gamemode;
        if (session.isDuel()) {
            gamemode = createGamemode(session, GamemodeType.DUEL);
        } else if (payloadMap) {
            gamemode = createGamemode(session, GamemodeType.PAYLOAD);
        } else if (requested != null && !requested.needsOwnMap()) {
            gamemode = createGamemode(session, requested);
        } else {
            gamemode = createRandomGamemode(session);
        }
        sessionGamemodes.put(session.getSessionId(), gamemode);
        return gamemode;
    }

    /**
     * Create a specific gamemode
     */
    private Gamemode createGamemode(GameSession session, GamemodeType type) {
        Messages.debug(DebugCategory.GAMEMODE,"Selected " + type.getDisplayName() + " for session " + session.getSessionId());

        Function<GameSession, Gamemode> factory = registry.get(type);
        if (factory == null) {
            throw new IllegalStateException("No Gamemode registered for " + type);
        }
        return factory.apply(session);
    }

    /**
     * Get the gamemode for a session
     */
    public Gamemode getGamemode(UUID sessionId) {
        return sessionGamemodes.get(sessionId);
    }

    /**
     * Get the gamemode for a session by GameSession object
     */
    public Gamemode getGamemode(GameSession session) {
        return getGamemode(session.getSessionId());
    }

    /**
     * Create a random gamemode
     */
    private Gamemode createRandomGamemode(GameSession session) {
        List<GamemodeType> types = Arrays.stream(GamemodeType.values())
               .filter(type -> !type.needsOwnMap() && type != GamemodeType.DUEL).toList();
        GamemodeType selected = types.get(random.nextInt(types.size()));

        return createGamemode(session, selected);
    }

    /**
     * Remove gamemode when game ends
     */
    public void removeGamemode(UUID sessionId) {
        Gamemode gamemode = sessionGamemodes.remove(sessionId);
        if (gamemode != null) {
            gamemode.cleanup();
        }
    }

    /**
     * Shutdown the manager
     */
    public void shutdown() {
        for (Gamemode gamemode : sessionGamemodes.values()) {
            gamemode.cleanup();
        }
        sessionGamemodes.clear();
    }
}

