# Agent 待优化清单

Last updated: 2026-11-23

Scope: `yak-ops-agent`（AgentScope 2.0.12）

本文记录优化项、决策与实施状态；已关闭项保留原文作为实现依据，开放项见
§0.1。新增条目请写明：现象、影响、建议动作、源码依据。

## 0. 执行顺序

优先级与当前排期统一维护在 [PLAN.md](../PLAN.md)；本文件只保留每项的
现象、影响、建议动作和源码依据。

2026-11-23 起的新阶段（生产就绪/功能侧接入）见
[production-readiness-plan.md](production-readiness-plan.md)；本文保留
PR A/B/C 之前的优化项，不重复新阶段内容。

## 0.1 状态摘要（2026-11-23）

**已关闭 / 已决策（保留原文，不再排期）**：

- 1.1–1.7、1.11；
- 2.2–2.4；
- 4.1–4.12、4.14；
- 5.1、5.2；
- §6 已评估、暂不引入。

**仍开放 / 候选**：

- 1.8–1.10、1.12；
- 2.5–2.11；
- 3.1–3.7；
- 4.13；
- 5.3–5.6。

**新阶段**：H1–H10 见
[production-readiness-plan.md](production-readiness-plan.md)。H2 已完成；
H1（PTC 沙箱与凭证边界）是下一个安全项。

已关闭项的原文保留“现象 / 建议 / 源码依据”，用于追溯当时决策；不要重复排期。
归档的 PR A/B/C 方案见 [../archive/README.md](../archive/README.md)。

## 1. Context 管理

来源：AgentScope 2.0.12 `building-blocks/context/` 四篇文档（overview /
environment-awareness / compress-context / offload-context）与本地源码核对。

### P0

#### 1.1 工具结果截断方向与日志排障冲突

- **现象**：AgentScope 超过 `tool_result_limit` 时**保留前缀、截断/下沉尾部**
  （`_agent.py:3116`）；而 `yak_client.truncate()` 是保留尾部。两段截断叠加后，
  日志中间和尾部的关键内容可能都被吃掉。
- **现状**：`ContextConfig(tool_result_limit=1000)`，默认值是 50000。
- **建议**：
  1. 上调到 4000–8000；
  2. 日志根因分析继续走 PTC（`run_analysis_script`）；
  3. 视需要让 `query_task_log` 直接返回结构化尾部摘要。
- **依据**：`agentscope/agent/_agent.py:2670-2730`、`_agent.py:3116-3260`。
- **状态**：已实施（2026-11-20）。`tool_result_limit` 上调到 4000 tokens；
  完整日志排障仍由 PTC 沙箱负责。

#### 1.2 未接 Offloader，压缩/截断内容不可回读

- **现象**：没有 offloader 时，被压缩的消息和截断掉的工具结果只留提示标记，原文丢失。
- **建议**：让 `SessionWorkspace` 实现 `Offloader` 协议：
  - `offload_context(session_id, msgs)` → `offload/context.jsonl`（追加）；
  - `offload_tool_result(session_id, tool_result)` → `offload/tool_result-{id}.txt`；
  - `offload_data_block(block)` → `offload/data/<sha256>.<ext>`。
  落盘位置必须在 `SessionWorkspace.root` 下，确保 `read_workspace_file` 能回读。
- **依据**：`agentscope/workspace/_offload_protocol.py`、
  `workspace/_base.py:1052-1215`。
- **状态**：已实施（2026-11-20）。`SessionWorkspace` 实现三个 Offloader 方法；
  context 追加 `offload/context.jsonl`，工具结果写 `offload/tool_result-*.txt`，
  二进制块写 `offload/data/<sha>.<ext>`；支持 `workspace:///` 回读。

#### 1.3 运行时注入时区默认 UTC

- **现象**：未配置 `InjectionConfig`，注入的 `<current-time>` 是 UTC；
  "昨天/今天"类问题会偏 8 小时。
- **建议**：`InjectionConfig(timezone="Asia/Shanghai")`。
- **依据**：`agentscope/agent/_config.py` `InjectionConfig.timezone = "UTC"`；
  `_agent.py:1392` `_inject_runtime_state`。
- **状态**：已实施（2026-11-20）。`InjectionConfig(timezone="Asia/Shanghai")`。

### P1

#### 1.4 压缩工具未启用

- **现象**：`compression_tool_enabled=False`，模型无法在任务边界主动压缩。
- **建议**：开启并设置 `context_buffer_ratio=0.2`；自动压缩仍作为兜底。
- **依据**：`_agent.py:485-760`、`_agent.py:1213`（每次 reasoning 前调用
  `compress_context()`）。
- **状态**：已实施（2026-11-20）。`compression_tool_enabled=True`、
  `context_buffer_ratio=0.2`；工具数 19，未触碰工具计数的 20 条触发线。

