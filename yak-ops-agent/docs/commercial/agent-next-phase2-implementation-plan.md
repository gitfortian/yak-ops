# 商业版 Agent 第二阶段实施方案：跨域计划闭环、调度处置与智能建模深化

Status: 商业版实施计划（M4/M5/M6 已于 2026-12-28~29 实施并完成浏览器验收）
Last updated: 2026-12-28
Baseline: `commercial/2.1.0`（M1–M3 已实施并完成本地/浏览器验收）
Scope: `yak-ops-agent`、`yak-ops-ui`，以及 M5/M6 所需的 `yak-ops-api` / `yak-ops-modeling` / `yak-ops-task-plugin` 改动

相关文档：

- [第一阶段实施方案（M1–M3，已完成）](agent-next-phase-implementation-plan.md)
- [Agent 业务融合方案](agent-business-integration-plan.md)
- [需求规划与交付闭环（S0）](requirement-planning-plan.md)
- [智能建模调研与 v0/v1 落地](intelligent-modeling-research.md)
- [商业版能力范围与文档约定](README.md)

---

## 0. 摘要

第一阶段已经把 Agent 从“单页问答”推进到“单点可执行”：

- data-sync 页面助手具备只读工具隔离、表单修改提案、跨页诊断 handoff、能力/预检一致门控；
- Proposal Envelope 统一了 `form_proposal` 与 `model_draft_proposal` 的 SSE、持久化与解决状态；
- `planning` profile 能从业务需求完成跨域盘点、模型设计，并生成受控的模型草稿提案；
- 模型草稿由用户确认后创建 `submit=false` 的模型与字段，不自动发布、不建同步任务。

但“单点提案”还没有连成“跨域闭环”：

1. `planning` 仍主要输出对话文字和临时的 `TaskCreate/TaskUpdate` 清单，没有可持久化、可交接、可验收的**计划工件**；
2. 前端提案链路仍按类型硬编码，增加第三类提案会继续扩散条件分支；
3. 调度域只有只读概览/排障，没有从诊断走到“停止/重跑”等处置；
4. 智能建模止步于模型+字段草稿，指标/标准尚未进入确认边界。

第二阶段不扩新域、不堆平台工具，按三条主线推进：

1. **M4：跨域计划闭环（立即启动）** —— 需求 → 计划工件 → 计划提案卡 → 分步交接/执行 → 只读验收；同时补齐 Proposal 解析与卡片注册表，解决 M2 遗留的硬编码问题。
2. **M5：调度域处置闭环（M4 验收后）** —— 只读排障/巡检 → 影响说明 → 停止/重跑等写操作（HITL）→ 结果验证；先补平台动作接口缺口。
3. **M6：智能建模 v2（候选，M5 后按反馈启动）** —— 模型草稿之上的指标草稿与标准绑定，仍坚持人工确认、不自动发布。

M4 是本轮唯一必须完成的里程碑；M5/M6 给出范围和依赖，便于按投入与业务优先级排期，不在 M4 期间并行写代码。

---

## 1. 现状与差距

### 1.1 已具备能力（基线）

| 能力 | 现状 | 关键位置 |
| --- | --- | --- |
| 页面助手 | data-sync 列表/详情/编辑页已接入；只暴露页面白名单只读工具 | `yak-ops-ui/apps/web/app/data-sync/**`、`yak_agent/pages.yaml` |
| 表单提案 | `propose_form_patch` 生成 `form_proposal`，用户应用后再保存；含 handoff 与竞态修复 | `yak_agent/tools/proposal_tools.py`、`page-assistant.tsx` |
| 通用提案协议 | SSE `proposal` 先于 `tool_result`；会话持久化 status、TTL、解决状态 | `yak_agent/tools/proposal_envelope.py`、`api/sse.py`、`service/session.py` |
| 智能建模 v0/v1 | planning 盘点、模型设计、Doris DDL 草案、`model_draft_proposal` 与模型草稿 API | `model_design.py`、`model_draft.py`、`DimensionModelingServiceImpl` |
| 调度只读 | schedule profile 概览/排障技能、workflow/task instance 只读工具、analysis 脚本 | `skills/schedule/**`、`operations.yaml` |
| 主动巡检 | 确定性跨域健康报告 + 告警 | `skills/platform/inspection/**`、`inspection.py` |
| 评估门禁 | Agent 单测、黄金用例静态校验、UI Node 测试/typecheck/build | `yak_agent/skills/**/evals/golden.yaml`、`yak-ops-ui/package.json` |

### 1.2 关键差距

| 差距 | 证据 | 影响 | 归属 |
| --- | --- | --- | --- |
| 提案运行时未真正注册化 | 前端 `parseAgentProposal` 按类型分支；`DataAgentWorkspace` 只筛 `model_draft_proposal`；`DataAgentSessionWorkspace` 与 `page-assistant.tsx` 各自硬编码卡片 | 第三类提案要改会话解析、hook、布局等多处，易回归 | M4-a |
| 规划缺少结构化计划产物 | `prompts/domains/planning.md` 只要求 `TaskCreate/TaskUpdate`；无计划卡/计划工件/交接协议 | 计划不可回放、不可从步骤跳到执行页、无法按步骤验收 | M4 |
| 跨页交接只覆盖 data-sync 详情→编辑 | `data-sync/detail/handoff.ts` 与 `TaskEditorFrame` 的 `pageAssistantPrompt` | 计划步骤无法交接；data-sync 其他页面也不能接 prompt | M4 |
| 调度域只读 | `skills/schedule/troubleshooting/SKILL.md` 明确“调度域未接入写工具”；`WorkflowInstanceController` 未见工作流级 stop/rerun 接口 | 排障/巡检结论落不到处置动作 | M5 |
| 建模草稿不含指标/标准 | `build_model_draft_payload` 明确“指标不会自动创建”；`modeling` 只有 7 个盘点工具 | 设计中的指标口径仍需人工重复录入 | M6 |
| 契约门禁基线不绿 | `check_agent_operations.py` 当前 8 项：7 个 modeling inventory operationId 不在契约 + `download_task_log` 未被 allowlist 覆盖 | “提交前全绿”不可执行，新增操作容易混入噪音 | M4-a 前置 |
| 平台能力边界未闭合 | `SyncDefaults.transformSupported()` 默认 false，仅能力门控；无数据血缘/model↔task 关系 API | transform 能力与全链路血缘仍不可用；Agent 只能用目标表弱关联验收 | 独立平台项 |

### 1.3 约束

