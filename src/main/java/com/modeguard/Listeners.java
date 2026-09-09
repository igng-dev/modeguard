package com.modeguard;

import java.util.Locale;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.ServerCommandEvent;

/**
 * 层 2（玩家文本命令拦截）：玩家聊天命令走 Brigadier，不进命令表，因此在此拦截。
 * 只"挡"不"转"：有权限就放行原版，无权限取消并提示，不改变任何参数与结果。
 *
 * 层 3（事件兜底守卫）：目标玩家进入守卫模式时必须持有对应权限，堵住
 * F3+F4 数据包、/execute 嵌套、命令方块、其他插件 setGameMode 等绕壳路径。
 */
public final class Listeners implements Listener {

    private final ModeGuardPlugin plugin;

    public Listeners(ModeGuardPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // 玩家事件位于实体上下文；仍通过实体调度器刷新，兼容 Folia 的生命周期边界。
        plugin.schedulePlayerCommandRefresh(player, 1L);
        plugin.schedulePlayerCommandRefresh(player, 5L);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        String[] parts = splitCommand(message);
        if (parts.length == 0 || !isGamemodeLabel(parts[0])) return;

        Player player = event.getPlayer();

        String mode = plugin.policy().parseMode(parts.length > 1 ? parts[1] : null);
        if (mode == null) return; // 交给原版处理（用法提示等）
        if (!plugin.policy().canUse(player, mode)) {
            event.setCancelled(true);
            plugin.msg().denyMode(player, mode);
            return;
        }
        if (parts.length > 2) {
            String target = parts[2];
            if (!plugin.policy().canTarget(player, target)) {
                event.setCancelled(true);
                plugin.msg().denyOthers(player);
                return;
            }
        }
    }

    /** 控制台/RCON 的 ServerCommandEvent 路径；插件 dispatchCommand 由命令表壳覆盖。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        String[] parts = splitCommand(event.getCommand());
        if (parts.length == 0 || !isGamemodeLabel(parts[0])) return;

        String mode = plugin.policy().parseMode(parts.length > 1 ? parts[1] : null);
        if (mode == null) return;
        if (!plugin.policy().canUse(event.getSender(), mode)) {
            event.setCancelled(true);
            plugin.msg().denyMode(event.getSender(), mode);
            return;
        }
        if (parts.length > 2 && !plugin.policy().canTarget(event.getSender(), parts[2])) {
            event.setCancelled(true);
            plugin.msg().denyOthers(event.getSender());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        String mode = event.getNewGameMode().name().toLowerCase(Locale.ROOT);
        ModePolicy.ChangeDecision decision = plugin.policy().decideChange(event.getCause(), mode,
                plugin.config().ignoreDefaultGamemodeCause(), plugin.commandLayerReady());
        if (decision == ModePolicy.ChangeDecision.DENY_COMMAND_LAYER_UNAVAILABLE) {
            event.setCancelled(true);
            plugin.msg().commandLayerUnavailable(player);
            return;
        }
        if (decision == ModePolicy.ChangeDecision.REQUIRE_PERMISSION
                && !plugin.policy().canUse(player, mode)) {
            event.setCancelled(true);
            plugin.msg().denyMode(player, mode);
        }
    }

    /** 只观察最终未取消的结果，不在 MONITOR 阶段修改事件本身。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChangeCompleted(PlayerGameModeChangeEvent event) {
        plugin.updateHardcoreDeathExemption(event);
    }

    private static boolean isGamemodeLabel(String label) {
        return label.equalsIgnoreCase("gamemode")
                || label.equalsIgnoreCase("minecraft:gamemode");
    }

    private static String[] splitCommand(String command) {
        if (command == null) return new String[0];
        String line = command.trim();
        if (line.startsWith("/")) line = line.substring(1).trim();
        return line.isEmpty() ? new String[0] : line.split("\\s+");
    }
}