#### 1.5 自定义 Offloader 不会自动注入 workspace 说明

- **现象**：只有 `isinstance(offloader, WorkspaceBase)` 时，
  `_get_system_prompt()` 才拼 `get_instructions()`。自定义 Offloader 实现了协议，
  但模型不知道 `<<<TRUNCATED>>>` 里的路径怎么读。
- **建议**：在 system prompt 中明确"被截断的内容保存在 `offload/...`，
  用 `read_workspace_file` 回读"。
- **依据**：`_agent.py:3330-3355`。
- **状态**：已实施（2026-11-20）。`build_agent` 在 workspace 存在时把
  `OFFLOAD_INSTRUCTIONS` 追加到 system prompt，说明三类 offload 路径与
  `read_workspace_file` 回读。

#### 1.6 `HintBlockEvent` 未转发到 SSE

- **现象**：运行时注入（时间、任务、上下文用量、工具连续失败）会产生
  `HintBlockEvent`，但 `server._forward` 没有映射该事件，前端看不到。
- **建议**：按前端需要增加 `hint` 事件；不需要则明确保持忽略。
- **依据**：`_agent.py:1392-1740`、`yak_agent/server.py` `_forward`。
- **状态**：已决策（2026-11-23）：保持忽略，只记录 correlation id，不向前端
  转发正文；与 `api/sse.py` 当前实现一致。

#### 1.7 system prompt + summary 超阈值时压缩直接抛错

- **现象**：`context` 为空但 system prompt + summary 超过阈值时，
  `_compress_context_impl` 抛 `RuntimeError`，无法降级。
- **风险**：接入 ReMe 后 `MEMORY.md`（默认上限 4000 tokens）会进入 system prompt，
  小窗口模型可能被顶爆。
- **建议**：接入长期记忆前，用目标模型的 `context_size` 做一次余量校验。
- **依据**：`_agent.py:520-545`。
- **状态**：已实施（2026-11-20）。`agent/budget.py` 按字节/4 估算
  system prompt + 工具 schema + `YAK_AGENT_MEMORY_BUDGET_TOKENS`，超限在
  会话创建阶段返回 422（`ContextBudgetExceeded`）。

#### 1.8 工具 schema 计入上下文 token

- **现象**：压缩阈值统计包含工具 schema；当前 16 个工具，接入记忆工具后还会增加。
- **建议**：新增工具时评估 schema token 占用；必要时收敛工具描述长度。

### P2

#### 1.9 图片限制未配置

- 当前无图片场景，`max_image_num` 默认 5；可设为 0 减少扫描。
- 依据：`_agent.py:802-905`。

#### 1.10 摘要以 UserMsg 注入

- `state.summary` 作为 `UserMsg` 进入模型（`_prepare_model_input`）。
  将来若对摘要做敏感信息过滤或注入防护，需要覆盖这条路径。
- 依据：`_agent.py:3355-3385`。

#### 1.11 Offload 文件与 AgentState 生命周期不一致

- `AgentState` 持久化了 summary 中的 offload 路径，但文件在 workspace 目录；
  移动或删除 session 目录会让路径失效。
- 建议：session 目录迁移/清理时同步处理 offload 文件，或使用稳定存储路径。
- **状态**：已实施（2026-11-20）。offload 全部使用 workspace 相对路径/
  `workspace:///`，删除 session 时随 `rmtree` 清理；补生命周期测试。

#### 1.12 `tool_result_limit` 过低会放大 tokenizer 调用

- 截断边界使用二分查找并多次调用 `count_tokens`；限制越低，切分次数越多。
- 依据：`_agent.py:3200-3325`。

## 2. Tool 管理

来源：AgentScope 2.0.12 `building-blocks/tool/` 五篇文档（overview / python-tool /
mcp / skill / manage-tools），以及 `tool`、`skill`、`mcp`、`permission` 源码核对。

### P0

#### 2.2 registry 的 `risk` 字段是权限唯一防线

- **现象**：`FunctionTool` 默认权限是 ASK；只读工具能自动执行，靠的是权限引擎的
  "只读快路径"（`is_read_only=True`），而不是我们显式传了 ALLOW。
- **风险**：一旦把写操作误标为 `readonly`，它会绕过 HITL 直接执行。
- **建议**：
  1. 增加单测断言 `risk == "readonly"` 与 `is_read_only` 一一对应；
  2. 新增操作必须走 allowlist 评审；
  3. 禁止给非只读工具传 `permission=ALLOW`。
- **依据**：`tool/_adapters.py:39-140`、`permission/_engine.py:122-210`。
- **状态**：已实施（2026-11-20）。`registry.py` 校验 `risk` 只允许
  `readonly / write / destructive`，缺失或未知值启动即失败；`builder.py` 与
  `ptc/sdk_gen.py` 统一走 `is_read_only(op)`；新增
  `tests/test_tool_permissions.py` 断言映射、暴露范围和默认 ASK。

