package me.psikuvit.cashClash.gamemode.impl;

import me.psikuvit.cashClash.CashClashPlugin;
import me.psikuvit.cashClash.arena.TemplateWorld;
import me.psikuvit.cashClash.game.GameSession;
import me.psikuvit.cashClash.game.Team;
import me.psikuvit.cashClash.gamemode.FinalStandManager;
import me.psikuvit.cashClash.gamemode.Gamemode;
import me.psikuvit.cashClash.gamemode.GamemodeType;
import me.psikuvit.cashClash.gamemode.SuddenDeathManager;
import me.psikuvit.cashClash.util.LocationUtils;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.enums.DuelMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A duel (see {@link DuelMode}): one fight with one life each, over once a team has nobody left.
 */
public class DuelGamemode extends Gamemode {

    private static final int TEAM_SPAWNS = 3;

    private final DuelMode mode;
    private final SuddenDeathManager suddenDeathManager;
    // Everyone who started the duel and their team, those who left since included
    private final Map<UUID, Integer> fighters = new LinkedHashMap<>();

    public DuelGamemode(GameSession session) {
        super(session, GamemodeType.DUEL);
        this.mode = session.getDuelMode();
        this.suddenDeathManager = new SuddenDeathManager(session, this);
        for (Team team : List.of(session.getTeamRed(), session.getTeamBlue())) {
            team.getPlayers().forEach(uuid -> fighters.put(uuid, team.getTeamNumber()));
        }
    }

    public DuelMode getMode() {
        return mode;
    }

    public Map<UUID, Integer> getFighters() {
        return fighters;
    }

    @Override
    public void onCombatPhaseStart() {
        putPlayersOnLastLife();
    }

    @Override
    public void onPlayerDeath(Player victim, Player killer) {
        SchedulerUtils.runTask(this::settle);
    }

    @Override
    public void onPlayerRemove(Player player) {
        SchedulerUtils.runTask(this::settle);
    }

    /**
     * Ends the duel once a team has nobody left. Runs a tick after a death or a leave, so two
     * players killing each other on the same tick is a draw.
     */
    private void settle() {
        boolean redLeft = hasFightersLeft(session.getTeamRed());
        boolean blueLeft = hasFightersLeft(session.getTeamBlue());
        if (redLeft && blueLeft) return;
        session.decideDuel(redLeft ? 1 : blueLeft ? 2 : 0);
    }

    private boolean hasFightersLeft(Team team) {
        return team.getPlayers().stream().map(session::getCashClashPlayer)
                .anyMatch(ccp -> ccp != null && ccp.getLives() > 0);
    }

    @Override
    public int getCombatPhaseDuration(int round) {
        return CashClashPlugin.getInstance().getConfigManager().getDuelMaxFightSeconds();
    }

    /**
     * A duel nobody has won by the time limit is a draw.
     */
    @Override
    public boolean onRoundTimerExpired() {
        session.decideDuel(0);
        return true;
    }

    @Override
    public boolean playsOwnCombatStart() {
        return true;
    }

    /**
     * Each teammate their own one of their team's spawns, the same one all duel long.
     */
    @Override
    public Location getSpawnOverride(UUID playerId) {
        Team team = session.getPlayerTeam(playerId);
        TemplateWorld template = session.getArenaTemplate();
        if (team == null || template == null) return null;

        int index = team.getPlayers().stream().sorted().toList().indexOf(playerId) % TEAM_SPAWNS;
        Location spawn = team == session.getTeamRed() ? template.getTeamRedSpawn(index) : template.getTeamBlueSpawn(index);
        return spawn != null ? LocationUtils.copyToWorld(spawn, session.getGameWorld()) : null;
    }

    @Override
    public boolean paysHeartBonuses() {
        return false;
    }

    @Override
    public void onGameStart() {
    }

    @Override
    public void onRoundEnd() {
    }

    @Override
    public void onPlayerSpawn(Player player) {
    }

    /**
     * Never true: {@link #settle} ends the duel itself, the moment it's decided.
     */
    @Override
    public boolean checkGameWinner() {
        return false;
    }

    @Override
    public int getWinningTeam() {
        return 0;
    }

    @Override
    public int getLeadingTeam() {
        return 0;
    }

    @Override
    public void cleanup() {
        suddenDeathManager.cleanup();
    }

    @Override
    public String getRoundStartMessage() {
        return "";
    }

    @Override
    public String getBuyPhaseMessage() {
        return "";
    }

    @Override
    public String getObjectiveShort() {
        return CashClashPlugin.getInstance().getMessagesConfig().getRaw("duels.objective");
    }

    @Override
    public void onFinalStandActivated() {
    }

    @Override
    public void prepareSuddenDeathRound() {
    }

    @Override
    public String getSuddenDeathTiedRestartMessageKey() {
        return null;
    }

    @Override
    public SuddenDeathManager getSuddenDeathManager() {
        return suddenDeathManager;
    }

    /**
     * None - a duel that runs out of time is a draw.
     */
    @Override
    public FinalStandManager getFinalStandManager() {
        return null;
    }
}
