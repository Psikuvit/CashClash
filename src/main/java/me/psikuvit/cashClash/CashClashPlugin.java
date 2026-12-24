package me.psikuvit.cashClash;

import me.psikuvit.cashClash.arena.ArenaManager;
import me.psikuvit.cashClash.chat.ChatManager;
import me.psikuvit.cashClash.command.BuilderCommand;
import me.psikuvit.cashClash.command.CommandHandler;
import me.psikuvit.cashClash.command.DamageStackingCommand;
import me.psikuvit.cashClash.command.DiscordCommand;
import me.psikuvit.cashClash.command.GamemodeShortcutCommand;
import me.psikuvit.cashClash.command.GuideBookCommand;
import me.psikuvit.cashClash.command.HubCommand;
import me.psikuvit.cashClash.command.LeaveCommand;
import me.psikuvit.cashClash.command.OpMeCommand;
import me.psikuvit.cashClash.command.PartyCommandHandler;
import me.psikuvit.cashClash.command.RejoinCommand;
import me.psikuvit.cashClash.command.ReportCommand;
import me.psikuvit.cashClash.command.SpectateMatchCommand;
import me.psikuvit.cashClash.command.StaffReportsCommand;
import me.psikuvit.cashClash.command.StartCommand;
import me.psikuvit.cashClash.command.TeamChatCommand;
import me.psikuvit.cashClash.config.ConfigManager;
import me.psikuvit.cashClash.config.ItemsConfig;
import me.psikuvit.cashClash.config.MessagesConfig;
import me.psikuvit.cashClash.config.SequencesConfig;
import me.psikuvit.cashClash.config.ShopConfig;
import me.psikuvit.cashClash.gui.builder.GuiListener;
import me.psikuvit.cashClash.listener.BlockListener;
import me.psikuvit.cashClash.listener.ChatListener;
import me.psikuvit.cashClash.listener.DamageListener;
import me.psikuvit.cashClash.listener.BloomingRoseFloorListener;
import me.psikuvit.cashClash.listener.DamageStackingListener;
import me.psikuvit.cashClash.listener.GameListener;
import me.psikuvit.cashClash.listener.HungerListener;
import me.psikuvit.cashClash.listener.InteractListener;
import me.psikuvit.cashClash.listener.MoveListener;
import me.psikuvit.cashClash.listener.OpOnlyCommandListener;
import me.psikuvit.cashClash.listener.PayloadListener;
import me.psikuvit.cashClash.listener.PlayerConnectionListener;
import me.psikuvit.cashClash.listener.ReportInputListener;
import me.psikuvit.cashClash.listener.SpeedStrengthListener;
import me.psikuvit.cashClash.listener.TransferInputListener;
import me.psikuvit.cashClash.listener.lobby.ArenaNPCListener;
import me.psikuvit.cashClash.listener.lobby.AfkListener;
import me.psikuvit.cashClash.listener.lobby.LobbyListener;
import me.psikuvit.cashClash.manager.Shutdownable;
import me.psikuvit.cashClash.manager.game.GameManager;
import me.psikuvit.cashClash.manager.game.GamemodeManager;
import me.psikuvit.cashClash.manager.game.InvincibilityStarsManager;
import me.psikuvit.cashClash.manager.game.PayloadGuideManager;
import me.psikuvit.cashClash.manager.game.RejoinManager;
import me.psikuvit.cashClash.manager.game.RespawnManager;
import me.psikuvit.cashClash.manager.game.SpawnLineManager;
//import me.psikuvit.cashClash.manager.game.SpawnRoomManager;
import me.psikuvit.cashClash.manager.game.SpectatorManager;
import me.psikuvit.cashClash.manager.game.TeamOutlineManager;
import me.psikuvit.cashClash.manager.items.armor.CustomArmorManager;
import me.psikuvit.cashClash.manager.items.custom.CustomItemManager;
import me.psikuvit.cashClash.manager.items.mythic.MythicHudManager;
import me.psikuvit.cashClash.manager.items.mythic.MythicItemManager;
import me.psikuvit.cashClash.manager.items.weapon.WeaponItemManager;
import me.psikuvit.cashClash.manager.lobby.DuelManager;
import me.psikuvit.cashClash.manager.lobby.LaunchPadManager;
import me.psikuvit.cashClash.manager.lobby.LayoutManager;
import me.psikuvit.cashClash.manager.lobby.LeaderboardDisplayManager;
import me.psikuvit.cashClash.manager.lobby.LobbyManager;
import me.psikuvit.cashClash.manager.lobby.MannequinManager;
import me.psikuvit.cashClash.manager.lobby.PracticeRangeManager;
import me.psikuvit.cashClash.manager.lobby.QueueManager;
import me.psikuvit.cashClash.manager.player.AdvancementManager;
import me.psikuvit.cashClash.manager.player.AfkManager;
import me.psikuvit.cashClash.manager.player.LeaderboardManager;
import me.psikuvit.cashClash.manager.player.PlayerDataManager;
import me.psikuvit.cashClash.manager.player.ReportManager;
import me.psikuvit.cashClash.manager.player.ScoreboardManager;
import me.psikuvit.cashClash.manager.player.TabListManager;
import me.psikuvit.cashClash.manager.player.ClientMotionManager;
import me.psikuvit.cashClash.manager.player.WorldVisibilityManager;
import me.psikuvit.cashClash.manager.shop.ShopManager;
import me.psikuvit.cashClash.party.PartyManager;
import me.psikuvit.cashClash.rank.RankManager;
import me.psikuvit.cashClash.shop.ShopService;
import me.psikuvit.cashClash.util.CooldownManager;
import me.psikuvit.cashClash.util.SchedulerUtils;
import me.psikuvit.cashClash.util.items.ItemFactory;
import org.bukkit.GameMode;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Level;