### P1

#### 2.3 审计/重试/耗时逻辑收敛到工具中间件

- **现象**：审计与耗时统计分别写在 `tools._execute` 和 `executor.run_analysis`；
  将来 ReMe 等框架自带工具不会经过这些逻辑。
- **建议**：用 `ToolMiddlewareBase` 做统一的审计、脱敏、耗时、重试；
  业务逻辑仍留在各工具内。
- **注意**：工具中间件只在 `call()` 内生效，权限检查在其外层（agent `on_acting`）。
- **依据**：`tool/_base.py:42-100`、Python Tool 文档。

#### 2.4 工具名冲突与保留名检查

- **现象**：Toolkit 对同名工具只打 warning 并覆盖；`Skill` 查看器在存在 skill 时
  自动注册，`reset_tools` 在存在非 basic 组时自动注册。
- **建议**：启动时校验 registry id 唯一，且不与保留名冲突，失败即拒绝启动。
- **依据**：`tool/_toolkit.py:530-560`、`tool/_builtin/_skill.py`、
  `tool/_builtin/_meta.py`。

#### 2.5 工具 schema 体积控制

- **现象**：工具 schema 参与上下文 token 统计；当前 16 个工具，
  接入领域分组和记忆工具后还会增加。
- **建议**：新增工具时保持描述简洁；工具数超过阈值后优先用分组，
  并在 PR 中记录 schema token 增量。

#### 2.6 权限规则能力预留

- **现象**：`PermissionContext` 已支持 allow / deny / ask 规则与工作目录，
  并随 `AgentState` 持久化；当前我们使用 DEFAULT 模式且没有配置规则。
- **机会**：可按项目/租户下发策略，例如禁止某角色调用 `delete_sync_task`，
  或自动放行只读工具，不需要改代码。
- **注意**：`bypass_immune` 的安全 ASK 在 DEFAULT / ACCEPT_EDITS 下不能被
  allow 规则覆盖。
- **依据**：`permission/_context.py`、`permission/_engine.py`。

### P2

#### 2.7 保持 DEFAULT 权限模式

- `BYPASS` 会跳过安全检查，`DONT_ASK` 会把所有写操作转 DENY；
  交互式服务应保持 `DEFAULT`，除非显式配置。

#### 2.8 PTC 的只读标记与代价

- `run_analysis_script` 会写 workspace 文件，但标记为只读以避免每次确认；
  安全边界依赖 cocoon 沙箱、超时和输出上限，而不是权限系统。
- 建议保留超时/输出限制，必要时增加调用频率或资源消耗的护栏。

#### 2.9 外部执行与 HITL 的边界

- 当前写确认 = 权限 ASK → `RequireUserConfirmEvent`，工具仍在 agent 进程执行；
  外部工具走 `RequireExternalExecutionEvent`，是另一套机制。
- 若前端需要 `AskUser` 式澄清，应映射外部执行事件，不要与写确认混用。

#### 2.10 MCP 预留

- 当前不引入 MCP。若平台以后提供 MCP 网关，可复用 `MCPClient`，
  用 `set_runtime_headers` 透传逐用户身份；`mcp_progress` 事件需要补 SSE 映射。

#### 2.11 Skill 描述体积与工具计数

- 只有 skill 的 name/description/dir 进入 system prompt，正文由 `Skill` 查看器按需读取；
  描述应保持简短。
- 实际工具数 = registry + `Skill` 查看器（+ workspace 工具 + PTC），
  README 中的数量需要按实际注册结果更新。

## 3. Plan 管理

来源：AgentScope 2.0.12 `building-blocks/plan.md` 与 `tool/_task/*`、
`state/_task.py` 源码核对。

### P0

#### 3.1 是否引入任务规划工具（已实施）

- **状态**：2026-12-05 已接入，所有 profile 常驻 `basic` 组
  （`yak_agent/tools/task_tools.py`），提示词规则见
  `yak_agent/prompts/sections/tasks.md`。
- **现象**：此前没有注册 `TaskCreate/TaskList/TaskGet/TaskUpdate`，
  多步流程靠 system prompt 的工作规范约束。
- **收益**：多步写流程（create → preview → publish → verify）和跨实例排障可显式跟踪；
  任务在 `AgentState.tasks_context` 中，重启和压缩都不丢。
- **成本**：4 个工具 schema 实测约 2144 tokens；任务描述进入状态文件。
- **待观察**：测量实际使用率与 schema token 增量；收益不足时再评估是否收缩。
- **依据**：`tool/_task/*`、`state/_task.py`、`app/_service/_toolkit.py:165`。

### P1

#### 3.2 任务进度可见性

- 任务状态在 `AgentState` 里，当前通过普通 `tool_start`/`tool_result`
  事件可见，但没有独立面板；
  需要时新增 `GET /agent/sessions/{sid}/tasks` 或 SSE `task_*` 事件。

