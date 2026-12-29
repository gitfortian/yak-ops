# Agent 结构化交互 v2：协议与数据同步创建流程（详细设计）

Status: 设计稿 / 未合入当前分支（历史状态：Phase 1 曾在旧分支实现，2026-11-24；当前 `commercial/2.1.0` 以 Proposal Envelope 为唯一提案协议）
Last updated: 2026-12-28
Supersedes: `structured-interaction-plan.md`（v1 概览，保留作背景）
Scope: GenUI 交互协议 + `data-sync.create-task` 场景；不改 Java API；前端只改 Data Agent。

Implement 状态（Phase 1）：

- `ui_request` / `ui_submitted` / `ui_block` / `ui_closed` + `POST /agent/sessions/{sid}/ui`；
- `prepare_sync_task` 空白单表向导（含无主键切分列）、`preview`、create guard；
- `confirm_required.ui` 结构化 review；create 结果 `ui_block`；
- block 持久化到 `sessions/<sid>.ui.json`，刷新/重连/重启后从历史恢复；
- 前端 block registry、表单/数据源/表/模式字段、review/result/notice，新消息不再走推断卡片；
- 单测 326、前端 65、`smoke/genui_create_task_check.py` 通过。
- Phase 2 已开始：复制单表模板（`prepare_sync_task(mode="copy")`，保留 projection/
  filter/primary-keys/同步模式，只改目标端和任务名）；review 卡“返回修改”
  （拒绝写入后 `prepare_sync_task(resume=True)` 回到目标步骤）；单表字段映射
  （列选择 / 主键 / filter，copy 时预填）。
- 产品边界（2026-11-24 调整）：Agent 向导保留**单表和整库**；整库只收集源数据源/
  目标库/模式/任务名，`db.\.*` → `target.<>`，不生成 transform/映射。
  **多表、逐字段映射/过滤回到原生数据同步页面**；复制时自动继承模板的 projection/
  filter/primary-keys，但不提供逐字段编辑。
- Phase 2 待做：Java 结构化 preview 错误；需要时再评估原生页面与 Agent 的跳转联动。

---

## 0. 评审摘要

一句话：**用“窄 AG-UI 子集 + 服务端会话状态 + 确定性场景向导”替换当前的“工具输出正则推断卡片”。**

具体做五件事：

1. **协议**：新增 `ui_request` / `ui_submitted` / `ui_block` / `ui_closed` 四个 SSE 事件，提交走
   `POST /agent/sessions/{sid}/ui`；复用现有 EventLog、SSE 重放、会话归属校验。
2. **块**：服务端下发受控的声明式 block（`kind` 白名单 + `schemaVersion` + `props`），
   前端只按注册表渲染，不再解析工具输出、不再用自然语言回传选择。
3. **流程**：新增只读交互工具 `prepare_sync_task`，由服务端状态机拥有步骤、草稿、校验和 preview；
   模型只负责“什么时候进入向导”和“结果怎么解释”，不负责决定下一步问什么。
4. **写确认**：最终仍走现有 `create_sync_task` + HITL；`confirm_required` 增加可选 `ui.block`
   （review 卡），让用户在确认前看到结构化定义、预览结果和风险提示。**不新增写路径。**
5. **可恢复**：pending interaction 可通过 `GET /sessions/{sid}` 恢复；草稿持久化；刷新/断线
   不丢步骤；进程重启后 turn 变成 stale，但草稿还在，可重新进入向导。

本次只实现 **Phase 1（空白新建、单表、MySQL→MySQL、无主键切分列、预览、review、创建、发布入口）**；
复制、字段映射、多表/整库、历史 block 迁移放在 Phase 2/3。

---

## 1. 现状与问题

当前 GUI 是“推断式”的，不是协议：

| 现状 | 位置 | 问题 |
| --- | --- | --- |
| 卡片从“最新工具输出 + 上一条用户消息正则”推断 | `apps/web/app/data-agent/components/workspace/conversation/genui/DataSyncToolCards.tsx:21-34,53-82` | 工具结果截断、消息改写、刷新都会让卡片消失或错位 |
| 选择被编码成自然语言 | `apps/web/app/data-agent/genui/data-sync.ts:293-307` | 模型要再解析一次，容易漏项/歧义 |
| 前端卡片追加在整段 timeline 之后 | `AssistantMessage.tsx:43-79` | 卡片和文字/工具活动的时序不一致 |
| SSE 解析了 `seq`，reducer 不消费 | `service/data-agent/stream.ts:84-90`；`conversation-reducer.ts:14-156` | 重连/乱序/重复没有防护 |
| 历史只有 text/tool_call/tool_result，没有 block | `service/data-agent/types.ts:61-79` | 刷新后无法恢复结构化交互 |
| 流程顺序只靠 skill 提示词 | `skills/data-sync/create-task/SKILL.md:19,82-84` | 模型可以先 preview/create；没有代码级门禁 |
| HITL 只传 toolCalls，没有结构化 review | `service/chat.py:196-217`；`api/server.py:589-621` | 用户看不到 preview 摘要、模式、映射和风险 |

结论：继续加卡片组件解决不了根本问题；需要把“交互”从工具输出的副作用升级为一等协议。

---

## 2. 参考与取舍（Dify 必须带 `文件:行号`）

Dify 本地源码 commit：`d9622af455ba75ae85fef41dabc528e0b1474286`。该 checkout 是 sparse，
`api/core/workflow/**` 只在 HEAD 中；以下 Dify 引用均来自 `git show HEAD:<path>` 的行号。

### 2.1 Dify Human Input v2

| 机制 | Dify 证据 | 我们采纳 | 我们不采纳 |
| --- | --- | --- | --- |
| 实时事件带表单快照；持久化 pause 只带恢复引用 | `pause_reason.py:24-49`；`human_input_v2/events.py:10-28` | 事件带 `requestId` + `revision` + 服务端快照，客户端不持有权威状态 | 不需要 DB pause 行/`form_version` 存储所有者判别 |
| 表单状态机 `WAITING → SUBMITTED / TIMEOUT / EXPIRED` | `human_input_v2/node.py:93-163` | 同样的终态语义：pending / submitted / timeout / expired | 不做工作流图分支/edge handle |
| 提交时先校验、再在事务内重新授权、锁 run/form、只接受 PAUSED + active pause | `submission_service.py:445-523` | 提交端点先校验再 resolve；turn 不 busy/pending 不匹配就拒绝 | 不做 DB 行锁/事务，单进程用 asyncio 锁 + revision |
| 幂等/错误码：`invalid_input`、`already_submitted`、`expired`、`workflow_not_active` | `submission_service.py:72-77` | 一一映射成 422/409/410/409，前端可区分 | 不需要 409 `workflow_not_active` 之外的工作流状态码 |
| 表单快照冻结，重入不重发通知 | `runtime.py:37-89` | 同一 `requestId` 重入返回同一 block；不重复发通知 | 不做邮件/IM 多渠道投递 |
| 提交体 `{inputs, action}`，action 是 edge 选择器 | `controllers/common/human_input.py:30-48`；`node.py:113-140` | 提交体 `{actionId, values}`；action 决定下一步 | 不把 action 当工作流 edge |
| 流事件 `human_input_required` / `filled` / `timeout` | `task_entities.py:282-303,344-374` | `ui_request` / `ui_submitted` / `ui_closed` 的事件拆分 | 不引入 `workflow_paused` 阻塞响应 |
| 暂停后从持久化快照重放 | `workflow_event_snapshot_service.py:205-216,854-869` | EventLog 重放 + `GET /sessions/{sid}` 的 `pendingInteraction` | 不做 Celery/队列恢复 |
| 表单只有 markdown + 4 种固定控件，所有声明字段事实上必填 | `human_input/enums.py:37-58`；`human_input/entities.py:355-377` | 受控字段目录 + 每字段 required/长度/枚举校验 | 不采用“markdown 表单 + 全字段必填” |
| 没有向导模型：每个 human-input 节点一次暂停，只有最新 pause 行 | `models/workflow.py:2146-2211`；`models/human_input_v2.py:1138-1198` | 一个 flow 内多步、每步一个 `ui_request`，draft 连续 | 不做多节点图；也不丢弃上一步 |

**Dify 没解决、我们必须补的：**

- 没有通用 block 树/组件目录；只有固定控件（`core/human_input_v2/resolved_form.py:16-113`）。
- 没有 per-field 校验语言（required/min/max/regex/跨字段/条件显示）。
- 没有 agent 发起的 `ask_human` 工具实现（Agent v2 只有 pause 关联列，实现在外部 `dify-agent`）。
- 没有向导状态（step index/back/partial save/draft）；表单一次性、first-writer-wins。
- 没有把“用户输入”与“写授权”分开的 agent 工具语义；我们保留 HITL 作为写授权。

