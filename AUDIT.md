# ModeGuard 全库安全与架构审计

审计日期：2026-08-31  
审计范围：当前目录下全部源码、资源、Maven 配置、README、两个现存 JAR、`target/classes` 和 Maven 增量编译记录。  
审计约束：本轮只审计，未修改任何业务代码。当前目录没有 `.git`，因此不存在可供核查的 Git 提交、分支、标签或历史差异。

## 1. 结论摘要

**当前版本不应作为权限安全插件直接部署。** 核心问题不是单个常规漏洞，而是命令入口、F3+F4 数据包入口、目标玩家权限、事件原因、临时授权和巡检恢复被混在同一个事件处理器中，形成了相互冲突的信任模型。

最严重的已验证链路是：

1. 有 `modeguard.mode.creative` 和 `modeguard.others` 的执行者代切一个没有创造权限的目标；
2. 命令层先给目标 UUID 写入一个不绑定模式、原因或具体命令的 2 秒通行标记；
3. 目标的模式变更事件消费标记后直接放行，因此 README 所说的“目标也必须有权限，控制台也无法强塞”并未实现；
4. 巡检之后尝试把目标切回 `SURVIVAL`；
5. 同一个事件监听器又因为目标默认没有 `modeguard.mode.survival` 而取消这次回退；
6. 巡检不检查实际结果，仍发送“已被强制切回”的成功消息。

结果是目标可以持续停留在没有权限的创造/旁观/冒险模式中，巡检只会周期性发送互相矛盾的消息。这是对插件首要安全承诺的直接破坏。

另一个关键架构事实是：仓库指定的 26.1.2 系服务端中，F3+F4 不是 README 和注释所说的 `/gamemode` 文本命令，而是独立的 `ServerboundChangeGameModePacket`，最终产生 `PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER`。当前代码完全没有按该 Cause 建模，而是偶然依赖“事件检查所有模式”来守住 F3+F4。因而不能用“恢复旧版 `isGuarded()` 判断”作为单点修复，否则 F3+F4 在非守卫模式上将绕过逐模式权限。

发布链同样不可信：`target/ModeGuard-1.1.0.jar` 内部版本其实是 1.0.0，代码也比当前源码旧；当前 `ModeGuard-1.0.0.jar` 又不是 Maven 标准产物，且 `target/classes` 与源码/JAR 至少存在三套不同实现。精确 Maven 构建因仓库未提供声明的依赖而失败。

### 风险分级

- **P0 / 阻断发布**：核心安全性质失效，或能让插件对外声称的权限边界被直接绕过。
- **P1 / 高**：可造成显著权限窗口、跨插件信任破坏、Folia 数据竞争、错误交付或大面积功能异常。
- **P2 / 中**：存在确定的无效功能、兼容性/生命周期问题、误导性行为或会放大未来故障的技术债。
- **P3 / 低**：主要影响维护性、诊断质量或一致性。

## 2. 项目与真实入口模型

仓库很小，共 8 个 Java 源文件，没有测试源码。核心入口不是 README 所描述的简单“三层结构”，而是以下五条互相交叉的路径：

| 入口 | 当前代码处理 | 实际最终边界 |
|---|---|---|
| 玩家 `/gamemode`、`/minecraft:gamemode` | `PlayerCommandPreprocessEvent` 字符串解析 | 发送者模式权限、`modeguard.others`，然后目标模式变更事件 |
| 控制台/RCON/插件 `dispatchCommand("gamemode ...")` | 动态替换命令表根节点为 `GamemodeShell` | 同上，但依赖非标准 Brigadier Map 变更成功 |
| F3+F4 模式切换器 | 源码误认为会进入玩家命令事件 | 实际为专用网络包，先检查原版权限，再进入 `GAMEMODE_SWITCHER` 模式变更事件 |
| `/execute`、命令方块、其他插件 `setGameMode` | 不一定经过壳或玩家预处理 | 主要依赖目标玩家的模式变更事件 |
| 已处于违规模式、撤权、NMS 漏网 | `GlobalRegionScheduler` 巡检后切到目标实体调度器 | 当前回退会再次被事件层拒绝 |

服务端代码交叉验证使用了本机现存的 Lophine 26.1.2 服务端及其 build.470 API；仓库声明的精确 `26.1.2.build.638-stable` API 不存在于当前环境，因此服务端内部实现证据应视为同版本系列验证，而不是 build.638 的正式验收。源码与现存 1.0.0 JAR 的关键缺陷已通过字节码直接确认，不依赖该外部服务端。

## 3. 详细发现

### P0-01：目标权限可以被临时授权绕过，且巡检回退会被插件自己取消

**证据**

