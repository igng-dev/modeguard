package com.modeguard;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;

/** 模式参数解析与每模式权限判定 */
public final class ModePolicy {

    /** 模式变更事件的集中策略结果。 */
    public enum ChangeDecision {
        ALLOW,
        REQUIRE_PERMISSION,
        DENY_COMMAND_LAYER_UNAVAILABLE
    }

    /** 当前 Lophine/Minecraft 版本的原版 /gamemode 模式参数。 */
    private static final Map<String, String> MODES = Map.of(
            "survival", "survival",
            "creative", "creative",
            "adventure", "adventure",
            "spectator", "spectator");

    private final Set<String> guarded;

    public ModePolicy(Set<String> guarded) {
        this.guarded = Set.copyOf(guarded);
    }

    /**
     * 解析原版模式参数；无法识别时返回 null（此时应原样透传给原版命令处理）。
     */
    public String parseMode(String token) {
        if (token == null) return null;
        return MODES.get(token);
    }

    /** 某模式对应的权限节点 */
    public String permission(String mode) {
        return "modeguard.mode." + mode.toLowerCase(Locale.ROOT);
    }

    /** 发送者是否持有使用该模式的权限 */
    public boolean canUse(CommandSender sender, String mode) {
        return sender != null && mode != null && sender.hasPermission(permission(mode));
    }

    /** 判断命令目标是否明确是执行者自己。 */
    public boolean isSelfTarget(CommandSender sender, String target) {
        return sender instanceof Player player
                && target != null
                && (target.equalsIgnoreCase("@s") || target.equalsIgnoreCase(player.getName()));
    }

    /** 判断执行者是否可以把 gamemode 命令作用到该目标表达式。 */
    public boolean canTarget(CommandSender sender, String target) {
        return isSelfTarget(sender, target)
                || (sender != null && sender.hasPermission("modeguard.others"));
    }

    /** 该模式（小写名）是否处于兜底守卫范围 */
    public boolean isGuarded(String mode) {
        return mode != null && guarded.contains(mode.toUpperCase(Locale.ROOT));
    }

    /** 只有硬核服务器的原版硬核死亡旁观转换可以创建巡检豁免标记。 */
    public boolean shouldMarkHardcoreDeath(boolean serverHardcore,
                                           PlayerGameModeChangeEvent.Cause cause,
                                           GameMode newMode) {
        return serverHardcore
                && cause == PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH
                && newMode == GameMode.SPECTATOR;
    }

    /** 持久标记只在服务器仍为硬核且玩家仍为旁观时有效。 */
    public boolean shouldHonorHardcoreDeathExemption(boolean serverHardcore,
                                                      GameMode currentMode,
                                                      boolean marked) {
        return marked && serverHardcore && currentMode == GameMode.SPECTATOR;
    }

    /**
     * 决定模式变更事件应直接放行、检查目标权限，还是因命令保护层缺失而拒绝。
     *
     * 命令入口已经验证发起者；事件层只验证它能可靠识别的目标边界，不再接受
     * 跨事件的临时授权。客户端 F3+F4 是独立的数据包入口，因此必须单独按所有
     * 模式检查。默认模式和硬核死亡是服务端生命周期行为，分别按配置和明确的
     * 系统例外处理。
     *
     * @param cause 事件来源
     * @param mode 已规范化的目标模式名
     * @param ignoreDefaultCause 是否仅放行非守卫模式的 DEFAULT_GAMEMODE 变更
     * @param commandLayerReady 命令表壳是否已安装；未安装时 COMMAND 入口无条件安全拒绝
     */
    public ChangeDecision decideChange(PlayerGameModeChangeEvent.Cause cause,
                                       String mode,
                                       boolean ignoreDefaultCause,
                                       boolean commandLayerReady) {
        if (mode == null) return ChangeDecision.ALLOW;

        if (cause == PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH) {
            // 保留原版硬核死亡流程；巡检由持久、窄范围的死亡旁观标记识别该例外。
            return ChangeDecision.ALLOW;
        }
        if (cause == PlayerGameModeChangeEvent.Cause.COMMAND && !commandLayerReady) {
            // 事件本身不携带发起者，无法证明发送者权限；检查目标权限不等于 fail-closed。
            return ChangeDecision.DENY_COMMAND_LAYER_UNAVAILABLE;
        }
        if (cause == PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER) {
            return ChangeDecision.REQUIRE_PERMISSION;
        }
        if (cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE) {
            return !ignoreDefaultCause || isGuarded(mode)
                    ? ChangeDecision.REQUIRE_PERMISSION
                    : ChangeDecision.ALLOW;
        }
        return isGuarded(mode) ? ChangeDecision.REQUIRE_PERMISSION : ChangeDecision.ALLOW;
    }
}
