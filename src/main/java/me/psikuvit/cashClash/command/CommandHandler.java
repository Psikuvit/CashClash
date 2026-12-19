package me.psikuvit.cashClash.command;

import me.psikuvit.cashClash.command.subcommands.ArenaCommand;
import me.psikuvit.cashClash.command.subcommands.ArenasCommand;
import me.psikuvit.cashClash.command.subcommands.BlockDisplayCommand;
import me.psikuvit.cashClash.command.subcommands.CTFCommand;
import me.psikuvit.cashClash.command.subcommands.ChatCommand;
import me.psikuvit.cashClash.command.subcommands.ClearBannersCommand;
import me.psikuvit.cashClash.command.subcommands.CoinsCommand;
import me.psikuvit.cashClash.command.subcommands.CustomItemCommand;
import me.psikuvit.cashClash.command.subcommands.DebugCommand;
import me.psikuvit.cashClash.command.subcommands.ForceJoinCommand;
import me.psikuvit.cashClash.command.subcommands.ForceNextRoundCommand;
import me.psikuvit.cashClash.command.subcommands.ForceStartCommand;
import me.psikuvit.cashClash.command.subcommands.HubBreakCommand;
import me.psikuvit.cashClash.command.subcommands.JoinCommand;
import me.psikuvit.cashClash.command.subcommands.KCCommand;
import me.psikuvit.cashClash.command.subcommands.LaunchPressurePlateCommand;
import me.psikuvit.cashClash.command.subcommands.LayoutCommand;
import me.psikuvit.cashClash.command.subcommands.LeaderboardCommand;
import me.psikuvit.cashClash.command.subcommands.LeaveCommand;
import me.psikuvit.cashClash.command.subcommands.ModifyCommand;
import me.psikuvit.cashClash.command.subcommands.MythicsCommand;
import me.psikuvit.cashClash.command.subcommands.PTPCommand;
import me.psikuvit.cashClash.command.subcommands.PayloadCommand;
import me.psikuvit.cashClash.command.subcommands.PickMapCommand;
import me.psikuvit.cashClash.command.subcommands.PlayersNotInQueueCommand;
import me.psikuvit.cashClash.command.subcommands.RemoveCommand;
import me.psikuvit.cashClash.command.subcommands.ResetCommand;
import me.psikuvit.cashClash.command.subcommands.SwapCommand;
import me.psikuvit.cashClash.command.subcommands.PickMythicCommand;
import me.psikuvit.cashClash.command.subcommands.PracticeCommand;
import me.psikuvit.cashClash.command.subcommands.RankCommand;
import me.psikuvit.cashClash.command.subcommands.ReloadCommand;
import me.psikuvit.cashClash.command.subcommands.ResetStatsCommand;
import me.psikuvit.cashClash.command.subcommands.PauseCommand;
import me.psikuvit.cashClash.command.subcommands.SelectKitCommand;
import me.psikuvit.cashClash.command.subcommands.SetLobbyCommand;
import me.psikuvit.cashClash.command.subcommands.SetWaitingLobbyCommand;
import me.psikuvit.cashClash.command.subcommands.ShopCommand;
import me.psikuvit.cashClash.command.subcommands.SpawnLineCommand;
import me.psikuvit.cashClash.command.subcommands.SpawnNPCCommand;
import me.psikuvit.cashClash.command.subcommands.StatsCommand;
import me.psikuvit.cashClash.command.subcommands.StopCommand;
import me.psikuvit.cashClash.command.subcommands.TemplateCommand;
import me.psikuvit.cashClash.rank.RankManager;
import me.psikuvit.cashClash.util.Messages;
import me.psikuvit.cashClash.util.enums.DebugCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;


public class CommandHandler extends Command {

    private final Map<String, AbstractArgCommand> subcommands;

    public CommandHandler() {
        super("cashclash");
        this.subcommands = new LinkedHashMap<>();
        setAliases(List.of("cc"));

        registerDefaults();
    }

    private void registerDefaults() {
        // Core user commands
        registerSubcommand(new JoinCommand());
        registerSubcommand(new LeaveCommand());
        registerSubcommand(new ShopCommand());
        registerSubcommand(new StatsCommand());
        registerSubcommand(new LayoutCommand());
        registerSubcommand(new LeaderboardCommand());

        //chat commands
        registerSubcommand(new ChatCommand());

        // Cash Quake event commands
        //registerSubcommand(new LotteryCommand());
        //registerSubcommand(new PayTaxCommand());

        // Admin / control commands
        registerSubcommand(new StopCommand());
        registerSubcommand(new ForceStartCommand());
        registerSubcommand(new ForceNextRoundCommand());
        registerSubcommand(new PauseCommand(true));
        registerSubcommand(new PauseCommand(false));
        //registerSubcommand(new SuddenDeathCommand());
        registerSubcommand(new CTFCommand());
        registerSubcommand(new PTPCommand());
        registerSubcommand(new KCCommand());
        registerSubcommand(new PayloadCommand());
        registerSubcommand(new ModifyCommand());
        registerSubcommand(new PickMapCommand());
        registerSubcommand(new PickMythicCommand());
        registerSubcommand(new SelectKitCommand());
        registerSubcommand(new SetLobbyCommand());
        registerSubcommand(new HubBreakCommand());
        registerSubcommand(new LaunchPressurePlateCommand());
        registerSubcommand(new ForceJoinCommand());
        registerSubcommand(new SpawnLineCommand());
        registerSubcommand(new SetWaitingLobbyCommand());
        registerSubcommand(new PracticeCommand());
        registerSubcommand(new ClearBannersCommand());
        registerSubcommand(new ReloadCommand());
        registerSubcommand(new DebugCommand());
        registerSubcommand(new SpawnNPCCommand());

        // Arena/template admin commands
        registerSubcommand(new ArenasCommand());
        registerSubcommand(new TemplateCommand());
        registerSubcommand(new ArenaCommand());
        registerSubcommand(new StatsCommand());
        registerSubcommand(new CoinsCommand());
        registerSubcommand(new PlayersNotInQueueCommand());
        registerSubcommand(new RemoveCommand());
        registerSubcommand(new SwapCommand());
        registerSubcommand(new ResetCommand());
        registerSubcommand(new MythicsCommand());
        registerSubcommand(new CustomItemCommand());
        registerSubcommand(new BlockDisplayCommand());

        // Owner commands
        registerSubcommand(new RankCommand());
        registerSubcommand(new ResetStatsCommand());
    }