- `GamemodeShell.execute()` 在仅检查发送者的模式权限和 `modeguard.others` 后，无条件调用 `authorizeTargets()`，再执行原版命令：`src/main/java/com/modeguard/GamemodeShell.java:41-63`。
- 对 `@a`/`*` 标记全部在线玩家；对任何其他以 `@` 开头的选择器也标记全部在线玩家：`GamemodeShell.java:66-83`。
- 玩家预处理路径存在一份重复实现，行为相同：`src/main/java/com/modeguard/Listeners.java:54-92`。
- 所谓授权仅为 `UUID -> 当前墙钟时间 + 2000ms`，没有目标模式、事件 Cause、发起者、命令实例或选择器结果：`src/main/java/com/modeguard/ModePolicy.java:21-22,51-63`。
- 模式事件先消费授权并立即返回，然后才读取新模式；事件中也完全没有 `isGuarded(mode)` 判断：`src/main/java/com/modeguard/Listeners.java:95-110`。
- 单模式节点默认均为 `false`，包括 `modeguard.mode.survival`：`src/main/resources/plugin.yml:22-33`。
- 巡检调用 `player.setGameMode(revertTo)` 后无条件发送成功消息：`src/main/java/com/modeguard/SweepTask.java:38-47`。
- Lophine 26.1.2 的 `CraftPlayer#setGameMode` 以 `Cause.PLUGIN` 触发同一个可取消事件；事件取消时，服务端不会写入新模式。该行为已通过本机服务端字节码核对。
- README 明确承诺目标自己也必须有权限，且控制台无法强塞：`README.md:88-92`；还承诺撤权后 30 秒内切回：`README.md:141-142`。当前实现与两项承诺均相反。

**可验证的失败序列**

假设管理员 A 有 `modeguard.mode.creative` 和 `modeguard.others`；普通玩家 B 没有任何 ModeGuard 权限：

1. A 执行 `/gamemode creative B`；
2. B 获得一个泛化的 2 秒通行标记；
3. B 的 `COMMAND -> CREATIVE` 事件消费标记并放行，不检查 B 的创造权限；
4. 下一轮巡检发现 B 无创造权限，调用 `setGameMode(SURVIVAL)`；
5. `PLUGIN -> SURVIVAL` 事件没有通行标记，且 B 没有生存权限，于是被取消；
6. `SweepTask` 仍告诉 B 已切回生存，实际仍是创造。

默认配置下，这不是短暂窗口，而是可持续状态。

**其他放大因素**

- `@p`、`@a[limit=1]`、带过滤器的选择器、甚至无法执行的任意 `@...` 都会给全部在线玩家发通行标记。
- `*` 在当前原版玩家选择器语法中不是产品声明的有效“全体玩家”形式，但代码会先给全体玩家授权，再让原版命令失败。
- 过多参数、选择器解析失败、目标已在目标模式（不产生事件）等情况下，通行标记仍已写入。
- 授权不绑定模式：为创造命令写入的标记可以放行随后首先发生的旁观/冒险/生存事件。
- 2 秒墙钟 TTL 在跨区域任务排队或卡顿超过 2 秒时，又会把本应成功的命令错误拒绝。
- 过期条目只有在未来模式事件发生时才删除，没有 Quit 清理；错误/无事件命令会留下过期 UUID 状态。

**修复建议（P0）**

先确定产品规则。README 当前规则是“发送者必须获准代切，目标进入守卫模式也必须自己获准”。按这一规则，`authorizedTargets` 整套机制没有必要：

- 自切时，发送者就是目标，事件自然会再次验证同一个模式权限；
- 代切时，命令层验证发送者的模式权限和 `modeguard.others`，事件层验证目标的守卫模式权限；
- 删除两份 `authorizeTargets()`、授权 Map 和 `consumeAuthorization()`，不要用时间窗口跨越信任边界。

如果真实产品规则其实是“管理员可以强制代切无权限目标”，则必须先修改产品契约，再使用至少绑定 `{目标 UUID, 精确新模式, Cause.COMMAND, 单次操作标识}` 的一次性授权；选择器必须使用服务端实际解析结果，且只在命令确认执行时产生。两种规则不可继续混用。

巡检应在同一目标实体调度闭包内重新读取当前模式、判断当前模式权限、执行回退，并在事件完成后确认实际模式已变化；只有确认成功才发成功消息。插件自己的恢复操作需要明确、窄范围的内部标识，不能靠放宽所有 `PLUGIN` 事件实现。

### P1-02：F3+F4 的真实入口是专用数据包；当前架构靠一个未声明的副作用维持权限

**证据**