#### 3.3 任务工具的使用规则（已实施）

- 规则已写入 `yak_agent/prompts/sections/tasks.md`：≥3 步或多任务时使用；
  简单查询、单步操作不使用，避免为琐碎问题建任务。
- 依据：`TaskCreate` 工具描述。

### P2

#### 3.4 EXPLORE 模式与任务工具不兼容

- `_TaskToolBase.is_read_only=False`，权限引擎在 EXPLORE 模式下不调用
  `check_permissions`，因此 `TaskList`/`TaskGet` 也会被 DENY。
- 不要用 EXPLORE 模式搭配任务工具。

#### 3.5 任务状态持久化与敏感信息

- `tasks_context` 随 `AgentState` 落盘；subject/description 可能包含业务信息，
  与 context 同等敏感，需要纳入脱敏/保留策略。

#### 3.6 依赖与状态校验是 advisory

- 依赖边只做展示与提醒，不阻止执行被阻塞任务；状态流转也不校验。
- 不要把它当安全约束，写操作安全仍靠 HITL 与工具权限。

#### 3.7 任务状态的存储方式（结论）

- **不单独建 `tasks.json`**。AgentScope 的 `TaskCreate` / `TaskUpdate` 直接读写
  `AgentState.tasks_context.tasks`，随现有 `sessions/{sid}.json` 一起持久化、
  压缩和恢复。单独落文件会造成双写不一致，也没有额外收益。
- **结构**：`tasks: [{id, subject, description, metadata,
  state: "pending" | "in_progress" | "completed", owner, blocks, blocked_by,
  created_at}]`；`id` 是会话内递增字符串，不是全局 ID。
- **前端可见性**：新增 `GET /agent/sessions/{sid}/tasks` 直接读
  `state.tasks_context`；或者在每轮结束后对比快照，发 `task_updated` SSE。
  不要等 `StateChangeMiddleware`——它属于 `agentscope.app`，当前服务没有装配。
- **生命周期**：任务随会话删除而删除；如果需要跨会话的任务历史、检索或统计，
  再按 4.14 的触发条件上共享存储。
- **持久化时机**：当前 `_persist` 只在回合结束写盘，进程若在回合中途崩溃，
  本轮 TaskCreate/TaskUpdate 的变更会丢。要求任务进度抗崩溃时，在
  `TaskUpdate` 之后或每个工具调用结束后补一次落盘（注意原子写，见 4.14）。

## 4. 服务化与前端契约

来源：AgentScope 2.0.12 `deploy/agent-service.md`、`building-blocks/agent/`
（overview / configure-agent / run-agent / interrupt-agent / human-in-the-loop）、
`building-blocks/message-and-event.md`，以及 `yak_agent/server.py` 现状核对。

### P0

#### 4.1 SSE 断线会取消整轮回复，且没有重放/多订阅

- **现象**：`send_message` 的 SSE 生成器在 `finally` 中调用 `worker.cancel()`
  （`server.py:502-513`）。浏览器刷新、切换标签页、网络抖动都会触发断线，
  正在执行的回复被取消；重新连接时没有事件缓冲，已经产生的文本、工具调用与
  结果全部丢失。
- **框架做法**：Agent Service 把“触发运行”和“订阅事件”拆开——
  `POST /chat` 只负责触发，`GET /sessions/{id}/stream` 是会话级长流，
  支持多订阅者扇出，后接入者先收缓冲历史再接实时事件（Session Replay）。
- **影响**：长回答和 PTC（最长 300 秒）一旦遇到页面刷新就前功尽弃；
  多标签页无法同时观察同一会话。
- **建议**（按成本从低到高）：
  1. 断线时不再 `cancel` worker，让回合跑完并照常持久化；
  2. 在 `Session` 上增加有界事件缓冲（单调 `seq` + 事件字典），提供
     `GET /agent/sessions/{sid}/stream?after=<seq>` 重放并继续推送；
  3. 如果后续要横向扩容，再评估整体迁移到 `agentscope.app` 的
     message bus 架构（见 4.10）。
- **依据**：`server.py:502-513`；Agent Service“会话回放”与 `/chat` 端点。
- **状态**：已实施（2026-11-20）。`service/events.py` 每会话事件日志
  （单调 `seq`、1000 条重放窗口、实时订阅者队列）；`GET /sessions/{sid}/stream?after=`
  或 `Last-Event-ID` 重放；SSE 生成器不再取消 worker。

#### 4.2 缺少中断接口

- **现象**：目前没有“停止生成/放弃本次回复”的入口。用户想打断长回答、
  卡住的 PTC 或确认弹窗，只能等待超时或关闭页面（会触发 4.1 的取消）。
