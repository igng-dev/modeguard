package com.modeguard;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

/**
 * 原版 /gamemode 命令的壳（层 1：命令表路径，覆盖控制台 / RCON / 插件 dispatchCommand）。
 *
 * 参数与原版完全一致：解析出目标模式后先做该模式的独立权限检查，
 * 通过则把参数原样传给原版命令调用，并把原版调用结果（返回值 + 反馈消息）原样回调；
 * 未通过则拒绝且不转发。
 *
 * 委托注意：不能直接调用未加命名空间的 original（VanillaCommandWrapper 会经 Brigadier
 * 重新分发，而命令表（BukkitBrigForwardingMap）已把 "gamemode" 根节点换成壳自身，
 * 会形成无限递归）。因此委托一律走 "minecraft:gamemode" 命名空间的原版节点。
 */
public final class GamemodeShell extends Command {

    private static final String NAMESPACED_LABEL = "minecraft:gamemode";

    private final ModeGuardPlugin plugin;
    private final Command original;
    private final Command vanillaNamespaced;

    public GamemodeShell(ModeGuardPlugin plugin, Command original, Command vanillaNamespaced) {
        super(original.getName(), original.getDescription(), original.getUsage(), original.getAliases());
        this.plugin = plugin;
        this.original = original;
        this.vanillaNamespaced = vanillaNamespaced;
        // 不设置 permission：避免命令表预拦截，权限判定统一在 execute 内按模式进行
    }

    public Command original() {
        return original;
    }

    @Override
    public boolean execute(CommandSender sender, String commandLabel, String[] args) {
        String mode = plugin.policy().parseMode(args.length > 0 ? args[0] : null);
        if (mode == null) {
            // 无参数或无法识别：原样交给原版（由原版显示用法/报错，行为保持一致）
            return delegate(sender, args);
        }
        if (!plugin.policy().canUse(sender, mode)) {
            plugin.msg().denyMode(sender, mode);
            return true;
        }
        if (args.length > 1) {
            String target = args[1];
            if (!plugin.policy().canTarget(sender, target)) {
                plugin.msg().denyOthers(sender);
                return true;
            }
        }
        // 权限通过：参数原样传给原版，原版结果（返回值与反馈消息）原样回调
        return delegate(sender, args);
    }

    /** 把参数原样转发给命名空间下的原版命令，避免重分发回到壳自身 */
    private boolean delegate(CommandSender sender, String[] args) {
        if (vanillaNamespaced == null) {
            // 理论不可达：installShell 要求命名空间命令存在才安装壳；失败则安全拒绝而非死循环
            sender.sendMessage("ModeGuard: 原版命令委托不可用（minecraft:gamemode 缺失）");
            return true;
        }
        return vanillaNamespaced.execute(sender, NAMESPACED_LABEL, args);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args)
            throws IllegalArgumentException {
        if (vanillaNamespaced != null) {
            return vanillaNamespaced.tabComplete(sender, alias, args);
        }
        return original.tabComplete(sender, alias, args);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args, Location location)
            throws IllegalArgumentException {
        if (vanillaNamespaced != null) {
            return vanillaNamespaced.tabComplete(sender, alias, args, location);
        }
        return original.tabComplete(sender, alias, args, location);
    }
}
