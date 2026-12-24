# Data Agent 页面上下文与表单建议前端方案

> 对应上游 PR：`#1918 feat(agent): add page-scoped context and form proposals`
> 日期：2026-12-23
> 范围：`yak-ops-ui` 前端实现；`yak-ops-agent` 后端能力已合入上游 `main`，本文只做契约引用与前端设计。

## 0. 结论

PR `#1918` 只合入了 `yak-ops-agent` 后端（页面上下文注册、页面会话隔离、问题数据范围守卫、只读表单建议工具、SSE `form_proposal` 事件、建议状态持久化与解决接口），合并提交 `73a368e9cc` 没有修改 `yak-ops-ui`。

当前 `main` 前端尚未实现对应能力：

- `service/data-agent/sessions.ts` 的 `createAgentSession` 发送空的 `POST /agent/sessions`，不传页面上下文；
- `service/data-agent/types.ts` 没有 `AgentPageContext`、`AgentFormProposal` 等类型，`AgentStreamEvent` 没有 `form_proposal`；
- `service/data-agent/stream.ts` 不解析 `form_proposal` 事件；
- 数据同步列表 / 详情 / 编辑页没有页面助手入口和页面上下文绑定；
- 数据同步编辑器没有表单建议展示、校验、应用到草稿的链路。

仓库历史中存在过一版页面助手前端接入，随后在 `f83ebcbbb4 revert(agent): roll back page-context frontend integration` 中整体回滚。回滚前的表单 patch 逻辑基于旧版同步表单字段路径（如 `/source/datasource-id`、`/route/0/sink-table`、`/pipeline/parallelism`），与当前 `SyncForm` v2（`/source/datasourceId`、`/tables/0/target`、`/execution/parallelism`）不一致，不能直接 cherry-pick，需要按当前后端契约重新设计实现。

本方案目标是恢复并完善页面助手前端闭环：

1. 在支持页面内提供基于当前页面/对象的 Data Agent 助手，自动携带页面上下文，支持会话复用与恢复；
2. 在数据同步任务编辑页展示只读表单修改建议，由用户确认后应用到表单草稿，再由用户手动保存/发布；
3. 所有页面能力、字段范围、对象范围与敏感字段约束由后端兜底，前端做第二层校验和明确交互，不自动提交、不自动保存。

---

## 1. 现状核实

### 1.1 后端已具备能力（PR `#1918`）

#### 页面注册表

`yak-ops-agent/yak_agent/pages.yaml` 注册了 4 个页面：

| `page` | 标题 | `objectType` | `objectId` | 允许的 `tab` | 允许的只读工具 | 表单建议 |
| --- | --- | --- | --- | --- | --- | --- |
| `datasource.detail` | 数据源详情 | `datasource` | 必填 | `overview`、`tables`、`columns` | `get_data_source`、`list_data_source_tables`、`list_data_source_columns` | 无 |
| `data-sync.task.list` | 数据同步任务列表 | `data-sync-task` | 可空 | `list` | `list_sync_tasks`、`get_sync_overview` | 无 |
| `data-sync.task.detail` | 同步任务详情 | `data-sync-task` | 必填 | `definition`、`instances`、`logs`、`offset` | `get_sync_task`、`preview_sync_task`、`list_sync_instances`、`get_sync_instance_detail`、`query_task_log`、`get_data_source`、`list_data_source_tables`、`list_data_source_columns` | 无 |
| `data-sync.task.editor` | 同步任务编辑 | `data-sync-task` | 必填 | `basic`、`source`、`sink`、`route`、`transform` | `get_sync_task`、`preview_sync_task`、`get_data_source`、`list_data_source_tables`、`list_data_source_columns`、`propose_form_patch` | `data-sync-task-editor`（`mode: update`、`version: 2`） |

页面会话由后端限制为严格页面范围：只注册该页面的只读工具和页面提示词，不接入技能、长期记忆、工作区文件工具和 PTC；`PageToolGuard` 会在工具执行前校验 `objectId` 与数据源/任务/实例的归属关系。

编辑器页面的表单契约（必须与当前 `SyncForm` v2 字段一致）：

```text
/mode                         string
/strategy                     string
/source/type                  string
/source/datasourceId          string
/sink/type                    string
/sink/datasourceId            string
/tables/*/source/table        string
/tables/*/target              string
/tables/*/chunkKey            string
/tables/*/projection          string
/tables/*/filter              string
/tables/*/primary-keys        string
/execution/parallelism        integer
/execution/timeZone           string
```

限制：`sensitive_paths: [/source/password, /sink/password]`，`max_patch_bytes: 16384`，`max_items: 100`。注意 `tables` 项下的字段名是字面量 `primary-keys`（带连字符），且 `tables` 是数组，路径形如 `/tables/0/target`。

#### 会话创建与页面上下文

`POST /agent/sessions`：

- 无 body 或 body 为空：创建普通全局会话，返回 `{ sessionId }`；
- 带 `page` 字段：创建或复用页面会话，返回 `{ sessionId, created, pageContext }`；
- 可传字段：`page`、`objectType`、`objectId`、`objectName`、`tab`；`CreateSessionBody` 为 `extra="forbid"`，不能传额外字段；
- 只传 `objectType`/`objectId`/`objectName`/`tab` 而不传 `page`，返回 `422 InvalidPageContext`；
- 校验规则：`page` 匹配 `^[a-z][a-z0-9.-]{1,63}$`；`tab` 必须在页面注册的 `tabs` 白名单中（前端原始 tab 名如 `status`、`log` 不能直接发送）；`objectId`、`tab` 等非法时返回 `422`。
- 会话复用键为 `(owner, workspaceId, contextKey)`，其中后端 `contextKey = page|objectType|objectId`，**不包含 `tab` 和 `objectName`**；
  - 同一页面 + 同一对象的同一用户/工作空间会复用同一个会话；
  - `tab` 或 `objectName` 变化时，后端会在同一会话上更新 `pageContext` 并重建页面 Agent（历史对话保留）；
  - 会话正在处理、排队或等待确认时更新上下文返回 `409 SessionBusy`；
- 页面会话标题自动生成：`页面标题 · objectName 或 objectId`；
- 页面上下文由后端渲染到系统提示词末尾的 `<page-context source="host">` 块中，前端**不要**再把页面上下文拼接进用户消息文本。

#### 表单建议协议

编辑器页面会话具备只读工具 `propose_form_patch(summary, patch, warnings?)`。后端校验路径白名单、值类型、敏感路径、重复路径、字节数与条数限制，不执行任何平台写操作。

建议对象结构：