- **框架能力**：
  - 运行中：对承载 `reply_stream` 的任务调用 `task.cancel()`；
  - 暂停中：向 `reply_stream` 传入 `UserInterruptEvent(reply_id=agent.state.reply_id)`，
    框架会为每个待确认调用合成“被用户中断”的 `ToolResultBlock`，
    依次产出 `ToolResultStart/TextDelta/End` 与 `ReplyEndEvent`，会话回到可继续状态。
- **建议**：新增 `POST /agent/sessions/{sid}/interrupt`：
  - `running`：取消 `_run_turn` 的任务；
  - `parked`：让 `_run_turn` 改用 `UserInterruptEvent` 续接，而不是等 `/confirm`；
  - 把 `ReActConfig.interruption_message` 改成中文（默认是英文）。
- **依据**：`interrupt-agent.md`；`AgentState.reply_id`；
  `server.py` 的 `_run_turn` 与 `Session.pending_event`。
- **状态**：已实施（2026-11-20）。`POST /sessions/{sid}/interrupt` 带可选
  `turnId`，202 返回 `accepted/state`；parked 用 `UserInterruptEvent`，
  running 协作标志 + `task.cancel()`；`session_interrupt` /
  `session_confirm_interrupted` 审计；`interruption_message` 已中文化。

#### 4.3 缺少会话消息历史接口

- **现象**：会话只持久化了 `AgentState` JSON，没有查询接口。前端刷新或换设备后
  无法恢复对话内容；`GET /agent/sessions` 也只返回 `sessionId` 与更新时间。
- **建议**：新增 `GET /agent/sessions/{sid}/messages?offset=&limit=`，
  从 `AgentState.context` 投影出前端可渲染的结构：
  `{role, text, thinking?, toolCalls: [{id, name, input, result?}], createdAt}`。
  注意过滤 `HintBlock`（运行时提示）与超长工具结果，不能把内部上下文原样透出。
- **依据**：Agent Service“Messages”端点；`AgentState.context` 已是 `Msg` 列表。
- **状态**：已实施（2026-11-20）。`GET /sessions/{sid}/messages` 从内存或
  状态文件投影 user/assistant 文本与 `tool_call`/`tool_result`；过滤
  system/hint/thinking；工具输出截断、条数上限。

### P1

#### 4.4 会话状态查询

- **现象**：前端刷新后不知道会话是空闲、运行中，还是停在某次 HITL 确认上，
  无法决定是否重新订阅事件流、是否禁用输入框。
- **建议**：新增 `GET /agent/sessions/{sid}/status`，返回
  `{state: "idle" | "running" | "parked", replyId?, pendingToolCalls?}`。
  `Session.busy` 与 `Session.pending_event` 已有，直接暴露即可。
- **依据**：Agent Service `GET /sessions/{id}/status`；`server.py` 的 `Session`。
- **状态**：已实施（2026-11-20）。实际路径为 `GET /sessions/{sid}`，返回
  `idle/running/awaiting_confirmation/interrupting/stale`、`pendingConfirmation`、
  `turnId/replyId/startedAt/title/preview`；磁盘会话只读 meta，不构建 Agent。

#### 4.5 忙时直接 409，用户消息丢失

- **现象**：`send_message` 在 `session.busy` 时返回 409；用户在上一轮未结束时
  再发一条，会被前端报错或直接丢弃。
- **建议**：
  1. 先做 FIFO 队列：消息入队，当前回合结束后自动执行，队列可查询/取消；
  2. 再评估 `SteeringMiddleware` + `SteeringQueue`，在推理边界注入
     “补充指令/修正方向”，不打断正在执行的模型或工具调用。
- **依据**：`run-agent.md`“在回复过程中补充输入”；Agent Service
  “消息队列与运行中输入”。

#### 4.6 会话列表没有标题/预览

- **现象**：`list_sessions` 只返回 `{sessionId, updatedAt}`，前端只能显示 UUID，
  用户无法从列表里认出会话。
- **建议**：首条用户消息截断后写入 meta 作为 `title`（不需要 LLM），
  列表返回 `{sessionId, title, updatedAt}`；后续需要时再做自动命名。
- **依据**：Agent Service“会话的来源与命名”；`server.py:472-489`。
- **状态**：已实施（2026-11-20）。首条消息写 `title`（40 字）/`preview`
  （120 字）到 meta；列表返回并兼容老会话；同时修复 `.meta.json` 被当作
  会话列出的问题。

#### 4.7 `/confirm` 不校验结果数量，且有审计误记（bug，已实施）

- **状态**：已实施（2026-11-20）。`confirm` 校验 list 长度并在不匹配时返回 422；
  future 统一接收 `list[bool]`；审计按 `toolCallId` 逐条记录；`run_turn`
  使用 strict builder，长度不一致直接报错。