### 2.2 其它参考

| 参考 | 采用 | 不采用 | 依据 |
| --- | --- | --- | --- |
| LangGraph `interrupt()` / `Command(resume=...)` | “暂停点返回值就是 resume 值”；节点可重入，副作用必须幂等；`response_schema` 校验 | 不引入 checkpointer/thread_id/graph runtime | https://docs.langchain.com/oss/python/langgraph/interrupts |
| AG-UI | 窄子集：run 生命周期、text/tool、state、interrupt、`seq`、一帧一个 JSON | 不引入完整 AG-UI transport（它没有 `Last-Event-ID`，重连=新 run） | https://docs.ag-ui.com/spec/1.0/schema.md |
| Vercel AI SDK / CopilotKit | “tool = component”注册表；approval-requested → approval-responded；UI 动作回传 tool output | 不引入其 runtime；不把 React 组件当协议 | https://ai-sdk.dev/docs/ai-sdk-ui/chatbot-tool-usage；https://docs.copilotkit.ai/human-in-the-loop |
| MCP Apps / OpenAI Apps SDK | 只借鉴“server-owned UI resource + 受限 capability”的思想 | 不做 iframe / CSP / postMessage / 任意 HTML；第一方向导不需要 | https://mcpui.dev/guide/protocol-details |
| 现有 v1 文档 `structured-interaction-plan.md` | 受控组件目录、options provider、写操作仍 HITL | 放弃“只做一张大表单、不做多步向导”的 S1 结论——用户反馈明确要求源表后继续目标/模式/任务名 | 本仓库文档 |

**结论**：借 Dify 的“暂停/恢复/快照/一次性提交/错误码”，借 AG-UI 的“事件 + 状态 + interrupt”，
借 AI SDK/CopilotKit 的“注册表 + approval”，但**不引入任何运行时**；我们已有的
SSE/EventLog/HITL 就是传输和暂停基础。

---

## 3. 目标与非目标

### 3.1 目标

1. 流程顺序由服务端保证：源数据源 → 源表 → 目标 → 模式/任务名 → preview → review → create。
2. 选项全部来自后端真实数据；模型不能编造 datasource-id、库名、表名、字段。
3. 每一步可校验、可回退、可取消；错误定位到字段。
4. 刷新/断线/重连不丢当前步骤；草稿可恢复。
5. review 卡展示最终定义、预览结果、风险提示；写操作仍由 HITL 授权。
6. 新消息不再出现“正则推断卡片”；历史消息保留旧渲染作为兼容。
7. 协议可复用到后续场景（排查实例选择、时间范围、告警确认等）。

### 3.2 非目标

- 不做通用工作流引擎/图执行器。
- 不做多进程/多副本的持久化暂停恢复（进程重启后 turn stale，草稿保留即可）。
- 不做任意 HTML/React/JS 生成、不做 iframe 富 UI。
- 不引入 MCP Apps/AG-UI/CopilotKit/AI SDK 运行时。
- 不改 Java API；preview 错误仍是字符串，字段映射是 best-effort。
- 本次不做多表/整库/字段映射（Phase 2）。

---

## 4. 总体架构

```text
┌──────────────────────────── Browser (React) ────────────────────────────┐
│ SSE reader ── ui_request / ui_submitted / ui_block / confirm_required ──┐│
│                                                                    │    ││
│ Block registry: choice / form / review / result / notice            │    ││
│ Form fields: text / select / datasource / table / sync_mode / ...   │    ││
│                                                                    ▼    ││
│ POST /agent/sessions/{sid}/ui  {requestId, revision, actionId, values}  ││
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼─────────────────────────────────────┐
│ FastAPI                                                               │
│  /ui endpoint ── validate identity/project ── FlowController.submit    │
│                                               │                       │
│                                      InteractionBridge.future          │
│                                               ▲                       │
│  SSE forward_event ◄── ui_request/ui_submitted/ui_block                │
│                                               │                       │
│  AgentScope ReAct ── prepare_sync_task (read-only, awaits bridge)      │
│                        │                                              │
│                        ├── FlowState (step, draft, revision, preview)  │
│                        └── DataSyncGateway ── execute(op) ── Yak REST  │
│                                                                       │
│  create_sync_task (write) ── HITL confirm_required(ui=review block)    │
└───────────────────────────────────────────────────────────────────────┘
```

四条不变量：

1. **服务端权威**：step、draft、revision、preview、pending request 都在服务端；前端只是投影。
2. **一次只有一个 pending interaction**；提交必须匹配 `requestId + revision + actionId`。
3. **block 是声明式数据**，不是代码；`kind` 和 `field.type` 都是白名单。
4. **UI 输入 ≠ 写授权**；create/publish/run 仍走 HITL。

职责边界：

| 角色 | 负责 | 不负责 |
| --- | --- | --- |
| 模型 | 识别意图、选择进入哪个场景、传 initial hints、解释结果/错误 | 决定步骤顺序、生成选项、生成 schema、拼 definition |
| FlowController | 步骤、草稿、校验、options、definition、preview、review 摘要 | 直接写库（create 仍由模型调用写工具） |
| InteractionBridge | pending future、超时、中断、revision、幂等 | 业务校验 |
| 前端 | 渲染 block、收集 values、字段错误、禁用/加载态 | 解析工具输出、推断下一步、拼自然语言指令 |
| HITL | 写操作最终授权 | 表单输入合法性（由 Flow 校验） |

---

## 5. 协议

### 5.1 传输与事件信封

复用现有 SSE：`data: {json}\n\n`。每个事件在 EventLog 里已有 `seq`/`at`/`turnId`；
新增事件沿用：

```json
{
  "type": "ui_request",
  "seq": 42,
  "at": "2026-11-24T10:31:02+08:00",
  "turnId": "turn_...",
  "replyId": "msg_...",
  "requestId": "ui_7f3c9a...",
  "flow": { "id": "data-sync.create-task", "version": 1 },
  "step": "target",
  "stepIndex": 3,
  "stepCount": 5,
  "revision": 7,
  "expiresAt": "2026-11-24T10:46:02+08:00",
  "draft": { "...": "见 7.2" },
  "block": { "...": "见 6" }
}
```

### 5.2 `ui_request`（服务端 → 前端）

- 表示“当前暂停，等待用户填写/选择”。
- 一个 flow 同时只有一个 `ui_request` 未决。
- `block.status = "pending"`；`block.actions` 由服务端定义。
- `draft` 只用于回填和恢复，前端不得自行改写后提交（提交只发当前 step 的 values）。
- `expiresAt` 到时服务端会发 `ui_closed`；前端应禁用表单。

### 5.3 `ui_submitted`（服务端 → 前端）

提交被接受后发，用于把表单折叠成一行摘要并解锁下一步：

```json
{
  "type": "ui_submitted",
  "seq": 43,
  "requestId": "ui_7f3c9a...",
  "blockId": "data-sync.create-task/target@7",
  "actionId": "submit",
  "summary": [
    { "label": "目标数据源", "value": "dst-mysql（dst_db）" },
    { "label": "目标表", "value": "orders_v2" },
    { "label": "同步模式", "value": "全量 + 增量" },
    { "label": "任务名", "value": "orders_daily_v2" }
  ]
}
```

前端把对应 block 标为 `submitted`，用 `summary` 渲染只读行；随后到达的 `ui_request` 是下一步。

### 5.4 `ui_block`（服务端 → 前端，非交互）

用于 result/notice 等不需要用户提交的块：

```json
{
  "type": "ui_block",
  "seq": 51,
  "block": {
    "blockId": "data-sync.create-task/result@1001",
    "kind": "result",
    "schemaVersion": 1,
    "status": "completed",
    "title": "任务已创建",
    "props": { "...": "见 6.4" },
    "actions": [
      { "id": "publish", "label": "发布上线", "style": "primary", "type": "prompt",
        "prompt": "发布任务 1001 上线" }
    ]
  }
}
```

来源：写工具返回 `ToolChunk.metadata["uiBlock"]`，`forward_event` 在 `TOOL_RESULT_END` 时转发。
不在前端解析工具输出。

### 5.5 `ui_closed`（服务端 → 前端）

```json
{ "type": "ui_closed", "seq": 52, "requestId": "ui_...", "status": "expired", "reason": "timeout" }
```

`status`: `cancelled | expired | error`。前端把 block 标为对应终态，禁用输入。

### 5.6 `confirm_required` 扩展（向后兼容）

现有事件增加可选 `ui`：