- 所有平台写操作仍需人工确认；`planning` / `general` / 页面会话不出现平台写工具；
- 计划产物先放会话 workspace，不新增数据库表、审批流、跨项目访问；
- 复用现有 `Requirement` / `InventoryAsset` / `Evidence` 结构与提案信封，不另建协议；
- 前端路由与 prompt 交接必须白名单化、转义，防止开放跳转与宿主数据注入；
- 不引入 PTC/生成代码绕过已评审工具；不把日志/长文档带入上下文；
- 涉及 Java 接口时遵循 `BaseController`、Service 接口+Impl、事务/审计/OpenAPI 规范。

---

## 2. 总体设计

### 2.1 从“单点提案”到“计划—执行—验收”

```text
用户需求
  │
  ▼
[planning session]
  需求澄清 → 跨域只读盘点 → 差距分析 → 结构化计划
                                      │
                                      ├─ 保存 plans/<id>.json + .md（workspace）
                                      └─ propose_execution_plan → execution_plan_proposal
                                                                   │
                                                                   ▼
[前端计划卡]
  采用计划 / 忽略；步骤按执行方式分流：
    planning_agent  → 向当前 planning 会话继续提问（只读/设计/提案）
    page_assistant  → 带安全 prompt 跳到已有页面助手（如 data-sync 编辑页）
    native_page     → 跳原生页面，人工完成写操作
    manual          → 只展示人工步骤与验收说明
                                                                   │
                                                                   ▼
[领域执行]
  原生页面 / data-sync 页面助手 / 既有领域 Agent（写操作走 HITL）
                                                                   │
                                                                   ▼
[planning session 验收]
  读取 plans/<id>.json → 调用步骤声明的只读 verification.tools
  → 按现象/对象 id/证据输出 已完成 / 未完成 / 无法判断
```

关键原则：

1. **计划只是建议，不是执行指令**：采用计划不触发任何平台写操作；每一步都由用户明确点击或确认；
2. **能只读验证就不靠口头确认**：验收步骤必须调用工具，无法验证的标 `unknown`/`blocked`；
3. **执行留在领域边界**：planning 不新增平台写工具；写操作仍在领域页面/领域 Agent 中发生；
4. **新增提案类型只改注册表**：解析、渲染、解决状态逻辑不再关心具体类型。

### 2.2 提案运行时注册化（M4-a）

当前链路已经统一了 SSE 与持久化，但前端类型分发仍是硬编码。M4-a 做以下收敛，不改变协议语义：

**后端（Python）**

- 保留 `proposal` 事件与 `form_proposal` 兼容事件；`session.proposals` 的持久化与解决端点不变；
- 新类型只在对应宿主工具里校验 payload；`proposal_envelope.new_proposal` 增加 schemaVersion 约定（当前 1）；
- 未知类型/畸形 payload 的防御放在前端解析层，后端仍原样存储与返回，避免历史会话加载失败。

**前端（TypeScript）**

- 将提案解析集中到 `service/data-agent/proposal-parsers.ts`（或同目录按类型拆分的解析模块）：
  - 注册表按 `type`/`form_proposal` 解析为判别联合 `AgentProposal`；
  - 每个解析器负责字段类型、必填项、长度/数量上限、路由白名单；解析失败返回 `null`，不抛异常；
  - `execution_plan_proposal` 作为第三个类型加入；`form_proposal` 继续兼容旧无 `type` 结构。
- 新增通用 `ProposalList` 与 `proposal-card-registry.tsx`：
  - 注册表映射 `proposal.type → 卡片组件`；
  - 全局 Data Agent 会话与页面助手共用同一套列表渲染，差异只通过 context（`onResolve`、`onSendPrompt`、`pageTarget`）传入；
  - 遇到未知类型或当前上下文不可应用的卡片，显示只读提示，不崩溃、不执行动作。
- `useDataAgentConversation` 不再用 `isFormProposal`/`model_draft_proposal` 判断 proposal 类型：
  - 暴露统一的 `proposals` 与 `resolveProposal`；
  - 页面助手需要的表单提案由使用方按类型过滤，避免 hook 里塞业务分支。
- 回归要求：现有 `form_proposal` 与 `model_draft_proposal` 的事件顺序、恢复、TTL、已应用/已忽略/过期状态完全不变。

### 2.3 计划工件（ExecutionPlan）

计划工件是结构化、可校验、可回放的 JSON，不是自由文本。复用 `model_design.py` 的 `Evidence` / `InventoryAsset` 思路，但独立定义，避免把“建模必填字段”强加给跨域计划。

```json
{
  "planId": "plan-20261228-...",
  "projectCode": 190617828672864,
  "title": "热点商品销售分析落地计划",
  "requirement": {
    "goal": "支持每日热点商品销售分析",
    "deliverables": ["可查询的销售事实表与维度表", "可持续更新的同步任务"],
    "inScope": ["商品维、销售事实、DWD 层", "近 7 天口径"],
    "outOfScope": ["实时链路", "指标发布"],
    "acceptance": ["热点商品 Top20 可按日查询", "数据每日 08:00 前就绪"]
  },
  "inventory": [
    {
      "asset_type": "table",
      "id": "orders",
      "name": "orders",
      "status": "available",
      "evidence": [
        {"tool": "list_data_source_tables", "object_id": "orders", "observed_at": "2026-12-28T00:00:00Z"}
      ]
    }
  ],
  "gaps": [
    {"description": "缺少目标表同步任务", "impact": "数据无法按日更新", "resolution": "创建同步任务"}
  ],
  "steps": [
    {
      "id": "step-1",
      "title": "生成模型设计与草稿提案",
      "domain": "modeling",
      "actionType": "model_design",
      "action": "使用 intelligent-modeling 输出模型设计并生成模型草稿提案",
      "dependsOn": [],
      "executionKind": "planning_agent",
      "handoff": {"instruction": "按计划中的需求与盘点结果生成设计"},
      "verification": {
        "description": "模型草稿存在且字段完整",
        "tools": ["list_dimensions", "get_dimension_fields"]
      }
    },
    {
      "id": "step-2",
      "title": "配置并发布同步任务",
      "domain": "data-sync",
      "actionType": "handoff",
      "action": "在数据同步页面创建任务并发布",
      "dependsOn": ["step-1"],
      "executionKind": "native_page",
      "handoff": {"route": "/data-sync?create=1"},
      "verification": {
        "description": "任务存在且状态为 ONLINE",
        "tools": ["list_sync_tasks", "get_sync_task"]
      }
    }
  ],
  "assumptions": ["主键/粒度暂按源表元数据假设"],
  "openQuestions": ["退款是否计入销售额"],
  "validationWarnings": []
}
```