- **现象**：
  - `approved` 为列表时，`_run_turn` 用 `zip(..., strict=False)` 组装
    `ConfirmResult`，长度不足时未覆盖的调用不会收到确认结果；
    框架不会为未确认的调用重新发事件，可能让模型停在半完成状态。
  - `confirm()` 的审计使用 `all(body.approved)`，空列表会被记成 `True`。
- **建议**：
  - 校验 `len(approved) == len(paused.tool_calls)`，不匹配返回 422；
  - 审计按调用逐条记录 `{toolCallId, tool, confirmed}`，不要只记聚合布尔值。
- **依据**：`human-in-the-loop.md`“只传回部分结果不会重新请求”；
  `server.py:516-532`、`server.py:423-430`。

#### 4.8 确认没有超时

- **现象**：HITL 暂停时 `confirm_future` 永久等待，会话一直 `busy`；
  用户关掉页面后这一轮会悬挂到进程重启。
- **建议**：增加可配置的确认超时（如 10 分钟），超时按“拒绝”或“中断”处理，
  并把超时原因持久化/写入审计。
- **依据**：`server.py` `_run_turn`；`Session.confirm_future`。
- **状态**：已实施（2026-11-20）。`YAK_AGENT_CONFIRM_TIMEOUT_SECONDS`（默认 600）；
  超时按“全部拒绝”处理，保持 Agent 状态一致；逐条写
  `session_confirm_timeout` 审计并发出 `progress` 错误事件。

#### 4.9 前端接入方式与 CORS

- **现象**：服务默认只监听 `127.0.0.1:8090`，`app` 没有挂 CORS 中间件。
  如果前端页面不是通过同源代理访问，浏览器会直接拦截请求。
- **建议**：先与前端确认是“同源反向代理”还是“浏览器直连”。
  若直连，增加可配置的 `CORSMiddleware`，白名单放行前端 origin；
  带 `Authorization` 头时不能用 `allow_origins=["*"]`。
- **依据**：`server.py` 的 `app = FastAPI(...)`；当前无中间件配置。

### P2

#### 4.10 多副本与共享存储

- **现状**：`_sessions` 是进程内字典，状态写本地 JSON 文件；多 uvicorn worker
  或多副本部署时，同一会话可能落到不同进程，内存与磁盘状态不一致。
- **建议**：短期用单 worker + sticky session，并在部署文档写清；
  需要横向扩容时改用 `RedisStorage` / `AsyncSQLAlchemyStorage` + Redis message bus，
  或整体迁移到 `agentscope.app`。
- **依据**：Agent Service“存储后端”与“资源模型”；`server.py` 的 `_SESSION_DIR`、
  `_sessions`。

#### 4.11 后台任务卸载（长工具）

- **现象**：PTC 最长 300 秒，发布/批量操作也可能超过反向代理的读超时；
  目前工具调用阻塞在同一个 SSE 回合里。
- **框架能力**：`ToolOffloadMiddleware` 在超过阈值（默认 10 秒）后把工具转入后台，
  完成后通过会话收件箱 + 唤醒事件把结果送回，对话从中断处继续。
- **建议**：先解决 4.1（断线不杀回合）；如果仍有代理超时或“前端不想等”，
  再评估后台卸载。它依赖消息总线与会话唤醒，不建议在现有进程内队列上硬做。
- **依据**：Agent Service“后台任务卸载”；`deploy/agent-service.md` 内置中间件。

#### 4.12 会话保留与清理

- **现状**：`sessions/` 永久增长，没有 TTL 或容量上限；state JSON 包含完整上下文
  与工具结果，可能很大。
- **建议**：增加保留天数/容量上限与定期清理；删除仍走现有
  `DELETE /agent/sessions/{sid}`。清理前需要同步处理 workspace 与 offload 文件
  （见 1.11）。
- **依据**：`server.py` `_persist` / `delete_session`。

#### 4.13 客户端工具与页面上下文（机会项）

- **机会**：Agent Service 支持 `client__` 前缀的客户端只读工具和内置 `AskUser`。
  我们可以让前端把“当前选中的同步任务/当前页面/选中日志行”作为只读工具
  或隐藏上下文传给 agent，省掉模型先 `list` 再猜的一步。
- **前置**：需要前端确定页面上下文的结构与授权边界；不要在未评审前开放任意
  客户端工具。
- **依据**：`deploy/agent-service.md`“客户端工具”；`human-in-the-loop.md` 的 `AskUser`。

#### 4.14 状态存储选型：文件 vs 数据库（决策项）

- **现状**：所有持久状态都是文件——`AgentState` JSON、meta JSON、workspace 文件、
  审计 JSONL；只有 `_sessions` 是进程内缓存。没有数据库依赖。
- **当前结论：不引入数据库**。理由：
  1. 单实例、低并发，`busy` 已把同一会话的回合串行化；
  2. `AgentState` 是整体读写的 JSON blob，压缩后体积有界，不需要按字段查询；
  3. workspace / PTC / offload 本来就是文件语义，数据库替代不了；
  4. 文件便于排查、备份和迁移，零额外运维。
