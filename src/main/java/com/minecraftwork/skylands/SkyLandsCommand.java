package com.minecraftwork.skylands;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * /skylands management command.
 *
 * <pre>
 *   status                     show state (switch / chance / every dream world)
 *   on / off                   master switch
 *   chance &lt;0-100&gt;             total chance of being sent away when sleeping
 *   warp [player] [world]      send into a dream world; no world name means random
 *   leave [player]             send back to the overworld
 *   reload                     reload config (already generated terrain does not change)
 * </pre>
 */
public final class SkyLandsCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = Collections.unmodifiableList(Arrays.asList(
            "status", "on", "off", "chance", "warp", "leave", "reload"));

    private final SkyLandsPlugin plugin;

    public SkyLandsCommand(SkyLandsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);

        if ("status".equals(sub)) {
            status(sender);
            return true;
        }

        if ("on".equals(sub) || "off".equals(sub)) {
            if (!admin(sender)) {
                return true;
            }
            boolean enable = "on".equals(sub);
            plugin.setDisabledInConfig(!enable);
            sender.sendMessage("\u00a7b[SkyLands] \u00a77总开关已"
                    + (enable ? "\u00a7a开启" : "\u00a7c关闭") + "\u00a77。");
            return true;
        }

        if ("chance".equals(sub)) {
            if (!admin(sender)) {
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage("\u00a7b[SkyLands] \u00a77当前总概率: \u00a7f" + plugin.chance() + "%"
                        + "\u00a77。用法:\u00a7f/skylands chance <0-100>");
                return true;
            }
            try {
                plugin.setChance(Double.parseDouble(args[1]));
                sender.sendMessage("\u00a7b[SkyLands] \u00a77总概率已设为 \u00a7f" + plugin.chance() + "%\u00a77。");
            } catch (NumberFormatException exception) {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77不是一个数字:" + args[1]);
            }
            return true;
        }

        if ("warp".equals(sub)) {
            if (!admin(sender)) {
                return true;
            }
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : self(sender);
            if (target == null) {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77找不到目标玩家。");
                return true;
            }
            SkyLandsPlugin.Destination want = null;
            if (args.length >= 3) {
                want = plugin.destination(args[2]);
                if (want == null) {
                    sender.sendMessage("\u00a7c[SkyLands] \u00a77没有这个世界:" + args[2]);
                    return true;
                }
            }
            SkyLandsPlugin.Destination picked = plugin.sendIn(target, want);
            if (picked == null) {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77梦境世界不可用,请检查 " + SkyLandsPlugin.GENERATOR_PLUGIN
                        + " 是否安装。");
            } else {
                sender.sendMessage("\u00a7b[SkyLands] \u00a77已把 \u00a7f" + target.getName()
                        + " \u00a77送进 \u00a7f" + picked.name + "\u00a77。");
            }
            return true;
        }

        if ("leave".equals(sub)) {
            if (!admin(sender) && args.length >= 2) {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77只有管理员能把别人送回去。");
                return true;
            }
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : self(sender);
            if (target == null) {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77控制台执行时必须指定玩家名。");
                return true;
            }
            if (plugin.sendBack(target)) {
                sender.sendMessage("\u00a7b[SkyLands] \u00a77已把 \u00a7f" + target.getName() + " \u00a77送回主世界。");
            } else {
                sender.sendMessage("\u00a7c[SkyLands] \u00a77找不到可用的主世界。");
            }
            return true;
        }

        if ("reload".equals(sub)) {
            if (!admin(sender)) {
                return true;
            }
            plugin.reloadConfig();
            plugin.reloadDestinations();
            sender.sendMessage("\u00a7b[SkyLands] \u00a77配置已重载。"
                    + "\u00a78(已生成的地形不会变;新增的世界会在下次使用时创建)");
            return true;
        }

        help(sender);
        return true;
    }

    private Player self(CommandSender sender) {
        return sender instanceof Player ? (Player) sender : null;
    }

    private void status(CommandSender sender) {
        sender.sendMessage("\u00a78\u00a7m--------\u00a7r \u00a7bSkyLands 状态 \u00a78\u00a7m--------");
        sender.sendMessage("\u00a77总开关: " + (plugin.disabledInConfig() ? "\u00a7c关闭" : "\u00a7a开启"));
        sender.sendMessage("\u00a77睡觉总概率: \u00a7f" + plugin.chance() + "%\u00a77(命中后等概率随机选世界)");
        sender.sendMessage("\u00a77生成器插件: \u00a7f" + SkyLandsPlugin.GENERATOR_PLUGIN
                + (plugin.generatorAvailable() ? " \u00a7a(已安装)" : " \u00a7c(未安装)"));
        if (plugin.destinations().isEmpty()) {
            sender.sendMessage("\u00a77梦境世界: \u00a7c配置里 worlds 段是空的");
        }
        for (SkyLandsPlugin.Destination destination : plugin.destinations()) {
            World world = plugin.worldOf(destination);
            StringBuilder line = new StringBuilder("  \u00a78\u00b7 \u00a7f").append(destination.name)
                    .append(" \u00a78(").append(destination.generatorId).append(") ");
            if (world == null) {
                line.append("\u00a7c未加载");
            } else {
                line.append("\u00a7a已加载 \u00a77")
                        .append(world.getSpawnLocation().getBlockX()).append(", ")
                        .append(world.getSpawnLocation().getBlockY()).append(", ")
                        .append(world.getSpawnLocation().getBlockZ())
                        .append(" \u00a78里面 ").append(world.getPlayers().size()).append(" 人");
            }
            sender.sendMessage(line.toString());
        }
    }

    private void help(CommandSender sender) {
        sender.sendMessage("\u00a78\u00a7m--------\u00a7r \u00a7bSkyLands \u00a78\u00a7m--------");
        sender.sendMessage("\u00a7f/skylands status \u00a77- 查看状态");
        if (sender.hasPermission("skylands.admin")) {
            sender.sendMessage("\u00a7f/skylands on \u00a77/ \u00a7foff \u00a77- 总开关");
            sender.sendMessage("\u00a7f/skylands chance <0-100> \u00a77- 睡觉被送走的总概率");
            sender.sendMessage("\u00a7f/skylands warp [玩家] [世界] \u00a77- 送进梦境(不给世界名就随机)");
            sender.sendMessage("\u00a7f/skylands leave [玩家] \u00a77- 送回主世界");
            sender.sendMessage("\u00a7f/skylands reload \u00a77- 重载配置");
        } else {
            sender.sendMessage("\u00a7f/skylands leave \u00a77- 自己回主世界");
        }
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission("skylands.admin")) {
            return true;
        }
        sender.sendMessage("\u00a7c[SkyLands] \u00a77没有权限。");
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<String>();
            for (String sub : SUBS) {
                if (sub.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(sub);
                }
            }
            return out;
        }
        if (args.length == 2) {
            List<String> names = new ArrayList<String>();
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    names.add(player.getName());
                }
            }
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("warp")) {
            List<String> names = new ArrayList<String>();
            for (SkyLandsPlugin.Destination destination : plugin.destinations()) {
                if (destination.name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) {
                    names.add(destination.name);
                }
            }
            return names;
        }
        return Collections.emptyList();
    }
}
