# yak-ops-agent 执行计划

Last updated: 2026-11-23

Scope: `yak-ops-agent`（AgentScope 2.0.12）

本文件是当前执行顺序的唯一来源。每项的现象、影响、建议动作和源码依据在
[optimization/backlog.md](optimization/backlog.md)。长期工作纪律见
[DISCIPLINE.md](DISCIPLINE.md)。

排序原则：先修影响写路径/安全的小问题，再完成前端联调依赖的服务契约，
最后做上下文与工具质量；P2 按触发条件启动，不占前排。

## 1. 已完成（不再排期）

| 项 | 结果 |
| --- | --- |
| Review P1 #2：PTC 代理写绕过 | Host 代理只放行只读 GET/HEAD 和 preview POST；写方法直接 403 |
| Review P1 #3：工作空间只在创建时校验 | 每次请求重新校验；`GET /projects/{code}` fail-closed |
| Review P2 #4：删除运行中会话 | busy 时返回 409，避免 worker 删除后继续持久化 |
| Review P2 #5：身份 fallback | 移除 `u-{id}-na`；无 `createTime` 的会话仅进程内可用、不落盘 |
| #1888：会话错误契约 | `service/errors.py` 领域异常 + `api/errors.py` 单一 HTTP 映射 + 中文文案 + `HTTPStatus` |
| #1888：启动入口 | 恢复 `python -m yak_agent.server` |
| #1888：认证清理 | 只保留 token/session_id；删除 username/password 死代码和 SDK 注入 |
| 模块重构 | `agent/`、`api/`、`service/`、`tools/`、`ptc/` 拆分 |
| 前端事件适配 | thinking/progress/tool delta/usage/reply_end + 活动时间线 |
| Particle Lab 测试 | CRLF 读取规范化，Data Agent 测试 36/36 |
| 4.7：确认数量与审计 | list 长度不匹配返回 422；future 统一 list；审计按 toolCallId 逐条；strict builder |
| 2.2：`risk` ↔ `is_read_only` 校验 | `risk` 枚举启动校验；builder/sdk_gen 统一映射；新增权限不变量测试 |
| 5.1：`context_size` 配置化 | `LLM_CONTEXT_SIZE` 传入模型；压缩 70% 触发、预留 20% |
| 1.3：时区 | 注入时区固定 `Asia/Shanghai` |
| 1.1：工具结果上限 | 1000 → 4000 tokens；完整日志仍走 PTC |
| 4.8：确认超时 | 默认 600s；超时按全部拒绝处理；逐条审计 + progress error |
| 4.1：SSE 断线不杀回合 | 每会话 EventLog（seq/id + 重放 + 实时广播）；`GET /stream?after=`；断线只退出订阅 |
| 4.2：中断接口 | `POST /interrupt` 按 turnId；parked 走 `UserInterruptEvent`，running 协作停止 + cancel；逐条审计 |
| 4.4：会话状态 | `GET /sessions/{sid}` 四态 + `pendingConfirmation` + stale 检测 |
| 4.3：消息历史 | `GET /sessions/{sid}/messages` 文本/工具块；条数与工具输出截断 |
| 4.6：标题/预览 | 首条消息写 meta；列表返回 title/preview；修复 `.meta.json` 被当成会话 |
| 1.2：Offloader | `SessionWorkspace` 实现三个协议方法；context/tool_result/data 落盘 `offload/` |
| 1.5：workspace 说明 | workspace 存在时追加 `OFFLOAD_INSTRUCTIONS`；无 workspace 不追加 |
| 1.4：压缩工具 | `compression_tool_enabled=True` + `context_buffer_ratio=0.2`；模型可见工具 21 个（含 memory/CompressContext/Skill） |
| 1.7：余量校验 | 字节/4 估算 system+tools+memory 与 70% 阈值；超限会话创建 422 |
| 1.11：offload 生命周期 | 相对路径/`workspace:///` 可迁移；删除 session 随 rmtree 清理 |
| 1.12：ReMe 用户级长期记忆 | `(owner, workspace)` 独立 ReMe workspace；turn 边界检索/写回；PR #1896 |
| 5.2-fix：thinking 时长 | 历史 thinking block 用同消息下一 block 的 `created_at` 补 `completedAt`；PR #1897 |

