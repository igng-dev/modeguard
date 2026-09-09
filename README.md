# ModeGuard 使用说明

> GitHub 仓库：`IGNGserver/modeguard`（私有仓库）
>
> 提交到 `main` 或创建 Pull Request 时，GitHub Actions 会使用 JDK 25 执行测试、构建和发布产物校验。


ModeGuard 给原版 `/gamemode` 命令套了一层壳：**每个游戏模式对应一个独立权限节点**，
OP 默认拥有全部权限，其余按人由 LuckPerms 分发；壳之外还有事件兜底与巡检，堵住绕壳路径。

- 适用服务端：Lophine 26.1.2（Luminol / Folia 系分叉），`folia-supported: true`
- 版本：1.0.1 ｜ 许可证：MIT

---

## 1. 安装

```text
1. 把 ModeGuard-1.0.1.jar 复制到服务端 plugins/ 目录
2. 启动（或重启）服务端
3. 首次启动会自动生成 plugins/ModeGuard/config.yml（可修改后重启生效）
4. 可选安装 LuckPerms，用于按人发放/回收权限；ModeGuard 本身只使用 Bukkit 权限 API
```

> 构建产物：`target/ModeGuard-1.0.1.jar`，旁边的 `.sha256` 是校验文件。

---

## 2. 权限模型

| 权限节点 | 作用 | 默认 |
|---|---|---|
| `modeguard.admin` | 聚合权限，包含下方全部节点 | **OP**（`default: op`） |
| `modeguard.mode.survival` | 允许使用生存模式 | 无 |
| `modeguard.mode.spectator` | 允许使用旁观模式 | 无 |
| `modeguard.mode.adventure` | 允许使用冒险模式 | 无 |
| `modeguard.mode.creative` | 允许使用创造模式 | 无 |
| `modeguard.others` | 允许代切他人（`/gamemode <模式> <目标>`） | 无 |

**继承关系**：OP 默认持有 `modeguard.admin`，因此自动获得全部五个子节点。
控制台 / RCON 同 OP 处理。

**精细调整**：单个模式节点默认不授予任何人。想给非 OP 单发某个模式、或收走某个 OP 的创造，
用 LuckPerms 显式设置即可（显式 `false` 会覆盖 `admin` 的继承）。

---

## 3. 命令详解（核心）

唯一命令入口是原版 `/gamemode`（已被壳替换）。**参数格式与原版完全一致**，区别只在权限判定。

### 3.1 命令格式

```text
/gamemode <模式>            # 切换自己的模式
/gamemode <模式> <目标>      # 切换其他玩家（或多个目标）的模式
/gamemode                   # 无参数：透传原版，显示用法提示
```

### 3.2 模式参数对照表（与原版一致，使用小写）

| 输入 | 对应模式 | 所需权限 |
|---|---|---|
| `survival` | 生存 | `modeguard.mode.survival` |
| `creative` | 创造 | `modeguard.mode.creative` |
| `adventure` | 冒险 | `modeguard.mode.adventure` |
| `spectator` | 旁观 | `modeguard.mode.spectator` |

> 当前 Lophine/Minecraft 版本的原版解析只接受四个完整模式名；缩写和数字会被**原样透传给原版**并由原版提示错误。

### 3.3 执行流程（以 `/gamemode creative` 为例）

```text
玩家输入 /gamemode creative
        │
        ▼
壳解析出目标模式 = creative
        │
        ├── 玩家没有 modeguard.mode.creative ──► 取消执行，提示：
        │        "你没有权限使用 creative 模式（需要权限 modeguard.mode.creative）"
        │
        └── 玩家有权限 ──► 参数原样交给原版命令执行
                             原版结果（成功/失败消息）原样返回给玩家
```

目标玩家进入配置中的守卫模式时，还会在 `PlayerGameModeChangeEvent` 中即时检查目标自己的模式权限；
不使用跨事件的临时授权票据。

### 3.4 代切他人（`/gamemode <模式> <目标>`）

```text
/gamemode creative Steve        # 把 Steve 切成创造
/gamemode spectator @a          # 把所有在线玩家切成旁观
```

额外要求：执行者除了对应模式权限，还必须持有 `modeguard.others`，
否则提示 "你没有权限切换其他玩家的模式（需要权限 modeguard.others）"。

即使执行者有权限，**目标玩家进入守卫模式（默认创造）时也必须自己有权限**——
这是事件兜底（见第 6 节）的最终判定，控制台也无法强塞。非守卫模式沿用原版的逐目标执行语义。
多目标选择器也按原版逐目标执行：守卫事件会逐名判断，因此可能出现部分目标成功、部分目标被拒绝，
不会把整个选择器扩展成插件自定义的原子事务。