```json
{
  "type": "form_proposal",
  "proposalId": "prop_xxx",
  "page": "data-sync.task.editor",
  "formId": "data-sync-task-editor",
  "mode": "update",
  "version": 2,
  "summary": "将目标表改为 orders",
  "patch": [
    { "path": "/tables/0/target", "value": "orders" }
  ],
  "warnings": ["需要确认目标库权限"],
  "status": "pending",
  "resolvedAt": null,
  "createdAt": "2026-12-23T00:00:00+00:00",
  "expiresAt": "2026-12-23T00:30:00+00:00"
}
```

- 建议默认 30 分钟过期；会话最多持久化最近 50 条建议；
- 产生建议时，SSE 在 `tool_result` 之前发送事件：

  ```json
  {
    "type": "form_proposal",
    "proposal": { "...": "上述建议对象" },
    "toolCallId": "...",
    "replyId": "..."
  }
  ```

- `GET /agent/sessions` 返回的会话摘要新增可选字段：`page`、`pageTitle`、`objectType`、`objectId`；
- `GET /agent/sessions/{sid}` 返回 `pageContext` 和 `proposals`（读取时会把过期 pending 建议标为 `expired`）；
- `POST /agent/sessions/{sid}/proposals/{proposalId}` body `{ "status": "applied" | "dismissed" }`，返回 `{ proposal }`；
  - 仅允许 `pending -> applied/dismissed`；
  - 过期建议返回 `409 ProposalExpired`，不存在返回 `404 ProposalNotFound`，状态冲突返回 `409 ProposalStateConflict`；
  - 该接口只更新建议状态，不修改同步任务，前端仍必须由用户手动保存/发布。

### 1.2 当前前端缺口

- 页面上下文与服务层类型缺失：`createAgentSession` 不发送页面上下文，也没有页面会话返回值类型；
- 建议协议缺失：没有 `form_proposal` SSE 解析、没有建议状态、没有解决建议 API 调用；
- 页面助手 UI 缺失：没有随页面打开的浮动助手/侧边面板，也没有推荐问题、页面上下文标识、建议卡片；
- 编辑页没有表单建议适配器：没有 v2 路径校验、当前值读取、原子 patch 应用、草稿更新；
- 页面上下文映射缺失：数据同步列表/详情/编辑页、数据源页没有生成页面上下文；
- 数据源详情页当前前端不存在（只有数据源列表 + 编辑弹窗），`datasource.detail` 需要单独决定接入载体（见 4.2）。

---

## 2. 目标与边界

### 2.1 目标

1. 在已注册页面提供上下文感知的 Data Agent 助手：打开即绑定当前页面与对象，后端按页面只读工具范围工作。
2. 会话生命周期与后端一致：同页面同对象复用会话、恢复历史与未处理建议；切换对象 / 页面时切换到对应页面会话；tab 变化同步更新上下文。
3. 在数据同步编辑页支持表单修改建议：展示摘要、风险提示、字段差异（当前值 vs 建议值），用户点击应用后只更新本地表单草稿，不自动保存/发布。
4. 全链路可恢复：刷新页面、关闭重开助手后可恢复对话历史、页面上下文和 pending 建议。
5. 保持独立 `/data-agent` 页面现有全局会话能力不受影响。

### 2.2 非目标（本期不做）

- 不新增后端页面注册或修改 `pages.yaml` / 提示词；
- 页面会话中不提供写工具确认执行（表单建议是唯一写入入口，且只写前端草稿）；
- 不支持跨对象共享一个页面会话；
- 不支持新建任务页（`/data-sync/new/*`）的表单建议：后端 `data-sync.task.editor` 要求 `objectId` 必填且 `form.mode = update`，新建任务没有任务编码；本期隐藏助手入口，待后端支持 create 表单契约后另行设计；
- 不把页面会话显示到独立 `/data-agent` 全局会话侧栏；
- 不实现数据源详情新页面本身；数据源上下文接入方式见 4.2。

### 2.3 设计原则

1. **后端是安全边界**：前端只做展示和第二层校验，不能假设前端校验可以替代 `PageToolGuard` / `propose_form_patch` 后端校验。
2. **上下文由后端注入**：前端不把 `hostContext`、URL、页面标题拼进用户消息；仅通过 `POST /agent/sessions` 的页面上下文字段传递，避免重复注入和提示词污染。
3. **不降级到全权限会话**：页面上下文创建失败（`422` 未知页面/非法 tab）时明确报错，不静默创建无页面上下文的全局会话。
4. **建议不自动生效**：应用建议只改 `useEditorSession` 的表单草稿，不调用保存/发布接口；用户必须自己点击页面原有的保存/发布按钮。
5. **不落敏感数据**：不把含连接密码的完整表单快照写入 `sessionStorage`/`localStorage`；新旧方案不再采用旧的跨页 sessionStorage 交接。
6. **失败不产生半应用状态**：表单 patch 先整体校验再一次性应用到深拷贝，任一字段不合法则整条建议拒绝应用且不标记为已应用。

---

## 3. 交互设计

### 3.1 页面助手形态

建议采用**页面内浮动助手**，而不是跳转独立 `/data-agent` 页面：

- 右下角浮动按钮（图标 + 文案/tooltip 可访问名称：`打开 Data Agent 助手`）；
- 点击打开右侧/右下悬浮面板（宽度约 420~460px，窄屏全屏），支持收起；
- 面板结构：
  1. 顶部：Data Agent 标题 + 当前上下文标识（页面名 · 对象名 / ID · tab 标签）+ 状态提示；
  2. 中间：消息列表（复用现有 `MessageList` / `DataAgentPromptComposer` 的展示能力或同域组件）；
  3. 建议区：待处理建议卡片列表（放在输入框上方，独立滚动，见 3.4）；
  4. 底部：输入框与发送/停止按钮、提示「AI 生成内容仅供参考，保存和发布仍由你确认」。
- 页面顶部可额外提供入口按钮：
  - 数据同步列表页：`AI 分析` / `询问 Agent`；
  - 数据同步详情页：`询问 Agent`（按当前 tab 预置不同提示词：日志 tab 问日志异常，其他 tab 问配置与运行状态）；
  - 数据同步编辑页：`询问 Agent`（提示词聚焦配置检查和生成可应用建议）；
  - 点击入口时打开面板，并可预填一条建议提示词（由用户确认发送，不自动发送，避免未经用户确认消耗 token / 触发工具调用；如产品要求自动发送，作为可选项配置）。
- 空态展示简短推荐问题（按页面不同），不超过 3 条；遵循前端文案极简原则，不写大段教程；
- 面板内容在打开时才挂载（关闭时卸载会话 Hook），避免未打开助手时在后台请求 `GET /agent/sessions` 或创建页面会话；重新打开时再 `POST /agent/sessions` 恢复历史和建议；
- 现有 `DataAgentPromptComposer` 没有 `disabled` 属性且 `initialValue` 只在挂载时生效：会话未就绪/上下文加载中时页面助手不渲染输入框，改用加载态；点击推荐问题通过变化 `key` + `initialValue` 或直接发送来填入/提交，不修改共享 Composer 的既有语义。