- **文件方案必须补的硬伤**：
  - `_persist` 直接覆盖写，进程崩溃可能留下半个 JSON；改为临时文件 +
    `os.replace` 原子替换；
  - `GET /agent/sessions` 扫描全部 JSON 并 stat，O(N)；会话上千后需要索引；
  - 消息历史只能整包读 `AgentState`，无法分页；可先加 `messages.jsonl`
    追加日志（见 4.3）；
  - 没有 TTL/保留策略（见 4.12）。
- **升级触发条件**（满足任意一条再上共享存储）：
  1. 多副本 / 多 uvicorn worker；
  2. 会话数达到数千，列表或检索明显变慢；
  3. 需要按用户/工作空间分页查询历史消息，或做审计检索；
  4. 需要留存策略、合规删除、跨设备恢复。
- **选型建议**：
  - 只需要“多副本共享会话状态” → Redis（AgentScope 默认 `RedisStorage`，
    键为 `(user_id, agent_id, session_id)`，TTL 天然合适）；
  - 还要“历史分页 / 检索 / 长期留存” → 关系库（`AsyncSQLAlchemyStorage`
    支持 SQLite / PostgreSQL / MySQL），按 `agent_session` + `agent_message`
    拆表，`state` 用 JSON/LONGTEXT，索引 `(owner, workspace_id, updated_at)`；
  - **不要直接写平台业务表**：agent 是独立 Python 服务，表结构、迁移和清理
    由 agent 模块自己负责，避免和 Java 平台的 H2/MySQL/PostgreSQL 初始化 SQL
    强耦合；
  - 如果整体迁移到 `agentscope.app.create_app`，直接用它的 Storage/MessageBus，
    不要自己再造一套。
- **依据**：`server.py` 的 `_persist` / `_load_session` / `list_sessions`；
  Agent Service“存储后端”与“资源模型”。

## 5. 模型与运行时配置

来源：`building-blocks/model/llm.md`、`model/overview.md`、
`building-blocks/agent/{configure-agent,run-agent}.md`、`middleware.md`、
`message-and-event.md` 与本地源码核对。

### P1

#### 5.1 `context_size` 未配置

- **现象**：`OpenAIChatModel` 的 `context_size` 默认 128000，我们没有显式传入；
  内部 `deepseek-flash` 的真实窗口未知。压缩阈值按
  `trigger_ratio × context_size` 计算，真实窗口更小时会在压缩触发前就超限报错。
- **建议**：
  1. 增加 `LLM_CONTEXT_SIZE` 配置并传给模型；
  2. 显式 `ContextConfig(trigger_ratio=0.7, reserve_ratio=0.2)`；
  3. 用目标模型做一次长上下文验证，确认压缩触发点与 API 上限匹配。
- **依据**：`model/llm.md` 共享参数；`OpenAIChatModel` 默认值；
  `app.py:62-81`。
- **状态**：已实施（2026-11-20）。新增 `LLM_CONTEXT_SIZE` 并传给
  `OpenAIChatModel`；`ContextConfig(trigger_ratio=0.7, reserve_ratio=0.2,
  tool_result_limit=4000)`。用目标模型做长上下文验证仍待联调时执行。

#### 5.2 SSE 事件映射缺口

- **未映射的事件**：`REPLY_START`、`TOOL_CALL_END`、`TOOL_RESULT_START`、
  `EXCEED_MAX_ITERS`、`HINT_BLOCK`、`CUSTOM`、`DATA_BLOCK_*`。
- **实用项**：
  - `reply_start`：前端在第一个 token 前创建消息气泡并拿到 `replyId`；
  - `tool_call_end`：参数流结束，前端可以收起“正在生成参数”状态；
  - `tool_result_start`：工具开始执行，前端显示进度；
  - `exceed_max_iters`：明确告诉用户“达到轮次上限，结果可能不完整”。
- **建议**：在 `_forward` 补齐以上四类；`HINT_BLOCK` 按 1.6 的决策处理；
  `CUSTOM` 先记录不转发。
- **依据**：`message-and-event.md` 事件表；`server.py:302-391`。

### P2

#### 5.3 备用模型与内容过滤异常

- **现象**：只配置了一个模型；内网端点不稳定时整轮直接失败。供应商拒答/内容
  过滤目前不会变成明确异常。
- **框架能力**：`ModelConfig(fallback_model=...)` 支持主模型失败后降级；
  `raise_on_refusal` / `raise_on_content_filter` 把拦截信号统一为
  `ContentBlockedError`。
- **建议**：视运维需要增加 `LLM_FALLBACK_*`；打开两个 `raise_*` 开关，
  让错误在前端可解释。注意流式消费阶段的错误不会触发自动重试/切换。