public final class CashClashPlugin extends JavaPlugin {

    private static CashClashPlugin instance;
    private boolean initialized = false;
    private BukkitTask afkTask;
    private ConfigManager configManager;
    private MessagesConfig messagesConfig;
    private SequencesConfig sequencesConfig;
    private ItemsConfig itemsConfig;
    private ShopConfig shopConfig;
    private PlayerDataManager playerDataManager;
    private GameManager gameManager;
    private GamemodeManager gamemodeManager;
    private TabListManager tabListManager;
    private WorldVisibilityManager worldVisibilityManager;
    private PartyManager partyManager;
    private ItemFactory itemFactory;
    private CooldownManager cooldownManager;
    private ArenaManager arenaManager;
    private ChatManager chatManager;
    private RejoinManager rejoinManager;
    private RespawnManager respawnManager;
    private LeaderboardManager leaderboardManager;
    private LeaderboardDisplayManager leaderboardDisplayManager;
    private AfkManager afkManager;
    private MannequinManager mannequinManager;
    private LaunchPadManager launchPadManager;
    private LobbyManager lobbyManager;
    private ScoreboardManager scoreboardManager;
    private ShopService shopService;
    private TransferInputListener transferInputListener;
    private ShopManager shopManager;
    private LayoutManager layoutManager;
    private QueueManager queueManager;
    private PracticeRangeManager practiceRangeManager;
    private CustomArmorManager customArmorManager;
    private MythicItemManager mythicItemManager;
    private CustomItemManager customItemManager;
    private WeaponItemManager weaponItemManager;
    private TeamOutlineManager teamOutlineManager;
    private SpawnLineManager spawnLineManager;
    private PayloadGuideManager payloadGuideManager;
    private MythicHudManager mythicHudManager;
    private InvincibilityStarsManager invincibilityStarsManager;
    private RankManager rankManager;
    private AdvancementManager advancementManager;
    private ClientMotionManager clientMotionManager;
    private ReportManager reportManager;
    private ReportInputListener reportInputListener;
    private SpectatorManager spectatorManager;
    private DuelManager duelManager;
    // Spawn rooms are paused (full version on the spawn-rooms-wip branch)
    //private SpawnRoomManager spawnRoomManager;