- README 声称 F3+F4 “实际会向服务器发送 `/gamemode <模式>` 命令”：`README.md:94-97`。
- `Listeners` 注释也把 F3+F4 归入玩家聊天命令，并在 `onPlayerCommand()` 中调用客户端权限同步：`src/main/java/com/modeguard/Listeners.java:12-17,40-55`。
- Lophine 26.1.2 实际包含 `ServerboundChangeGameModePacket`；`ServerGamePacketListenerImpl#handleChangeGameMode` 先检查 NMS GameMaster 权限或 Bukkit `minecraft.command.gamemode`，然后以 `PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER` 调用模式切换。它不创建 `/gamemode` 文本命令，也不经过 `PlayerCommandPreprocessEvent`。
- API 明确定义了 `PLUGIN`、`COMMAND`、`DEFAULT_GAMEMODE`、`HARDCORE_DEATH`、`GAMEMODE_SWITCHER` 和 `UNKNOWN` 六种 Cause；当前代码只识别 `DEFAULT_GAMEMODE`：`src/main/java/com/modeguard/Listeners.java:97-100`。
- 当前 F3+F4 之所以仍可能按模式权限工作，只是因为事件监听器错误地检查了所有新模式，而不是 `guarded-modes`。
- 20:08 的 `target/classes/Listeners.class` 和旧 JAR 都曾在事件里调用 `isGuarded(mode)`；21:41 后的当前源码/21:42 JAR 删除了它，同时引入临时目标授权。这是现存构建痕迹能够证明的行为回归，尽管没有 Git 历史可确认意图。

**影响**

- 注释、README、测试思路和真实协议入口不一致，后续维护者会在错误的层上修复问题。
- 如果只恢复 `if (!isGuarded(mode)) return`，F3+F4 的专用包已经被全局 `minecraft.command.gamemode=true` 放行，非守卫模式将不再检查 `modeguard.mode.<mode>`。
- 当前不区分 `HARDCORE_DEATH`，默认守卫 `SPECTATOR` 可能取消硬核死亡的系统模式转换。
- `COMMAND`、`PLUGIN`、`DEFAULT_GAMEMODE` 和 `GAMEMODE_SWITCHER` 的信任主体不同，不能共用“目标 UUID 两秒票据”或单一布尔分支。

**修复建议（P1）**

将事件策略改为显式 Cause 矩阵，至少包含：

- `GAMEMODE_SWITCHER`：始终检查当前玩家对精确新模式的逐模式权限；
- `COMMAND`：直接玩家/命令壳检查发起者；事件只做明确的目标策略，不接受泛化 TTL；
- `PLUGIN` / `UNKNOWN`：仅对 `guarded-modes` 实施目标权限保护，插件自身恢复操作使用窄范围内部上下文；
- `DEFAULT_GAMEMODE`：不得对守卫模式默认放行，见 P1-03；
- `HARDCORE_DEATH`：单独定义产品行为，不应偶然按普通插件调用处理。

应把该矩阵写成一个权威策略实现，命令、数据包事件和巡检复用同一决策结果，而不是复制字符串解析。

### P1-03：默认配置对 `DEFAULT_GAMEMODE` 完全放行，形成守卫模式权限窗口

**证据**

- `ignore-default-gamemode-cause` 默认是 `true`：`src/main/resources/config.yml:24-26`。
- 事件处理在读取新模式、判断 `guarded-modes` 和权限之前直接返回：`src/main/java/com/modeguard/Listeners.java:95-100`。
- README 将该 Cause 对应到加入、重生和 `force-gamemode`，并依赖之后的巡检修复：`README.md:150-152`。
- 巡检首次执行是在启用 5 秒后，之后默认每 30 秒：`src/main/java/com/modeguard/SweepTask.java:22-28`。
- 当前巡检还会因 P0-01 被事件层取消，所以默认 Cause 带来的违规模式可能根本不会被修复。

**影响**

只要世界/服务器默认模式被设为创造、旁观或冒险，缺少相应权限的玩家仍能先进入该模式。即使先修好巡检，最多 30 秒的创造窗口也足以拿取物品、飞行或改变世界，不符合“安全守卫”的定位。

**修复建议（P1）**

- 只对非守卫模式放行系统默认转换；守卫模式仍需同步权限判断。
- 如果某个世界确实需要系统强制守卫模式，应使用显式世界/场景策略，而不是对整个 Cause 全局 fail-open。
- 把“进入模式”作为安全边界即时处理，巡检只能是恢复和检测手段，不能承担正常授权链。

### P1-04：Folia 巡检在全局区域线程读取玩家状态，并在实体线程使用过期模式做权限判断

**证据**

- 定时任务运行在 `GlobalRegionScheduler`：`src/main/java/com/modeguard/SweepTask.java:22-28`。
- `sweep()` 在该全局任务里直接调用每个玩家的 `getGameMode()` 和 `hasPermission()`：`SweepTask.java:31-36`。
- 它之后才切到 `EntityScheduler`；实体闭包虽然重新判断“当前是否为某个守卫模式”，权限检查用的却是调度前捕获的 `guardedMode`：`SweepTask.java:38-45`。
- 本机 Lophine 26.1.2 的 `CraftPlayer#getGameMode` 直接读取 `ServerPlayer.gameMode`，没有跨线程快照或同步包装。因而当前全局读取不是一个有明确一致性保证的快照。
- 插件热加载时，`onEnable()` 也会在插件生命周期线程直接对全部在线玩家调用 `updateCommands()` 和反射发包，而不是切到各实体调度器：`src/main/java/com/modeguard/ModeGuardPlugin.java:48-52`。

