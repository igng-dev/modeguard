# mc模式切换插件（ModeGuard / modeguard）· 项目 Agent 规范
> 只写本仓库与设备级规范的差异。Git 纪律、worktree、冲突处理见 `~/.qoder/coder-rules/global-rules.md`。

Collaboration: solo
Default branch: main
Integration: direct-after-validation
Release: tag + Actions（`.github/workflows/` 1 个）
Worktree: `~/项目/.wt/mc模式切换插件/<slug>`

## 这是什么
Minecraft 游戏模式切换插件，Maven 构建（`pom.xml`）。

## 现状（2026-09-27 实测，必须先处理再开发）
- 仓库只有 **1 个提交**，工作区却有 **19 个未提交文件**，等于基本没入库。
- Agent 进入本仓库先报告该事实；**不得** stash / reset / clean 去"清理"。要开工就先把存量整理成一个提交（需你确认），或明确废弃。

## 验证命令
- `mvn -q clean test package`（Maven 标准生命周期）。本机没有可用 Maven 时报告缺口，不得跳过验证。

## 集成与发布
- 集成前 `git fetch origin --prune`；`origin/main` 前进时 `rebase origin/main` 并重跑验证。禁止 `git pull`、`git push --force`。
- Agent 不得打 tag、不得创建 Release、不得把 jar 放进生产 `plugins/`，除非你明确要求。