### 3.5 客户端 F3+F4 切换器

Lophine 26.1.2 中，F3+F4 使用独立的 `ServerboundChangeGameModePacket`，不经过文本命令事件。
服务端原生权限允许该入口后，会产生 `GAMEMODE_SWITCHER` 模式变更事件；ModeGuard 对四种模式都检查
`modeguard.mode.<mode>`。ModeGuard 不再修改全局 `minecraft.command.gamemode` 默认权限，也不伪造客户端 Level 2
权限包，因此不会替其他插件决定谁应看到该客户端功能。需要为非原生授权用户开放 F3+F4 时，先按
`NEEDS_SOL_REVIEW.md` R-01 设计并验证适配层。

### 3.6 无权限时的表现汇总

| 场景 | 表现 |
|---|---|
| 无对应模式权限 | 命令被取消，收到中文拒绝提示 |
| 代切他人但无 `modeguard.others` | 命令被取消，收到代切拒绝提示 |
| 参数无法识别 / 无参数 | 透传原版，收到原版用法/报错 |
| 有权限 | 与纯原版表现完全一致 |

---

## 4. LuckPerms 配置示例（每条都有解释）

```text
# 给某玩家单独发放创造权限（用于"有些管理需要，有些无需"）
/lp user <玩家名> permission set modeguard.mode.creative true

# 收走某 OP 的创造：显式 false 覆盖 modeguard.admin 的继承，即时生效
/lp user <玩家名> permission set modeguard.mode.creative false

# 收走某 OP 的全部模式权限（连旁观、生存都用不了 /gamemode）
/lp user <玩家名> permission set modeguard.admin false

# 只允许旁观（巡视、观战场景）
/lp user <玩家名> permission set modeguard.mode.spectator true

# 允许代切他人
/lp user <玩家名> permission set modeguard.others true

# 给控制台 / RCON 授权（默认已随 OP 拥有，这里用于兜底确认）
/lp console permission set modeguard.admin true

# 按群组批量分发
/lp group <组名> permission set modeguard.mode.creative true

# 查询某玩家当前权限
/lp user <玩家名> permission info

# 删除某条显式权限（恢复为默认继承）
/lp user <玩家名> permission unset modeguard.mode.creative
```

**即时生效**：`hasPermission` 实时查询，改完立刻生效，无需重载插件。
正在使用被回收权限模式的玩家，会在下一次巡检（默认 30 秒内）被强制拉回生存。

---

## 5. 配置文件（`plugins/ModeGuard/config.yml`）

| 配置项 | 默认 | 详细说明 |
|---|---|---|
| `guarded-modes` | `[CREATIVE, SPECTATOR, ADVENTURE]` | 兜底守卫的模式列表。目标玩家进入这些模式时必须持有对应权限（`modeguard.mode.<小写名>`），否则事件被取消 / 巡检拉回。默认保护创造、旁观与冒险模式；生存模式作为基础拉回模式无需加入 |
| `ignore-default-gamemode-cause` | `true` | 仅放行非守卫模式的默认模式系统变更；进入 guarded-modes 仍即时检查权限 |
| `sweep-interval-seconds` | `30` | 巡检间隔（0-86400 秒）。周期性检查并把"无权限却处于守卫模式"的玩家强制拉回；设为 `0` 关闭巡检 |
| `revert-to` | `SURVIVAL` | 巡检强制拉回的目标模式，不能同时出现在 `guarded-modes` 中 |
| `messages.denied-mode` | 中文 | 模式权限拒绝提示，`%mode%` 替换为模式名 |
| `messages.denied-others` | 中文 | 代切权限拒绝提示 |
| `messages.command-layer-unavailable` | 中文 | 命令壳未就绪而无条件安全拒绝 `COMMAND` 变更时的提示 |
| `messages.sweep-reverted` | 中文 | 巡检拉回提示，`%mode%`、`%revert%` 为占位符 |

> 配置文件改动需**重启服务端**生效。非法模式、回退冲突和越界巡检周期会阻止插件正常启用，不会静默降级。

---

## 6. 工作原理

三层结构 + 巡检，全部按 Folia 线程模型实现（不使用 `Bukkit.getScheduler()`）。