```json
{
  "type": "confirm_required",
  "replyId": "...",
  "toolCalls": [{ "id": "...", "name": "create_sync_task", "input": "{...}" }],
  "ui": {
    "block": {
      "blockId": "data-sync.create-task/review@7",
      "kind": "review",
      "schemaVersion": 1,
      "status": "pending",
      "props": { "...": "见 6.3" },
      "actions": [
        { "id": "approve", "label": "创建任务", "style": "primary" },
        { "id": "reject", "label": "取消", "style": "ghost" }
      ]
    }
  }
}
```

没有 `ui` 时前端走现有 `ConfirmationCard`。`/confirm` 请求/响应不变（`approved: bool | bool[]`）。

### 5.7 提交接口

```http
POST /agent/sessions/{sid}/ui
Content-Type: application/json

{
  "requestId": "ui_7f3c9a...",
  "revision": 7,
  "actionId": "submit",
  "values": {
    "targetDatasourceId": "2",
    "targetDatabase": "dst_db",
    "targetTable": "orders_v2",
    "syncMode": "full-incremental",
    "taskName": "orders_daily_v2",
    "remark": ""
  }
}
```

成功：

```json
{ "accepted": true, "requestId": "ui_7f3c9a...", "revision": 8, "duplicate": false }
```

失败（`detail` 是对象，前端需扩展解析）：

| HTTP | `code` | 语义 | 前端行为 |
| --- | --- | --- | --- |
| 404 | `ui_not_found` | 没有 pending 或 requestId 不匹配 | 刷新会话快照 |
| 409 | `ui_stale` | revision 不匹配 / 已被下一次请求取代 | 拉取 `pendingInteraction` 或最新 block |
| 409 | `ui_already_submitted` | 同 request 已接受，但 values 不同 | 不重复提交，刷新快照 |
| 410 | `ui_expired` | 超时/会话中断 | 折叠为 expired |
| 422 | `ui_invalid` | 字段校验失败，`errors[]` | 原表单内联报错，保持 pending |
| 403 | `session_forbidden` | 用户/项目不匹配 | 退出/提示 |

422 示例：

```json
{
  "detail": {
    "code": "ui_invalid",
    "message": "表单校验未通过",
    "errors": [
      { "field": "taskName", "code": "required", "message": "请填写任务名" },
      { "field": "targetTable", "code": "max_length", "message": "目标表名过长" }
    ]
  }
}
```

校验顺序：

1. 身份/项目/会话归属；
2. `requestId` 是当前 pending；
3. `revision` 匹配；
4. `actionId` 在当前 block 的 actions 内；
5. values 的类型/必填/长度/枚举；
6. 业务校验（数据源属于项目且为 MySQL、表存在、任务名/备注长度等）。

任何一步失败都 **不 resolve future**，前端可原地修正。

### 5.8 幂等、并发、顺序

- `requestId = "ui_" + uuid4().hex`，由服务端生成；`revision` 从 1 开始，每次接受提交 +1。
- 同一 `requestId + revision + actionId + values_hash` 重复提交：返回
  `{accepted: true, duplicate: true}`（网络重试安全）。
- 同一 `requestId` 但 values 不同：`409 ui_already_submitted`。
- 同一会话同时只允许一个 pending interaction；向导工具内用 `asyncio.Lock` 保护。
- 新消息在向导等待期间由现有队列排队；前端在 pending 时禁用发送（当前 `isSending` 已阻止）。
- 提交后先更新 flow state、发 `ui_submitted`，再 resolve future；工具恢复后发下一步 `ui_request`。

### 5.9 超时与中断

- `YAK_AGENT_UI_TIMEOUT_SECONDS`，默认 900 秒（现有 confirm 默认 600；表单给更长时间）。
- 超时：resolve `{status: "timeout"}` → `prepare_sync_task` 返回 `status:"timeout"` →
  服务端发 `ui_closed(expired)` → 模型告知用户可重新发起；审计 `ui_timeout`。
- 用户点停止/`POST /interrupt`：取消 pending future（`{status:"cancelled"}`），发
  `ui_closed(cancelled)`；`prepare_sync_task` 返回 cancelled；turn 按现有 interrupt 结束。
- 会话删除：取消 pending；EventLog `close`。
- 过期后不允许提交；前端收到 410 后折叠。

### 5.10 重放与恢复

- `ui_request` / `ui_submitted` / `ui_block` / `ui_closed` 都进 EventLog；重连按 `seq` 重放。
- `replay_reset`：前端调用 `GET /agent/sessions/{sid}` + `GET /messages`：
  - status 增加 `pendingInteraction`（完整 block + requestId + revision + expiresAt + draft）；
  - `messages` 增加 `ui` block（Phase 2 历史迁移；Phase 1 至少保证当前 turn）。
- `GET /agent/sessions/{sid}` 增加：
  ```json
  "pendingInteraction": {
    "requestId": "ui_...",
    "replyId": "...",
    "revision": 7,
    "expiresAt": "...",
    "flow": { "id": "data-sync.create-task", "version": 1, "step": "target" },
    "block": { "...": "..." },
    "draft": { "...": "..." }
  },
  "flowDraft": { "...": "..." }
  ```
- 进程重启：turn 变 stale；pending future 不存在；`flow.json` 保留 draft。前端提示
  “上一轮已中断，可继续上次创建”，用户发“继续”后 `prepare_sync_task(resume=true)` 从草稿恢复。
- 不做跨进程的 future 恢复；这是与 Dify 的关键差异，明确写在非目标。

### 5.11 安全

- `/ui` 必须校验 owner + workspace + session 归属（复用 `request_identity` / `load_session`）。
- values 一律不可信：重新校验类型、长度、枚举、资源归属；不能拿前端传来的 id 直接拼 SQL/URL。
- options 由服务端 provider 生成；不接受前端注入的 option 列表。
- block 不含密码/token/连接串；datasource 只暴露 id/name/type/database。
- block 的文本全部按纯文本渲染（React 转义）；不允许模型生成 HTML/Markdown 指令。
- 审计：`ui_request`（requestId/step/blockId）、`ui_submit`（action/字段名/values_hash）、
  `ui_cancel`/`ui_timeout`、`flow_preview`（ok/error code）、`flow_ready`（prepared_hash）。
- 写操作仍由 HITL 逐条确认；UI 表单提交不是写授权。

### 5.12 版本与兼容

- 事件是新增的，旧前端会忽略未知 `type`；`confirm_required` 的 `ui` 可选，旧前端不受影响。
- `block.schemaVersion` 独立于 `flow.version`：前者是渲染契约，后者是业务步骤。
- 只做 additive 变更；删除/改名字段必须 bump `schemaVersion`。
- 未知 `block.kind` / `field.type`：前端渲染 `notice`（“当前客户端不支持该组件，请升级”），
  不崩溃、不猜测。

---

## 6. Block 契约

### 6.1 信封

```json
{
  "blockId": "data-sync.create-task/target@7",
  "kind": "form",
  "schemaVersion": 1,
  "status": "pending",
  "title": "目标与同步模式",
  "description": "确认目标端、同步模式和任务名。",
  "props": { "...": "kind-specific" },
  "actions": [
    { "id": "submit", "label": "生成预览", "style": "primary", "type": "submit" },
    { "id": "back", "label": "上一步", "style": "secondary", "type": "action" },
    { "id": "cancel", "label": "取消", "style": "ghost", "type": "action" }
  ],
  "errors": []
}
```

- `blockId` 稳定、可 upsert；同一 flow/step/revision 不变。
- `status`: `pending | submitted | completed | cancelled | expired | error`。
- `actions[].type`: `submit | action | prompt`；`prompt` 只用于 result 卡（发一条用户消息）。
- `errors[]`: `{field, code, message}`；字段级错误由 422 或新 `ui_request` 带回。

### 6.2 Kind 白名单（v1）

| kind | 用途 | 交互 |
| --- | --- | --- |
| `choice` | 起点选择（空白/复制） | 单选卡片 + 主按钮 |
| `form` | 收集一个步骤的字段 | 字段控件 + submit/back/cancel |
| `review` | 最终写确认 | approve/reject；由 `confirm_required.ui` 承载 |
| `result` | 创建结果 | 字段摘要 + prompt 动作 |
| `notice` | 错误/超时/不支持 | 只读，可带一个 prompt 动作 |

### 6.3 字段类型（form 内）

| type | 渲染 | 关键 props | 校验 |
| --- | --- | --- | --- |
| `text` | 输入框 | placeholder, maxLength | required, min/max length, pattern（服务端） |
| `textarea` | 多行 | rows, maxLength | 同上；remark ≤255 |
| `number` | 数字 | min, max, step | 范围 |
| `switch` | 开关 | — | boolean |
| `select` | 下拉 | options | 值必须在 options 内 |
| `radio` | 卡片单选 | options | 值必须在 options 内 |
| `datasource` | 数据源卡片 | options[{value,label,description,disabled,meta.type}] | 必须是本项目 MySQL 数据源 |
| `table` | 表选择（可搜索） | options[{value,label,description,meta.primaryKeys}] | 必须存在；可显示主键 |
| `tables` | 多选表 | 同上 + multiple | 至少 1；Phase 2 |
| `sync_mode` | 三张模式卡 | options 固定三态 | `full|incremental|full-incremental` |
| `readonly` | 只读文本 | value | 仅展示 |