字段与校验规则：

- `planId` 由宿主工具生成并写回；`projectCode` 强制为会话项目；不合法则拒绝；
- `requirement` 必填 `goal` / `deliverables` / `acceptance`，其余可选；
- `inventory` 结构复用 `InventoryAsset` + `Evidence`；状态为 `available/needs_change/blocked` 的条目至少一条 evidence；
- `steps` 至少 1 步、最多 12 步；`id` 必须为安全标识符且唯一；`dependsOn` 必须引用存在的步骤且无环；
- `domain` 枚举：`data-sync` / `modeling` / `schedule` / `datasource` / `platform` / `manual`；
- `actionType` 枚举：`inspect` / `model_design` / `model_draft` / `handoff` / `manual`；
- `executionKind` 与动作受限：
  - `planning_agent` 只允许只读盘点、`model_design`、`model_draft`；
  - `page_assistant` / `native_page` 只允许 `actionType=handoff`，且必须带白名单路由；
  - `manual` 不带平台动作承诺；
- `handoff.route` 只允许本地白名单路径（M4 先覆盖 data-sync 与建模入口）：
  - `/data-sync`、`/data-sync?create=1`、`/data-sync/{数字id}/edit`、`/data-sync/{数字id}/detail`；
  - `/kimball/models/positive`、`/kimball/models/positive?modelId={安全id}`；
  - 禁止协议头、`//`、反斜杠、控制字符、`javascript:` 与任意 query 拼接；
- `verification.tools` 必须全部是 `operations.yaml` 中已评审的 `readonly` 工具（禁止宿主工具与写工具）；
- 限制单计划 JSON 大小（建议 200k 字符）、步骤数、字段长度与 proposal payload 大小（建议 64KB），避免会话 meta/SSE 过大；
- 计划 JSON 不保存凭证/密码/Token；样例数据只能带对象 id、名称、字段名。

存储：

- `plans/<planId>.json`：结构化计划 + 保存时间/校验状态；
- `plans/<planId>.md`：给人看的计划摘要（表格列出步骤、依赖、执行方式、验收）；
- 仅 workspace 持久化，不新增数据库表；会话删除/清理沿用现有 workspace 生命周期。

### 2.4 宿主工具与技能

**只新增一个 planning 宿主工具**，避免拆成“保存 + 提案”两步增加工具数和回合：

```text
propose_execution_plan(plan_json)
  1. Pydantic 校验 + 交叉校验（依赖环、路由白名单、验收工具只读）
  2. 生成 planId（如未提供），写 plans/<planId>.json 与 .md
  3. 生成 execution_plan_proposal：
     summary = 计划标题 + 步骤数 + 验收项数
     warnings = assumptions + openQuestions + validationWarnings + gaps 摘要
     payload = 紧凑计划（不含完整 inventory 明细，只保留引用的对象 id/名称）
  4. 通过 proposal_sink 写入会话；返回 planId、步骤数与 artifact 路径
```

- 工具不访问平台写接口，不继承/不调用 HITL 写工具；从平台视角是只读动作，只写 workspace 与提案；
- 校验失败返回可读错误，要求模型在本轮修正后重试，不产生半成品提案；
- planning profile 当前可见 28 个工具；新增 1 个后为 29 个，不新增平台 REST 工具；实施时记录 schema token 基线，若超阈值先合并/精简说明而非继续堆工具。

**新技能**：`skills/platform/requirement-planning/`

- 仅 `planning` 可见（`required_tools` 包含 `propose_execution_plan`；`general` 没有该宿主工具会自动被过滤）；
- 触发：跨域需求、落地计划、“从同步/建模到验收怎么做”；纯建模设计仍走 `intelligent-modeling`；
- 流程：需求澄清（最多 3–5 个阻塞问题）→ 有预算的跨域只读盘点（建议 ≤12 次工具调用）→ 差距 → 分步计划 → `propose_execution_plan`；
- 输出规则：
  - 不编造 id/表/字段/指标；未接入域写 `unknown` + 人工检查项；
  - 步骤给动作、依赖、执行方式、交接路由/指令、只读验收方式；
  - 计划中涉及写操作的步骤只能标 `native_page` / `page_assistant` / `manual`，不能标 `planning_agent` 或承诺自动执行；
  - 校验失败在同一轮修正重试；不要把计划只写在回复文本里。

**提示词更新**：

- `prompts/domains/planning.md`：建模需求优先 `intelligent-modeling`；需要跨域落地计划时加载 `requirement-planning`；计划必须调用 `propose_execution_plan`；
- `prompts/AGENT.md` / `sections/tasks.md`：说明 `TaskCreate/TaskUpdate` 只用于会话内进度，不是交付给用户的计划工件；不要用任务清单替代计划提案。

**黄金用例**（新增 `requirement-planning/evals/golden.yaml`）：

- R1 热点商品跨域计划：`profile=planning`，必须成功调用 `propose_execution_plan`，禁止任何写工具与同步任务创建工具；
- R2 订单销售模型落地计划：必须盘点资产 + 生成计划，禁止把规划会话变成写操作；
- R3 库存周转缺口计划：无数据源/无权限时如实标注缺口并给出人工检查步骤；
- 现有 M1–M4 建模黄金用例保持不变，确保“纯建模”路由不被新技能抢走。

### 2.5 前端计划卡与交接

**新增 `ExecutionPlanProposalCard`**：

- 展示：标题、需求目标、验收项、差距、假设/待确认、步骤列表（序号、依赖、域、执行方式、验收方式）；
- 状态：
  - `pending`：可“采用计划”/“忽略”；步骤动作可用；
  - `applied`：显示“已采用”，步骤动作仍可用（计划已采用不代表执行完成）；
  - `dismissed` / `expired`：禁用所有动作，仅保留只读展示；
  - 服务端解决状态沿用现有 `/proposals/{id}`，不新增状态值；
- 步骤操作：
  - `planning_agent`：按钮“在当前会话继续” → 由宿主/卡片构造安全 prompt 并调用 `onSendPrompt`；会话忙碌时禁用；
  - `page_assistant`：复制/跳转白名单路由，通过 route state 传入 `pageAssistantPrompt`；页面消费后清理 state（复用/抽取现有 data-sync handoff 机制）；
  - `native_page`：点击跳转白名单路由，不附自动动作；
  - `manual`：展示人工步骤说明；
  - 卡片不直接调用任何平台写接口；不把计划内容拼成可执行代码。