## 2. 上一阶段执行顺序（PR A/B/C，已完成）

| 顺序 | 编号 | 事项 | 级别 | 工作量 | 依赖/备注 |
| --- | --- | --- | --- | --- | --- |
| 1 | PR B | 工具治理与事件契约：2.3 工具中间件、2.4 工具名冲突、5.2 剩余事件、3.1 任务工具决策、工具计数触发守卫 | P1 | M | 已合入 `upstream/main`（#1898）；方案见 [archive/pr-b-tool-governance-plan.md](archive/pr-b-tool-governance-plan.md) |
| 2 | PR C | 4.5 FIFO 队列 + 4.12 保留清理 + 4.10/4.14/4.11 结论 | P1 | M | 已合入 `upstream/main`（`24c6aa5`，2026-11-22，PR 内 219 tests；当前全量 252）；方案见 [archive/pr-c-session-ops-plan.md](archive/pr-c-session-ops-plan.md) |

### 2.1 剩余任务：3 个 PR 分组

2026-11-20 起按三个大 PR 交付，每组一个分支、按组内顺序提交；每个 PR 开始前
先按 [DISCIPLINE.md](DISCIPLINE.md) 第 9 节读 Dify 源码并写对照表。

| PR | 主题 | 包含项 | 依赖 | 预估 |
| --- | --- | --- | --- | --- |
| A | 上下文与压缩闭环 | 1.2 Offloader、1.5 workspace 说明、1.4 压缩工具、1.7 ReMe 余量、1.11 offload 生命周期 | 1.1 已完成 | M/L（已完成 #1894） |
| B | 工具治理与事件契约 | 2.3 工具中间件、2.4 工具名冲突、5.2 剩余事件、3.1 任务工具时间盒决策、工具计数触发守卫 | 无 | M（已合入 `upstream/main`，#1898） |
| C | 会话体验与运维收口 | 4.5 忙时 FIFO 队列、4.12 保留清理、4.10/4.14 部署与存储结论、4.11 后台卸载评估 | 4.1 已完成；4.12 依赖 A 的 1.11 | M（已合入 `upstream/main`） |

**PR A：上下文与压缩闭环**

详细方案：[archive/offload-and-compression-plan.md](archive/offload-and-compression-plan.md)。
状态：已实施（2026-11-20），全量 111 tests 通过。

- 目标：被压缩/截断的内容可回读，压缩能主动触发，接入 ReMe 前有明确余量。
- 交付：
  - `SessionWorkspace` 实现 Offloader：`offload_context`、`offload_tool_result`、
    `offload_data_block`，统一落盘 `workspace/offload/`；
  - 自定义 Offloader 的 workspace 说明注入（按 AgentScope 接口，不伪造 prompt）；
  - `compression_tool_enabled=True` + `context_buffer_ratio=0.2`；
  - 接 ReMe 前的上下文预算校验（超限时拒绝/告警，不静默截断）；
  - offload 文件与 session 删除/迁移同步清理。
- Dify 源码前置：`api/core/memory/token_buffer_memory.py`（token 预算/裁剪）、
  `api/core/app/layers/conversation_variable_persist_layer.py` 的持久化边界。
  Dify 没有 offload 文件协议，方案中必须写明“借鉴预算/裁剪思路，不照搬
  DB 消息存储”。
- 不做：ReMe 本体、向量检索、跨会话记忆。
- 前端适配：预计无契约变化；若 offload 改变了历史中的工具输出，只更新
  历史接口的截断标记。

**PR B：工具治理与事件契约**

详细方案：[archive/pr-b-tool-governance-plan.md](archive/pr-b-tool-governance-plan.md)。
状态：已合入 `upstream/main`（#1898），PR 内 213 tests 通过。

- 目标：审计/耗时不再散落在工具执行与 PTC 两处；工具名冲突在启动期暴露；
  SSE 生命周期事件补齐。