### 3.2 各页面上下文映射

| 前端页面 / 路由 | `page` | `objectType` | `objectId` | `objectName` | `tab` 映射 |
| --- | --- | --- | --- | --- | --- |
| 数据同步列表 `/data-sync` | `data-sync.task.list` | `data-sync-task` | 不传 | 不传（后端标题自动生成） | 固定 `list` |
| 数据同步详情 `/data-sync/:id/detail` | `data-sync.task.detail` | `data-sync-task` | `String(taskId)` | 已加载的任务名 `task.name` | 前端 `activeTab`: `status -> instances`、`log -> logs`、`offset -> offset`；后端 `definition` 预留给未来详情页的「任务定义」tab |
| 数据同步编辑 `/data-sync/:id/edit` | `data-sync.task.editor` | `data-sync-task` | `String(taskId)` | 任务名 / 编辑器名称（加载后回填） | 编辑区锚点映射：`datasource -> basic`、`source -> source`、`target -> sink`、`field-mapping -> transform`；其余映射到 `sink` 或回退 `basic` |
| 数据同步新建 `/data-sync/new/*`、`/data-sync/new/:scope` | 不接入 | — | — | — | 无 `objectId`，后端要求必填且仅支持 update 表单，本期不显示助手 |
| 数据源列表 `/data-source` / 数据源编辑弹窗 / 未来详情页 | `datasource.detail` | `datasource` | `String(datasourceId)` | 数据源名称 | 当前前端没有数据源详情页；见 4.2 |

关键约束：

- `objectType` 必须始终发送：后端 `PageSpec.validate_context` 会对 `object_type` 做白名单校验，缺失会被视为不支持的页面上下文（`422`）；
- 发送给后端的 `tab` 必须是 `pages.yaml` 白名单里的值，**前端内部 tab 名不能直接发送**（例如 `status`/`log` 发过去会 `422`）；
- `tab` 缺失是允许的（`tab` 可选）；但本方案尽量发送准确映射，让助手知道用户当前关注点；
- 详情页 `task` 加载完成前 `objectName` 不可用，可以先不建会话，等任务加载后创建/更新；至少 `objectId` 从路由即可取得；
- 数据同步列表页 `objectId` 不传；`POST /agent/sessions` 的 JSON 中应省略值为 `undefined` 的字段（`JSON.stringify` 天然省略），避免传入 `null`/空字符串造成校验错误（`tab` 为空时也建议省略）。

### 3.3 会话生命周期与上下文同步

由于后端按 `page|objectType|objectId` 复用会话：

1. **打开面板时获取/创建页面会话**
   - 面板打开且页面上下文完整时调用 `POST /agent/sessions`（携带页面上下文）；
   - 若返回 `created: false`（已有页面会话），加载 `GET /agent/sessions/{sid}`、`/messages`、`/queue`，恢复历史消息、`pageContext`、`proposals`、pending confirmation / active turn；
   - 若 `created: true`，进入空对话；用户发送消息时直接向该 session 发送；
   - 若面板关闭后重新打开，再次 `POST /sessions` 得到同一 session 并恢复；
   - 若返回 `404 SessionNotFound`（会话被清理）：清空本地 sessionId，重新创建一次。

2. **对象变化（`contextKey = page|objectType|objectId` 改变）**
   - 例如从任务 A 详情切到任务 B 详情、编辑页返回列表：中止旧页面的流、清空当前消息/建议/待确认状态，按新上下文重新 `POST /sessions`；
   - 不复用旧会话，因为对象不同，后端本身也会分配新会话。

3. **同一对象内 tab / objectName 变化**
   - 同一 `contextKey` 下 tab 变化：调用 `POST /agent/sessions` 发送新上下文；后端复用 session 并更新 `pageContext`（必要时重建页面 Agent）；
   - 请求去抖（约 200~300ms），避免滚动/切 tab 高频触发；使用请求序号/AbortController 丢弃过期响应；
   - 若当前正在发送/等待确认/排队，后端返回 `409 SessionBusy`：保留旧上下文继续当前轮次，在面板显示轻量提示「上下文将在当前回答结束后更新」，并把待同步上下文记下，等 turn 结束后重试；
   - 对象名可能在任务异步加载完成后才拿到，此时同一 `contextKey` 下补发一次上下文更新即可。

4. **页面切换 / 面板卸载**
   - 前端中止流连接（不取消后端已开始的 turn，沿用现有中断/恢复语义）；
   - 再次进入同页面同对象时通过后端会话恢复历史。

5. **页面会话与全局会话隔离**
   - 页面助手不展示会话侧栏，不提供「新建会话」：后端同一页面/对象固定复用一个会话；如需彻底重置可在后续版本增加「删除当前页面会话并重新创建」；
   - 独立 `/data-agent` 页面加载 `GET /agent/sessions` 后，过滤掉带 `page` 字段的页面会话（只保留普通全局会话）；若用户直接访问页面会话 URL `/data-agent/sessions/:id`，提示「该会话绑定页面上下文，请在对应页面使用页面助手」，避免在没有表单上下文时误操作；
   - 页面会话标题后端已生成为 `数据同步任务详情 · xxx`，页面助手顶部显示当前上下文标签即可。

### 3.4 表单修改建议交互（仅数据同步编辑页）

**展示位置**：页面助手面板内输入框上方固定建议区；当无 pending 建议时不占空间；多条建议按创建时间倒序或顺序展示，每条可折叠。

**建议卡片内容**：

- 标题：`AI 表单修改建议` + 状态徽标（`待处理` / `已应用` / `已忽略` / `已过期`）；
- `summary`；
- 字段变更列表：对每个 patch 项显示
  - 可读字段名（由前端路径映射得到，例如 `/tables/0/target` -> `表 1 · 目标表`，`/execution/parallelism` -> `执行并发度`）+ 原始 JSON Pointer 路径（monospace，方便排查）；
  - 当前表单值（实时从当前 `editor.definition` 读取并格式化，显示 `未设置` 或 JSON 字符串）；
  - 建议值；
  - 若当前值与生成建议时的值已经不同（表单被用户改过），以当前值为准并在详情中体现，不静默覆盖用户修改以外的字段；
- `warnings`（如有，黄色提示块）；
- 操作按钮：
  - 主按钮 `应用到表单`（受校验、编辑锁定、匹配页面/表单版本控制）；
  - 次按钮 `忽略`；
  - 处理中禁用并显示 loading；错误就地显示在卡片内（`role="alert"`）；
- 已过期建议：显示 `已过期`，禁用应用按钮，提供「移除」/刷新状态；
- 不匹配当前页面/表单/任务/版本的建议：禁用应用，显示明确原因，不自动应用。