`datasource` / `table` 的 options 由服务端从 `list_data_sources` /
`list_data_source_tables` 生成；非 MySQL 选项 `disabled=true` + `disabledReason="仅支持 MySQL"`。
前端不自行过滤或补全。

### 6.4 示例

**源数据源（form）**

```json
{
  "blockId": "data-sync.create-task/source_datasource@3",
  "kind": "form",
  "schemaVersion": 1,
  "status": "pending",
  "title": "选择源数据源",
  "description": "只支持 MySQL → MySQL。",
  "props": {
    "fields": [
      {
        "name": "sourceDatasourceId",
        "label": "源数据源",
        "type": "datasource",
        "required": true,
        "options": [
          { "value": "1", "label": "src-mysql", "description": "src_db", "meta": { "type": "MYSQL" } },
          { "value": "2", "label": "pg", "description": "pg_db", "meta": { "type": "POSTGRESQL" },
            "disabled": true, "disabledReason": "仅支持 MySQL" }
        ]
      }
    ]
  },
  "actions": [
    { "id": "submit", "label": "下一步", "style": "primary", "type": "submit" },
    { "id": "cancel", "label": "取消", "style": "ghost", "type": "action" }
  ],
  "errors": []
}
```

**目标（form）**

```json
{
  "blockId": "data-sync.create-task/target@7",
  "kind": "form",
  "schemaVersion": 1,
  "status": "pending",
  "title": "目标与同步模式",
  "description": "目标表不存在时会自动创建。",
  "props": {
    "fields": [
      { "name": "targetDatasourceId", "label": "目标数据源", "type": "datasource", "required": true,
        "options": [ { "value": "2", "label": "dst-mysql", "description": "dst_db", "meta": { "type": "MYSQL" } } ] },
      { "name": "targetDatabase", "label": "目标库", "type": "text", "required": true, "default": "dst_db" },
      { "name": "targetTable", "label": "目标表", "type": "text", "required": true, "default": "orders" },
      { "name": "syncMode", "label": "同步模式", "type": "sync_mode", "required": true, "default": "full",
        "options": [
          { "value": "full", "label": "全量一次性", "description": "snapshot + BATCH" },
          { "value": "incremental", "label": "增量订阅", "description": "latest-offset + STREAMING" },
          { "value": "full-incremental", "label": "全量 + 增量", "description": "initial + STREAMING" }
        ] },
      { "name": "taskName", "label": "任务名", "type": "text", "required": true, "default": "orders_sync" },
      { "name": "remark", "label": "备注", "type": "textarea", "required": false, "maxLength": 255 }
    ]
  },
  "actions": [
    { "id": "submit", "label": "生成预览", "style": "primary", "type": "submit" },
    { "id": "back", "label": "上一步", "style": "secondary", "type": "action" },
    { "id": "cancel", "label": "取消", "style": "ghost", "type": "action" }
  ],
  "errors": []
}
```

**review（confirm_required.ui）**

```json
{
  "blockId": "data-sync.create-task/review@7",
  "kind": "review",
  "schemaVersion": 1,
  "status": "pending",
  "title": "确认创建数据同步任务",
  "props": {
    "summary": [
      { "label": "任务名", "value": "orders_daily_v2" },
      { "label": "源", "value": "src-mysql / src_db.orders" },
      { "label": "目标", "value": "dst-mysql / dst_db.orders_v2" },
      { "label": "同步模式", "value": "全量 + 增量", "meta": { "startupMode": "initial", "runtimeMode": "STREAMING" } },
      { "label": "字段", "value": "id, amount, created_at" },
      { "label": "主键", "value": "id" },
      { "label": "并行度", "value": "1" }
    ],
    "warnings": [
      { "level": "info", "message": "目标表不存在时会自动创建。" }
    ],
    "preview": { "status": "passed", "message": "参数校验通过" },
    "payload": {
      "taskName": "orders_daily_v2",
      "parametersJson": "{\"definition\":{...}}"
    }
  },
  "actions": [
    { "id": "approve", "label": "创建任务", "style": "primary" },
    { "id": "reject", "label": "取消", "style": "ghost" }
  ]
}
```

**result（ui_block）**

```json
{
  "blockId": "data-sync.create-task/result@1001",
  "kind": "result",
  "schemaVersion": 1,
  "status": "completed",
  "title": "任务已创建",
  "props": {
    "taskCode": "1001",
    "name": "orders_daily_v2",
    "status": "OFFLINE",
    "definitionVersion": 1,
    "revision": 1,
    "hint": "任务默认离线，发布后才能运行。"
  },
  "actions": [
    { "id": "publish", "label": "发布上线", "style": "primary", "type": "prompt",
      "prompt": "发布任务 1001 上线" }
  ]
}
```

### 6.5 渲染规则

- 一个消息内按 `seq` / block 出现顺序渲染；`submitted` 的 form 折叠成 summary；`pending` 才可编辑。
- 同一 `blockId` 重复出现时 upsert，不重复插入。
- `block.errors` 优先于本地错误；422 返回后合并到对应 field。
- pending 时提交按钮 loading + disabled；重复点击由前端防抖 + 服务端幂等双保险。
- 表单字段错误滚动到第一个错误；后端错误保留原文（review 的 `warnings`/`notice`）。

---

## 7. 数据同步创建流程

Flow id: `data-sync.create-task`，version: 1。

### 7.1 状态机

```text
start ── blank ─────────────────────────────┐
  │                                        ▼
  └── copy ── template ── source_datasource ── source_table ──[source_key]── target ── preview
                                                                  ▲              │
                                                                  │   errors     │
                                                                  └──────────────┘
preview(ok) ── ready ──(model calls create_sync_task)── HITL review ── created ── result
preview(error) ── 重新打开 source/target，errors 内联
任意步骤 ── cancel ── cancelled
任意等待 ── timeout ── expired
```

- `source_key` 仅在源表无主键时出现（询问 chunk key 列）。
- `template` 仅在 `mode=copy` 时出现。
- `review` 不是独立的 ui_request；它是 `create_sync_task` 的 HITL 暂停，由服务端用 flow 的
  draft/preview 生成 review block。这样只有一次写确认，不重复打断。

### 7.2 Draft

```python
@dataclass
class CreateTaskDraft:
    mode: Literal["blank", "copy"] = "blank"
    template_task_code: str = ""
    source_datasource_id: str = ""
    source_database: str = ""
    source_table: str = ""
    source_primary_keys: list[str] = field(default_factory=list)
    source_chunk_key: str = ""
    target_datasource_id: str = ""
    target_database: str = ""
    target_table: str = ""
    sync_mode: Literal["full", "incremental", "full-incremental"] = "full"
    task_name: str = ""
    remark: str = ""
    parallelism: int = 1
```

前端镜像类型（只读展示用，不参与校验）：

```ts
type CreateTaskDraft = {
  mode: "blank" | "copy";
  sourceDatasourceId: string;
  sourceDatabase: string;
  sourceTable: string;
  targetDatasourceId: string;
  targetDatabase: string;
  targetTable: string;
  syncMode: "full" | "incremental" | "full-incremental";
  taskName: string;
  remark: string;
};
```

### 7.3 步骤表

| step | block | 必填 | options 来源 | 校验/副作用 | next |
| --- | --- | --- | --- | --- | --- |
| `start` | choice：空白 / 复制 | mode | 固定 | — | copy→template；blank→source_datasource |
| `template` | form：任务选择（可搜索） | templateTaskCode | `list_sync_tasks(keyword, pageSize=20)` | `get_sync_task` 读取；仅支持单表模板；预填 source/target/mapping；任务名建议 `原名_copy` | source_datasource |
| `source_datasource` | form：datasource | sourceDatasourceId | `list_data_sources(db_type=MYSQL, pageSize=50)` | `get_data_source` 取 database；非 MySQL disabled | source_table |
| `source_table` | form：table（可搜索） | sourceTable | `list_data_source_tables(datasourceId, database, keyword, pageSize=200)` | 表必须存在；`list_data_source_columns` 取主键；有主键→target；无主键→source_key | target / source_key |
| `source_key` | form：select 列 | sourceChunkKey | `list_data_source_columns` | 必须是该表字段；写入 `scan.incremental.snapshot.chunk.key-column` | target |
| `target` | form：target datasource/database/table/mode/name/remark | 5 项 | `list_data_sources(db_type=MYSQL)`；目标库默认 `get_data_source.database` | 目标 datasource 必须 MySQL；任务名非空 ≤128；remark ≤255；目标表名合法 | preview |
| `preview` | 无 block（自动） | — | — | 构造 definition；`preview_sync_task`；错误映射回 source/target；成功→ready | ready / 回到错误步骤 |