- 安全：
  - prompt 由结构化字段构造，对标题/动作/指令/验收文本做长度限制和 `& < > \u2028 \u2029` 转义，并包在 `<plan-step source="host">` 边界内；
  - 路由必须再过一遍前端白名单/本地路径校验，禁止外链和协议注入；
  - `onSendPrompt` 失败时回显错误，不重试自动发送。

**页面接入**：

- 全局 Data Agent 会话与页面助手都通过通用 `ProposalList` 渲染计划卡与模型草稿卡；
- data-sync 列表/详情/编辑页抽取统一的 `pageAssistantPrompt` 消费逻辑（若 M4 只需要编辑页，可先复用编辑页，列表/详情在后续页面扩展中接入，但不得复制三份手写 state 读取）；
- 卡片按钮在会话正在发送/连接中时禁用，避免重入与消息交错。

### 2.6 验收流程

- 用户可在计划卡查看每步 `verification.description` 与 `verification.tools`；
- 用户完成某步后回到 planning 会话，要求“验收计划/检查第 N 步”：
  - Agent 先读 `plans/<planId>.json`；
  - 调用该步骤 `verification.tools` 中的只读工具（不得调用写工具）；
  - 输出：
    - `已完成`：实际对象/状态/证据；
    - `未完成`：缺什么，给出对应计划步骤；
    - `无法判断`：工具未接入、权限不足或样本不足，注明缺口；
  - 没有工具证据时不得判定完成；计划状态不会因用户口头“做完了”自动变更；
- 验收结果保留在会话回复中；本阶段不引入计划状态机/审批流/多人协作。

---

## 3. M4：跨域计划闭环

### 3.1 目标

在 planning profile 内完成一条可重复的跨域闭环，并让第三类提案靠注册表接入而不改核心会话协议。

### 3.2 范围

必做：

1. 提案解析/卡片注册表重构（`form_proposal` + `model_draft_proposal` 回归 + `execution_plan_proposal` 新类型）；
2. `ExecutionPlan` schema、校验、workspace 落盘与 Markdown 渲染；
3. `propose_execution_plan` 宿主工具、`requirement-planning` 技能、planning prompt 与黄金用例；
4. 计划提案卡片、状态控制、步骤交接（planning prompt / page assistant / native page / manual）；
5. data-sync 页面 `pageAssistantPrompt` 消费抽取/复用与安全校验；
6. 计划验收提示词与只读验证流程；
7. 浏览器 E2E 与全部 Agent/UI/契约门禁。

不做：

- 不新增计划数据库表、审批流、计划协作/评论；
- 不新增平台写工具，不允许 planning 直接创建同步任务/模型/调度；
- 不做 profile 感知的跨会话全局 Agent 自动切换（计划步骤先用原生页面或现有页面助手承接）；
- 不做自动多步执行，不自动点击/自动确认；
- 不实现数据血缘/model↔task 关系 API（验收只用现有只读接口做弱关联核对）。

### 3.3 验收清单

- [ ] planning 会话对一个跨域需求完成盘点、生成结构化计划并出现计划提案卡；
- [ ] 计划包含真实资产 id/名称与 evidence、步骤依赖、执行方式、验收方式；无编造对象；
- [ ] 计划卡可“采用/忽略”，刷新会话后从历史/状态恢复；过期/已忽略后动作禁用；
- [ ] `planning_agent` 步骤点击后能在当前会话继续，读取计划工件并执行只读/设计动作；
- [ ] `native_page` / `page_assistant` 步骤只能跳白名单本地路由；页面助手收到安全转义后的 prompt，消费后清理 state；
- [ ] `page_assistant` 步骤在会话忙碌/无效路由时给出明确禁用/错误提示，不发送消息；
- [ ] 任务完成后，planning 验收回复带工具证据，区分已完成/未完成/无法判断；
- [ ] 整个 planning 计划流程没有任何平台写操作（日志/单测/浏览器 E2E 均验证）；
- [ ] 现有 `form_proposal` / `model_draft_proposal` 行为、SSE 顺序、恢复/过期/解决状态回归通过；
- [ ] `check_agent_operations.py`、`check_sync_architecture.py`、`generate_sync_types.py --check` 全绿（含 M4-0 基线清理）；
- [ ] 浏览器 E2E：需求 → 计划卡 → 采用 → 步骤执行/跳转 → 验收，证据截图与 DOM 交叉验证。

---

## 4. M5：调度域处置闭环（M4 后）

### 4.1 目标

把调度域从“只读概览/排障”推进到“有影响说明、人工确认、可验证结果”的处置流程，复用既有巡检、排障技能和 HITL，不新增另一套交互协议。

### 4.2 当前缺口

- `schedule` profile 只有 `list_workflows` + workflow instance/task 只读工具；`skills/schedule/troubleshooting/SKILL.md` 明确声明调度域未接入写工具；
- `TaskInstanceController` 已有任务实例 `stop` / `force-success` / `savepoint`，但 `WorkflowInstanceController` 未见工作流级停止/重跑接口；
- `ExecutorController` 可启动 workflow 实例（data-sync 的 `run_sync_task` 已使用），需要确认是否可直接复用于通用工作流重跑；
- 回补/补数接口是否存在、参数边界与权限需在启动时先审计，缺失则先补平台接口，不能用 Agent 侧拼装模拟。

### 4.3 范围（按启动时 API 审计结果裁剪）

1. **平台动作接口（Java）**
   - 审计现有 `WorkflowInstanceService` / `TaskInstanceService` / `ExecutorController` / `SchedulerController` 能力；
   - 若缺工作流级 `stop` / `rerun`（含从失败任务重跑）接口，按现有 Controller/Service/审计模式补齐，并更新 OpenAPI 与测试；
   - 补数/回补仅在现有调度能力支持且参数、范围、幂等边界明确时纳入；否则单列为独立平台项。
2. **Agent 工具与技能**
   - 新增调度域读工具（工作流详情/定义详情/任务定义/动作状态检查）与必要写工具；
   - 写工具按风险分级：停止/强制成功为 `destructive`，重跑为 `write`，全部走 HITL 确认；
   - 写前必须先读状态并给出影响说明（实例/任务状态、是否存在运行中实例、重跑范围、不可逆风险）；
   - 更新 schedule prompt 与 troubleshooting/overview 技能，增加“建议 → 影响 → 确认执行 → 验证”的处置路径；
   - 巡检报告中的建议只给动作与条件，不自动执行。
3. **前端与可观测性**
   - 复用现有 HITL 确认卡片；如现有确认展示不足，仅补充动作摘要与对象 id，不新建第二套确认 UI；
   - 可选：新增 workflow 详情页页面助手（`pages.yaml` + 只读工具），在 M4 注册表/交接机制稳定后接入；
   - 所有动作写审计与实例状态可查询，验收通过任务/工作流实例读取确认。
