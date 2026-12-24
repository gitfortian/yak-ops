# Data Agent 页面助手端到端测试报告

> 日期：2026-12-24
> 分支：`feat/agent-page-context-frontend`
> 方式：可见 Edge 浏览器（remote debugging `9335`，桌面可见）实际操作 + 页面网络请求与后端会话状态核验
> 结论：**上述 5 组场景全部通过，未发现阻塞缺陷。**

## 1. 测试环境

| 组件 | 地址 | 状态 |
| --- | --- | --- |
| 平台后端 (standalone) | `http://127.0.0.1:12345/yak-ops` | `actuator/health` UP；连接本地 MySQL `yak_ops` |
| 前端 Vite dev | `http://127.0.0.1:5173` | 正常，代理 `/yak-ops` → 12345、`/yak-ops/agent-api` → 8090 |
| Python Agent 服务 | `http://127.0.0.1:8090` | 已重启加载最新 `page_scope.py` 代码，`/health` ok |
| 浏览器 | 可见 Edge 窗口（调试端口 9335，用户目录 `.tmp/agent-e2e/edge-visible`） | 登录 `admin` / 项目 `taxy`（`190617828672864`） |

测试数据：
- 现有数据同步任务 19 个（3 ONLINE / 16 OFFLINE）。
- 为验证编辑页与表单建议（当前库内原有任务均为 v1 旧格式，编辑页只读），通过平台 API 新建一个原生 SyncForm v2 任务：`Agent页面助手测试_订单同步`（taskCode `193173467136544`，SINGLE_TABLE，`jdbc` 源 `2` 订单表 → `jdbc` 目标 `9`，目标表 `orders_agent_e2e`，并行度 2）。
- 详情页使用已有实时任务：`实时单表`（taskCode `191430141629632`，REALTIME，13 个运行实例，实例 3274 最新失败）。
- 测试结束后已下线并删除测试任务，列表恢复 **19 个（3 在线 / 16 下线）**。

## 2. 各场景测试结果

### 2.1 列表页查询 — 通过

| 步骤 | 结果 |
| --- | --- |
| 打开数据同步列表页并打开页面助手 | 右下角浮动按钮 `打开 Data Agent 页面助手` 正常打开面板，顶部显示「已绑定当前页面 · 任务列表」 |
| 问：“概览当前数据同步任务的状态分布和异常” | Agent 调用 `get_sync_overview` 成功（真实数据：taskCount=20、onlineCount=3、offlineCount=17、dataSourceCount=7；最近执行失败 14 / 被停止 4 / 成功 1），并结合 `get_current_time` 给出状态分布、ODS 全部下线、重复写入等分析；无数据范围错误 |
| 再问：“列出当前任务列表并统计在线/下线数量” | Agent 调用 `list_sync_tasks` 共 3 次（ONLINE 1 页 + OFFLINE 2 页）均成功，返回真实任务；最终答复「在线 3 个 / 下线 17 个，合计 20 个」并列出任务与交叉统计；无数据范围错误 |

会话消息中工具结果状态均为 `success`（证据 `.tmp/agent-e2e/list-session-messages.json`）。

### 2.2 列表页会话上下文 — 通过

- 打开助手时实际请求：
  ```http
  POST /yak-ops/agent-api/agent/sessions
  Accept: application/json
  Content-Type: application/json

  {"page":"data-sync.task.list","objectType":"data-sync-task","tab":"list"}
  ```
  body 与预期完全一致；返回复用已有页面会话 `d119c0930c464f4ab3133a992c1398fe`（`created=false`）。
- 随后自动恢复历史消息（`GET /sessions/{sid}`、`/messages`、`/queue`）。
- 刷新页面后重新打开助手：历史对话仍在（包含刷新前发送的两条问题及回答，`reloadHasQ2=true`），`pageContext` 保持 `{"page":"data-sync.task.list","objectType":"data-sync-task","tab":"list"}`。

### 2.3 详情页 — 通过