`stepCount` 动态计算（copy +1，无主键 +1）；前端只显示 `stepIndex/stepCount`，不硬编码。

v1 选项上限：数据源 50、表 200（接口上限）；超出时用 keyword 过滤，真正的搜索分页放 Phase 2。

### 7.4 同步模式映射

| UI 值 | label | `scan.startup.mode` | `execution.runtime-mode` |
| --- | --- | --- | --- |
| `full` | 全量一次性 | `snapshot` | `BATCH` |
| `incremental` | 增量订阅 | `latest-offset` | `STREAMING` |
| `full-incremental` | 全量 + 增量 | `initial` | `STREAMING` |

服务端只接受这三组；模型/前端不能传任意组合。

### 7.5 definition 构造

```python
table_ref = f"{draft.source_database}.{draft.source_table}"
sink_ref = f"{draft.target_database}.{draft.target_table}"
definition = {
    "source": {
        "type": "mysql",
        "datasource-id": draft.source_datasource_id,
        "tables": table_ref,
        "scan.startup.mode": startup_mode,
    },
    "sink": {"type": "jdbc", "datasource-id": draft.target_datasource_id},
    "route": [{"source-table": table_ref, "sink-table": sink_ref}],
    "transform": [{
        "source-table": table_ref,
        "projection": "*",              # Phase 2 支持字段映射
        "primary-keys": ",".join(draft.source_primary_keys),
    }],
    "pipeline": {
        "execution.runtime-mode": runtime_mode,
        "schema.change.behavior": "lenient",
        "parallelism": draft.parallelism,
    },
}
if draft.source_chunk_key:
    definition["source"]["scan.incremental.snapshot.chunk.key-column"] = (
        f"{table_ref}:{draft.source_chunk_key}"
    )
if not draft.source_primary_keys:
    definition["transform"][0].pop("primary-keys", None)
parameters_json = json.dumps({"definition": definition}, ensure_ascii=False)
```

- `datasource-id` 一律字符串；`tables` 逗号分隔；`route` 每源表一条。
- 无主键时用 chunk key，不伪造 `primary-keys`；最终以 `preview_sync_task` 校验为准。
- 目标表不存在不阻塞；review 里给 info warning。
- 多表/整库/字段映射是 Phase 2；v1 只生成单表。

### 7.6 preview 与错误映射

`DataSyncGateway.preview(parameters_json, name)` 调 `execute(preview_sync_task)`；
`YakApiError` 的 `business_code` + message 作为原始错误保留。映射规则（best-effort）：

| 错误包含 | 回到 step | 字段 |
| --- | --- | --- |
| `source.type` / `sink.type` / `only supports` | source_datasource / target | sourceDatasourceId / targetDatasourceId |
| `source.tables` / `route` / `transform` | source_table | sourceTable |
| `runtime-mode` / `startup.mode` | target | syncMode |
| `datasource-id` / `20016` | 对应 datasource step | source/targetDatasourceId |
| `parallelism` | target | parallelism（Phase 2 高级字段） |
| 其它 | target | `errors` 顶层 + 原始 message 放 notice |

重新打开错误步骤时，`ui_request` 带 `errors`，draft 不变；用户修正后再 preview。
最多自动重试 3 次，之后返回 `status:"error"` 给模型解释（避免死循环）。

> 已知限制：Java 侧 `ServiceException` 只有字符串，没有字段路径。要真正做字段级错误，
> Phase 2 需要 Java 返回 `{code, field, message}`；本次不改 Java。

### 7.7 复制现有任务

1. `template` 选择任务 → `get_sync_task(task_code)` 取 `parameters`、`revision`、`definitionVersion`。
2. 深拷贝 `parameters.definition`，解析：
   - source datasource / database / table；
   - sink datasource / database / route sink-table；
   - transform projection / primary-keys；
   - startup / runtime → 映射回 `syncMode`。
3. 预填 draft；任务名默认 `原名_copy`；目标表默认沿用模板。
4. 后续步骤同空白新建；**模板任务不被修改**，不带模板的 `revision`/`definitionVersion` 去 create。
5. v1 只支持单表模板；多表/整库模板返回 `notice`，提示 Phase 2 或让用户手工新建。

### 7.8 review 与 HITL

模型在 `prepare_sync_task` 返回 `status:"ready"` 后调用：

```python
create_sync_task(name=draft.task_name, remark=draft.remark, parameters_json=result.parameters_json)
```

`chat.py` 捕获 `RequireUserConfirmEvent` 时：

1. 从 pending tool call 的 input 解析 `name` / `parameters_json`；
2. 校验 `sha256(canonical(input)) == flow.prepared_hash`；
3. 用 flow 的 draft/preview 生成 review block；
4. 发 `confirm_required`，带 `ui.block`；
5. 用户 approve → 现有 `/confirm` → 工具执行；reject → 不写。

**Flow binding（重要）**：`prepare_sync_task` 返回后，`flow.status=ready` 且记录
`prepared_hash`。`create_sync_task` 的 runner 在执行前检查：

- flow 不 active：照旧走 HITL（手工/高级用法）；
- flow active 且 hash 不匹配：直接返回 `{"error":"create_input_mismatch", "message":"请使用 prepare_sync_task 返回的参数"}`，
  不触发 HITL；
- flow active 且 hash 匹配：正常 HITL，review 卡展示真实 pending input。

这样模型不能偷偷改 definition；用户看到的 review 就是即将写入的内容。

**review 卡不提供“返回修改”**（v1）：用户 reject 后不写；模型可重新调用
`prepare_sync_task(resume=true)` 回到 target。Phase 2 再给 review 卡加 edit action
（需要把 confirm 的 feedback 传回 flow，见 13 的开放问题）。

### 7.9 结果与发布

`create_sync_task` 成功后，工具返回 `ToolChunk(metadata={"uiBlock": result_block})`；
`forward_event` 发 `ui_block`。result 卡的“发布上线”是一个 `prompt` action，发
“发布任务 1001 上线”；模型调用 `publish_sync_task`，仍走 HITL（compact 确认卡）。

### 7.10 模型契约

新增工具描述（放进 `operations.yaml` 或 `flow_tools.py`）：

```text
prepare_sync_task(mode="blank", template_task_code="", initial_json="", resume=False)
```

- 只读、交互式；会通过界面收集源/目标/模式/任务名，并调用 preview。
- 返回 `status=ready` 时，必须立即用返回的 `name` / `parameters_json` 调用
  `create_sync_task`；不要修改参数。
- `status=cancelled/timeout/error` 时不要创建；向用户解释并给出下一步。
- 新建/复制任务优先用它；不要自己在对话里逐项追问，也不要在未 ready 时 preview/create。

Skill `data-sync-create-task` 相应改写：把“逐步追问 + 手工拼 definition”改为
“调用 prepare_sync_task → create_sync_task”；保留错误恢复和复制约束。

---

## 8. 后端实现计划

### 8.1 新增/修改文件

| 文件 | 责任 |
| --- | --- |
| `yak_agent/interaction/protocol.py` (new) | Pydantic 模型：`UiRequest`/`UiResult`/`UiBlock`/`UiAction`/`UiField`/`UiError`；`BLOCK_KINDS`/`FIELD_TYPES`；canonical hash |
| `yak_agent/interaction/bridge.py` (new) | `InteractionBridge`：pending future、timeout、cancel、revision、幂等、emit |
| `yak_agent/flows/data_sync_create_task.py` (new) | `DataSyncCreateTaskFlow`：步骤、draft、校验、options、definition、preview、review/result block |
| `yak_agent/flows/data_sync_gateway.py` (new) | `DataSyncGateway`：复用 `execute(op)` 调 list/get/preview/create；错误归类 |
| `yak_agent/tools/flow_tools.py` (new) | `prepare_sync_task` 工具；只读、`is_concurrency_safe=False` |
| `yak_agent/service/session.py` | `Session.interaction` / `Session.flow` 字段；创建时注入 |
| `yak_agent/service/chat.py` | 设置 bridge 的 replyId/emit；HITL 时生成 review；interrupt/timeout 取消 |
| `yak_agent/api/server.py` | `POST /agent/sessions/{sid}/ui`；status 增加 `pendingInteraction`/`flowDraft` |
| `yak_agent/api/sse.py` | 转发 `ui_request`/`ui_submitted`/`ui_block`/`ui_closed`；`confirm_required.ui` |
| `yak_agent/service/events.py` | 无需改；沿用 `emit`；`TERMINAL_TYPES` 不包含 ui 事件 |
| `yak_agent/service/persistence.py` | `flow.json` / `ui.jsonl` 读写（Phase 1 至少 flow.json） |
| `yak_agent/tools/builder.py` | 构建 `prepare_sync_task`；create 工具加 flow guard + result block |
| `yak_agent/agent/builder.py` | 把 interaction/flow 传入 tool surface |
| `yak_agent/config.py` | `ui_timeout_seconds`（`YAK_AGENT_UI_TIMEOUT_SECONDS`，默认 900） |
| `yak_agent/agent/prompt.py` | 一句话路由：新建/复制走 prepare_sync_task |
| `yak_agent/skills/data-sync/create-task/SKILL.md` | 改写流程与工具契约 |

