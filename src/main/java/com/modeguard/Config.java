package com.modeguard;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

/** 读取并缓存 config.yml */
public final class Config {

    /** 超过一天的巡检周期没有可靠的运维意义，也避免调度周期接近 long 上限。 */
    public static final long MAX_SWEEP_INTERVAL_SECONDS = 86_400L;
    private static final long DEFAULT_SWEEP_INTERVAL_SECONDS = 30L;
    private static final List<String> DEFAULT_GUARDED_MODES =
            List.of("CREATIVE", "SPECTATOR", "ADVENTURE");

    private final Set<String> guarded;
    private final boolean ignoreDefaultGamemodeCause;
    private final long sweepIntervalSeconds;
    private final GameMode revertTo;
    private final String msgDeniedMode;
    private final String msgDeniedOthers;
    private final String msgCommandLayerUnavailable;
    private final String msgSweepReverted;

    public Config(JavaPlugin plugin) {
        Set<String> g = new HashSet<>();
        Object guardedRaw = plugin.getConfig().get("guarded-modes");
        List<?> guardedList;
        if (guardedRaw == null) {
            guardedList = DEFAULT_GUARDED_MODES;
            plugin.getLogger().warning("配置缺少 guarded-modes，使用内置安全默认值 " + DEFAULT_GUARDED_MODES);
        } else if (guardedRaw instanceof List<?> list) {
            guardedList = list;
        } else {
            throw invalid("guarded-modes", "必须是模式名称列表");
        }
        for (Object value : guardedList) {
            if (!(value instanceof String s) || s.isBlank()) {
                throw invalid("guarded-modes", "列表中的每一项必须是非空模式名称");
            }
            g.add(parseGameMode(s, "guarded-modes").name());
        }
        this.guarded = Set.copyOf(g);
        Object ignoreRaw = plugin.getConfig().get("ignore-default-gamemode-cause");
        if (ignoreRaw != null && !(ignoreRaw instanceof Boolean)) {
            throw invalid("ignore-default-gamemode-cause", "必须是 true 或 false");
        }
        this.ignoreDefaultGamemodeCause = ignoreRaw == null
                || (Boolean) ignoreRaw;
        Object intervalRaw = plugin.getConfig().get("sweep-interval-seconds");
        long interval;
        if (intervalRaw == null) {
            interval = DEFAULT_SWEEP_INTERVAL_SECONDS;
            plugin.getLogger().warning("配置缺少 sweep-interval-seconds，使用内置默认值 30");
        } else {
            if (!(intervalRaw instanceof Byte || intervalRaw instanceof Short
                    || intervalRaw instanceof Integer || intervalRaw instanceof Long)) {
                throw invalid("sweep-interval-seconds", "必须是 0 到 "
                        + MAX_SWEEP_INTERVAL_SECONDS + " 之间的整数秒数");
            }
            interval = ((Number) intervalRaw).longValue();
        }
        if (interval < 0 || interval > MAX_SWEEP_INTERVAL_SECONDS) {
            throw invalid("sweep-interval-seconds", "必须是 0 到 "
                    + MAX_SWEEP_INTERVAL_SECONDS + " 之间的整数秒数");
        }
        this.sweepIntervalSeconds = interval;

        Object revertValue = plugin.getConfig().get("revert-to");
        if (revertValue != null && !(revertValue instanceof String)) {
            throw invalid("revert-to", "必须是 SURVIVAL、CREATIVE、ADVENTURE 或 SPECTATOR");
        }
        String revertRaw = revertValue == null ? "SURVIVAL" : (String) revertValue;
        GameMode rm = parseGameMode(revertRaw, "revert-to");
        if (g.contains(rm.name())) {
            throw invalid("revert-to", "不能把回退模式 " + rm.name()
                    + " 同时配置为 guarded-modes，否则巡检无法可靠完成回退");
        }
        this.revertTo = rm;

        ConfigurationSection m = plugin.getConfig().getConfigurationSection("messages");
        this.msgDeniedMode = str(m, "denied-mode",
                "&c你没有权限使用 %mode% 模式（需要权限 modeguard.mode.%mode%）");
        this.msgDeniedOthers = str(m, "denied-others",
                "&c你没有权限切换其他玩家的模式（需要权限 modeguard.others）");
        this.msgCommandLayerUnavailable = str(m, "command-layer-unavailable",
                "&cModeGuard 命令保护层尚未就绪，本次模式切换已安全拒绝");
        this.msgSweepReverted = str(m, "sweep-reverted",
                "&c你缺少 modeguard.mode.%mode% 权限，已被强制切回 %revert% 模式");
    }

    private static String str(ConfigurationSection m, String key, String def) {
        if (m == null) return def;
        String v = m.getString(key);
        return v != null && !v.isBlank() ? v : def;
    }

    private static GameMode parseGameMode(String raw, String path) {
        if (raw == null || raw.isBlank()) {
            throw invalid(path, "必须是 SURVIVAL、CREATIVE、ADVENTURE 或 SPECTATOR");
        }
        try {
            return GameMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid(path, "未知游戏模式 " + raw.trim()
                    + "，可选值为 SURVIVAL、CREATIVE、ADVENTURE、SPECTATOR");
        }
    }

    private static IllegalArgumentException invalid(String path, String detail) {
        return new IllegalArgumentException("ModeGuard 配置 " + path + " 无效：" + detail);
    }

    /** 兜底守卫的模式名集合（大写，如 CREATIVE） */
    public Set<String> guardedModes() {
        return guarded;
    }

    public boolean ignoreDefaultGamemodeCause() {
        return ignoreDefaultGamemodeCause;
    }

    /** 巡检间隔秒数；0 表示关闭巡检 */
    public long sweepIntervalSeconds() {
        return sweepIntervalSeconds;
    }

    /** 巡检间隔 tick 数；配置已限制范围，乘法不会溢出。 */
    public long sweepIntervalTicks() {
        return Math.multiplyExact(sweepIntervalSeconds, 20L);
    }

    public GameMode revertTo() {
        return revertTo;
    }

    public String msgDeniedMode() {
        return msgDeniedMode;
    }

    public String msgDeniedOthers() {
        return msgDeniedOthers;
    }

    public String msgCommandLayerUnavailable() {
        return msgCommandLayerUnavailable;
    }

    public String msgSweepReverted() {
        return msgSweepReverted;
    }
}