目标页：`/data-sync/191430141629632/detail?executionId=3274`（任务「实时单表」）。

- 打开助手时上下文：
  ```json
  {"page":"data-sync.task.detail","objectType":"data-sync-task","objectId":"191430141629632","objectName":"实时单表","tab":"instances"}
  ```
  面板顶部显示「同步任务详情 · 实时单表 · 执行实例」。
- 问配置/运行实例/日志：Agent 调用 `get_sync_task`、`list_sync_instances`、`get_sync_instance_detail`/`query_task_log` 等，回答引用真实内容：实例 3274 失败、运行版本 v1 与当前定义 v4 不一致（v4 未发布）、latest 实例停止于 12-07、日志中 Flink CDC job failed、本地 MiniCluster 临时盘 14GB 等信息，没有编造。
- Tab 切换 → 上下文同步（均实际捕获到 `POST /agent/sessions`）：
  | 点击 Tab | 请求 body 中 `tab` | 面板上下文标签 |
  | --- | --- | --- |
  | 运行日志 | `logs` | 运行日志 |
  | 偏移量 | `offset` | 偏移量 |
  | 执行状态 | `instances` | 执行实例 |
- 对象范围拦截：问「再帮我看一下另一个同步任务 191787255596192 的配置和运行实例情况。」时，Agent 尝试 `get_sync_task(191787255596192)` 和 `list_sync_instances(task_code=191787255596192)`，均被后端 `PageToolGuard` 拒绝：
  `page is scoped to task_code=191430141629632, refusing 191787255596192`；Agent 明确说明无法跨任务查询，未返回任何其他任务信息。

### 2.4 编辑页 + 表单建议 — 通过

目标页：`/data-sync/193173467136544/edit`（原生 v2 任务，OFFLINE，可编辑）。

- 打开助手上下文：`{"page":"data-sync.task.editor","objectType":"data-sync-task","objectId":"193173467136544","objectName":"Agent页面助手测试_订单同步","tab":"transform"}`，面板显示「同步任务编辑 · Agent页面助手测试_订单同步 · 字段映射」。
- 问：“检查当前同步任务配置，指出问题和风险”：Agent 读取任务与数据源元数据，指出目标表不存在/无主键、未配置 chunkKey、全量策略、数据源密码未配置、任务未发布等风险。
- 要求生成修改建议：“把目标表改为 orders_agent_e2e_v2，并把执行并发度调整为 4”：
  - Agent 调用 `propose_form_patch` 生成建议并先用 `preview_sync_task` 验证；SSE `form_proposal` 到达；
  - 面板出现「AI 表单修改建议」卡片（待处理），包含 `/tables/0/target`（当前 `orders_agent_e2e` → 建议 `orders_agent_e2e_v2`）、`/execution/parallelism`（当前 `2` → 建议 `4`）及 7 条 warnings；
  - 后端 `proposals` 中生成 `prop_08964d6a3f904c5184023b448af711a6`（status=pending）。
- 点击「应用到表单」：
  - 表单目标表输入框由 `orders_agent_e2e` 变为 `orders_agent_e2e_v2`；
  - 页面出现 toast「AI 建议已应用到表单草稿，请检查后手动保存或发布」；
  - 编辑页底部变为「未保存」徽标（DOM 校验 `未保存 = true`）；
  - 平台任务仍为 `revision=1`、`target=orders_agent_e2e`、`parallelism=2` —— **未自动保存/发布**；
  - 建议状态随后被前端置为 `applied`（`resolvedAt` 已写入）。
- 点击页面原有「保存」：
  - 平台任务更新为 `revision=2`、`definitionVersion=2`、`target=orders_agent_e2e_v2`、`parallelism=4`；
  - 页面恢复「已保存」。
