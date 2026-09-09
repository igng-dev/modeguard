package com.modeguard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * ModeGuard 主类。
 *
 * 设计：给原版 /gamemode 命令套壳，每个模式一个独立权限（modeguard.mode.*），
 * 全部由权限插件（如 LuckPerms）统一分发，不设任何默认授予。
 *
 *   层 1  命令表替换壳  -> 控制台 / RCON / 插件 dispatchCommand 路径
 *   层 2  玩家命令拦截  -> 玩家聊天命令（只挡不转）
 *   层 3  事件兜底      -> F3+F4 数据包、/execute 嵌套、命令方块、其他插件 setGameMode
 *   巡检                -> 把"无权限却处于守卫模式"的玩家强制拉回
 */
public final class ModeGuardPlugin extends JavaPlugin {

    private Config config;
    private ModePolicy policy;
    private Msg msg;
    private GamemodeShell shell;
    private NamespacedKey hardcoreDeathExemptionKey;
    private final Map<String, Command> replacedCommands = new LinkedHashMap<>();
    private int installRetries = 0;
    private volatile boolean commandLayerReady;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.config = new Config(this);
        this.policy = new ModePolicy(config.guardedModes());
        this.msg = new Msg(config);
        this.hardcoreDeathExemptionKey = new NamespacedKey(this, "hardcore_death_spectator");

        this.commandLayerReady = installShell();

        getServer().getPluginManager().registerEvents(new Listeners(this), this);

        new SweepTask(this).start();

        // 玩家状态只能在其实体上下文刷新；不要在全局/生命周期线程直接触碰玩家 API。
        refreshOnlinePlayerCommands();

