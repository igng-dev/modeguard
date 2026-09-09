# ModeGuard 待更强模型评审

本文件只记录当前不能在不改变核心产品契约的前提下高置信决定的事项。当前实现已经采取安全、可回滚的保守边界；这些事项确认前，不应把客户端联调结果或插件 JAR 宣称为完整发布验收。

## R-01：F3+F4 的产品授权与客户端能力同步

已确认：精确 Lophine `26.1.2-638-ver/26.1.2@da005b1` 的 F3+F4 入口是 `ServerboundChangeGameModePacket`，处理器先检查 `minecraft.command.gamemode`，再以 `PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER` 进入模式切换，不是 `/gamemode` 文本命令。build.638 隔离事件验证已确认 ModeGuard 对该 Cause 的四种模式全部检查 `modeguard.mode.<mode>`。

本轮移除了两项跨边界实现：

- 不再把全局 `minecraft.command.gamemode` 的默认权限改为 `TRUE`；
- 不再通过 NMS 反射给所有玩家伪造客户端 Level 2 权限包（该包还会扩大 F3+I 等客户端能力）。

因此，F3+F4 只有在服务端原生权限系统允许该数据包入口时才会到达事件策略；直接 `/gamemode` 和事件兜底仍受 ModeGuard 保护。内置 Bot 没有真实客户端 UI，也使用禁用模式变更的 `ServerBotGameMode`，所以不能替代真实 F3+F4 验收。需要产品/平台专家决定：ModeGuard 是否应该让“拥有某些 modeguard 权限但没有原版 gamemode 权限”的玩家看到并使用 F3+F4；若要支持，应选定 Lophine 精确版本的受支持适配层、按玩家同步的权限映射、权限变更通知和停用恢复协议，不能恢复旧的全局默认权限或无条件 Level 2 伪造。

## R-02：命令表壳的跨内核兼容性

当前仍通过服务端命令表中的 `gamemode` 根节点做委托，并持有未替换的 `minecraft:gamemode` 原版节点；直接替换命名空间转发节点会在 Lophine 中递归，因此命名空间文本入口由 `ServerCommandEvent`/玩家事件校验。该方案针对当前 Lophine 运行时，不是 Bukkit 稳定 API。壳不可用时事件层会无条件拒绝无法确认原始发起者的 `COMMAND`。

精确 build.638 冷启动已确认 `BukkitBrigForwardingMap` 壳 READY；真实 RCON 网络协议已验证 root 命令、原版参数报错和带目标的成功切换，未出现递归。因此 build.638 不再是未验证项；本条只保留“其他内核/其他版本”的兼容性边界。若要支持多个内核，应另行设计版本化适配层，不要继续扩展宽泛反射或命令表猜测。

## R-03：间接 `COMMAND` 的原始发起者边界

`PlayerGameModeChangeEvent` 的 `COMMAND` Cause 不携带原始命令源。直接 `/gamemode`、`/minecraft:gamemode`、控制台/RCON 和普通 `dispatchCommand("gamemode ...")` 由文本入口或命令壳检查发起者；但 `/execute ... run gamemode ...` 等 Brigadier 内部嵌套只会到达目标玩家事件。因此当前能可靠保证的是“目标进入守卫模式必须有目标权限”，不能从该事件证明最初执行者持有 `modeguard.others`。当前文档已把 `modeguard.others` 限定为直接 `/gamemode <模式> <目标>`。

如果产品要求撤销某个 OP 的 `modeguard.others` 后连 `/execute` 也不能代切，必须在精确 Lophine Brigadier 源上下文中增加版本化检查，或限制该账号的原版 `/execute` 权限；不能靠字符串搜索嵌套命令或给目标发临时票据实现。

## R-04：其他插件在事件优先级上的冲突

ModeGuard 监听器已提升到 `HIGHEST`，遵循 Bukkit 事件约定不在 `MONITOR` 修改事件。精确 build.638 冲突夹具已实证：后注册的同级 `HIGHEST` 监听器可以把 ModeGuard 的取消重新改为未取消；已取消事件也会在 `ignoreCancelled=true` 的 ModeGuard 之前/之后按注册顺序表现。Bukkit API 没有通用的“最终且不可再改”守卫接口，而在 `MONITOR` 修改事件仍违反约定且无法阻止更后注册的插件。

因此本条的默认解法是把同服的其他插件视为受信任代码，并把主动解取消/绕过 Bukkit API 的插件列为不兼容；这不是能在 ModeGuard 单个事件监听器中修复的漏洞。只有当产品要求对抗同 JVM 的其他插件时，才需要额外开发精确内核扩展/绕过检测；那是新的信任模型，不应作为本轮默认补丁。