- 交付：
  - Agent `on_acting` 审计中间件统一审计、脱敏、耗时；覆盖
    operations/PTC/workspace/记忆/框架内部工具；**不做自动重试**（写操作
    非幂等，见方案 §3.4）；
  - 启动校验 operations/allowlist/workspace/PTC/记忆工具名唯一，保留
    `CompressContext`/`Skill`/`reset_tools`，冲突返回 422；
  - SSE 增加 `reply_start`、`tool_call_end`、`tool_result_start`、
    `exceed_max_iters`；`hint_block` 不转发正文，`custom`/`data_block`
    只记录；
  - 3.1 决策：**本 PR 不引入 TaskCreate/List/Get/Update**，没有前端消费方、
    4 个长 schema 成本高；写清触发条件；
  - 工具计数触发守卫：当时模型可见工具 21 个，超过 20 只告警一次；
    `YAK_AGENT_TOOL_COUNT_MAX` 可配置硬上限。
- Dify 源码前置：`api/core/app/apps/streaming_utils.py`、`api/core/app/entities/task_entities.py`
  （事件生命周期与命名）、`api/core/tools/__base/tool.py`、
  `api/core/tools/tool_engine.py`（工具调用边界/耗时/异常分类）。
  Dify 没有等价 `ToolMiddleware`，方案中写明“借鉴 before/after/error 对称
  与事件生命周期，不照搬 tool provider 体系”。
- 前端适配：新增四类 SSE 事件与 `exceed_max_iters` 终态提示。
- 不做：工具动态激活、客户端工具、自动重试。

**PR C：会话体验与运维收口**

详细方案：[archive/pr-c-session-ops-plan.md](archive/pr-c-session-ops-plan.md)。
状态：已合入 `upstream/main`（`24c6aa5`，2026-11-22），PR 内 219 tests 通过。

- 目标：忙时不再直接丢消息；会话与 offload 文件有保留策略；部署边界写清楚。
- 交付：
  - 4.5 FIFO 队列：`?queue=true` 才入队；`queue_waiting/queue_started/
    queue_cancelled`；GET/DELETE queue；默认 max 5；不带 queue 仍 409；
  - SteeringMiddleware 只评估不落地：它的 submit 需要 active reply_id，
    语义是“注入当前回合”，与本 PR 的“下一条消息”不同；
  - 4.12 会话保留：默认关闭（days/max_mb=0），启用后按 last_activity 天数/
    容量清理 state/meta/workspace/offload，跳过 busy/turn/queue，不删
    `memory/`；dry-run 配置；
  - 4.14 文件存储：state/meta 原子写（tmp + os.replace）；备份
    `sessions/` + `memory/`，`metadata/` 可重建；
  - 4.10 多副本结论：单 worker + sticky session；不引入 Redis/共享队列；
  - 4.11 后台卸载评估：本 PR 只收集 PTC p95，阈值 30s，再单开 PR。
- Dify 源码前置：`api/services/retention/conversation/messages_clean_service.py`
  （days/cursor/batch/dry-run）、`messages_clean_policy.py`（策略分离）、
  `api/core/app/apps/base_app_queue_manager.py`（终态/stop/ping 语义）。
- 前端适配：`?queue=true`、三个队列事件、GET/DELETE queue、429。
- 不做：Steering 实现、多副本、数据库、后台卸载执行器、客户端工具（4.13）、
  备用模型/内容过滤（5.3）、AgentState 内摘要注入改造（1.10）。

已关闭：

- **4.9 CORS**：前端通过同源 `/yak-ops/agent-api` 代理访问，`agent-proxy`
  统一转发身份头，不需要额外 CORS 配置。
- **5.2 主要部分**：thinking、tool delta、usage、reply_end、progress 已由
  最新 main 的事件适配覆盖；剩余项降级为 P2 可选。

### 2.2 下一阶段执行顺序（2026-11-23 起）

PR A/B/C 收口后，进入“生产就绪与功能侧接入”阶段。本文只维护开源版排期。
每项的现象、方案、改动面、验收和测试见
[optimization/production-readiness-plan.md](optimization/production-readiness-plan.md)。

| 顺序 | ID | 事项 | 优先级 | 依赖 | 预估 |
| ---: | --- | --- | --- | --- | --- |
| 1 | H2 | Python CI + 契约校验 + 依赖锁定 | P0 | 无 | 已完成 |
| 2 | H8 | HTTP 层集成测试 | P1 | H2 | 1–2d |
| 3 | H1 | PTC 沙箱与凭证边界 | P0 | H2（可并行） | 1–2d |
| 4 | H9 | 配置一致性与启动校验 | P1 | 无 | 0.5–1d |
| 5 | H3 | 生产接入与部署（单 worker + sticky session） | P0 | H1、H9 | 1–2d |
| 6 | H4 | 会话空闲回收（单进程 LRU/空闲淘汰） | P1 | 无 | 1d |
| 7 | H5 | 身份校验异步化 + 短 TTL 缓存 | P1 | 无 | 1d |
| 8 | H7 | 前端/API 契约对齐（文档、事件、错误语义） | P1 | 无 | 0.5–1d |
| 9 | H10 | 删除竞态与持久化可观测性 | P2 | 无 | 0.5d |