- **依据**：`agentscope/agent/_config.py` `ModelConfig`；`model/llm.md`。

#### 5.4 `max_iters=12` 可能偏低

- **现象**：多步写流程（create → preview → publish → verify）加一两次工具重试
  就可能耗尽；耗尽后框架只追加一次禁用工具的总结调用，任务不会完成。
- **建议**：试用 20，结合 `ReplyBudgetControlMiddleware` 控制成本；
  观察实际迭代次数分布，再决定是否固化。
- **依据**：`ReActConfig` 默认 50；`app.py:80`。

#### 5.5 结构化输出（机会项）

- **机会**：`structured_schema` 可让一次回复产出可校验的 JSON，适合
  “生成任务草案”“输出前端可执行的操作建议”等场景；结果落在
  `Msg.structured_output`，可跨 HITL 暂停和进程重启。
- **建议**：先不做。等前端需要“一键应用/一键跳转”类交互时再引入，
  避免现在增加 schema 与提示词复杂度。
- **依据**：`run-agent.md`“结构化输出”。

#### 5.6 `stop_on_reject` 在 2.0.12 未接线（事实核对）

- **现象**：`ReActConfig.stop_on_reject` 只有字段定义
  （`agentscope/agent/_config.py:414`），全包检索不到任何读取点；
  设置它不会让“工具被拒绝时停止回复”生效。
- **结论**：不要依赖该配置；继续用 system prompt 的“被拒绝不要重试”约束
  加 HITL。等升级到实现该字段的版本再评估。
- **依据**：`agentscope/agent/_config.py:414`；全包 grep 无其他引用。

## 6. 已评估、暂不引入

以下能力来自本轮逐个文档阅读，结论是“当前阶段不落地”，避免以后重复评估。

| 能力 | 文档 | 结论 |
| --- | --- | --- |
| RAG / 知识库服务 | `rag.md`、`deploy/rag.md` | 需要 embedding、向量库、文档治理；当前问题是“操作平台数据”，不是“查文档”。等出现平台文档问答需求再立项。 |
| SOP / SOP 服务 | `sop.md`、`deploy/sop.md` | 实验特性，需要多智能体、验收者与运行状态机；当前写流程用 system prompt + HITL 已够。 |
| Agent Team / TeamPipeline | `deploy/agent-team.md`、`pipeline/team.md` | 依赖 Agent Service 的 message bus 与会话体系；单 agent 能覆盖当前数据同步域。 |
| GoalPipeline | `pipeline/goal.md` | 执行者/验证者循环适合内容生产，不适合数据同步操作。 |
| A2A | `a2a.md` | 没有跨平台 agent 互操作需求。 |
| Console / TUI | `console.md` | 调试可临时用 `launch_console`；生产前端已有 Web。 |
| 实时语音 / TTS / ASR | `realtime/*`、`model/tts.md`、`model/asr.md` | 无语音场景。 |
| MCP Hub / Skill Hub / IM 渠道 | `deploy/hub/*`、`deploy/channel/*` | 依赖 Agent Service 资源体系；当前技能用本地 `LocalSkillLoader` 足够。 |
| 资源共享 | `deploy/sharing.md` | 我们的隔离模型是 `(用户, 工作空间)`，不需要跨用户共享。 |
| WorkspaceBase / WorkspaceManager 迁移 | `workspace/overview.md`、`deploy/workspace-manager.md` | `SessionWorkspace` 已满足 PTC 目录与 offload；迁移收益低，等需要文件工具/技能热管理再评估。 |
| `StateChangeMiddleware` | `deploy/agent-service.md` | 属于 `agentscope.app`，未采用 Agent Service 前不可用；引入任务工具后再评估。 |

## 7. 相关待办（非 Context）

- ~~前端代理需补 `X-Yak-User-Id` 与 `X-Yak-Workspace-Id`~~：已解决，
  `agent-proxy.ts` 已转发。
- ReMe 长期记忆已实施（PR #1896）；Phase 0 结论并入
  `../archive/agent-user-memory-reme.md`，不再单列。

## 8. 变更记录

- 2026-11-19：初版，来源为 AgentScope 2.0.12 context 目录深读与源码核对。
- 2026-11-19：新增 Tool 管理章节，来源为 AgentScope 2.0.12 tool 目录与
  `tool` / `skill` / `mcp` / `permission` 源码核对。
- 2026-11-19：新增 Plan 管理章节，来源为 AgentScope 2.0.12 plan 页面与
  `tool/_task` / `state/_task.py` 源码核对。
- 2026-11-19：逐个阅读 2.0.12 其余文档（message/event、agent 运行与中断、
  middleware、SOP、RAG、长期记忆、model、agent-service、workspace-manager、
  sharing、agent-team、hub、channel、console、a2a、faq），新增“服务化与前端契约”
  与“模型与运行时配置”两章，并记录“已评估、暂不引入”清单。