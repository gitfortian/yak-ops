# 商业版预研：ToolGroup 与领域 profile

Status: 商业版预研/设计

Last updated: 2026-11-23

Scope: 商业版多域（data-sync / modeling / workflow / datasource / alert）的
工具分组与领域 profile。

## 1. 背景

- 当前单域 Agent 已暴露 20+ 工具（REST 操作、PTC、workspace、memory、
  时间工具与框架内部工具），全部在 `basic` 组；
- `check_tool_inventory` 只告警，不阻断（`tools/validation.py:119-134`）；
- 商业版覆盖多个平台模块后工具数会继续增长，schema token 和选错工具概率
  都会上升；
- 触发条件：接入第二个业务域之前必须完成本项。

## 2. 方案

1. 定义 `ToolGroup`：
   - `basic`：数据同步读写 + 数据源目录 + PTC + workspace + memory +
     时间工具，永远激活；
   - 非 basic：`workflow`、`datasource`、`alert`、`modeling`，有对应
     operations 时再建；
   - 每个非 basic 组必须有 `description` 和 `instructions`；
2. `reset_tools` 由 AgentScope 在存在非 basic 组时自动注册；system prompt
   增加“何时激活哪个域”的简短规则；
3. 领域 profile：按工作空间/租户/配置决定启用哪些组，默认只启用 `basic`；
   不要一次性把全部域暴露给所有项目；
4. 工具数/schema token 按组统计；`basic` 组保持尽量小（目标 ≤ 20，当前已
   超过，需要结合工具裁剪评估）；
5. 测试：组注册、激活/取消、重名、审计、schema 增量；
6. 文档：新增工具时同时更新 `operations.yaml`、`agent-allowlist.yaml`、
   README 工具表，并跑契约校验。

## 3. 验收

- 第二个业务域接入时，模型默认只看到 `basic` 组；
- 激活某领域后只增加该组工具，切换不产生重名或权限泄漏；
- 审计记录每次激活/切换与工具调用；
- 组切换不破坏 SSE、HITL、会话恢复和契约校验。

## 4. 依赖与边界

- 扩大工具面和沙箱使用前，必须先完成 PTC 沙箱与凭证边界硬化：凭证由宿主
  代理注入，脚本不可读取宿主配置或用户 sessionId；
- ToolGroup 只做工具可见性分组，不授予权限；权限仍由 `risk`、HITL 和沙箱
  决定。