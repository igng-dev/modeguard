package com.modeguard;

import java.util.Locale;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

/**
 * 巡检（兜底防线）：周期性把"处于守卫模式但缺少对应权限"的玩家强制拉回，
 * 覆盖 NMS 直改、撤权后未离开等漏网场景。
 *
 * Folia 线程模型：巡检经 GlobalRegionScheduler 调度；改玩家模式一律走
 * 各玩家的 EntityScheduler 在其区域线程执行。
 */
public final class SweepTask {

    private final ModeGuardPlugin plugin;

    public SweepTask(ModeGuardPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        long periodTicks = plugin.config().sweepIntervalTicks();
        if (periodTicks <= 0) return; // 配置关闭
        plugin.getServer().getGlobalRegionScheduler().runAtFixedRate(plugin,
                task -> sweep(),
                20L * 5,        // 启动 5 秒后首轮
                periodTicks);   // 之后每 N 秒
    }

    private void sweep() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            // 全局任务只枚举实体；模式和权限必须在同一个实体任务中成对读取。
            player.getScheduler().execute(plugin,
                    () -> sweepPlayer(player),
                    () -> { },
                    1L);
        }
    }

    private void sweepPlayer(Player player) {
        if (!player.isOnline()) return;

        GameMode current = player.getGameMode();
        String mode = current.name().toLowerCase(Locale.ROOT);
        if (plugin.isHardcoreDeathExempt(player, current)) return;
        if (!plugin.policy().isGuarded(mode) || plugin.policy().canUse(player, mode)) return;

        GameMode revertTo = plugin.config().revertTo();
        player.setGameMode(revertTo);

        if (!player.isOnline()) return;
        if (player.getGameMode() == revertTo) {
            plugin.msg().sweepReverted(player, mode, revertTo.name().toLowerCase(Locale.ROOT));
        } else {
            plugin.getLogger().warning("巡检回退未生效：玩家 " + player.getName()
                    + " 仍处于 " + player.getGameMode().name()
                    + "，目标模式为 " + revertTo.name());
        }
    }
}
