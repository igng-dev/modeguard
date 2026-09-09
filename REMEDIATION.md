# ModeGuard AUDIT 整改记录

整改依据：当前源码、资源、POM 和 `AUDIT.md`。本目录没有 Git 历史；`整改前 ZIP 基线`（SHA-256 `11a9b5d52c2d443f3275c4ee6dd8b769ff1c7e29ec05ee1da6ffee7254ddc58d`）仅能作为整改前内容基线，不能代替 Git 提交边界或来源证明。

误报核验：逐项回到当前源码、目标 API/运行时或旧产物核对后，没有发现可以高置信判定为误报的主要风险；未因迎合报告而修改无法证实的问题。涉及产品授权契约、服务端专用适配和事件冲突的边界，均保留在 `NEEDS_SOL_REVIEW.md`。

## 逐项核验与处理

| 审计项 | 当前代码核验 | 处理结果 |
|---|---|---|
| P0-01 目标临时授权绕过、巡检自我取消 | `GamemodeShell`/`Listeners` 原先写入并消费 UUID+2 秒票据；事件消费后跳过目标权限；巡检在全局线程读取状态并无条件报成功 | 已删除票据和两份重复授权逻辑；事件按 Cause/模式检查；巡检在实体线程读取、回退后读取最终模式，仅成功时提示 |
| P1-02 F3+F4 Cause 未建模 | 当前监听器只按统一权限分支处理，源码没有 `GAMEMODE_SWITCHER` 分支 | 已建立集中 Cause 矩阵；`GAMEMODE_SWITCHER` 检查全部模式，程序化入口按守卫列表处理 |
| P1-03 DEFAULT_GAMEMODE 放行守卫模式 | `ignore-default-gamemode-cause=true` 原先在任何模式检查前直接返回 | 已改为仅放行非守卫模式；守卫模式即时检查权限 |
| P1-04 Folia TOCTOU | 原巡检在全局线程读取模式/权限，并把旧模式带入实体闭包 | 已将模式、权限、回退和最终结果检查全部放入实体调度闭包；在线玩家命令树刷新也改为实体调度 |
| P1-05 全局原版权限和客户端 Level 2 | 原代码把 `minecraft.command.gamemode` 默认值改为 TRUE，且对所有玩家反射发 Level 2 包 | 已移除全局权限注册/恢复和无条件 NMS 客户端伪造；剩余 F3+F4 产品契约列入 `NEEDS_SOL_REVIEW.md` |
| P1-06 混合/伪版本产物 | 当前 POM/源码为 1.0.0，`target` 含不一致的旧 JAR/classes | POM 升至 1.0.1，`plugin.yml` 版本由 POM 过滤，增加 JAR manifest 元数据、构建校验脚本；构建时清理旧输出 |
| P1-07 精确构建和回归测试缺失 | 声明的 Lophine 与 Snapshot 依赖无法按 POM 获取，`src/test` 为空 | 增加固定 Lophine Maven 仓库、固定 Bungee 版本、JDK 25 门槛、Maven wrapper、策略单元测试和 JAR 一致性校验 |
| P2-08 缩写/数字、`/gm`、`*` 遗留链 | 当前解析器接受别名但原版委托不正规化；预处理器还拦截未注册的 `gm`；授权逻辑特判 `*` | 仅保留四个规范模式名；只拦截 `gamemode`/`minecraft:gamemode`；删除所有选择器授权副作用 |
| P2-09 配置语义验证 | 原配置忽略非法模式、非法回退值，周期可溢出 | 启用时严格校验真实模式、回退冲突和 0-86400 秒整数范围；非法配置抛出明确错误 |
| P2-10 静默吞错/虚假启用日志 | 壳失败后仍固定声称已套壳；客户端和恢复错误静默 | 启用摘要报告壳状态；重试/失败带堆栈日志；命令壳未就绪时 `COMMAND` 事件收紧策略；刷新通过实体调度 |
| P3-11 重复策略和无实际 softdepend | 两个入口复制授权逻辑；`LuckPerms` 未使用 API；客户端反射是独立信任边界 | 授权复制已删除，权限只经 `ModePolicy`/Cause 矩阵；移除 `LuckPerms` softdepend 和客户端反射类 |