    public void registerSubcommand(AbstractArgCommand cmd) {
        subcommands.put(cmd.getName().toLowerCase(Locale.ROOT), cmd);
        for (String a : cmd.getAliases()) subcommands.put(a.toLowerCase(Locale.ROOT), cmd);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String s, @NotNull String @NonNull [] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        String token = args[0].toLowerCase(Locale.ROOT);
        AbstractArgCommand sub = subcommands.get(token);
        if (sub == null) {
            sendHelp(sender);
            return true;
        }

        if (!canUse(sender, sub)) {
            Messages.debug(DebugCategory.COMMAND, sender.getName() + " was refused /cc " + String.join(" ", args));
            Messages.send(sender, "command.no-permission");
            return true;
        }

        // slice args
        String[] subArgs = args.length == 1 ? new String[0] : Arrays.copyOfRange(args, 1, args.length);
        Messages.debug(DebugCategory.COMMAND, sender.getName() + " ran /cc " + String.join(" ", args));
        return sub.onCommand(sender, subArgs);
    }

    @Override
    public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String @NonNull [] args) {
        if (args.length == 0) return Collections.emptyList();
        String token = args[0].toLowerCase(Locale.ROOT);

        if (args.length == 1) {
            List<String> out = new ArrayList<>();
            for (AbstractArgCommand c : new LinkedHashSet<>(subcommands.values())) {
                if (!canUse(sender, c)) continue;
                if (c.getName().toLowerCase(Locale.ROOT).startsWith(token)) out.add(c.getName());
            }
            return out;
        }

        AbstractArgCommand sub = subcommands.get(token);
        if (sub == null) return Collections.emptyList();

        String[] subArgs = Arrays.copyOfRange(args, 1, args.length);
        return sub.onTabComplete(sender, subArgs);
    }

    /**
     * Whether a sender may run a subcommand. The console can run all of them - including the
     * owner-only ones, whose permission ops don't get by default.
     */
    private static boolean canUse(CommandSender sender, AbstractArgCommand sub) {
        String perm = sub.getPermission();
        boolean permitted = perm == null || perm.isBlank() || sender instanceof ConsoleCommandSender || sender.hasPermission(perm);
        return permitted && sub.isAllowed(sender);
    }

    private void sendHelp(CommandSender sender) {
        Messages.send(sender, "command.help-title");
        Messages.send(sender, "command.help-arenas");
        Messages.send(sender, "command.help-join");
        Messages.send(sender, "command.help-leave");
        Messages.send(sender, "command.help-stats");
        Messages.send(sender, "command.help-transfer");
        Messages.send(sender, "command.help-layout");
        Messages.send(sender, "command.help-leaderboard");
        if (sender.hasPermission("cashclash.admin")) {
            Messages.send(sender, "command.help-admin-section");
            Messages.send(sender, "command.help-arena");
            Messages.send(sender, "command.help-template");
            Messages.send(sender, "command.help-blockdisplay");
            Messages.send(sender, "command.help-stop");
            Messages.send(sender, "command.help-forcestart");
            Messages.send(sender, "command.help-pickmap");
            Messages.send(sender, "command.help-pickmythic");
            Messages.send(sender, "command.help-forcenextround");
            Messages.send(sender, "command.help-pause");
            //sender.sendMessage(Messages.parse("<gray>/cc suddendeath</gray> <dark_gray>-</dark_gray> <yellow>Force sudden death for testing</yellow>"));
            Messages.send(sender, "command.help-selectkit");
            Messages.send(sender, "command.help-setlobby");
            Messages.send(sender, "command.help-clearbanners");
            Messages.send(sender, "command.help-reload");
            Messages.send(sender, "command.help-debug");
            Messages.send(sender, "command.help-shop");
        }
        if (sender.hasPermission(RankManager.OWNER_PERMISSION)) {
            Messages.send(sender, "command.help-owner-section");
            Messages.send(sender, "command.help-rank");
        }
        AbstractArgCommand resetStats = subcommands.get("xyzresetstats");
        if (resetStats != null && resetStats.isAllowed(sender)) {
            Messages.send(sender, "command.help-xyzresetstats");
        }
    }
}