排序理由：先用 H2/H8 建立门禁和基线；H1 修安全边界，H9/H3 打通单机部署；
H4/H5 解决长期驻留和事件循环阻塞；H7 对齐前端契约；H10 作为收尾硬化。

状态：H2 已完成（2026-11-23，PR #1900，CI 全绿）。新增
`.github/workflows/agent-ci.yml` 和 `uv.lock`，本地 Python 3.11/3.12 的
sync、252 tests、ruff、契约校验通过；`Lint`、`Test (3.11)`、
`Test (3.12)`、`Agent Contract` 四个 job 在 GitHub 首跑均通过。分支保护
的 required checks 仍需仓库管理员配置。

## 3. 前端跟进（独立于后端排期）

这些项不进入后端优先级表，但会影响页面体验。

| 优先级 | 事项 | 说明 |
| --- | --- | --- |
| P1 | `reply_end` 错误状态 | `finishedReason=error/exceed_max_iters` 时不要把消息标成 complete；`error` 应进入 `MessageError` |
| 已解决 | 确认等待阻塞 SSE 读取 | `stream.ts` 已不再 `await onConfirmRequired`，弹窗期间读取循环继续 |
| 已解决 | 消息历史恢复 | 前端已接入 `GET /sessions/{sid}/messages` 并恢复活动时间线 |
| P1 | 新 SSE 事件契约 | 前端未消费 `reply_start`/`tool_call_end`/`tool_result_start`/`exceed_max_iters`/`queued` 状态；详见 H7 |
| P2 | 最终回答移出可折叠时间线 | 折叠“执行过程”不应隐藏 assistant 的最终回答 |
| P3 | 403 旧文案 | `agentErrorMessage` 仍提示 `YAK_OPS_PROJECT_CODE`，应改为当前工作空间权限 |
| P3 | 死代码清理 | 后端已抑制 `thinking_delta`；旧 `ToolCallList` / `ToolCallCard` 在 progress 存在时不可达 |

## 4. 本次调整说明

0. **PR A、ReMe 与 PR B 实现已完成**：Offloader/压缩/余量、ReMe 记忆、
   thinking 时长修复已合入；PR B（`on_acting` 审计、工具名校验、
   inventory 守卫、5.2 事件）已合入 `upstream/main`（#1898），PR 内
   213 tests 通过。方案与 Dify 源码对照见
   [archive/pr-b-tool-governance-plan.md](archive/pr-b-tool-governance-plan.md)。
   PR C（4.5 FIFO 队列、4.12 保留清理、4.10/4.14/4.11 结论）已合入
   `upstream/main`（`24c6aa5`），见
   [archive/pr-c-session-ops-plan.md](archive/pr-c-session-ops-plan.md)
   （含 §13 实施记录），PR 内 219 tests 通过。
1. **4.5 仍排在后面**：忙时排队/steering 依赖 4.1 的任务管理，但现在先做
   工具治理与事件契约，避免持续挤占服务化改动。
2. **4.3 仍在 4.1/4.2 之后**：历史恢复依赖稳定的运行生命周期，但比原计划
   更靠前，因为前端已经有活动时间线，没有历史会显得断层。
3. **4.9 关闭**：接入方式已经确认，不再占用排期。
4. **5.2 纳入 PR B**：`reply_start` / `tool_call_end` / `tool_result_start` /
   `exceed_max_iters` 随工具治理一起交付；`hint_block` 只记录不转发。
5. **新增前端跟进**：`reply_end` 状态、折叠面板隐藏答案等问题独立跟踪，
   不混入后端优先级。
6. **工具数已达 27**：data-sync 16 + datasource 4 + PTC 1 + workspace 2 +
   memory 1 + `get_current_time` 1 + `CompressContext` 1 + `Skill` 1；
   工具计数先告警不硬失败。