**具体竞态**

全局任务看到玩家处于 `creative` 且无创造权限并排队；实体任务执行前，玩家已合法切到 `spectator` 且有旁观权限。闭包只确认“现在仍是某个守卫模式”，随后却检查旧的 `creative` 权限，于是会错误回退合法的旁观状态。反向变化也可能使非法状态漏过。

**修复建议（P1）**

- 全局任务只负责取得在线玩家引用并为每名玩家排实体任务；游戏模式读取、权限读取、当前模式与权限配对、回退和结果确认全部在同一个实体任务中完成。
- 不捕获调度前的模式用于调度后的权限判断。
- 热加载在线玩家刷新也应逐实体调度，并处理 retired 回调。
- 使用至少两个位于不同 Folia region 的玩家做真实运行验证；普通单线程 Paper 通过不能证明本项修复。

### P1-05：插件修改全局原版权限和客户端权限等级，却没有可逆、可观察的所有权边界

**证据**

- `plugin.yml` 把 `minecraft.command.gamemode` 声明为 `default: true`：`src/main/resources/plugin.yml:37-39`。
- `onEnable()` 又查找同名全局权限；如果已存在就直接改成 `PermissionDefault.TRUE`，否则自行新增：`src/main/java/com/modeguard/ModeGuardPlugin.java:150-164`。
- 插件没有保存之前的默认值；卸载时固定写回 `OP`：`ModeGuardPlugin.java:167-175`。
- 该全局权限正是 26.1.2 F3+F4 专用包处理器的服务端放行条件之一；因此它不是仅用于“显示命令树”的无害 UI 权限。
- `ClientPermissionSync` 给每个在线玩家发送客户端 Level 2 状态码 26，不看该玩家是否拥有任何 `modeguard.mode.*`：`src/main/java/com/modeguard/ClientPermissionSync.java:103-120`。
- 类注释明确承认这还会激活 F3+I 调试功能：`ClientPermissionSync.java:8-16`。
- 反射初始化和发包捕获所有 `Throwable` 且完全静默；失败后没有日志、指标或健康状态：`ClientPermissionSync.java:27-101,107-121`。
- `initialized`、`available` 和反射成员不是 `volatile`，而 `sync()` 可从不同玩家 region 线程调用；同步初始化结果没有安全发布保证。
- 模式事件监听器注册为 `LOWEST`：`src/main/java/com/modeguard/Listeners.java:95`。之后更高优先级的插件可以重新取消/放开该事件，ModeGuard 不再是最终守卫。

**影响**

- ModeGuard 越权拥有一个原版/全局命名空间权限；其他插件如果依赖该权限，会看到所有玩家都被授权。
- 插件停用时会把别的插件或服务端原先设置的 `false/true` 强行改成 `op`，不是状态恢复。
- 客户端被告知拥有 Level 2 UI 能力，但服务器端只靠一个脆弱、可被后续监听器覆盖的事件拒绝操作。
- 反射在精确 build.638 上一旦漂移，F3+F4 产品功能会无声消失；启用日志仍会声称功能可用。

本机 build.470 上，反射所寻找的 `CraftPlayer#getHandle`、`ServerPlayer.connection`、单参数 `send(Packet)` 和 `ClientboundEntityEventPacket(Entity, byte)` 均存在；此外服务端本身已有 `CraftPlayer#sendOpLevel(byte)` 实现。该结果说明当前反射在相近构建上可能工作，但不能替代 build.638 验收。F3+I 的 NBT 查询处理器在该服务端还会额外检查 NMS GameMaster 权限，因此本轮没有证据表明仅发客户端 Level 2 就能读取服务端 NBT；风险是扩大客户端功能面与维护/信任边界，而不是已证实的数据泄露。

**修复建议（P1）**

- 不要永久修改一个已存在全局权限的默认值；若专用包确实要求该权限，应使用范围明确、可撤销的玩家级权限附件，并保存/恢复所有权状态。
- 明确“谁应该看到 F3+F4”并只对这些玩家同步客户端状态；权限变化、加入、退出、插件停用都必须有对称更新。
- 客户端能力同步应使用受支持的服务端接口/适配层，按精确服务端版本做可观测初始化；失败至少记录一次明确告警。
- 修复静态状态的并发发布。
- 安全事件应在明确的高优先级执行，并测试与其他取消/解取消监听器的交互；不能把 `LOWEST` 当作最终守卫。

### P1-06：发布目录存在三个互不一致的实现，1.1.0 文件名对应的产品版本实际上不存在

**证据**