## 最终复核追加整改

- 把模式事件策略从单一布尔值改为 `ALLOW / REQUIRE_PERMISSION / DENY_COMMAND_LAYER_UNAVAILABLE`。命令壳未就绪时不再把“目标恰好有权限”误当成安全，而是对无法确认原始发起者的 `COMMAND` 无条件 fail-closed。
- 修复只缺少 `minecraft:gamemode` 节点时重试计数被清零、每秒无限重试的问题。
- 按目标原版 `GameModeArgument` 的大小写敏感行为，只把四个小写规范模式名识别为有效参数。
- 修复 `HARDCORE_DEATH` 虽在事件层放行、却被后续巡检拉回生存的策略自相矛盾：成功的硬核死亡旁观转换写入 ModeGuard 私有持久标记，后续任何其他成功转换清除；巡检仅豁免仍符合硬核旁观条件的标记玩家。
- 收紧发布证明：只接受 JDK 25 主版本，manifest 写入精确 build.638 API，校验 JAR 中配置、插件元数据和许可证，并固定归档时间用于可复现构建。
- 修复发布校验文件写入开发机绝对路径的问题；现在 `.sha256` 只记录 JAR 文件名，与 JAR 一起移动后仍可直接 `sha256sum -c`。

## 有意保留/待评审边界

- `HARDCORE_DEATH` 保留原版生命周期，并已与巡检的持久豁免语义闭合。
- 命令表壳仍是当前 Lophine 的运行时适配；见 `NEEDS_SOL_REVIEW.md` R-02。
- 多目标选择器明确沿用原版逐目标部分成功语义，不另做原子化。
- 间接 `/execute ... run gamemode ...` 无法从 Bukkit 事件恢复原始发起者；见 R-03。
- 精确 build.638 服务端、RCON、事件矩阵、巡检、跨 region 和多插件冲突已做隔离运行验证；真实 Mojang 客户端 F3+F4 与标准玩家 LuckPerms 登录仍是发布验收边界，不能由 Bot/代理夹具替代。

## 本轮验证