4. **评估与验收**
   - 新增黄金用例：失败实例排障 → 受影响任务/下游 → 重跑/停止（要求写工具前有读步骤，实际执行模拟走 HITL 测试）；
   - 浏览器 E2E 使用本地测试工作流：排障、影响说明、确认执行、实例状态变化验证；
   - 拒绝确认/接口失败/实例状态已变化时不产生误操作，有明确错误与后续建议。

### 4.4 边界

- 不自动修复巡检发现的问题；
- 不做批量无范围补数/批量删除；
- 不把 data-sync 的 `run_sync_task` 语义复制成调度域实现；通用动作走通用接口；
- 工作流依赖血缘与数据血缘不可用，影响面只给已知依赖并标注缺口。

---

## 5. M6：智能建模 v2（候选）

### 5.1 目标

在 M3 模型草稿之上，把设计中的**指标口径**与**标准绑定**做成受控草案；仍然不自动提交/发布，不生成同步任务。

### 5.2 候选范围

- 盘点补充：只读查询字段标准、编码标准、命名词典（先在 operations.yaml 增补，复用现有控制器接口，不新增重复 API）；
- 指标草稿：从 `models/<designId>.json` 的 `metrics` 生成 `metric_draft_proposal`（或扩展现有模型草稿提案的 metrics 段，需在启动前定稿），用户确认后创建 `submit=false` 的原子指标草稿；
- 派生/复合指标：依赖查询、公式来源、时间周期/修饰词全部需要盘点确认后再纳入；首版建议只做原子指标，派生/复合以 warnings 提示人工处理；
- 标准绑定：字段标准/编码标准如后端已有稳定绑定接口，先做草稿字段级别绑定与校验，不改变已发布模型；
- 模型草稿校验增强：重名、数据类型、主键/分区、指标/维度引用、标准缺失在提案 warnings 中显式列出；
- 跳转：创建成功后给出指标/模型页 deep link，并在刷新后仍能定位（复用 M3 deep link 模式）。

### 5.3 边界

- 不自动提交/发布模型或指标，不生成版本，不执行 Doris DDL；
- 不自动创建派生/复合指标或修改已有已发布资产；
- 标准/指标后端接口不足时先补接口并过 OpenAPI/权限/审计测试，不在 Agent 侧拼装。

### 5.4 验收（启动前再细化）

- 设计含 1 个原子指标 → planning 生成草案提案 → 用户确认后创建 `submit=false` 指标；
- 指标/维度引用错误、重名、缺标准有明确 warnings 或错误并整体回滚；
- 无项目写权限/过期提案禁用应用；创建成功后 deep link 可打开并刷新保持；
- 不产生版本、发布记录、同步任务或调度；
- Agent/UI/浏览器测试与 M1–M4 回归全绿。

---

## 6. 前置与横向事项

### 6.1 M4-0：契约门禁基线清理

当前 `python yak-ops-openapi/scripts/check_agent_operations.py` 有 8 项既有一致性问题：

- 7 个 modeling inventory allowlist 的 `operationId`（`listBusinessProcesses`、`listDwLayers`、`pageDimensions`、`listDimensionFields`、`listAtomIndicators`、`listDerivedIndicators`、`listCompositeIndicators`）不在 OpenAPI 契约中，需按实际契约 operationId 对齐；
- `download_task_log` 在 operations registry 中但未被 allowlist 覆盖，且它是 SDK/脚本内只读工具、不应暴露给模型；需在 allowlist 中明确其脚本/仅 SDK 属性，并让 builder/check 一致处理，不能简单暴露成模型工具。

处理方式：先跑一次核对实际 operationId 与 SDK 生成逻辑，单独 PR 清零门禁；M4 功能 PR 不再夹带基线修复。

### 6.2 暂不排期的平台项

| 事项 | 现状 | 处理建议 |
| --- | --- | --- |
| data-sync transform 运行时 | `SyncDefaults.transformSupported()` 默认 false；projection/filter/primary-keys 被门控拦截，预览/发布/Agent 已一致 | 若业务确认需要，单独立项评估 Calcite/flink-table 运行时依赖与运行验证；就绪后只打开开关并回归，不用 Agent 侧补丁绕过 |
| 数据血缘 / 模型↔加工任务关系 | 无数据血缘 API；模型任务关系目前只能从同步任务目标表弱关联 | M4 验收用现有 `get_sync_task` 参数做目标表弱校验并明确标注；完整血缘 API 作为独立平台项目，不在 Agent 里伪造 |
| 文件/图片输入 | 方案已存在（`file-image-input-plan.md`），未实施 | 独立 P0 立项，不并入 M4 |
| 通用数据分析沙箱 | 已有 analysis 技能脚本与 PTC 分组，能力边界明确 | 暂不扩新执行模型；优先把已有脚本评估/安全门禁维护好 |
| 页面助手扩展到更多页面 | 目前 data-sync 列表/详情/编辑 | M4 注册表/交接稳定后，M5/M6 按域接入；避免页面各自复制协议 |

---

## 7. 测试与门禁

### 7.1 自动化

```bash
# Agent
cd yak-ops-agent
.venv/Scripts/python.exe -m unittest discover -s tests -q
.venv/Scripts/python.exe -m ruff check yak_agent tests smoke
.venv/Scripts/python.exe -m ruff format --check yak_agent tests smoke
.venv/Scripts/python.exe smoke/golden_eval.py --static
.venv/Scripts/python.exe ../yak-ops-openapi/scripts/check_agent_operations.py

# 平台契约
cd ..
python yak-ops-openapi/scripts/check_sync_architecture.py
python yak-ops-openapi/scripts/generate_sync_types.py --check

# UI
cd yak-ops-ui
npm run typecheck
npm run test:data-agent-proposal-stream
npm run test:model-draft-card
npm run test:data-sync-handoff
# 新增：规划提案解析/卡片/交接测试脚本按同目录约定注册
npm run build
```

M4 新增测试重点：