- `pom.xml`、源码 `plugin.yml` 和 README 都声明版本 1.0.0：`pom.xml:8-10`、`src/main/resources/plugin.yml:1-3`、`README.md:7`。
- `target/ModeGuard-1.1.0.jar` 的文件名声称 1.1.0，但其 `plugin.yml` 和 `META-INF/maven/.../pom.properties` 都是 1.0.0。
- 该所谓 1.1.0 JAR 还是旧实现：没有 `ClientPermissionSync`、目标临时授权和全局原版权限声明，默认配置只守卫 `CREATIVE`。
- 当前 `target/ModeGuard-1.0.0.jar` 含 8 个类并与当前源码关键行为一致，但缺少标准 Maven JAR 默认应有的 `META-INF/MANIFEST.MF` 和 Maven坐标元数据；它不是现有 `pom.xml` 所能直接证明来源的标准 Maven产物。
- 当前源码有 8 个 Java 文件，`target/classes` 只有 7 个类，缺少 `ClientPermissionSync.class`。
- `target/classes` 中 `GamemodeShell`、`Listeners`、`ModeGuardPlugin`、`ModePolicy` 与当前 1.0.0 JAR 均不同；Maven `inputFiles.lst` 也没有 `ClientPermissionSync.java`。
- 资源也不一致：`target/classes/plugin.yml` 是旧版本，不含全局 `minecraft.command.gamemode` 权限；`target/classes/config.yml` 却与当前源码相同。
- 文件时间显示源码/产物在同一天多次演化：20:08 的 classes、21:13 的客户端同步、21:41 的授权/监听修改、21:42 的 1.0.0 JAR。由于没有 Git，这些中间产物成了唯一的行为历史证据。

**影响**

- 运维人员按“最高版本号”选择 1.1.0 会部署更旧且功能不同的代码。
- 使用 `target/classes`、IDE 增量结果或重新只打包不编译，可能产生缺类或混合资源 JAR。
- 无法从版本号、Git 标签、Maven元数据或校验和回答“生产实际运行的是哪套策略”。对安全插件而言，这是发布完整性问题。

**修复建议（P1）**

- 在修复核心安全问题前冻结两个现存 JAR，不把任一文件视为正式发布物。
- 清理策略应在确认不需要旧物证后执行：构建必须从干净输出目录开始，只产生一个与 POM/plugin.yml/Git 标签一致的版本。
- 正式 JAR 应包含构建坐标、Git commit、目标服务端/API 版本，并生成 SHA-256；部署后从服务器实际加载 JAR 回读相同信息。
- 在 CI 中验证：JAR 内类集等于当前编译输出、`plugin.yml` 版本等于 POM、文件名版本等于内部版本、禁止多个候选发布 JAR 混在交付目录。

### P1-07：仓库无法按声明依赖做精确、可复现构建，也没有任何自动化安全回归测试

**证据**

- POM 依赖 `fun.bm.lophine:lophine-api:26.1.2.build.638-stable`，但未声明仓库；注释说明它来自外部本地仓库：`pom.xml:49-56`。
- 还依赖未固定内容的 `net.md-5:bungeecord-chat:1.13-SNAPSHOT`：`pom.xml:71-76`。
- README 构建命令依赖特定 Windows 绝对路径 `D:\bettertp (new)\...`：`README.md:187-194`。
- 仓库没有 Maven Wrapper、CI workflow、测试源码、依赖锁定、校验和或签名。
- 使用仓库 POM 执行离线 Maven `test` 已失败：缺少精确 Lophine build.638 与 `bungeecord-chat:1.13-SNAPSHOT`。
- 本机相近的 Lophine build.470 API 类版本为 Java 25（class 69）；用默认 JDK 21 无法读取。使用 JDK 25、`--release 21`、相近 API build.470 和对应运行库做近似 `javac` 编译可以通过并产出 Java 21 class，但这不是精确依赖构建。
- 旧 Maven JAR 的 manifest 也显示 `Build-Jdk-Spec: 25`，而 README 没有记录这一工具链要求。

**影响**

- 新环境无法确认源码是否能针对声明的 build.638 重新构建。
- Snapshot 和人工本地仓库使同版本可能产生不同字节码。
- P0-01 这种跨层回归没有测试拦截；README 甚至仍描述与实现相反的行为。

**修复建议（P1）**

- 提供可访问且固定的依赖仓库或把经过许可的精确 API 放入受校验的构建依赖供应链；不要依赖个人磁盘路径。
- 改用确定版本的 Bungee/Adventure API 坐标，补全真正需要的直接/传递依赖；如果 Lophine API 已覆盖相关签名，核实是否可以删除额外旧 Snapshot。
- 增加 Maven Wrapper 或等价锁定工具，并记录“JDK 25 编译、Java 21 输出”的真实要求。
- 至少建立策略单元测试、JAR 一致性测试和精确 Lophine 集成测试。核心测试矩阵见第 6 节。

### P2-08：代码和文档保留了原版已不支持的模式缩写/数字链，且 `/gm`、`*` 是孤儿入口

**证据**