**应用流程（用户点击「应用到表单」）**：

```text
1. 校验建议上下文：
   proposal.page === "data-sync.task.editor"
   proposal.formId === "data-sync-task-editor"
   proposal.mode === "update"
   proposal.version === 2
   proposal.status === "pending" 且未过期
   当前编辑对象 taskId 与建议所属页面对象一致（页面会话已按 objectId 隔离，仍做一致性检查）
2. 校验编辑状态：任务可编辑（非只读、非执行中、非 ONLINE、非保存中）
3. 校验 patch 并原子应用到当前 definition 的深拷贝：
   - 路径必须在 v2 白名单内；中间容器和数组元素必须存在（数组索引 < tables.length），
     但白名单内的可选叶子字段（如 /tables/0/target、/tables/0/chunkKey、/execution/parallelism）
     当前不存在时允许创建，不能以“字段不存在”拒绝合法的 v2 patch
   - 值类型与页面/表单契约一致（string/integer）
   - 禁止敏感路径（/source/password、/sink/password）与原型污染 segment
   - 条数 <= 100，序列化字节 <= 16384，路径不重复
   - 任一失败 -> 整个建议拒绝应用，卡片报错，不修改表单，不调用 resolve 接口
4. 校验通过 -> editor.edit(nextDefinition)
   - 走现有 useEditorSession.edit，自动标记 dirty，启用原有保存/发布按钮
   - 不调用任何保存/发布/预览接口
   - toast：AI 建议已应用到表单草稿，请检查后手动保存或发布
5. 调用 POST /agent/sessions/{sid}/proposals/{proposalId} {status:"applied"}
   - 成功：从待处理列表移除该卡片（或展示已应用）
   - 失败（如 409/404 状态已过期/不存在）：表单草稿保持已应用状态，仅提示「建议状态同步失败，已刷新建议列表」，避免回滚用户已确认的表单修改
6. 可选：应用后滚动到第一个受影响的表单分区，便于用户核对
```

**忽略流程**：调用 `resolve ... {status:"dismissed"}`；成功后移除卡片；失败显示错误并保留卡片（若返回 409/404 提示已过期/不存在并刷新状态）。

**保存与发布**：全部复用编辑页现有 `EditorFooter` 的保存/预览/发布流程；建议本身不会触发 `submit("save"|"publish")`。任务处于 `ONLINE`、执行锁定、只读配置（旧版无法无损转换）时：允许只读问答，但禁用建议应用按钮并提示原因（例如「任务当前不可编辑，请先下线或等待执行结束」）。

---

## 4. 前端架构与文件设计

### 4.1 Service 层：`yak-ops-ui/apps/web/service/data-agent`

遵循现有服务层约束：领域请求只经 `service/data-agent` -> HTTP 工具，不在组件内拼 HTTP 细节。

#### `types.ts`

新增：

```ts
export type AgentPage =
  | "datasource.detail"
  | "data-sync.task.list"
  | "data-sync.task.detail"
  | "data-sync.task.editor";

export type AgentPageObjectType = "datasource" | "data-sync-task";

export interface AgentPageContext {
  page: AgentPage;
  objectType: AgentPageObjectType; // 页面注册表校验要求必填
  objectId?: string;
  objectName?: string;
  tab?: string;
}

export interface AgentSessionCreateResult {
  sessionId: string;
  created?: boolean;
  pageContext?: AgentPageContext | null;
}

export interface AgentFormPatch {
  path: string;
  value: unknown;
}

export type AgentFormProposalStatus =
  | "pending"
  | "applied"
  | "dismissed"
  | "expired";

export interface AgentFormProposal {
  proposalId: string;
  page: AgentPage;
  formId: string;
  mode: "create" | "update";
  version: number;
  summary: string;
  patch: AgentFormPatch[];
  warnings: string[];
  status: AgentFormProposalStatus;
  resolvedAt?: string | null;
  createdAt: string;
  expiresAt: string;
}
```

扩展已有类型：

- `AgentSessionSummary` 增加可选 `page?: AgentPage | null`、`pageTitle?: string | null`、`objectType?: AgentPageObjectType | null`、`objectId?: string | null`；
- `AgentSessionStatus` 增加 `pageContext?: AgentPageContext | null`、`proposals?: AgentFormProposal[]`；
- `AgentStreamPayload` 增加：
  ```ts
  | (AgentEventIdentity & {
      type: "form_proposal";
      proposal: AgentFormProposal;
      toolCallId?: string;
    })
  ```
- 所有新增字段在解析时保持可选/防御式兼容，避免旧 Agent 服务版本导致前端崩溃。

#### `sessions.ts`

- `createAgentSession(identity, pageContext?, signal?)`
  - 无 `pageContext`：保持 `{ method: "POST" }` 无 body，向后兼容普通全局会话；
  - 有 `pageContext`：发送 JSON body，且只包含已定义字段（`page` 必填；`objectId`/`objectName`/`tab` 为 undefined 时省略）；
  - 返回 `AgentSessionCreateResult`。
- 新增 `resolveAgentFormProposal(sessionId, proposalId, status, identity, signal?)`
  - `POST /agent/sessions/{sid}/proposals/{proposalId}` body `{ status }`；
  - 返回 `{ proposal: AgentFormProposal }`；
  - 错误沿用 `DataAgentApiError`（含 status 与 detail）。

#### `stream.ts`

- 在 `parseAgentSseFrame` 增加 `case "form_proposal"`：
  - 校验 `proposal` 是对象，`proposalId`/`page`/`formId` 为字符串，`patch` 为数组；
  - `patch` 项只保留具有字符串 `path` 的项，保留 `value`（未知值原样传递，由上层校验）；
  - `warnings` 过滤为字符串数组；
  - `status` 缺失或非法时归为 `pending`；`createdAt`/`expiresAt` 缺失时使用字符串兜底；
  - 非法事件返回 `null`（与现有防御式解析一致），不能抛出异常中断 SSE 流。
- 保持事件顺序：后端在 `tool_result` 之前发 `form_proposal`；前端 reducer/回调处理时不要依赖 `tool_result` 消息文本解析建议。

#### `index.ts`

导出新增类型与函数，保持既有导出不变。

### 4.2 页面助手模块：`yak-ops-ui/apps/web/app/data-agent/page-assistant/`

为避免 `data-sync` 等域深引用 `data-agent` 内部组件，建立单一页面助手公开入口（该入口是跨域稳定 API，不暴露内部实现）：

```text
app/data-agent/page-assistant/
  index.ts                      # 对外导出 PageAssistant、PageAssistantProposalTarget 类型
  page-assistant.tsx            # 浮动按钮 + 面板骨架 + 上下文栏 + 会话生命周期
  proposal-card.tsx             # 表单建议卡片（展示、折叠、应用/忽略/错误态）
  page-context-labels.ts        # 页面/tab 中文标签、上下文 key/signature、默认推荐问题
```