- `./scripts/build-release.sh`：PASS；JDK 25、Maven clean verify、8 个策略测试全部通过。
- `./scripts/verify-artifact.sh --write-sha256`：PASS；仅有 `target/ModeGuard-1.0.1.jar`，POM/plugin.yml/manifest 版本、精确目标 API、JAR 类集、配置资源和许可证一致。
- 最终产物 SHA-256：`3f4ec349d054d7977f4e83d707fe00cca48664bcf78ec7e1282e8b305a08e3b2`；`sha256sum -c target/ModeGuard-1.0.1.jar.sha256`：PASS。
- 连续两次 `clean verify` 的 JAR SHA-256 均为上述值：PASS（可复现构建）；manifest 的目标 API 为 `26.1.2.build.638-stable`，所有类 major version 65（Java 21）。
- JDK 21 负向门槛：PASS（预期失败）；Enforcer 明确拒绝不在 `[25,26)` 范围的 JDK。
- Maven wrapper bootstrap：PASS；固定 Maven 3.9.11 下载通过 SHA-512 校验并可完成构建。
- 隔离 Lophine 26.1.2 build.470 启动：PASS；最终 JAR 加载，命令表根壳 READY，新增持久数据 API 链接无错误。`gamemode creative`、`minecraft:gamemode creative` 正常返回玩家上下文错误，`gamemode CrEaTiVe`、`gamemode c` 由原版拒绝，`gm creative` 为未知命令，未出现递归。
- 隔离服务端非法 `guarded-modes`：PASS（预期失败）；插件以明确的 `IllegalArgumentException` 拒绝启用并输出配置路径/可选模式。
- 精确 Lophine `26.1.2-638-ver/26.1.2@da005b1`（API `26.1.2.build.638-stable`）+ JDK 25 冷启动：PASS；ModeGuard 1.0.1 与 LuckPerms 5.5.71 加载，`BukkitBrigForwardingMap` 命令壳 READY。下载服务端 JAR SHA-256 为 `2a5bb46d1e91fbcc2419ad4f2053450562098c641dd3decf9edf82018043dc2d`。
- RCON 真实网络协议：PASS；认证成功，root/命名空间入口均进入原版语义，混合大小写模式由原版拒绝，且带目标的 root `gamemode creative BotA` 实际将目标改为创造。
- Cause/权限事件矩阵：PASS；`COMMAND`、`PLUGIN`、`GAMEMODE_SWITCHER`、`DEFAULT_GAMEMODE` 的守卫/非守卫、有/无权限结果均与策略一致。其中 `COMMAND -> CREATIVE` 对目标权限 `false` 的结果为 `cancelled=true`，改为 `true` 后为 `cancelled=false`，直接覆盖原 P0 代切绕过链。该项使用精确服务端事件管线和临时 Player 代理，不冒充客户端数据包验收。
- 撤权巡检：PASS；目标在创造权限撤回后，经 ModeGuard 真实 30 秒巡检和实体调度器恢复为 `SURVIVAL`，最终状态已回读。
- Folia 跨 region：PASS；两个隔离目标位于相距 5000 格的不同逻辑 region，两个实体任务内 `Bukkit.isOwnedByCurrentRegion(player)=true`。测试服只配置一条 region scheduler 线程，但 region 身份不同。
- 硬核死亡持久链：PASS；全新 `hardcore=true` 世界中，`HARDCORE_DEATH -> SPECTATOR` 写入私有 PDC 标记，无旁观权限的目标越过巡检仍保持旁观；标记经 Bot 数据 save/load 和服务端完整停启后仍为 `true`。Lophine Bot 重载固定回到生存模式，不影响 PDC 持久性断言。
- 多插件冲突：PASS（已证实边界）；后注册的同级 `HIGHEST` 监听器可再次解取消，而普通协作取消会被保留。这证实 R-04 是 Bukkit 信任边界，不应通过在 `MONITOR` 违规修改事件来伪装绝对防护。
- LuckPerms：插件启动和直接权限数据查询 PASS；但 Lophine 内置 Bot 不是标准 Bukkit 在线玩家，也未正常注入 LuckPerms permissible，因此标准玩家登录后的 `hasPermission` 端到端仍为 NOT RUN。运行策略验证使用标准 Bukkit `PermissionAttachment`，与 ModeGuard 实际调用的 `hasPermission` API 一致。
- 真实 Mojang 客户端/F3+F4 UI：NOT RUN；精确 build.638 处理器已确认先检查 `minecraft.command.gamemode`，再以 `GAMEMODE_SWITCHER` Cause 切换，但内置 Bot 既没有真实客户端 UI，其 `ServerBotGameMode` 也主动禁止模式变更。
- Git diff/历史：NOT RUN；当前目录及父路径没有 `.git`。已对上述 ZIP 基线做 `diff --no-index`，可见 19 个新增/变更文件，但无法补造提交来源或构建 commit 元数据。
- `shellcheck`：NOT RUN；当前环境未安装。脚本已由实际构建和产物校验执行覆盖。

曾尝试把 `minecraft:gamemode` 转发节点也替换为壳；隔离服务端证明该做法会递归，已回滚该尝试，改为保留原节点并使用 `ServerCommandEvent`/玩家事件校验。这是验证中发现并修复的实现回归，不是审计项误报。

上述 build.638 事件验证使用了仅存在于 `/dev/shm` 的临时辅助插件，用于暴露 Lophine Bot、恢复被 Bot 专用实现禁用的模式切换，以及构造可观测的 Cause 事件。该夹具未进入项目、未进入发布 JAR；代理 Player 与 LuckPerms 交互时的类型异常是夹具限制，不是 ModeGuard 在标准玩家链上的回归证据。

## 收尾结论

就 `AUDIT.md` 提出的代码与发布链整改而言，未发现新的高置信阻断项，本轮代码整改可以结束。但不得把这个结论扩张为“完整发布验收”：真实 Mojang 客户端 F3+F4、标准玩家 LuckPerms 登录链、R-01 产品选择，以及缺失的 Git 来源证明仍须独立闭环。