> 包结构：`interaction/` 和 `flows/` 是新的关注点，不是任意分层；协议与场景分离，
> 避免把 GenUI 塞进 `tools/` 或 `service/chat.py`。如果评审希望更保守，可把
> `interaction/` 合并为 `yak_agent/interaction.py`，`flows/data_sync_create_task.py`
> 合并为 `yak_agent/service/data_sync_flow.py`；功能不变。

### 8.2 InteractionBridge

```python
class InteractionBridge:
    def __init__(self, session: Any, timeout_seconds: float): ...

    @property
    def pending(self) -> PendingInteraction | None: ...

    async def request(
        self, *, flow: FlowRef, step: str, block: UiBlock,
        draft: dict[str, Any], reply_id: str = "",
    ) -> UiResult:
        """Emit ui_request, await /ui submit or timeout/cancel."""

    async def resolve(self, request_id: str, result: UiResult) -> None: ...

    async def cancel(self, reason: str) -> None: ...
```

- `request` 内用 `asyncio.Lock` 保证单 pending；创建 future；`emit(session, payload)`；
  `asyncio.wait_for(future, timeout)`。
- 超时/取消：发 `ui_closed`；返回 `UiResult(status="timeout"|"cancelled")`。
- `resolve` 只接受当前 requestId；否则抛 `UiStale`。
- 幂等表：`{request_id: (revision, action_id, values_hash, result)}`，保留最近 20 条。
- `reply_id`：优先 `session.agent.state.reply_context.reply_id`；为空时用 `""`，
  前端按当前 assistant message 挂载。

### 8.3 FlowController

```python
class DataSyncCreateTaskFlow:
    async def run(
        self, *, mode: str, template_task_code: str,
        initial: dict[str, Any], resume: bool, reply_id: str,
    ) -> FlowResult:
        """Loop: request block -> apply/validate -> optionally preview; return ready/cancelled/timeout/error."""

    async def submit(
        self, *, request_id: str, revision: int, action_id: str, values: dict[str, Any],
    ) -> UiSubmitAck:
        """Validate, apply, emit ui_submitted, advance step, resolve bridge."""

    def snapshot(self) -> dict[str, Any]: ...
    def guard_create(self, values: dict[str, Any]) -> str | None: ...
    def build_review(self, tool_calls: list[Any]) -> UiBlock | None: ...
    def build_result(self, result_text: str) -> UiBlock | None: ...
```

- `run` 是唯一驱动步骤的循环；API `submit` 只负责校验/推进/唤醒。
- 步骤函数返回 `StepOutcome(next_step, errors, notice)`；`preview` 在 `target` 后自动执行。
- `reply_id` 用于 `ui_request` 关联；`ui_submitted` 的 summary 由每一步的 `summarize(values)` 生成。

### 8.4 DataSyncGateway

复用 `yak_agent.tools.registry.load_operations()` + `yak_agent.tools.runtime.execute()`：

```python
class DataSyncGateway:
    def __init__(self, auth, project_code):
        self._ops = {op["id"]: op for op in load_operations()}

    def list_datasources(self, keyword="", db_type="MYSQL") -> list[dict]: ...
    def get_datasource(self, data_source_id: str) -> dict: ...
    def list_tables(self, data_source_id, database, keyword="") -> list[dict]: ...
    def list_columns(self, data_source_id, database, table) -> list[dict]: ...
    def list_tasks(self, keyword="") -> list[dict]: ...
    def get_task(self, task_code: str) -> dict: ...
    def preview(self, parameters_json: str, name: str) -> dict: ...
```

- `execute` 是同步的；在 async flow 里用 `asyncio.to_thread(...)` 包一层，避免阻塞事件循环。
- 结果解析：`execute` 返回 JSON 字符串；用 `json.loads` 得到 `PageInfo`/对象。
- 不在 Gateway 里写 SQL、不拼 URL；只调 registry 里的 operation。
- `preview` 捕获 `YakApiError`，保留 `business_code`/message。

### 8.5 会话与状态

`Session` 增加：

```python
interaction: InteractionBridge | None = None
flow: DataSyncCreateTaskFlow | None = None
```

`create_session`：

```python
session = Session(...)
session.interaction = InteractionBridge(session, settings.ui_timeout_seconds)
session.flow = DataSyncCreateTaskFlow(
    bridge=session.interaction,
    gateway_factory=lambda: DataSyncGateway(identity.auth, int(identity.workspace_id)),
    settings=settings,
)
agent = build_agent(..., interaction=session.interaction, flow=session.flow)
```

- `flow` 每次会话一个；同一时间只跑一个 flow。
- `snapshot()` 写 `flow.json`（每次状态变更）；`GET /sessions/{sid}` 读回。
- 进程重启：`load_session` 重新建 flow，`flow.json` 恢复 draft；pending 不存在，status stale。

### 8.6 写工具 guard 与 result block

`_operation_tool` 增加可选 `flow`/`gateway`：

```python
def _operation_tool(op, auth, project_code, *, flow=None):
    if op["id"] == "create_sync_task":
        def runner(**kwargs):
            if flow and flow.active:
                error = flow.guard_create(kwargs)
                if error:
                    return error
            text = execute(op, auth, kwargs, project_code)
            block = flow.build_result(text) if flow and flow.active else None
            if block:
                return ToolChunk(content=[TextBlock(text=text)], metadata={"uiBlock": block})
            return text
        return FunctionTool(runner, ...)
```

- `guard_create` 检查 `flow.status == "ready"` + `prepared_hash == hash(name+parameters_json)`。
- 返回 `ToolChunk` 时 `ToolResultEndEvent.metadata` 会带 `uiBlock`（AgentScope 已支持）。
- `publish_sync_task` 不改；publish 仍走 HITL，结果可由 Phase 2 的 `ui_block` 增强。

### 8.7 HITL review

`chat.py` 在 `RequireUserConfirmEvent` 处：

```python
review = session.flow.build_review(paused.tool_calls) if session.flow.active else None
await emit(session, {
    "type": "confirm_required",
    "replyId": paused.reply_id,
    "toolCalls": [...],
    **({"ui": {"block": review}} if review else {}),
})
```

- `build_review` 解析 `create_sync_task` 的 input；如果 hash 不匹配，review 里加
  `warnings: [{level:"warning", message:"参数与向导草稿不一致"}]`（正常情况下 guard 已拦截）。
- review 只读；approve/reject 仍走 `/confirm`。
- approve 后工具执行；result block 由 8.6 发。

### 8.8 审计

新增事件（沿用 `audit.record_tool_call` 或独立 JSONL）：

| event | 字段 |
| --- | --- |
| `ui_request` | session, requestId, flow, step, blockId, revision |
| `ui_submit` | session, requestId, step, actionId, valuesHash, duplicate |
| `ui_cancel` / `ui_timeout` | session, requestId, reason |
| `flow_preview` | session, flow, ok, businessCode, messageHash |
| `flow_ready` | session, flow, preparedHash, summary |
| `flow_create_mismatch` | session, flow, expectedHash, actualHash |

不记录 datasource 密码/token；values 只记 hash + 安全摘要（任务名、表名可记）。

### 8.9 配置

```bash
# .env.example
YAK_AGENT_UI_TIMEOUT_SECONDS=900
```

不新增 feature flag：协议是 additive，旧客户端忽略未知事件；如果要灰度，用部署开关控制前端
是否渲染 block（后端始终可发）。

---

## 9. 前端实现计划

### 9.1 类型与 service

`service/data-agent/types.ts`：

```ts
export type UiAction = {
  id: string;
  label: string;
  style?: "primary" | "secondary" | "ghost";
  type?: "submit" | "action" | "prompt";
  prompt?: string;
};

export type UiFieldError = { field: string; code: string; message: string };

export type UiBlock = {
  blockId: string;
  kind: "choice" | "form" | "review" | "result" | "notice";
  schemaVersion: number;
  status: "pending" | "submitted" | "completed" | "cancelled" | "expired" | "error";
  title?: string;
  description?: string;
  props: Record<string, unknown>;
  actions?: UiAction[];
  errors?: UiFieldError[];
};
```