- `ModePolicy.ALIASES` 将 `s/c/a/sp` 和 `0/1/2/3` 当作“原版接受”的参数：`src/main/java/com/modeguard/ModePolicy.java:14-19`。
- README 同样把它们列为“原版记号”：`README.md:55-64`。
- 命令通过检查后，壳把原始参数原样交给原版，没有把别名正规化：`src/main/java/com/modeguard/GamemodeShell.java:62-63,86-94`。
- Lophine 26.1.2 的原版 `GameModeArgument` 调用 `GameType.byName()`；该枚举只有 `survival`、`creative`、`adventure`、`spectator` 四个序列名，没有上述缩写/数字。
- 玩家预处理无条件拦截名为 `gm` 的命令：`src/main/java/com/modeguard/Listeners.java:46-50`；但 `plugin.yml` 没有声明命令或别名，README 也说唯一入口是原版 `/gamemode`：`README.md:43-45`。
- 两份 `authorizeTargets()` 特判 `*` 为全体玩家，但当前产品没有注册支持 `*` 的自有命令语法，参数最终仍交给原版玩家选择器：`GamemodeShell.java:66-83`、`Listeners.java:75-92`。

**影响**

- `/gamemode c` 会先通过 ModeGuard 的创造权限判断，随后被原版语法拒绝；功能文档是假的。
- `/gm` 如果被其他插件注册，ModeGuard 会按第一个参数恰好是否为 `s/c/a/sp/0..3` 干预一个与本产品无关的命令，甚至写入临时模式授权。
- `*`/非法选择器产生安全副作用但没有有效产品结果，是典型“内部链仍存在、产品功能不存在”。

**修复建议（P2）**

如果目标是“参数与原版完全一致”，只解析当前原版四个规范值，删除 `/gm` 和 `*` 的孤儿处理；如果确实要提供额外别名，应注册并拥有一个明确命令，在委托前正规化参数，并更新命令树/补全/帮助/测试，不要把半实现伪装成原版行为。

### P2-09：配置缺少语义验证，错误配置会静默降级、禁用或让调度器异常

**证据**

- `guarded-modes` 接受任意非空字符串，只做大写转换，不验证是否为真实 `GameMode`：`src/main/java/com/modeguard/Config.java:22-27`。
- 非法 `revert-to` 静默回退到 `SURVIVAL`，没有日志：`Config.java:33-41`。
- 没有阻止 `revert-to` 本身也位于守卫列表且玩家没有该模式权限。
- `sweep-interval-seconds` 只取非负数：`Config.java:30-31`；调度时直接计算 `20L * seconds`，极大值可溢出为非正周期并使启用失败：`src/main/java/com/modeguard/SweepTask.java:25-28`。
- 当前事件忽略守卫列表，因此把列表设空并不能按文档关闭事件守卫；这一点属于 P0/P1 架构缺陷的配置表现。

**修复建议（P2）**

启用时完整验证配置并打印规范化结果：只接受真实模式；拒绝或明确处理回退模式与守卫模式冲突；限制巡检周期到安全范围并用 `Math.multiplyExact`/上界检查；非法安全配置应 fail closed，而不是静默采用另一个值。

### P2-10：生命周期和诊断大量吞错，启用日志会报告未必存在的功能

**证据**

- `installShell()` 可以重试、缺失或捕获异常后继续，但 `onEnable()` 最终固定记录“`/gamemode` 已套壳”：`src/main/java/com/modeguard/ModeGuardPlugin.java:54-56,78-130`。
- 客户端同步捕获所有错误且不记录：`ClientPermissionSync.java:98-100,120-121`。
- 权限恢复捕获所有错误且不记录：`ModeGuardPlugin.java:167-175`。
- 延迟安装壳成功后没有再次为已经在线的玩家刷新命令树；刷新只发生在初次 `onEnable()` 和 Join：`ModeGuardPlugin.java:42-52`、`Listeners.java:27-38`。
- 停用时没有刷新玩家命令树，也没有把客户端权限等级恢复为真实等级；只改默认权限和命令表：`ModeGuardPlugin.java:59-63`。
- 代码试图兼容“插件重载”，但跨类加载器重载时旧 `GamemodeShell` 不是新类加载器中的 `instanceof GamemodeShell`；新壳可能把旧壳保存为 original，卸载时再恢复旧插件对象：`ModeGuardPlugin.java:83-86,133-147`。

**影响**

运行日志无法作为安全状态证据；反射、命令壳、权限恢复中的关键失败可能只留下功能失效或残留状态。插件重载后的旧对象链还可能阻止类加载器回收。

**修复建议（P2）**

- 为壳安装、命名空间委托、客户端同步和权限恢复维护明确状态，并在启用摘要中报告真实结果。
- 对一次性预期兼容分支限频记录错误，不捕获后完全静默。
- 壳安装/卸载、权限和客户端能力都采用对称生命周期；无法安全支持热重载时明确拒绝，而不是做不完整兼容。

### P3-11：策略逻辑重复，LuckPerms softdepend 与反射实现增加了无效维护面

**证据**