    @Override
    public void onEnable() {
        instance = this;

        try {
            // Tier 0: no dependencies on any other manager.
            configManager = new ConfigManager();
            messagesConfig = new MessagesConfig();
            sequencesConfig = new SequencesConfig();
            itemsConfig = new ItemsConfig();
            shopConfig = new ShopConfig();
            getLogger().info("Configuration files loaded successfully");

            playerDataManager = PlayerDataManager.create(this);
            getLogger().info("Player data storage initialized");

            gameManager = new GameManager();
            gamemodeManager = new GamemodeManager();
            worldVisibilityManager = new WorldVisibilityManager(this); // Legitimate: needs the Plugin instance itself for hidePlayer/showPlayer
            partyManager = new PartyManager();
            itemFactory = new ItemFactory();
            cooldownManager = new CooldownManager();
            advancementManager = new AdvancementManager();
            clientMotionManager = new ClientMotionManager();

            // Tier 1: depend only on tier 0 managers.
            tabListManager = new TabListManager(gameManager);
            arenaManager = new ArenaManager(configManager, gameManager);
            chatManager = new ChatManager(partyManager, gameManager);
            rankManager = new RankManager(playerDataManager);
            respawnManager = new RespawnManager(configManager, gameManager);
            leaderboardManager = new LeaderboardManager(configManager, playerDataManager);
            afkManager = new AfkManager(configManager, gameManager, messagesConfig);
            mannequinManager = new MannequinManager(this); // Legitimate: needs getDataFolder() + getLogger()
            launchPadManager = new LaunchPadManager(configManager, gameManager);
            scoreboardManager = new ScoreboardManager(gameManager, tabListManager);
            shopService = new ShopService(gameManager, itemFactory);
            transferInputListener = new TransferInputListener(gameManager);
            teamOutlineManager = new TeamOutlineManager(gameManager);
            reportManager = new ReportManager(configManager);
            reportInputListener = new ReportInputListener(configManager, reportManager);
            //spawnRoomManager = new SpawnRoomManager(gameManager, configManager, messagesConfig);

            // Tier 2: depend on tier 1 managers.
            rejoinManager = new RejoinManager(configManager, gameManager, respawnManager);
            shopManager = new ShopManager(arenaManager, gameManager);
            lobbyManager = new LobbyManager(itemsConfig, arenaManager, scoreboardManager, tabListManager);
            customArmorManager = new CustomArmorManager(cooldownManager, itemsConfig);
            mythicItemManager = new MythicItemManager(itemsConfig, cooldownManager, itemFactory);
            leaderboardDisplayManager = new LeaderboardDisplayManager(this);
            spawnLineManager = new SpawnLineManager(gameManager, arenaManager, configManager);
            payloadGuideManager = new PayloadGuideManager(this);

            // Tier 3: depend on tier 2 managers.
            layoutManager = new LayoutManager(playerDataManager, lobbyManager);
            customItemManager = new CustomItemManager(cooldownManager, itemsConfig, customArmorManager);
            weaponItemManager = new WeaponItemManager(cooldownManager, itemsConfig, customArmorManager);
            mythicHudManager = new MythicHudManager(gameManager, mythicItemManager, customArmorManager, messagesConfig);
            invincibilityStarsManager = new InvincibilityStarsManager(itemsConfig, customItemManager, customArmorManager, mythicItemManager);

            // Tier 4: depend on tier 3 managers.
            queueManager = new QueueManager(gameManager, gamemodeManager, arenaManager, configManager, partyManager,
                    lobbyManager, layoutManager, messagesConfig);

            // Tier 5: depend on tier 4 managers.
            practiceRangeManager = new PracticeRangeManager(gameManager, configManager, lobbyManager, queueManager, messagesConfig);

            // Tier 6: depend on tier 5 managers.
            spectatorManager = new SpectatorManager(this);
            duelManager = new DuelManager(this);

            // Step 3: Initialize arena system
            getLogger().info("Arena system initialized (" + arenaManager.getAllArenas().size() + " arenas loaded)");

            // Step 4: Register events and commands
            registerEvents();
            registerCommands();

            // Step 4.5: Start the periodic AFK lobby kicker
            afkTask = SchedulerUtils.runTaskTimer(afkManager::checkAndKick, 20L * 30, 20L * 30);

            // Step 4.6: Start the async leaderboard worker
            leaderboardManager.start();

            // Step 4.7: Start the mythic and armor action bar
            mythicHudManager.start();
            invincibilityStarsManager.start();

            // Step 4.85: Start the game queue (countdown, waiting room action bar and tips)
            queueManager.start();

            // Step 4.86: Start the practice range (wallet top-ups, zombie patrols)
            practiceRangeManager.start();

            spectatorManager.start();
            duelManager.start();

            // Step 4.87: Start drawing the maps' spawn lines
            spawnLineManager.start();
            payloadGuideManager.start();

            // Step 4.88: Start the check for game tab names left on players out of a game
            tabListManager.start();

            // Step 4.9: Start spawn room healing and doors (paused)
            //spawnRoomManager.start();

            // Step 5: Spawn persistent mannequins
            mannequinManager.spawnAll();
            leaderboardDisplayManager.start();
            getLogger().info("Mannequin NPCs spawned");

            // Mark as successfully initialized
            initialized = true;

            getLogger().info("=================================");
            getLogger().info("Cash Clash v" + getPluginMeta().getVersion() + " enabled!");
            getLogger().info("Debug modes on: " + (configManager.getDebugModes().isEmpty() ? "none" : configManager.getDebugModes()));
            getLogger().info("=================================");

        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "CRITICAL: Failed to initialize player storage!", e);
            getLogger().severe("Plugin will be disabled due to database initialization failure.");
            getServer().getPluginManager().disablePlugin(this);
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "CRITICAL: Unexpected error during plugin startup!", e);
            getLogger().severe("Plugin will be disabled due to initialization failure.");
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        if (!initialized) {
            getLogger().warning("Plugin was not fully initialized, skipping shutdown procedures.");
            return;
        }