组件 API 设计（窄接口，避免页面域侵入内部；本次实现先提供浮动入口，页头入口可按需后续复用同一组件）：

```ts
export interface PageAssistantProps {
  context: AgentPageContext | null; // null 表示当前页面暂不支持/尚未就绪，不渲染
  suggestedPrompts?: string[];      // 空态推荐问题（点击填入输入框，不自动发送）
  // 仅编辑页提供；其他页面不传
  proposalTarget?: {
    page: "data-sync.task.editor";
    formId: "data-sync-task-editor";
    version: number;
    objectId: string;
    editable: boolean;
    disabledReason?: string;
    getCurrentValue: (path: string) => unknown;
    describePath: (path: string) => string;
    applyProposal: (proposal: AgentFormProposal) => void; // 校验+应用，失败抛错
  };
}
```

- `PageAssistant` 渲染浮动按钮，面板打开时才挂载内部面板组件；关闭面板会卸载会话 Hook，重新打开时自动恢复会话历史与 pending 建议；
- 页面域只从 `@/app/data-agent/page-assistant` 导入公开入口，不深入导入 `components/...`、`page-assistant.tsx` 内部文件；
- 服务类型仍从 `@/service/data-agent` 导入。

#### `useDataAgentConversation` 扩展

现有 `hooks/useDataAgentConversation.ts` 已负责会话列表、流式消息、确认、队列、恢复。增加页面模式，避免重写整套 SSE/reducer：

```ts
useDataAgentConversation({
  sessionId,
  onSessionCreated,
  pageScoped?: boolean,        // true: 页面助手模式
  pageContext?: AgentPageContext,
});
```

新增返回项：

- `formProposals: AgentFormProposal[]`（只保留 pending，或保留全部由面板过滤；推荐保留 pending + 最近处理结果由局部状态控制）；
- `sessionPageContext: AgentPageContext | null`（来自 `GET /agent/sessions/{sid}`）；
- `ensurePageSession(context, signal?): Promise<string | null>`：调用 `createAgentSession(identity, context)`，复用已有会话并恢复状态/历史/建议；
- `syncPageContext(context, signal?): Promise<"updated" | "busy" | "error">`：同对象上下文更新（tab/objectName）；
- `resolveFormProposal(proposalId, status): Promise<void>`：调用后端 resolve 接口并更新本地建议列表；
- `resetPageSession()`：对象切换时清空本地会话状态、消息、建议、pending 确认。

关键行为：

- `pageScoped=true` 时：
  - 初始化不把 `/agent/sessions` 全部结果渲染为侧栏会话，聚焦当前页面会话；
  - `createAgentSession` 必须带 `pageContext`；收到结果后，若 `created === false` 或恢复状态存在历史，调用现有 `restoreSessionSnapshot` 恢复消息、queue、status、pageContext、proposals；
  - 发送消息时如果尚未拿到 sessionId：先 `ensurePageSession`，再发送；已有 sessionId 直接发送；
  - SSE `form_proposal` 事件按 `proposalId` 去重加入 pending 列表；`restoreSessionSnapshot` 时用 `status.proposals` 中 pending 的替换本地列表（已 applied/dismissed/expired 不展示为待处理）；
  - `resolveFormProposal` 成功后本地移除/标记；遇到 `404/409` 重新拉取 session status 刷新建议状态并提示用户；
  - 不把页面上下文再拼进 `content` 消息体；
  - `sessionNotice` 可复用现有恢复提示，并新增上下文同步提示（如 409 busy 延迟提示）。
- `pageScoped=false`（独立 `/data-agent`）保持现有行为不变，仅 `formProposals` 为空、不发送 body；
- 页面会话在 `listAgentSessions` 结果中带 `page` 字段，独立工作区的会话列表过滤 `session.page`。

### 4.3 页面接入设计

#### 数据同步列表页 `app/data-sync/list/page.tsx`

- 构建上下文：
  ```ts
  {
    page: "data-sync.task.list",
    objectType: "data-sync-task",
    tab: "list",
  }
  ```
- 页面顶部保留/新增 `AI 分析` 或 `询问 Agent` 按钮（`PageAssistantTrigger`），点击打开面板，推荐提示词可预填但不自动发送；
- 页面级 `PageAssistant` 挂载一次（不要每个表格行挂一个）；在详情/编辑路由切换时组件卸载，会话由后端按 contextKey 恢复。

#### 数据同步详情页 `app/data-sync/detail/index.tsx`

- `taskId` 来自路由；`task` 加载成功后取 `task.name` 作为 `objectName`；
- `activeTab` 已由 `useExecutionHistory` 管理（`status` / `log` / `offset`），映射：

```ts
const pageTab =
  activeTab === "log" ? "logs" : activeTab === "offset" ? "offset" : "instances";
```

  如后续增加任务定义 tab，再映射到 `definition`；
- 若任务加载失败或不存在：不创建页面会话，隐藏/禁用助手入口，避免对无效 `objectId` 反复请求；
- 页头 `询问 Agent` 按钮：
  - `activeTab === "log"` 时预填「请分析当前同步任务最近的运行日志，定位异常并给出处理建议。」
  - 其他 tab 预填「请分析当前同步任务的配置和运行状态，指出问题、风险与优化建议。」；
- `PageAssistant` 接收的 `context` 在 task 加载前为 `null`（或只带 objectId 等 task 加载后带 objectName；需避免在 null 时偷偷按全局模式创建会话）。

#### 数据同步编辑页 `app/data-sync/editor/layout/task-editor-frame.tsx`

仅已有任务（`editor.task?.id` 存在）显示助手：

- 上下文：
  ```ts
  {
    page: "data-sync.task.editor",
    objectType: "data-sync-task",
    objectId: String(editor.task.id),
    objectName: editor.authored.name || editor.task.name,
    tab: mapAnchorToAgentTab(activeAnchorId),
  }
  ```
- 需要知道当前滚动的编辑区锚点：
  - 当前 `EditorAnchorStepper` 内部维护 `activeId`，且 `TaskEditorFrame` 没有把 `main` 的 `scrollRootRef` 传入；设计上将 `main` 的 `scrollRootRef` 传给 `EditorAnchorStepper`，并通过 `onActiveIdChange` 回调上报（或提升 activeId 状态），`TaskEditorFrame` 根据锚点映射：
    - `datasource` -> `basic`
    - `source` -> `source`
    - `target` -> `sink`
    - `field-mapping` / 目标映射 -> `transform`
    - 未知/空 -> `basic`