- `authorizeTargets()` 在 `GamemodeShell` 和 `Listeners` 中完整复制，已经共同复制了同一安全错误：`GamemodeShell.java:66-83`、`Listeners.java:75-92`。
- 两个命令入口分别手工拆分原始参数、判断 self/others、写授权，再依赖第三个事件入口补逻辑，没有单一策略对象。
- `softdepend: LuckPerms` 存在，但源码没有任何 LuckPerms API 引用；实际只使用 Bukkit `hasPermission`：`src/main/resources/plugin.yml:9-10`、`src/main/java/com/modeguard/ModePolicy.java:41-44`。
- `ClientPermissionSync` 通过宽泛反射查字段、单参数 `send` 方法和二参数构造器；当前相近服务端已有更直接的内部 `sendOpLevel(byte)`，但项目没有稳定适配层或精确版本测试。

**影响**

这些不是独立提权漏洞，但会持续制造策略漂移、误导依赖关系和版本兼容风险。当前 P0 正是重复入口无法共同保持不变量的结果。

**修复建议（P3）**

把“解析请求、识别真实入口/Cause、验证发起者、验证目标、执行/恢复”收敛到一个策略服务；入口适配器只负责把真实上下文传入。若 LuckPerms 只是推荐的权限管理器而非集成依赖，删除 softdepend 并在文档中称其为可选运维工具。

## 4. 遗留功能链与死代码结论

本轮没有发现完全不可达的 Java 类；8 个当前源码类均能从插件入口或其他类找到引用。但发现了多条“内部仍互相引用、对应产品能力已经不存在或真实入口已变化”的遗留链：

| 链路 | 代码/文档状态 | 产品现实 | 结论 |
|---|---|---|---|
| F3+F4 -> `/gamemode` -> `PlayerCommandPreprocessEvent` | README、监听器注释、命令内 `ClientPermissionSync.sync()` 仍按文本命令描述 | 26.1.2 使用专用 `ServerboundChangeGameModePacket` 和 `GAMEMODE_SWITCHER` Cause | **旧协议假设，命令拦截这一段对 F3+F4 已不存在** |
| `s/c/a/sp/0/1/2/3` -> ModePolicy -> 原版委托 | 权限解析和 README 都宣称支持 | 参数未正规化，当前原版只接受四个全名 | **完整内部引用存在，最终功能无效** |
| `*` -> 给所有目标授权 -> 原版委托 | 两份目标解析代码都支持 | 产品没有自己的 `*` 语法，原版目标参数不以此表示全体 | **无效功能链，且保留安全副作用** |
| `/gm` -> 玩家预处理 | 监听器硬编码拦截 | 插件未注册 `/gm`，README 声称唯一入口为 `/gamemode` | **孤儿钩子；只会与外部命令冲突** |
| `target/ModeGuard-1.1.0.jar` | 文件名和发布目录暗示 1.1.0 产品 | 内部版本、POM属性均为 1.0.0，行为也是旧实现 | **不存在的发布版本标签** |
| `target/classes` -> Maven 打包 | 目录和 Maven status 暗示当前编译结果 | 缺 1 个类、4 个核心类与当前源码/JAR不同、资源混合 | **陈旧中间产物链** |
| LuckPerms softdepend | 插件元数据声明加载关系 | 没有 API 集成，只依赖通用 Bukkit 权限 | **冗余依赖元数据，不是实际集成功能** |

特别注意：旧 `target/classes`/旧 JAR 中曾有正确的 `isGuarded(mode)` 事件范围判断，但直接恢复它仍不完整，因为当前 26.1.2 的 F3+F4 专用包需要单独的全模式权限分支。遗留代码只能用于解释回归，不能当作可直接回滚的安全版本。

## 5. 已核查但未发现问题的范围

- 源码没有数据库、文件持久化、反序列化、HTTP/Socket、外部进程、原生库加载或凭据处理入口。
- 未发现硬编码密码、Token、私钥或 API Key。`token` 的唯一匹配是普通参数变量名。
- JAR 没有打包第三方依赖类，依赖均声明为 `provided`；本轮未发现隐藏的供应链载荷。
- 两个 JAR 都包含 MIT `META-INF/LICENSE`。
- 当前 `ModeGuard-1.0.0.jar` 的核心缺陷与源码字节码一致，不是只存在于未发布源码中的猜测。
- 本机相近 Lophine 26.1.2 上，客户端权限同步所需反射表面存在；没有把“反射必然失败”作为结论。

这些结论不抵消前述权限和发布阻断项。

## 6. 建议修复顺序与验收门槛

### 阶段 0：阻断错误交付

1. 不部署现有 1.0.0/1.1.0 JAR；明确标记它们为审计物证而非候选发布。
2. 决定代切规则：目标是否必须拥有目标模式权限。按现有 README，答案应为“守卫模式必须”。
3. 在修复分支中先写能复现 P0-01 的测试，再删除/重构泛化授权。

### 阶段 1：重建权威策略