- Python：`ExecutionPlan` schema/依赖环/重复 id/路由白名单/验收工具只读/evidence/大小上限；`propose_execution_plan` 写 workspace + 生成 envelope + 不调用平台写接口；planning 工具可见性；项目不匹配拒绝；提示注入字符不破坏结构；
- UI Node：提案解析注册表（合法/畸形/未知类型/旧 form_proposal 兼容）；计划卡状态机（pending/applied/dismissed/expired/处理中/失败）；交接 prompt 转义与路由白名单；通用 `ProposalList` 在全局与页面助手中的注册分发；
- 浏览器 E2E：planning 生成计划卡 → 采用 → 点击 planning 步骤继续 → 跳转 data-sync 页面带 prompt → 会话恢复后卡片仍在 → 验收回复带证据；全程无平台写操作；
- 回归：M1/M2/M3 已有黄金用例、提案 SSE 顺序、模型草稿卡片/权限/过期/deep link 均通过。

### 7.2 黄金用例与浏览器剧本

| 剧本 | 步骤 | 验收 |
| --- | --- | --- |
| 跨域计划生成 | planning 提问热点商品销售分析落地计划 | 盘点有证据、计划卡出现、步骤依赖/执行方式/验收完整、无写工具 |
| 计划步骤交接 | 点击 native_page/page_assistant 步骤 | 跳转本地白名单路由；页面助手自动带入转义后的步骤 prompt 并发送一次；刷新不重复 |
| 计划验收 | 完成任务后回到 planning 请求验收 | 调用声明只读工具，输出已完成/未完成/无法判断与证据 |
| 现有 data-sync 提案回归 | 编辑页生成表单建议→应用→保存 | 与 M1 行为一致，无重复发送/状态错乱 |
| 模型草稿回归 | planning 生成模型草稿提案→创建→deep link | 与 M3 行为一致，submit=false，无发布/任务 |

### 7.3 指标

- 计划可生成率：给定 3 个跨域黄金需求，计划卡生成成功 ≥100%；
- 计划对象编造率：0（所有现有资产引用可在盘点证据中回溯）；
- 计划步骤可交接率：所有 native/page assistant 步骤路由通过白名单校验 100%；
- 计划验收证据覆盖：声明了 verification.tools 的步骤，验收回复带工具结果证据 100%；
- 规划会话平台写工具调用数：0；
- 提案回归：form/model draft 既有测试全部通过，第三类型不破坏历史会话加载。

---

## 8. PR 切片与顺序

从 `commercial/2.1.0` 基线继续（当前改动尚未提交，实施前先确认提交/分支策略）：

1. **PR-M4-0（门禁清理）**：对齐 7 个 modeling allowlist operationId；处理 `download_task_log` 的仅 SDK 标记与 builder/check 一致性；全部门禁恢复绿色；
2. **PR-M4-a（提案运行时注册化）**：前端解析注册表、通用 `ProposalList`/卡片注册表、hook 去类型分支；现有 form/model draft 回归测试；
3. **PR-M4-b（计划工件与 Agent）**：`ExecutionPlan` schema/校验/渲染、`propose_execution_plan` 宿主工具、`requirement-planning` 技能、planning prompt、黄金用例与 Python 单测；
4. **PR-M4-c（计划卡与交接）**：`ExecutionPlanProposalCard`、状态控制、步骤交接（含 data-sync `pageAssistantPrompt` 复用/抽取）、前端测试、浏览器 E2E；
5. **PR-M4-d（验收与文档）**：验收提示词、验收用例、README/模型调研状态更新、截图证据归档。

后续（M4 验收后）：

6. **PR-M5-a（调度动作平台接口）**：API 审计、缺失的工作流 stop/rerun 等接口、OpenAPI、权限/审计/测试；
7. **PR-M5-b（调度处置 Agent 与技能）**：读写工具、风险分级、影响说明、HITL、技能与黄金用例；
8. **PR-M5-c（调度处置验收）**：测试工作流浏览器 E2E、文档；
9. **PR-M6-*（智能建模 v2）**：待 M5 后按业务优先级与后端接口现状细化。

每个 PR 独立可回滚；M4-b 依赖 M4-a 的卡片注册表与 M4-0 的绿色门禁；M4-c 依赖 M4-b 的 schema/跨域约定。

---

## 9. 风险与缓解

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| planning 工具继续增长（28→29）导致 schema token/选错工具 | 规划质量下降、成本上升 | 只加 1 个宿主工具；不改平台工具面；记录 tool inventory；技能正文按需加载、盘点预算 ≤12 次 |
| 计划内容过长/JSON 过大导致上下文或会话 meta 膨胀 | SSE/历史加载变慢或截断 | 限制步骤数/字段长度/计划 JSON 与 proposal payload；payload 只带紧凑摘要 |
| 模型生成计划的 id/对象靠猜 | 验收失败、误导用户 | schema/提示强制 evidence；黄金用例断言盘点工具；验收只认工具结果 |
| 路由/prompt 注入或开放跳转 | 安全风险 | 路由白名单 + 本地路径校验；结构化 prompt 转义并加 host 数据边界；禁止卡片直接调平台写接口 |
| 第三类提案破坏旧会话 | 前端崩溃/历史不可读 | 解析失败降级为忽略；旧 `form_proposal` 无 `type` 兼容；未知类型只读提示；全量回归 |
| 计划验收被误当成自动执行 | 越权/误操作 | 采用计划不执行；步骤点击只做 prompt/跳转；planning 无写工具；测试断言写工具调用为 0 |
| M5 调度动作接口不明确 | 排期膨胀或实现旁路 | 先做 API 审计/spike；缺失接口单独 PR；无接口不做 Agent 假动作；写操作全 HITL + 审计 |
| M6 指标/标准模型复杂 | 范围失控 | 首版只做原子指标草稿/已稳定绑定；派生/复合与发布后置；启动前先做接口盘点 |
| 既有契约 8 项问题持续存在 | 门禁失真 | M4-0 先清零；之后任何新操作必须同时更新 allowlist/registry/OpenAPI 并跑检查 |

---

## 10. 待确认事项（启动前）

1. **计划产物持久化**：是否接受 MVP 先存 workspace（不建表/不做多人协作）？推荐接受，M4 验证后再决定产品化。
2. **计划卡“采用”的语义**：是否接受只改变提案状态、不自动执行，步骤动作仍由用户逐步点击？推荐接受。
3. **跨会话执行方式**：M4 是否接受“planning_agent 步骤留在当前会话 + 写操作走原生页面/页面助手”，暂不做全局 session profile 切换？推荐接受，控制范围。
4. **计划步骤路由首批范围**：是否只开放 data-sync 与建模入口，调度/指标页面等 M5/M6 再扩？推荐先收窄。
5. **M5 动作范围**：是否优先“停止工作流/重跑失败任务”，补数待平台接口确认后再排？推荐先做前两项。
6. **M6 指标范围**：是否首版只做原子指标草稿，派生/复合指标只给 warnings？推荐先做原子指标。
7. **第一阶段提交策略**：当前 `commercial/2.1.0` 工作区已有大量未提交改动；M4 开始前是否先按 M1/M2/M3 拆分提交或合并提交？需在实施前确认。