事件联合类型增加：

```ts
| { type: "ui_request"; requestId: string; replyId?: string; flow: {...}; step: string;
    stepIndex: number; stepCount: number; revision: number; expiresAt?: string;
    draft?: Record<string, unknown>; block: UiBlock }
| { type: "ui_submitted"; requestId: string; blockId: string; actionId: string;
    summary?: { label: string; value: string }[] }
| { type: "ui_block"; block: UiBlock }
| { type: "ui_closed"; requestId: string; status: "cancelled" | "expired" | "error"; reason?: string }
```

`confirm_required` 增加 `ui?: { block: UiBlock }`。

`service/data-agent/sessions.ts`：

```ts
export type UiSubmitResult =
  | { accepted: true; requestId: string; revision: number; duplicate?: boolean }
  | { accepted: false; code: string; errors?: UiFieldError[] };

export async function submitAgentUi(sessionId, payload, identity, signal): Promise<UiSubmitResult>;
```

- 422 不抛异常，返回 `{accepted:false, code:"ui_invalid", errors}`；其他错误抛
  `DataAgentApiError`。
- `responseError` 扩展：`detail` 为对象时取 `detail.message`/`detail.code`。

### 9.2 Stream 与 reducer

- `stream.ts` 的 `parseAgentSseFrame` 增加 4 个事件；`consumeAgentStream` 不把
  `ui_request` 当终止事件。
- `useDataAgentConversation` 增加：
  ```ts
  const [pendingUi, setPendingUi] = useState<PendingUiRequest | null>(null);
  ```
  `createStreamOptions` 增加 `onUiRequest(event)`；`onEvent` 处理 `ui_submitted`/`ui_block`/`ui_closed`；
  `submitUi` 调用 `submitAgentUi`，成功清 pending，422 设置 `uiErrors`。
- `conversation-reducer.ts` 增加 `UI_BLOCK_UPSERT` / `UI_SUBMITTED` / `UI_CLOSED`；
  action 里按 `blockId` upsert 到对应消息的 `blocks`。**同时消费 `seq`**：
  - 维护每个会话的 `lastSeq`；`event.seq <= lastSeq` 丢弃；`seq > lastSeq + 1` 时
    `restoreSessionSnapshot` 补齐（与现有 `replay_reset` 共用）。
- `restoreSessionSnapshot` 读取 `status.pendingInteraction`，恢复表单；history 的 `ui` block
  （Phase 2）恢复已完成步骤。

### 9.3 组件注册表

```text
components/workspace/conversation/genui/blocks/
  UiBlockRenderer.tsx        // kind -> component
  ChoiceBlock.tsx
  FormBlock.tsx
  FormField.tsx              // field.type -> control
  DatasourceField.tsx
  TableField.tsx
  SyncModeField.tsx
  ReviewBlock.tsx
  ResultBlock.tsx
  NoticeBlock.tsx
```

- `UiBlockRenderer` 只接受 `block` + `onAction` + `disabled`；
  `onAction(actionId, values?)` 由上层映射到 `/ui` 或 `/confirm`。
- `FormBlock` 内部维护 `values`（初值来自 field.default/draft），提交前做 required/长度/枚举的
  前端校验；服务端 422 的 errors 合并到 `fieldErrors`。
- `DatasourceField` 复用现有卡片样式（type badge、database、disabled 原因）；
  `TableField` 复用表选择列表（搜索、主键）；`SyncModeField` 复用三张模式卡。
- `ReviewBlock` 渲染 summary/warnings/preview；approve/reject 只在 `confirm_required` 场景出现；
  如果作为 `ui_request` 出现（Phase 2 edit），actions 走 `/ui`。
- `ResultBlock` 的 `prompt` action 调 `onSendPrompt(prompt)`；不直接发 HTTP。

### 9.4 布局与顺序

- `AssistantMessage` 改为：文字/时间线 + **按 `blocks` 顺序渲染**；
  `pendingConfirmation` 的 review 卡渲染在最后（或作为 block 插入）。
- 新消息有 `blocks` 时不再渲染 `DataSyncToolCards`；没有 `blocks` 的历史消息继续走旧渲染
  （标记 legacy），Phase 2 做历史迁移后删除。
- `DataSyncToolCards` 的 `hasSelection` 正则、`sourceTable` 正则、`DataSyncNextStepCard`
  在新流程下线；不再作为新消息的渲染路径。
- 表单卡最大宽度与现有卡片一致；移动端单列；长表列表限高滚动。

### 9.5 错误/加载/禁用

- pending：submit loading、按钮 disabled；`expiresAt` 到点显示“已过期，请重新发起”。
- 422：字段下方红字；顶部“请修正 2 项”；不关闭表单。
- 409 stale：提示“该步骤已更新”，自动拉取最新 pending；不重复提交。
- 410：折叠为 expired，显示原因。
- 工具 error：`ToolCallCard` 仍显示；模型文字解释；不自动重试写操作。
- 网络断开：现有 `isReconnecting` 提示；重连后 replay/restore。

### 9.6 历史与兼容

- Phase 1：当前 turn 的 block 来自 SSE；刷新时 `pendingInteraction` 恢复；已完成的 result
  block 若不在 history 中，可通过 `ui.jsonl` + `serialize_history` 补（Phase 1 做最小版：
  `ui.jsonl` 记录 `ui_block`，`session_messages` 按 replyId 挂到 assistant message）。
- 旧会话没有 `ui` block：`DataSyncToolCards` 继续渲染；不迁移旧数据。
- `genui-preview` 页面更新为按 block props 渲染，作为组件的静态验收页。

### 9.7 前端测试

- 单测（node:test）：`ui_request` 解析、reducer upsert/seq 丢弃、422 errors 合并、
  `FormBlock` 的 required/长度、`ReviewBlock` 的 approve/reject。
- 组件测试：现有 entrypoint 测试继续通过；`ConfirmationCard` 在 `ui.block` 存在时渲染
  `ReviewBlock`，无 `ui` 时走旧路径。
- 构建：`npm run test:data-agent`、`npm run build`；typecheck 仍有既有的
  `dimension-editor.tsx:1606` 无关错误，不作为本次门槛。

---

## 10. 失败矩阵

| 场景 | 服务端 | 前端 | 恢复 |
| --- | --- | --- | --- |
| 双击提交 | 第二次同 values → 200 duplicate；不同 → 409 | 按钮 loading + 防抖 | 无重复写 |
| revision 过期 | 409 `ui_stale` | 拉最新 pending | 重新填写 |
| 字段非法 | 422 `ui_invalid` + errors | 内联错误 | 原地修正 |
| 提交后网络断 | future 仍 pending；事件已入 log | 重连 replay | 可重新提交（幂等） |
| SSE 重放 reset | 保留 EventLog + status | `restoreSessionSnapshot` | pending 恢复 |
| 用户停止 | 取消 future，`ui_closed(cancelled)` | 折叠表单 | 可重新发起 |
| 超时 | resolve timeout，`ui_closed(expired)` | 折叠 + 提示 | 重新发起 |
| Agent 进程重启 | turn stale；draft 在 flow.json | 提示“上一轮中断” | 发“继续”恢复向导 |
| preview 失败 | 重开步骤 + errors | 内联错误 | 修正后重试 |
| 非 MySQL 目标 | options disabled / 服务端拒绝 | 不可选 | 换数据源 |
| 源表无主键 | 增加 source_key 步骤 | 选 chunk key | 继续 |
| 目标表不存在 | preview 不阻塞；review warning | 显示 warning | 创建时自动建表 |
| 模型改了 definition | guard hash 不匹配，直接返回错误 | 不弹 HITL | 重新走向导 |
| 重复 create | 第一次后 `status=created`；第二次被 guard 拒绝（status != ready） | 结果卡只渲染一次 | Phase 2 可返回缓存结果或加跨重启幂等键 |
| 未知 block kind | 正常发送 | notice fallback | 升级前端 |
| 旧会话 | 无 block | legacy 卡片 | 不迁移 |

---

## 11. 测试与验收

### 11.1 测试金字塔

- **单元**：protocol 模型/序列化、bridge（单 pending、超时、取消、revision、幂等）、
  flow（每步 apply/validate/next/back、无主键分支、copy 预填、preview 错误映射）、
  gateway（用 stub execute 验证 op 参数）、review/result block 生成。
- **API**：`/ui` 的 404/409/410/422/403；SSE 重放包含 ui 事件；status 的 pendingInteraction；
  interrupt 取消 pending。
- **集成**：用 fake bridge 自动提交值，跑完整 flow；断言 preview 在 ready 前、create 只在 ready 后；
  断言 guard 拒绝篡改的 definition。