1. 用 Cause 矩阵区分 `GAMEMODE_SWITCHER`、`COMMAND`、`PLUGIN/UNKNOWN`、`DEFAULT_GAMEMODE`、`HARDCORE_DEATH`。
2. `GAMEMODE_SWITCHER` 对全部模式做当前玩家逐模式权限检查；其他程序化入口只按明确的 `guarded-modes` 目标策略处理。
3. 去掉不绑定模式/原因/操作的 2 秒 UUID 通行证；不要复制选择器解析。
4. 巡检在目标实体线程内完成读取、判断、回退和结果确认，且插件自己的恢复上下文必须窄范围、一次性。

### 阶段 2：收紧原版权限和客户端状态

1. 不覆盖全局权限默认值；使用可追踪、可撤销的玩家级状态或受支持协议接口。
2. 对加入、权限变化、在线热加载、退出和停用提供对称同步。
3. 让壳安装和客户端同步失败可观测；安全关键层不可用时应明确 fail closed 或拒绝启用。

### 阶段 3：恢复可复现发布

1. 固定 JDK、Maven、精确 API 和所有依赖坐标；补 Maven Wrapper/CI。
2. 从干净目录构建唯一版本；校验文件名、POM、plugin.yml、Git commit、类集和资源一致。
3. 生成并发布 SHA-256；从实际测试服插件目录回读 JAR 再校验。

### 必须覆盖的自动化矩阵

至少覆盖以下组合，而不是只测“OP 能切创造”：

- 发起者：无权限、仅目标模式权限、仅 others、两者都有、控制台/RCON；
- 目标：有/无目标模式权限，有/无生存权限；
- 新模式：四种模式，守卫/非守卫，回退模式；
- Cause：`COMMAND`、`GAMEMODE_SWITCHER`、`PLUGIN`、`DEFAULT_GAMEMODE`、`HARDCORE_DEATH`、`UNKNOWN`；
- 目标语法：自己、精确名字、`@s`、`@a`、带过滤器/limit 的选择器、无效选择器、过多参数；
- 状态变化：命令执行前后撤权、实体任务排队超过 2 秒、模式在排队期间变化、玩家退出/迁区；
- 生命周期：冷启动、已有在线玩家时热加载、正常停用、再次启用；
- 多插件：较高事件优先级取消/解取消，其他插件 `setGameMode`；
- Folia：至少两名玩家位于不同 region，巡检和多目标命令同时发生。

核心断言必须读取最终 `player.getGameMode()`，不能只断言命令返回值或聊天消息。

## 7. 本轮验证记录

| 验证项 | 结果 | 说明 |
|---|---|---|
| 全量源码/资源/构建配置静态审计 | PASS | 8 个 Java 文件、2 个 YAML、POM、README、LICENSE 全部读取并追踪引用 |
| 当前 1.0.0 JAR 字节码与资源核查 | PASS | 关键授权、事件、巡检和客户端同步行为与当前源码一致 |
| 旧 1.1.0 JAR / target/classes 差异核查 | PASS | 确认内部版本错误、旧实现和混合中间产物 |
| Git 历史审计 | NOT RUN | 当前目录及父路径不是 Git 仓库，没有 `.git` 可审 |
| 精确 Maven `test` | FAIL | 缺 `lophine-api:26.1.2.build.638-stable` 与 `bungeecord-chat:1.13-SNAPSHOT` |
| 相近 API 语法/API 编译 | PASS（非正式） | JDK 25 + `--release 21` + Lophine 26.1.2 build.470 及对应库编译通过；不能代替 build.638 |
| 单元/集成测试 | NOT RUN | 仓库没有测试源码或测试框架 |
| 真实 Lophine build.638 启动 | NOT RUN | 精确服务端/API 不在当前仓库或本机依赖中 |
| 真实玩家、F3+F4、LuckPerms、RCON、跨 region 验收 | NOT RUN | 本轮没有启动服务器或连接客户端；代码/字节码结论不冒充运行验收 |

## 8. 最终优先级

1. **P0**：修复目标授权绕过、事件检查全部模式、巡检被自身取消及虚假成功消息；在完成前禁止发布。
2. **P1**：按真实 `GAMEMODE_SWITCHER` 数据包和完整 Cause 矩阵重构策略；同时修复默认 Cause fail-open。
3. **P1**：把所有玩家状态读取/判断移到目标实体线程，消除捕获旧模式的 TOCTOU。
4. **P1**：取消对全局原版权限的不可逆覆盖，建立可观察、对称的客户端能力生命周期。
5. **P1**：重建唯一、可复现、有内部版本和校验和的发布物；删除“1.1.0 文件名/1.0.0 内容”风险。
6. **P2**：删除或完整实现缩写、数字、`/gm`、`*` 等遗留链；增加严格配置验证和诊断。
7. **P3**：收敛重复策略、去除无实际 API 集成的 softdepend，建立明确的服务端适配层。