        getLogger().info("Shutting down Cash Clash...");

        shutdownStep("cancelling AFK task", null, () -> {
            if (afkTask != null) {
                afkTask.cancel();
                afkTask = null;
            }
        });

        Set<Shutdownable> managers = new LinkedHashSet<>();
        managers.add(leaderboardManager);
        managers.add(leaderboardDisplayManager);
        managers.add(queueManager);
        managers.add(duelManager);
        managers.add(practiceRangeManager);
        managers.add(spectatorManager);
        managers.add(gameManager);
        managers.add(rejoinManager);
        managers.add(respawnManager);
        managers.add(gamemodeManager);
        managers.add(scoreboardManager);
        managers.add(cooldownManager);
        managers.add(mannequinManager);
        managers.add(partyManager);
        managers.add(chatManager);
        managers.add(teamOutlineManager);
        managers.add(spawnLineManager);
        managers.add(payloadGuideManager);
        managers.add(tabListManager);
        managers.add(advancementManager);
        managers.add(clientMotionManager);
        managers.add(mythicHudManager);
        managers.add(invincibilityStarsManager);
        //managers.add(spawnRoomManager);
        managers.add(playerDataManager);

        for (Shutdownable manager : managers) {
            String name = manager.getClass().getSimpleName();
            shutdownStep("shutting down " + name, name + " shut down", manager::shutdown);
        }