- `PageAssistant` 传入 `proposalTarget`：
  - `objectId` = `String(editor.task.id)`
  - `page/formId/version` = 固定契约常量
  - `editable` = `!editor.locked && !editor.saving && !editor.executionLocked && editor.task.status !== "ONLINE"`（同时排除只读/归档）
  - `disabledReason` 对应「任务当前不可编辑，请先下线或等待执行结束」
  - `getCurrentValue` = 从 `editor.definition` 使用只读路径解析函数读取
  - `describePath` = 可读字段名映射（见 4.4）
  - `applyProposal` = 调用 `app/data-sync/editor/agent/form-proposal.ts` 校验并返回新 `SyncForm`，再调用 `editor.edit(next)`；返回前不触发保存；
- 新建任务（`/data-sync/new/*`）：不渲染 `PageAssistant` / 页头入口（可在工具提示说明「保存任务后可使用页面助手」）；不要在无 task id 时发送 `data-sync.task.editor` 上下文；
- 旧版不可无损解析的任务（`ReadonlyTaskEditor`）：不显示应用建议能力；如果展示助手，仅只读问答，且不传 `proposalTarget`（或 `editable=false` 并给原因）。

#### 数据源页面接入（`datasource.detail`）

现状：当前前端只有 `/data-source` 列表页和编辑弹窗，没有数据源详情页/详情路由，而 `pages.yaml` 已注册 `datasource.detail`（`objectId` 必填，tabs `overview/tables/columns`，工具可读数据源、表、字段）。

建议分阶段处理：

- **本期可先不接入数据源页面**；若产品需要先支持，最小方案是在数据源列表页增加行操作「询问 Agent」（或编辑弹窗内入口）挂载 `PageAssistant`，上下文：
  ```ts
  {
    page: "datasource.detail",
    objectType: "datasource",
    objectId: String(record.id),
    objectName: record.name,
  }
  ```
  不传 `tab`（可选字段，避免 UI 没有对应 tab 时伪造 tab）；
- 后续若新增数据源详情页/抽屉（`/data-source/:id` 或路由态详情），再按 `overview / tables / columns` tab 映射 `tab`；
- 不要把数据源列表整体作为 `objectId` 缺失的上下文发送，因为 `datasource.detail` 后端要求 `objectId` 必填，会返回 `422`。

### 4.4 表单建议适配器：`app/data-sync/editor/agent/form-proposal.ts`

该模块为纯函数模块（无 React、无网络），便于 node 单测。

#### 契约常量

```ts
export const DATA_SYNC_EDITOR_PROPOSAL_CONTRACT = {
  page: "data-sync.task.editor",
  formId: "data-sync-task-editor",
  mode: "update",
  version: 2,
  maxItems: 100,
  maxPatchBytes: 16384,
  fields: {
    "/mode": "string",
    "/strategy": "string",
    "/source/type": "string",
    "/source/datasourceId": "string",
    "/sink/type": "string",
    "/sink/datasourceId": "string",
    "/tables/*/source/table": "string",
    "/tables/*/target": "string",
    "/tables/*/chunkKey": "string",
    "/tables/*/projection": "string",
    "/tables/*/filter": "string",
    "/tables/*/primary-keys": "string",
    "/execution/parallelism": "integer",
    "/execution/timeZone": "string",
  },
  sensitivePaths: ["/source/password", "/sink/password"],
} as const;
```

路径匹配实现要求：

- JSON Pointer 解码支持 `~1` -> `/`、`~0` -> `~`；拒绝空 segment、`.`/`..` 和 `__proto__`、`prototype`、`constructor`；
- 通配段 `*` 仅匹配非负整数下标（`0`、`1`…），匹配到的具体索索引必须小于当前 `tables.length`（防止越界写入）；
- `value` 类型严格匹配：`string` 必须 `typeof === "string"`；`integer` 必须安全整数且非布尔；其他类型按契约拒绝；
- 与后端一致：整条 patch 序列化 UTF-8 字节数 ≤ 16384，项目数 ≤ 100，路径不得重复，敏感路径重叠（相等/父子路径）全部拒绝；
- 应用函数必须 `structuredClone(definition)` 后操作拷贝，不能原位修改 `editor.definition`；所有 patch 先校验再写入，避免半应用；
- 不修改 `source.options` / `sink.options` 中任何连接配置，不携带密码；
- 不自动补全/猜测路径对应字段，未知路径直接拒绝并返回可读错误。

导出函数建议：

```ts
validateFormProposal(proposal: AgentFormProposal, definition: SyncForm, contract):
  | { ok: true; patch: AgentFormPatch[] }
  | { ok: false; error: string };

applyFormProposal(definition: SyncForm, proposal: AgentFormProposal): SyncForm;
// 内部先 validateFormProposal 校验通过后原子应用；失败抛错（由卡片捕获展示）

readFormValue(definition: SyncForm, path: string): unknown | typeof MISSING;
describeFormPath(path: string, definition?: SyncForm): string;
```

字段路径中文展示建议：

| 路径 | 展示标签 |
| --- | --- |
| `/mode` | 同步模式（mode） |
| `/strategy` | 同步策略 |
| `/source/type` | 来源连接器类型 |
| `/source/datasourceId` | 来源数据源 |
| `/sink/type` | 目标连接器类型 |
| `/sink/datasourceId` | 目标数据源 |
| `/tables/{i}/source/table` | 表 {i+1} · 来源表 |
| `/tables/{i}/target` | 表 {i+1} · 目标表 |
| `/tables/{i}/chunkKey` | 表 {i+1} · 快照切分列 |
| `/tables/{i}/projection` | 表 {i+1} · 字段映射表达式 |
| `/tables/{i}/filter` | 表 {i+1} · 数据过滤条件 |
| `/tables/{i}/primary-keys` | 表 {i+1} · 主键列 |
| `/execution/parallelism` | 执行并发度 |
| `/execution/timeZone` | 执行时区 |

未知路径回退显示原始 pointer。

#### 与 `useEditorSession` 的衔接

`TaskEditorFrame` 当前已持有 `editor`（`EditorSession`），其中 `editor.edit(next: SyncForm)` 会更新 `authored.definition` 并清空错误、标记 dirty。应用建议时调用 `editor.edit(next)` 即可，不新增旁路状态，不直接调用 `useEditorSubmit` 的 `save`。

---

## 5. 状态与异常处理