以上除提交策略外均不影响 M4-a/M4-0 启动；M4-b 的 schema 与提示词可按推荐方案先实现，评审后再调整。

---

## 11. M4 实施记录（2026-12-28）

### 11.1 已完成范围

- **M4-0 门禁清理**：对齐 7 个 modeling inventory allowlist operationId 到 OpenAPI 实际契约；`download_task_log` 以 `kind: sdk` 标记为仅分析脚本 SDK 使用，builder 不暴露为模型工具；`check_agent_operations.py` 恢复全绿。
- **M4-a 提案运行时注册化**：
  - `yak_ops-ui/apps/web/service/data-agent/proposal-parsers.ts`：按类型注册解析器（`form_proposal` / `model_draft_proposal` / `execution_plan_proposal`），未知/畸形载荷返回 `null` 降级；
  - `components/proposals/{proposal-card-registry,ProposalList}.tsx`：卡片注册表与共享列表，全局会话与页面助手共用；
  - `useDataAgentConversation` 移除提案类型分支，`proposalAfterResolve`/`parseStoredProposals` 统一处理恢复与解决状态（已采用的计划卡刷新后保留）。
- **M4-b 计划工件与 Agent**：
  - `yak_agent/execution_plan.py`：`ExecutionPlan` schema、依赖环/路由白名单/只读验收工具/证据校验、紧凑 payload、Markdown 渲染；
  - `yak_agent/tools/execution_plan_tools.py`：单宿主工具 `propose_execution_plan`，校验并写入 `plans/<id>.json|md` 后发出 `execution_plan_proposal`，不写平台；
  - `skills/platform/requirement-planning/` 技能 + manifest + 黄金用例 P1–P3；planning prompt 与任务规划说明更新；
  - 14 个 Python 单测覆盖 schema、注入路由、验收工具、工具落盘/错误/项目校验/工具可见性。
- **M4-c / M4-d 前端与验收**：
  - `ExecutionPlanProposalCard` 支持待确认/已采用/已忽略/已过期、步骤依赖与执行方式展示、逐步操作；
  - `plan-handoff.ts` 构造宿主边界转义 prompt，路由白名单前后端一致；步骤可“在当前会话继续”、跳转页面助手或原生页面；
  - 页面助手与只读旧版编辑页消费 `pageAssistantPrompt`，自动发送一次并清理 route state；
  - 验收流程：planning 会话读取计划工件，调用步骤声明的只读工具核对，输出已完成/未完成/无法判断及证据；
  - UI Node 测试覆盖解析注册表、状态机、路由/prompt 转义、解决后列表恢复。

### 11.2 浏览器 E2E 结果

本地 planning profile + 真实模型执行黄金需求：

- 生成计划 `plan-20261228T130902Z-1794`：10 步、5 项验收、23 个盘点资产、19 条提醒；卡片展示正常；
- “采用计划”成功，刷新会话后计划卡保持“已采用”，步骤仍可操作；
- 步骤 `planning_agent` 点击“在当前会话继续”成功发送带计划 id/步骤 id/验收工具的宿主边界 prompt；
- 步骤 `page_assistant` 跳转到 `/data-sync/191428266088032/edit`，页面助手自动收到转义后的步骤 prompt（只发送一次、输入框已清空）；
- 验收第 2 步：读取 `plans/...json`，调用 `get_sync_task`/`list_sync_tasks` 核对，返回“未完成”，明确 `status=OFFLINE`、`publishedVersion=null`、目标表 `ods.products` 已符合、上下游影响与下一步建议；
- 规划全程只有只读盘点与 `propose_execution_plan`，无平台写工具调用。

证据截图：`.tmp/m4-e2e/shots/01-plan-card.png`、`02-plan-adopted.png`、`03-step-handoff-assistant.png`、`04-plan-verification.png`。

### 11.3 E2E 发现并修复的问题

1. **旧版只读同步任务页没有页面助手**：计划把 `page_assistant` 指向旧版任务编辑页时 prompt 丢失。修复：`ReadonlyTaskEditor` 接入页面助手并消费 `pageAssistantPrompt`；技能明确 `page_assistant` 仅用于确认可编辑任务，拿不准时用 `native_page`/`manual`。
2. **页面助手自动发送初始 prompt 后输入框未清空**：`DataAgentPromptComposer` 是内部受控状态，未重挂载不会跟随 `draft` 变化。修复：自动发送时递增 `composerKey`，并保留发送失败时的草稿恢复。

### 11.4 未启动事项

- M5（调度域处置闭环）见第 12 节，已于 2026-12-28 实施；M6（智能建模 v2）按第 5 节范围待启动；
- data-sync transform 运行时能力、完整数据血缘/model↔task 关系 API、文件图片输入继续作为独立平台项，不在 M4 范围。

---

## 12. M5 实施记录（2026-12-28）

### 12.1 平台能力审计与边界

复用现有 `POST /projects/{projectCode}/executors/execute` 能力，不新增控制器/接口：

- `STOP`：停止可停止的运行中工作流实例；
- `START_FAILURE_TASK_PROCESS`：仅 `FAILURE` 实例，从失败任务继续重试；
- `REPEAT_RUNNING`：仅已结束实例，完整重跑。

补齐项目归属校验：控制器绑定路径 `projectCode`，`ExecutorServiceImpl.controlWorkflowInstance` 校验目标实例所属项目；跨项目实例按不存在处理，修复原接口仅按实例项目校验、未比对路径项目的问题。`DataSyncExecutorServiceImpl` 的内部调用同步传入实例项目。

**未纳入 M5**：补数（`COMPLEMENT_DATA` 参数复杂，另行评估）、删除工作流定义、编辑排程、批量处置；调度域不承诺这些动作。

### 12.2 Agent 工具与技能

- `operations.yaml` / `agent-allowlist.yaml` 新增 `control_workflow_instance`（domain `schedule`，surface `domain`，risk `destructive`，HITL 确认）：
  - 参数 `workflow_instance_id`、`action` 映射到 `workflowInstanceId`、`executeType`；
  - 动作枚举 `STOP` / `START_FAILURE_TASK_PROCESS` / `REPEAT_RUNNING`；
  - 不在 `general` / `planning` / `data-sync` profile 暴露。