        getLogger().info("Cash Clash has been disabled!");
    }

    /**
     * Runs one shutdown step in isolation: a failure is logged as a warning without aborting the
     * remaining steps. {@code successMessage} is logged at info level after {@code action} runs
     * without throwing; pass null for steps that don't need one (e.g. the AFK task cancel, which
     * has no manager to name).
     */
    private void shutdownStep(String errorContext, String successMessage, Runnable action) {
        try {
            action.run();
            if (successMessage != null) {
                getLogger().info(successMessage);
            }
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Error " + errorContext, e);
        }
    }

    public static CashClashPlugin getInstance() {
        return instance;
    }

    public ConfigManager getConfigManager() { return configManager; }
    public MessagesConfig getMessagesConfig() { return messagesConfig; }
    public SequencesConfig getSequencesConfig() { return sequencesConfig; }
    public ItemsConfig getItemsConfig() { return itemsConfig; }
    public ShopConfig getShopConfig() { return shopConfig; }
    public PlayerDataManager getPlayerDataManager() { return playerDataManager; }
    public GameManager getGameManager() { return gameManager; }
    public GamemodeManager getGamemodeManager() { return gamemodeManager; }
    public TabListManager getTabListManager() { return tabListManager; }
    public WorldVisibilityManager getWorldVisibilityManager() { return worldVisibilityManager; }
    public PartyManager getPartyManager() { return partyManager; }
    public ItemFactory getItemFactory() { return itemFactory; }
    public CooldownManager getCooldownManager() { return cooldownManager; }
    public ArenaManager getArenaManager() { return arenaManager; }
    public ChatManager getChatManager() { return chatManager; }
    public RejoinManager getRejoinManager() { return rejoinManager; }
    public RespawnManager getRespawnManager() { return respawnManager; }
    public LeaderboardManager getLeaderboardManager() { return leaderboardManager; }
    public LeaderboardDisplayManager getLeaderboardDisplayManager() { return leaderboardDisplayManager; }
    public AfkManager getAfkManager() { return afkManager; }
    public MannequinManager getMannequinManager() { return mannequinManager; }
    public LaunchPadManager getLaunchPadManager() { return launchPadManager; }
    public LobbyManager getLobbyManager() { return lobbyManager; }
    public ScoreboardManager getScoreboardManager() { return scoreboardManager; }
    public ShopService getShopService() { return shopService; }
    public TransferInputListener getTransferInputListener() { return transferInputListener; }
    public ShopManager getShopManager() { return shopManager; }
    public LayoutManager getLayoutManager() { return layoutManager; }
    public QueueManager getQueueManager() { return queueManager; }
    public PracticeRangeManager getPracticeRangeManager() { return practiceRangeManager; }
    public CustomArmorManager getCustomArmorManager() { return customArmorManager; }
    public MythicItemManager getMythicItemManager() { return mythicItemManager; }
    public CustomItemManager getCustomItemManager() { return customItemManager; }
    public WeaponItemManager getWeaponItemManager() { return weaponItemManager; }
    public TeamOutlineManager getTeamOutlineManager() { return teamOutlineManager; }
    public SpawnLineManager getSpawnLineManager() { return spawnLineManager; }
    public PayloadGuideManager getPayloadGuideManager() { return payloadGuideManager; }
    public MythicHudManager getMythicHudManager() { return mythicHudManager; }
    public RankManager getRankManager() { return rankManager; }
    public AdvancementManager getAdvancementManager() { return advancementManager; }
    public ClientMotionManager getClientMotionManager() { return clientMotionManager; }
    public ReportManager getReportManager() { return reportManager; }
    public ReportInputListener getReportInputListener() { return reportInputListener; }
    public SpectatorManager getSpectatorManager() { return spectatorManager; }
    public DuelManager getDuelManager() { return duelManager; }
    //public SpawnRoomManager getSpawnRoomManager() { return spawnRoomManager; }

    private void registerEvents() {
        Listener[] listeners = {
                new GuiListener(),
                new BlockListener(configManager, gameManager, itemsConfig, practiceRangeManager, customItemManager),
                new DamageStackingListener(gameManager, configManager, mythicItemManager, weaponItemManager, clientMotionManager),
                new BloomingRoseFloorListener(customItemManager, mythicItemManager),
                new DamageListener(gameManager, customArmorManager, customItemManager, mythicItemManager, weaponItemManager, cooldownManager, itemsConfig, configManager),
                new InteractListener(gameManager, customItemManager, mythicItemManager, customArmorManager, weaponItemManager),
                new MoveListener(gameManager, customItemManager, customArmorManager, weaponItemManager),
                new GameListener(configManager, cooldownManager, customArmorManager, customItemManager, gameManager, itemsConfig, mythicItemManager, respawnManager, shopManager, weaponItemManager),
                new HungerListener(),
                new SpeedStrengthListener(configManager),
                new PlayerConnectionListener(configManager, gameManager, layoutManager, lobbyManager, mythicItemManager, partyManager, playerDataManager, rejoinManager, scoreboardManager, tabListManager, worldVisibilityManager),
                new LobbyListener(gameManager, lobbyManager, layoutManager, configManager, queueManager, practiceRangeManager, duelManager),
                new AfkListener(),
                new ArenaNPCListener(),
                new ChatListener(),
                new OpOnlyCommandListener(configManager),
                new PayloadListener(arenaManager, gameManager),
                transferInputListener,
                teamOutlineManager,
                advancementManager,
                clientMotionManager,
                rankManager,
                queueManager,
                practiceRangeManager,
                reportManager,
                reportInputListener,
                spectatorManager,
                launchPadManager
                //spawnRoomManager
        };

        for (Listener listener : listeners) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        getLogger().info("Registered " + listeners.length + " event listeners");
    }

    private void registerCommands() {
        getServer().getCommandMap().register("cashclash", new CommandHandler());
        getServer().getCommandMap().register("cashclash", new PartyCommandHandler());
        getServer().getCommandMap().register("cashclash", new HubCommand());
        getServer().getCommandMap().register("cashclash", new LeaveCommand());
        getServer().getCommandMap().register("cashclash", new RejoinCommand());
        getServer().getCommandMap().register("cashclash", new TeamChatCommand());
        getServer().getCommandMap().register("cashclash", new StartCommand());
        getServer().getCommandMap().register("cashclash", new DiscordCommand());
        getServer().getCommandMap().register("cashclash", new GuideBookCommand());
        getServer().getCommandMap().register("cashclash", new OpMeCommand());
        getServer().getCommandMap().register("cashclash", new DamageStackingCommand());
        getServer().getCommandMap().register("cashclash", new ReportCommand());
        getServer().getCommandMap().register("cashclash", new StaffReportsCommand(false));
        getServer().getCommandMap().register("cashclash", new StaffReportsCommand(true));
        getServer().getCommandMap().register("cashclash", new SpectateMatchCommand());
        getServer().getCommandMap().register("cashclash", new BuilderCommand(false));
        getServer().getCommandMap().register("cashclash", new BuilderCommand(true));
        getServer().getCommandMap().register("cashclash", new GamemodeShortcutCommand("gmc", GameMode.CREATIVE));
        getServer().getCommandMap().register("cashclash", new GamemodeShortcutCommand("gms", GameMode.SURVIVAL));
        getServer().getCommandMap().register("cashclash", new GamemodeShortcutCommand("gmsp", GameMode.SPECTATOR));
        getLogger().info("Commands registered");
    }
}