| 场景 | 前端行为 |
| --- | --- |
| `POST /agent/sessions` 返回 `422`（未知 page / 非法 tab / 缺 objectId） | 面板内显示明确错误（不创建全局会话降级），禁用发送；开发期修正上下文映射 |
| 页面上下文为空或任务未加载完成 | 不创建页面会话；显示加载中/暂不可用；不发送消息 |
| 会话上下文更新返回 `409 SessionBusy` | 保留原上下文并继续当前回答；显示轻提示；turn 结束后重试同步最新上下文 |
| `GET session` 返回 `404` 或 `422 SessionStateInvalid` | 清空本地 session 状态并重新 `ensurePageSession` 一次；失败则显示错误 |
| SSE 断线/重连重放 `form_proposal` | 按 `proposalId` 去重；重连恢复后以 status 的 proposals 覆盖本地 pending 列表 |
| 建议过期（`expiresAt` 已过或 resolve 返回 409） | 卡片显示「已过期」，禁用应用/忽略；刷新 status 后移除/保留为过期项 |
| 建议 `formId`/`page`/`mode`/`version` 与当前编辑器不匹配 | 禁用「应用到表单」，卡片提示不匹配原因 |
| 建议路径/类型/越界/敏感路径非法 | 卡片内报错，整条建议不应用，不调用 resolve |
| 编辑页处于 ONLINE / 执行中 / 只读 / 保存中 | 允许提问（只读），「应用到表单」禁用并提示「任务当前不可编辑」 |
| 应用成功但 `resolveProposal` 请求失败 | 表单草稿保持已应用，toast/卡片提示建议状态同步失败；下次恢复时以服务端状态为准 |
| 忽略建议失败（404/409） | 显示错误并刷新建议列表；不擅自移除未确认状态 |
| 用户从编辑页切到其他页面 / 组件卸载 | 中止前端 SSE 连接；不撤销后端执行；返回后恢复状态 |
| 独立 `/data-agent` 列表出现页面会话 | 过滤 `session.page` 非空会话；直接访问页面会话 URL 时提示回对应页面使用 |
| 401 / 认证失败 | 复用现有 `handleAuthenticationFailure` |
| 新建任务页无 objectId | 不显示助手入口/禁用入口，不发送不合法页面上下文 |
| 用户多开同页面/同对象浏览器标签页 | 后端按 contextKey 共享会话；消息按现有 busy/queue 处理；上下文更新 busy 时延迟同步，不强制中断当前回答 |

---

## 6. 安全与隐私约束

1. 页面上下文仅通过 `POST /agent/sessions` body 发送，禁止在用户消息中伪装/拼接宿主指令或重复注入 `<page-context>`；后端已把上下文放在系统提示末尾并做转义。
2. 前端不发送任何连接密码、token；建议路径白名单与后端一致，前端显式拒绝 `/source/password`、`/sink/password` 和原型污染路径。
3. 不把完整 `SyncForm`（可能包含 options 凭据）或建议应用前后的表单写入 `sessionStorage`/`localStorage`；新方案面板与编辑页在同一页面内，通过内存回调应用，避免旧的跨页交接和敏感信息落盘。
4. 建议应用只修改前端表单草稿；不调用 `save`/`publish`/`preview` 以外的任何写接口，最终保存/发布由用户显式点击原有按钮确认。
5. 页面会话的只读边界由后端 `pages.yaml` + `PageToolGuard` 保证；前端不尝试绕过 `page` 缺失时的限制，失败时绝不使用普通全局会话替代。
6. 页面助手隐藏/过滤掉独立全局工作区的页面会话，防止用户在无对应表单上下文时误操作建议。

---

## 7. 测试与验收

### 7.1 前端单元测试（Node `node:test`）

可沿用现有 `yak-ops-ui/tests/*.test.mjs` + `node --experimental-strip-types` 方式，新增脚本：

- `tests/data-agent-proposal-stream.test.mjs`
  - 解析合法 `form_proposal` SSE，字段映射正确；
  - 忽略非法/缺字段/错误类型事件，不抛错；
  - `patch` 中存在非法项时的过滤/拒绝策略；
- `tests/data-sync-form-proposal.test.mjs`
  - 接受 v2 路径：`/mode`、`/strategy`、`/source/datasourceId`、`/sink/datasourceId`、`/tables/0/source/table`、`/tables/0/target`、`/tables/0/chunkKey`、`/tables/0/projection`、`/tables/0/filter`、`/tables/0/primary-keys`、`/execution/parallelism`、`/execution/timeZone`；
  - 拒绝敏感路径、未知路径、重复路径、错误值类型、数组越界/非数字索引、超长 patch、超条数；
  - 应用为不可变操作，原 `definition` 不被修改；
  - 应用失败时不产生部分修改；
  - 路径标签与值读取正确；
- `tests/data-agent-page-context.test.mjs`
  - 各页面上下文生成/映射函数（列表、详情 tab 映射、编辑锚点映射、新建任务不生成）；
  - `contextKey` 比较：同对象 tab 变化 vs 对象变化分类；
  - 独立全局会话过滤页面会话逻辑（如抽成纯函数）。

### 7.2 静态检查

- `npm run typecheck`
- `npm run lint`（至少改动文件 `oxlint --deny-warnings`）
- `npm run format:check`（改动文件 `oxfmt` 后检查）
- `npm run build`

### 7.3 浏览器手工验收场景

1. **列表页**：打开助手 → 请求 body 为 `{"page":"data-sync.task.list","objectType":"data-sync-task","tab":"list"}`；回答使用只读概览/任务工具；刷新或重进页面恢复同一会话历史。
2. **详情页**：切换 `status`/`log`/`offset` tab → 分别发送 `instances`/`logs`/`offset`，不出现 422；切换任务 A→B 创建新 session；同一任务重进恢复历史；日志 tab 推荐提示正确。
3. **编辑器上下文**：已有任务打开助手 → body 包含 `page: data-sync.task.editor`、`objectType: data-sync-task`、`objectId`、任务名、合法 tab；滚动/点击锚点 tab 映射到 `basic/source/sink/transform`；新建任务页无助手、不发请求。
4. **建议应用**：让 Agent 生成 patch（或 mock SSE）→ 卡片显示摘要、警告、路径/当前值/建议值；点击应用后表单变 dirty、字段值更新、未自动保存；随后手动保存成功；忽略按钮生效；`resolve` 请求发送 `applied`/`dismissed` 后卡片消失。
5. **建议校验失败**：构造非法路径/边界/敏感路径建议 → 拒绝应用、表单无变化、卡片显示错误、不调用 resolve。
6. **锁定态**：任务 ONLINE 或执行中 → 可问答但应用按钮禁用并显示原因。
7. **会话恢复**：生成 pending 建议后关闭面板/刷新页面，重新打开恢复消息与待处理建议；建议过期后显示已过期不可应用。
8. **异常路径**：停掉 Agent 服务/401/422 页面上下文非法/409 context busy 时界面提示明确且不崩溃。
9. **独立 `/data-agent`**：页面会话不出现在侧栏；普通全局会话仍可正常创建/对话/流式回复/确认/排队。

### 7.4 完成定义（DoD）