- 新增 `skills/schedule/action/` 技能（manifest 声明触发词与 `control_workflow_instance` 依赖），规定状态匹配、动作选择优先级、影响说明、HITL 与执行后复查。
- 更新 `prompts/domains/schedule.md` 与 `schedule-troubleshooting` 边界说明：失败实例优先失败任务重试，完整重跑仅在明确要求时使用；补数/删除/改排程明确未接入。
- 黄金用例新增 S8（失败任务重试）、S9（停止运行中实例前说明影响），静态黄金用例共 30 条。
- 前端补充 `control_workflow_instance` 与调度只读工具的中文标签/活动分组，复用现有通用 HITL 确认卡。

### 12.3 自动化与浏览器 E2E

- Agent 单测：调度 profile 暴露写工具且标记非只读，`planning`/`general` 不暴露；技能包清单与黄金静态检查通过。
- 后端：`test-compile` 通过；`DataSyncExecutorServiceImplTest` 通过；跨项目调用 `/projects/999/executors/execute?workflowInstanceId=1179...` 返回实例不存在（50001）。
  - 说明：本机 `ExecutorServiceTest` / Spring 上下文相关测试受既有 Mockito/Java 21 与 jsqlparser 环境冲突影响，无法作为有效门禁；项目编译与 `spotless` 既有违规基线另记。
- 浏览器 E2E（schedule profile，工作流实例 1179，原状态 `FAILURE`）：
  - Agent 读取 `get_workflow_instance` + `list_workflow_instance_tasks`，说明状态、失败点任务 3306、OFFLINE 定义与重试影响；
  - 用户确认后调用 `control_workflow_instance(1179, START_FAILURE_TASK_PROCESS)`，HITL 卡展示工具名与参数；
  - 确认执行后实时读取到 `FAILURE → RUNNING_EXECUTION`、`runTimes 1 → 2`，生成新任务实例 3318；
  - 复查最终状态：3318 被 worker 领取并再次 `FAILURE`，实例仍 `FAILURE`；Agent 如实说明重试链路已通但环境原因稳定复现，并建议日志根因分析，不谎报成功。
- 证据截图：`.tmp/m5-e2e/shots/01-impact.png`、`02-confirm.png`、`03-action-result.png`、`04-final-check.png`。

### 12.4 测试限制记录

本机后端测试存在既有环境问题：`ExecutorServiceTest` 的 `@Mock ProjectServiceImpl` 在当前 Java 21/ByteBuddy 组合下抛 `MockitoException`；Spring 上下文测试受 `jsqlparser` 类冲突（`SelectItem` 不是接口）影响失败；这些失败在本次改动前即存在，与 M5 代码无关。已通过的验证为：全模块 `test-compile`、`DataSyncExecutorServiceImplTest`、接口级跨项目拒绝验证、Agent 全部测试与契约检查。

---

## 13. M6 实施记录（2026-12-29）

### 13.1 范围与平台复用

- **原子指标草稿**：复用既有 `POST /projects/{projectCode}/modeling/atom-indicators`（`AtomIndicatorServiceImpl`）——
  该接口已具备 `@ModelAssetWrite` 项目写权限、`@OperatorLog` 审计、事务创建、`submit=false` 强制、业务域/过程/唯一性校验；
  因此不新增重复 API/表结构，也不改 OpenAPI。
- 首版只支持 `metric_type=atomic` 且 `status=new` 的指标；派生/复合指标、复用已有指标（`existing_ref`）明确拒绝生成草稿。
- 只读盘点补充：`list_data_domains`、`list_field_standards`、`list_code_standards`、`list_naming_dictionaries`（均 surface=inventory，planning/general 可见）；标准只读盘点，不自动绑定。

### 13.2 Agent 与前端

- `yak_agent/metric_draft.py`：把设计指标映射为 `AtomIndicatorDTO` 兼容 payload（enShortName/cnName/businessCaliber/domainId/busProcessId/busTypeId/unitId/calculateFunction/decimalNumber/removeDuplicates/remark）；
  公式前缀推断计算函数（`sum(...)`→SUM 等），业务口径截断、单位/其余指标/`submit=false` 边界写入 warnings。
- `tools/metric_draft_tools.py`：planning 宿主工具 `propose_metric_draft`，读取 `models/<id>.json` 后生成 `metric_draft_proposal`；不写平台；无 workspace/非 planning 不暴露。
- `intelligent-modeling` 技能、`modeling`/`planning` prompt 与黄金用例 M5 更新；静态黄金用例共 31 条。
- 前端：
  - 新提案类型 `metric_draft_proposal` 加入解析注册表与卡片注册表；
  - `MetricDraftProposalCard` 展示指标/口径/域/过程/计算函数/warnings，按项目写权限、提案状态、过期状态禁用；
  - 用户确认后调用既有原子指标创建 API（`submit=false`），显示回执与 deep link `/kimball/indicators/atom?indicatorId=<id>`；
  - 指标工作台支持 `indicatorId` 查询参数打开指定原子指标，刷新保持。

### 13.3 浏览器 E2E

- planning profile（真实模型）输入订单销售建模需求：
  - `list_data_sources` / `list_data_domains` / `list_business_processes` / `list_dw_layers` / `list_atom_indicators` 等只读盘点后调用 `save_model_design` 保存设计 `design-20261229T030153Z-eef7`；
  - 调用 `propose_metric_draft` 生成指标草稿提案：销售额 `sales_amount`、计算函数 SUM、小数位 2、数据域 `bb875dd2864b4a26b6801a9fccc41212`、业务过程 `d43c2fafbd144855912e6dd0bcc45b73`；
  - 点击“创建指标草稿”后创建原子指标 `87a8469a95de475899121e1b7282157f`；API 复核 `submit=false`、`currentVersion=null`、`calculateFunction=SUM`、`decimalNumber=2`；
  - 点击“打开指标”跳转 `/kimball/indicators/atom?indicatorId=87a8469a95de475899121e1b7282157f`，工作台自动打开“销售额”编辑页且显示当前版本暂无；刷新后仍保持打开；
  - 全程无平台写工具调用（仅 UI 用户点击触发单个指标创建）。
- 证据截图：`.tmp/m6-e2e/shots/01-metric-proposal-card.png`、`02-metric-draft-deeplink.png`。

### 13.4 与计划的偏差说明

- 未新增单独 `POST .../atom-indicators/drafts` 接口：既有创建接口已经满足原子指标草稿的权限、审计、事务、`submit=false` 与校验要求；按“优先复用现有接口、禁止重复实现”原则复用。
- 字段标准/编码标准/命名仅提供只读盘点工具，未实现自动绑定（与 M6 边界一致）。