- 已上线任务禁用建议应用：
  - 在离线可编辑状态再生成第二条 pending 建议（`/execution/parallelism` 4 → 3），不应用；
  - 关闭并重开助手、刷新页面：历史与 pending 建议卡片均恢复；
  - 发布任务（`definitionVersion=2`、`publishedVersion=2`、`status=ONLINE`）后重新进入编辑页并打开助手：
    - 页面出现「请先下线任务，再修改或重新发布配置。」告警；
    - pending 建议卡片仍在，**「应用到表单」按钮 `disabled=true`**，并展示原因「任务已上线，请先下线后再应用修改」。

### 2.5 异常与隔离 — 通过

- 关闭助手再重开、刷新页面：编辑页历史对话与 pending 建议卡片均恢复（同一会话 `0e0c377324a7471e851094a9e31ad680`）。
- `GET /agent/sessions` 返回 16 个会话，其中 3 个带 `page`（列表、详情、编辑页面会话），13 个全局会话。
- 独立 `/data-agent` 工作区侧栏（直接访问会话路由可看到完整侧栏）只列出 13 个全局会话；3 个页面会话标题（`数据同步任务列表`、`同步任务详情 · 实时单表`、`同步任务编辑 · Agent页面助手测试_订单同步`）均未出现。
- 直接访问页面会话 URL `/data-agent/sessions/d119c0930c464f4ab3133a992c1398fe`：
  - 页面显示红色错误条「该会话绑定页面上下文，请在对应页面使用页面助手」；
  - 输入并点击发送后错误保持、消息未发出。

## 3. 观察与未覆盖项

- 列表页会话 `d119c...` 中保留了修复前（09:04–09:29）的失败轮次历史；本次新提问的轮次均正常成功，旧失败记录仅作为历史展示，不影响功能。
- 编辑页助手打开时上下文 tab 为 `transform`（字段映射），与页面滚动锚点一致，属正常行为。
- 未覆盖：`datasource.detail` 页面（当前前端无对应详情页/接入）、新建任务页（按设计不显示助手）、`409 SessionBusy`/建议 30 分钟过期等边界需特定时序或等待，本轮未触发。
- 测试任务清理后，编辑页会话中仍保留了一条指向已删除任务的 pending 建议（本地 agent 会话文件），属测试残留，不影响平台数据；如需彻底清理可删除该 agent 会话。

## 4. 证据文件

截图与文本证据均位于 `.tmp/agent-e2e/shots/`（未入库）：

- 列表：`visible-01-list.png`、`visible-02-list-q1.png`、`visible-03-list-q2.png`、`visible-04-list-restored.png`、`visible-list-evidence.json`
- 详情：`visible-05-detail.png`、`visible-06-detail-q1.png`、`visible-07-detail-tabs.png`、`visible-08-detail-other-task.png`、`visible-detail-evidence.json`
- 编辑：`visible-09-editor.png`、`visible-10-editor-assistant.png`、`visible-11-editor-q1.png`、`visible-12-editor-proposal.png`、`visible-13-editor-applied-dirty.png`、`visible-14-editor-saved.png`、`visible-15-editor-pending-card.png`、`visible-16-editor-reopen-restored.png`、`visible-17-editor-refresh-restored.png`、`visible-18-editor-online-disabled.png`
- 隔离：`visible-20-direct-page-session.png`、`visible-21-direct-send-blocked.png`
- 会话状态/工具结果：`.tmp/agent-e2e/list-session-messages.json`、`editor-session-detail.json`、`detail-session-messages.json`、`sessions-list.json`

## 5. 工具调用核验摘要（来自会话消息）

- 列表页最近两轮：`get_sync_overview` success；`list_sync_tasks` × 3 success（无 `no object scope guard` / `PageScopeViolation`）。
- 详情页跨对象：`get_sync_task` error、`list_sync_instances` error，错误信息均为 `page is scoped to task_code=191430141629632, refusing 191787255596192`。
- 编辑页：`propose_form_patch` 产生 `prop_08964d6a...`，`preview_sync_task` 通过，随后前端 `POST /agent/sessions/{sid}/proposals/{pid}` 将状态更新为 `applied`。