- **前端**：parser/reducer/FormBlock/ReviewBlock；现有 59 个 data-agent 测试不回归。
- **Live smoke**：新 `smoke/genui_create_task_check.py`：
  - 起本地 stub 后端（沿用 `smoke/create_task_check.py` 的 datasources/tables/columns/preview/create）；
  - 起 FastAPI app（TestClient 或 uvicorn），读 SSE；
  - 收到 `ui_request` 按脚本自动提交（数据源 1 → 表 orders → 目标 2/orders_v2 → full-incremental → 任务名）；
  - 断言：没有自然语言选择；preview 在 create 前；HITL review 含 definition 摘要；
    create 的 definition 正确；result block 出现；重复提交不重复创建。
- **Golden 会话**：空白单表、复制单表、无主键、preview 失败、取消、超时、断线重连、
  非 MySQL、空任务名、remark 超长、模型篡改参数。

### 11.2 验收标准

1. 新会话里“新建同步任务”从源数据源到创建完成，全部通过 block 交互，**不再出现**
   `/源表用/`、`/目标数据源用/` 这类自然语言编码。
2. 服务端在 `target` 未提交前不可能 preview/create（guard 断言）。
3. preview 错误能在 1 次内回到对应字段/步骤，用户不用重开对话。
4. 刷新/重连后 pending 表单还在；提交后不重复创建。
5. HITL review 展示任务名、源/目标、模式、字段、主键、preview 状态和 warning；
   reject 不产生任务。
6. 结果卡展示 taskCode/status/definitionVersion/revision；发布入口仍走 HITL。
7. 旧会话仍能打开；旧卡片不报错。
8. `unittest`、`ruff check`、`ruff format --check`、`npm run test:data-agent`、`npm run build` 通过
   （typecheck 的既有无关错误除外）。

### 11.3 命令

```bash
cd yak-ops-agent
.venv/Scripts/python -m unittest discover -s tests -q
.venv/Scripts/python -m ruff check yak_agent tests smoke
.venv/Scripts/python -m ruff format --check yak_agent tests smoke
.venv/Scripts/python smoke/genui_create_task_check.py

cd ../yak-ops-ui/apps/web
npm run test:data-agent
npm run build
```

---

## 12. 分阶段

### Phase 1（本次）

- 协议 + bridge + `/ui` + status pending。
- `prepare_sync_task`：空白、单表、MySQL→MySQL、主数据源/表/目标/模式/任务名、
  无主键切分列、preview。
- HITL review 增强 + result block。
- 前端 block registry：choice/form（datasource/table/sync_mode/text/textarea）/review/result/notice。
- 新消息下线推断卡片；旧消息保留。
- 单测 + API 测试 + live smoke。

### Phase 2

- 复制任务模板选择、复制模板的预填与多表模板提示。
- review 的“返回修改”（需要 confirm feedback / 或 review 改为 ui_request + 写授权 token）。
- 字段映射（projection/primary-keys）、多表、整库。
- 历史 `ui` block 持久化与旧卡片迁移。
- create 的跨重启幂等键（需要 Java 支持或本地记录）。
- preview 字段级错误（需要 Java 返回结构化错误）。

### Phase 3

- 其它场景：排查实例选择、时间范围、告警确认、建模表单。
- 通用 `ask_user` 工具（ad-hoc block），或把 `prepare_*` 模式复制到其它域。
- 外部客户端适配（AG-UI/MCP Apps）——只有确有外部客户端时再做。

---

## 13. 评审时需要拍板

| # | 决策 | 推荐 | 备选/代价 |
| --- | --- | --- | --- |
| 1 | 向导是否由服务端拥有步骤（`prepare_sync_task`） | **是**：确定性、可测、防模型跳步 | 模型每步自己 `request_ui`：灵活但不可控 |
| 2 | preview 是否在向导内自动执行 | **是**：错误原地回填，少一轮模型 | 模型另行调用 preview：多轮、错误映射分散 |
| 3 | 最终 review 是否复用 HITL | **是**：不新增写路径，一次确认 | 独立 review + 写授权 token：可 edit，但引入 bypass 机制 |
| 4 | v1 是否只做单表 | **是**：先把主路径做扎实 | 一开始多表/整库：UI 和 definition 复杂度翻倍 |
| 5 | 草稿恢复语义 | **是**：持久化 draft；进程重启后 turn stale，用户“继续”重开 | 持久化 pause/future：需要 durable agent runtime，超出本次 |
| 6 | block 粒度 | **是**：通用 `form` + 字段类型 + `review/result` | 每步独立 block 组件：前端组件爆炸 |
| 7 | 旧推断卡片 | **是**：仅历史兼容，新消息不走 | 立即删除：旧会话体验回退 |
| 8 | create guard | **是**：flow active 时 hash 不匹配直接拒绝 | 只靠 review 警告：模型可能写错 definition |

---

## 14. 风险与缓解

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 模型不调用 `prepare_sync_task`，直接 preview/create | 绕过向导 | skill + tool description + create guard（flow active 时）；prompt 只留一句路由 |
| preview 错误是字符串，映射不准 | 用户改错字段 | 保留原始 message + 默认回 target；Phase 2 Java 结构化错误 |
| 长表单等待占住 turn | 模型/会话长时间 busy | 900s 超时；前端可取消；不阻塞其他会话 |
| SSE 断线/重放 | 表单丢失/重复 | pendingInteraction + revision + 幂等；seq 缺口触发快照 |
| 进程重启 | pending 丢失 | draft 持久化；提示 stale；重新进入向导 |
| 重复 create | 重复任务 | review + guard + 前端防抖；Phase 2 幂等键 |
| block schema 演进 | 旧前端不识别 | schemaVersion + 未知 kind fallback + additive |
| 前端组件复杂度 | 维护成本 | 通用 FormField + 5 个 block kind；不做一个字段一个组件 |
| 测试成本 | 回归风险 | fake bridge 集成测试 + live smoke + golden 会话 |

---

## 15. 参考

### Dify（commit `d9622af455ba75ae85fef41dabc528e0b1474286`）

- `api/core/workflow/nodes/human_input/pause_reason.py:24-49`
- `api/core/workflow/nodes/human_input_v2/node.py:93-163`
- `api/core/workflow/nodes/human_input_v2/events.py:10-28`
- `api/core/workflow/nodes/human_input_v2/runtime.py:16-28`
- `api/services/human_input_v2/runtime.py:19-89`
- `api/services/human_input_v2/submission_service.py:72-77,445-523,879-938`
- `api/core/human_input_v2/resolved_form.py:16-113`
- `api/core/workflow/nodes/human_input_v2/form_compiler.py:42-87`
- `api/core/workflow/nodes/human_input/entities.py:222-377`
- `api/core/workflow/nodes/human_input/enums.py:37-58`
- `api/core/app/entities/task_entities.py:257-303,344-374`
- `api/models/workflow.py:2146-2211`
- `api/models/human_input_v2.py:1138-1198`
- `api/repositories/human_input_v2/sqlalchemy_form_repository.py:329-367`
- `api/controllers/common/human_input.py:30-48`
- `api/controllers/common/human_input_v2_errors.py:11-28,87-95`
- `api/services/workflow_event_snapshot_service.py:205-216,854-869`
- `api/services/workflow_run_agg.py:332-395`

### 外部协议/文档

- LangGraph interrupts: https://docs.langchain.com/oss/python/langgraph/interrupts
- LangGraph human-in-the-loop: https://docs.langchain.com/oss/python/langgraph/human-in-the-loop
- AG-UI events: https://docs.ag-ui.com/concepts/events
- AG-UI state: https://docs.ag-ui.com/concepts/state
- AG-UI interrupts: https://docs.ag-ui.com/concepts/interrupts
- AG-UI schema: https://docs.ag-ui.com/spec/1.0/schema.md
- AI SDK tool usage: https://ai-sdk.dev/docs/ai-sdk-ui/chatbot-tool-usage
- CopilotKit HITL: https://docs.copilotkit.ai/human-in-the-loop
- MCP Apps: https://mcpui.dev/guide/protocol-details
- MCP Elicitation schema: `schema/2025-06-18/schema.ts:1456-1565`（Dify 文档引用）

### 本仓库

- `docs/commercial/structured-interaction-plan.md`（v1 概览）
- `docs/commercial/data-sync-domain-pack-plan.md`（场景/工具面）
- `yak_agent/service/chat.py:196-217`（现有 HITL 暂停）
- `yak_agent/api/server.py:589-621`（现有 /confirm）
- `yak_agent/tools/runtime.py:79-109`（execute）
- `yak_agent/operations.yaml:137-211`（datasource/catalog/create schema）