        getLogger().info("ModeGuard 已启用：命令表壳 " + (commandLayerReady ? "READY" : "NOT_READY（命令事件按安全策略处理）")
                + "，每模式独立权限 modeguard.mode.*，"
                + "守卫模式 " + config.guardedModes()
                + "，巡检 " + (config.sweepIntervalSeconds() > 0 ? config.sweepIntervalSeconds() + "s" : "关闭"));
    }

    @Override
    public void onDisable() {
        commandLayerReady = false;
        restoreShell();
        // 尽力让已在线玩家拿到还原后的命令树；任务在插件停用流程中若被取消也不会触碰玩家状态。
        refreshOnlinePlayerCommands();
    }

    public Config config() {
        return config;
    }

    public ModePolicy policy() {
        return policy;
    }

    public Msg msg() {
        return msg;
    }

    /** 命令表壳是否已安装；事件层在壳缺失时对 COMMAND 入口采取更严格策略。 */
    public boolean commandLayerReady() {
        return commandLayerReady;
    }

    /**
     * 在成功的模式变更事件末尾维护硬核死亡旁观豁免。标记持久化到玩家数据，避免重启后
     * 巡检把仍处于原版硬核死亡流程的玩家错误拉回生存；任何其他成功变更都会清除标记。
     */
    void updateHardcoreDeathExemption(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        if (policy.shouldMarkHardcoreDeath(
                getServer().isHardcore(), event.getCause(), event.getNewGameMode())) {
            player.getPersistentDataContainer().set(
                    hardcoreDeathExemptionKey, PersistentDataType.BOOLEAN, true);
        } else {
            player.getPersistentDataContainer().remove(hardcoreDeathExemptionKey);
        }
    }

    /** 仅豁免仍在硬核服务器中、仍处于旁观模式且带有本插件死亡标记的玩家。 */
    boolean isHardcoreDeathExempt(Player player, GameMode currentMode) {
        boolean marked = player.getPersistentDataContainer().has(
                hardcoreDeathExemptionKey, PersistentDataType.BOOLEAN);
        if (!marked) return false;
        if (policy.shouldHonorHardcoreDeathExemption(
                getServer().isHardcore(), currentMode, marked)) return true;

        // 配置或状态已变化；在同一实体上下文中清理过期标记。
        player.getPersistentDataContainer().remove(hardcoreDeathExemptionKey);
        return false;
    }

    /** 在玩家实体调度器上刷新命令树，兼容 Folia 的跨 region 线程模型。 */
    void schedulePlayerCommandRefresh(Player player, long delayTicks) {
        if (player == null) return;
        try {
            player.getScheduler().execute(this,
                    () -> {
                        if (player.isOnline()) {
                            player.updateCommands();
                        }
                    },
                    () -> { },
                    delayTicks);
        } catch (RuntimeException e) {
            // 停服/实体迁移期间调度器可能已经拒绝新任务；刷新只是尽力而为，不能阻断生命周期。
            getLogger().log(Level.WARNING, "无法为玩家 " + player.getName() + " 调度命令树刷新", e);
        }
    }

    private void refreshOnlinePlayerCommands() {
        for (Player player : getServer().getOnlinePlayers()) {
            schedulePlayerCommandRefresh(player, 1L);
        }
    }

    /** 层 1：用壳命令替换命令表中指向原版 gamemode 的所有键（含别名） */
    private boolean installShell() {
        try {
            CommandMap map = getServer().getCommandMap();
            Map<String, Command> known = map.getKnownCommands();
            getLogger().info("命令表实现: " + known.getClass().getName());
            Command original = known.get("gamemode");
            if (isModeGuardShell(original)) {
                getLogger().severe("检测到已有 ModeGuard gamemode 壳；拒绝嵌套包装。请完整重启服务端，"
                        + "不要使用插件热重载。");
                commandLayerReady = false;
                return false;
            }
            if (original == null) {
                return retryShellInstall("命令表中还没有 gamemode");
            }
            // 委托必须走命名空间原版节点（"gamemode" 根已被替换为壳，直接委托原版会经
            // Brigadier 重分发回壳自身造成无限递归）。命名空间节点缺失时不安装壳。
            Command vanillaNamespaced = known.get("minecraft:gamemode");
            if (vanillaNamespaced == null || isModeGuardShell(vanillaNamespaced)) {
                return retryShellInstall("命令表中没有可用的 minecraft:gamemode 原版节点");
            }
            installRetries = 0;
            shell = new GamemodeShell(this, original, vanillaNamespaced);
            // 某些内核的命令表是 Brigadier 转发 Map，每次 get() 都可能产生新包装实例，
            // 身份比较不可靠，因此按命令名直接替换。
            known.put("gamemode", shell);
            replacedCommands.put("gamemode", original);
            // 尽力替换指向无命名空间原版实现的别名键
            for (String key : new ArrayList<>(known.keySet())) {
                if (key.equals("gamemode") || key.equals("minecraft:gamemode")) continue;
                Command v = known.get(key);
                if (v == original) {
                    known.put(key, shell);
                    replacedCommands.put(key, original);
                }
            }
            boolean rootInstalled = known.get("gamemode") == shell;
            if (!rootInstalled) {
                commandLayerReady = false;
                getLogger().severe("命令表不接受 gamemode 壳替换；回滚本次替换");
                restoreShell();
                return false;
            }
            getLogger().info("已包装 /gamemode（原实现 " + original.getClass().getName()
                    + "，委托 " + vanillaNamespaced.getClass().getName()
                    + "），替换命令表键 " + replacedCommands.keySet()
                    + "，校验 root 为壳；命名空间入口由 ServerCommandEvent/玩家事件校验");
            commandLayerReady = true;
            refreshOnlinePlayerCommands();
            return true;
        } catch (RuntimeException | LinkageError t) {
            commandLayerReady = false;
            getLogger().log(Level.WARNING,
                    "命令表替换失败；COMMAND 事件将按安全策略处理，命令表功能不可用", t);
            restoreShell();
            return false;
        }
    }

    private boolean retryShellInstall(String reason) {
        commandLayerReady = false;
        if (installRetries >= 10) {
            getLogger().severe("" + reason + "；已重试 10 次，命令表壳不可用。"
                    + "玩家文本命令和事件兜底仍保持安全策略，但控制台命令能力不完整。");
            return false;
        }
        installRetries++;
        getLogger().warning(reason + "；将在 1 秒后重试（第 " + installRetries + "/10 次）");
        getServer().getGlobalRegionScheduler().runDelayed(this,
                task -> {
                    if (isEnabled()) {
                        commandLayerReady = installShell();
                    }
                },
                20L);
        return false;
    }

    private static boolean isModeGuardShell(Command command) {
        // 类加载器重载后 instanceof 会失效；类名检查用于拒绝把旧实例再次包进新实例。
        return command != null && command.getClass().getName().equals(GamemodeShell.class.getName());
    }

    /** 卸载时把原版命令放回命令表 */
    private void restoreShell() {
        if (shell == null || replacedCommands.isEmpty()) return;
        try {
            Map<String, Command> known = getServer().getCommandMap().getKnownCommands();
            for (Map.Entry<String, Command> entry : replacedCommands.entrySet()) {
                String key = entry.getKey();
                if (known.get(key) == shell) {
                    known.put(key, entry.getValue());
                }
            }
            replacedCommands.clear();
            shell = null;
        } catch (RuntimeException | LinkageError t) {
            getLogger().log(Level.WARNING, "还原命令表失败，可能需要完整重启服务端", t);
        }
    }
}