| 层 | 机制 | 覆盖路径 |
|---|---|---|
| 层 1 命令表壳 | 用 `GamemodeShell` 替换命令表中的 `gamemode` 条目，权限通过后委托未替换的 `minecraft:gamemode` 原版节点 | 控制台 / RCON / 插件 `dispatchCommand("gamemode ...")` |
| 层 2 玩家拦截 | `PlayerCommandPreprocessEvent`，只挡不转：无权限取消并提示，有权限放行原版（兼容 `/gamemode` 与 `/minecraft:gamemode`） | 玩家文本命令 |
| 控制台文本拦截 | `ServerCommandEvent`，校验控制台/RCON 的模式和代切权限 | 控制台/RCON 的 `minecraft:gamemode` |
| 层 3 事件兜底 | `PlayerGameModeChangeEvent` 按 Cause 矩阵检查；F3+F4 对四种模式检查，程序化入口保护守卫模式 | F3+F4、`/execute` 嵌套、命令方块、其他插件 `setGameMode` |
| 巡检 | `GlobalRegionScheduler` 定时 + 各玩家 `EntityScheduler` 执行 | NMS 直改、撤权后未离开等漏网场景 |

硬核死亡产生的 `HARDCORE_DEATH → SPECTATOR` 属于原版生命周期：成功事件会给玩家写入
ModeGuard 私有持久标记，巡检只豁免仍在硬核服务器中且仍处于旁观模式的该玩家；任何后续成功的
其他模式变更都会清除标记。这样重启后也不会把硬核死亡玩家错误恢复为生存。

**委托防递归**：命令表是 Brigadier 转发 Map（`BukkitBrigForwardingMap`），
替换 `gamemode` 根节点后，直接调用原版 `VanillaCommandWrapper` 会经 Brigadier 重新分发回壳自身，
造成无限递归。因此壳的委托一律走 **`minecraft:gamemode` 命名空间原版节点**。

---

## 7. 已知限制与说明

1. 精确 Lophine build.638 上的加载、RCON、巡检、Cause 事件矩阵和跨 region 已完成隔离验证；**真实 Mojang 客户端 F3+F4 和标准玩家 LuckPerms 登录链仍需发布前联调**，Bot/代理夹具不能替代该验收
2. LuckPerms 是可选权限管理器；没有它时按 Bukkit 默认权限生效（OP 拥有 `modeguard.admin`，其他人默认无模式权限）
3. ModeGuard 不支持插件热重载；检测到旧类加载器留下的壳时会拒绝嵌套包装，请完整重启服务端
4. `modeguard.others` 保证直接 `/gamemode <模式> <目标>`；`/execute ... run gamemode ...` 的 Bukkit 模式事件不携带原始发起者，只能执行目标守卫权限，详见 `NEEDS_SOL_REVIEW.md` R-03
5. 同 JVM 内的其他插件是受信任代码；主动在同级/后续事件中解取消或直接调用 NMS 的插件可绕过 Bukkit 事件守卫，详见 `NEEDS_SOL_REVIEW.md` R-04

---

## 8. 构建

要求：JDK 25（不接受其他主版本；产出 Java 21 class，精确编译 API 为
`26.1.2.build.638-stable`，服务端 API 运行时提供）。

```sh
./scripts/build-release.sh
```

脚本使用固定版本 Maven wrapper，执行 `clean verify`、单元测试、JAR 类集/资源/版本/目标 API
一致性校验，并生成 `target/ModeGuard-1.0.1.jar.sha256`。归档时间固定以保证相同源码可复现构建；
产物内含 `META-INF/LICENSE`（MIT）。

---

## 9. 快速联调（逐步验证）

```text
1. 用目标 Lophine 26.1.2 服务端启动测试服
2. 客户端进服，OP 账号：
     /gamemode creative        → 应成功（OP 默认全权限）
     /gamemode spectator       → 应成功
3. 控制台执行：
     lp user <OP名> permission set modeguard.mode.creative false
   客户端再试：
     /gamemode creative        → 应被拒绝，提示缺少权限
4. 控制台执行：
     lp user <OP名> permission set modeguard.mode.creative true
   再试 /gamemode creative     → 应恢复成功
5. 普通玩家（无任何授权）：
     /gamemode spectator       → 应被拒绝
6. 绕壳路径验证：
     /execute as @s run gamemode creative   → 仍应被事件兜底拦截
7. 若服务端原生权限允许 F3+F4，分别验证四种模式权限；确认事件 Cause 为 `GAMEMODE_SWITCHER`
```

---

## 10. 许可证

[MIT](LICENSE) — Copyright (c) 2026 ModeGuard Contributors