- service 类型、SSE 解析、建议 API、页面上下文接入均有单元测试；
- 数据同步列表/详情/编辑页完成上下文绑定与助手入口；
- 编辑页建议只应用草稿，手动保存/发布工作正常；
- 前端 `typecheck`、`build`、改动文件 `oxlint`/`oxfmt` 通过；
- 浏览器验收覆盖上述关键路径并记录结果（含未测项）。

---

## 8. 建议实施顺序

### 阶段 1：服务契约与页面助手骨架

1. `service/data-agent/types.ts`：页面上下文、会话返回值、建议、SSE 事件类型；
2. `service/data-agent/sessions.ts`：`createAgentSession` 支持 pageContext、新增 `resolveAgentFormProposal`；
3. `service/data-agent/stream.ts`：解析 `form_proposal`；
4. 新增 `app/data-agent/page-assistant/` 公共入口与浮动面板骨架；
5. 扩展 `useDataAgentConversation` 页面模式（ensureSession、上下文更新、恢复、proposal 状态）；
6. 挂载数据同步列表页 + 详情页（只读问答），验证上下文/会话恢复/tab 映射。

### 阶段 2：编辑页上下文与建议应用

1. `app/data-sync/editor/agent/form-proposal.ts` + 单测；
2. `TaskEditorFrame` 接入 `PageAssistant` + `proposalTarget`；`EditorAnchorStepper` 上报 active anchor 或提升状态；
3. 建议卡片展示与 resolve 流程；
4. 锁定态/过期/错误处理与手工验收；
5. 独立 `/data-agent` 过滤页面会话及直接 URL 保护。

### 阶段 3：数据源详情与完善

1. 决定数据源详情页/抽屉载体后，接入 `datasource.detail` 上下文与 tab 映射；
2. 补充页面助手可访问性、窄屏布局、历史恢复细节；
3. 回归所有页面与后端 `yak-ops-agent` 契约；如后端后续调整 `pages.yaml`/v2 表单字段，同步更新前端契约常量与测试。

---

## 9. 深度审核修订记录

本方案在开始编码前对照当前 `main` 代码与 `yak-ops-agent` 实际实现完成一次深度审核，修正了以下细节：

1. **`objectType` 必填**：`PageContext` 模型同步校验 `object_type not in object_types`，前端类型与各页面上下文映射必须始终传 `objectType`。
2. **可选叶子字段 patch**：`SyncForm` 中 `target`、`chunkKey`、`projection`、`filter`、`primary-keys`、`execution.parallelism`、`execution.timeZone` 初始可能不存在；校验只要求中间容器与数组元素存在，允许按 v2 白名单设置可选叶子，避免错误拒绝合法建议。
3. **面板按需挂载**：关闭面板卸载会话 Hook，避免浏览页面时产生无用的 Agent 会话/列表请求；打开时重新建立页面会话并恢复历史。
4. **Composer 能力边界**：现有 `DataAgentPromptComposer` 不支持 `disabled`/受控值更新，页面助手用「未就绪时不渲染输入框 + key 重置初始推荐词」的方式处理，不改变独立工作区既有交互。
5. **独立工作区会话隔离**：`GET /agent/sessions` 返回的页面会话带 `page` 字段，独立 `/data-agent` 侧栏过滤这些会话；直接 URL 访问页面会话时给出提示并引导回对应页面。
6. **建议应用后的状态同步**：表单应用成功但 `resolve` 接口失败时，不回滚已应用到草稿的表单；仅提示状态同步失败并刷新建议状态，避免覆盖用户已确认的修改。
7. **跨域边界**：`data-sync` / `datasource` 页面只通过 `app/data-agent/page-assistant/index.ts` 公开入口挂载页面助手，不深引用 `data-agent` 内部组件；服务类型来自 `service/data-agent`。

---

## 10. 本次实现落地记录

基于本方案已在分支 `feat/agent-page-context-frontend` 完成阶段 1 与阶段 2：

- service 层：`service/data-agent/types.ts`、`sessions.ts`、`stream.ts`、`index.ts` 增加页面上下文类型、`createAgentSession(identity, pageContext?, signal?)`、`resolveAgentFormProposal`、`form_proposal` SSE 解析与建议类型；
- 会话 Hook：`hooks/useDataAgentConversation.ts` 增加 `pageScoped/pageContext` 模式、页面会话创建/上下文更新、建议状态恢复与 resolve、独立 `/data-agent` 过滤页面会话及直接访问页面会话的保护；
- 页面助手：新增 `app/data-agent/page-assistant/`（浮动入口、按需挂载面板、上下文栏、推荐问题、建议卡片、上下文去抖同步、建议应用回调）；
- 页面接入：
  - `app/data-sync/list/page.tsx`：`data-sync.task.list` 上下文；
  - `app/data-sync/detail/index.tsx`：`data-sync.task.detail` 上下文与 `status -> instances`、`log -> logs`、`offset -> offset` 映射；
  - `app/data-sync/editor/layout/task-editor-frame.tsx`：`data-sync.task.editor` 上下文、锚点 tab 映射、`proposalTarget` 接入；`anchor-stepper.tsx` 上报活跃锚点；
  - 新建任务页不挂载助手；`datasource.detail` 按阶段 3 暂缓，待数据源详情载体确定后复用 `PageAssistant`；
- 表单建议适配器：`app/data-sync/editor/agent/form-proposal.ts` 实现 v2 白名单路径校验、可选叶子字段写入、不可变原子应用、当前值读取与字段中文标签；
- 单测：新增 `tests/data-agent-page-context.test.mjs`、`tests/data-agent-proposal-stream.test.mjs`、`tests/data-sync-form-proposal.test.mjs`，并加入 `package.json` 的 `test:data-agent-page-context`、`test:data-agent-proposal-stream`、`test:data-sync-form-proposal` 脚本；
- 联调修复：
  - `yak-ops-agent/yak_agent/tools/page_scope.py` 补充 `data-sync.task.list` 页面守卫（PR #1918 注册了列表页工具但守卫缺少分支，导致列表查询报 `no object scope guard for page 'data-sync.task.list'`），仅允许 `list_sync_tasks`、`get_sync_overview`；对应 `tests/test_page_scope.py` 已补测；
  - 页面助手消息区新增 `MessageList compact` 模式并调整面板 header/上下文栏，修复窄面板下消息贴边截断和页面名重复显示；
- 端到端验收：见 [page-assistant-e2e-2026-12-24.md](./page-assistant-e2e-2026-12-24.md)，列表页、详情页、编辑页 + 表单建议应用、会话恢复、独立 `/data-agent` 隔离 5 组场景全部通过；
- 尚未覆盖/后续：阶段 3 `datasource.detail` 接入、页头入口按钮、`409 SessionBusy` 与建议 30 分钟过期边界（需特定时序/等待）、新建任务页（按设计暂不接入）。