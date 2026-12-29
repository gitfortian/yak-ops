# 商业版 Agent 下一阶段实施方案：页面助手加固、统一提案框架与智能建模落地

Status: 商业版实施计划（第一阶段 M1–M3 已完成，2026-12-28）
Last updated: 2026-12-28
Baseline: `commercial/2.1.0`
Scope: `yak-ops-agent`、`yak-ops-ui`，以及为闭环所需的 `yak-ops-api` / `yak-ops-task-plugin` 改动

相关文档：

- [页面助手体验评审（2026-12-24）](../../../docs/agent/page-assistant-experience-review-2026-12-24.md)
- [页面助手 E2E 测试（2026-12-24）](../../../docs/agent/page-assistant-e2e-2026-12-24.md)
- [页面上下文与表单建议前端方案](../../../docs/agent/page-context-frontend.md)
- [Agent 业务融合方案](agent-business-integration-plan.md)
- [需求规划与交付闭环（S0）](requirement-planning-plan.md)
- [智能建模 v0 调研与落地](intelligent-modeling-research.md)

---

## 0. 摘要

下一阶段不再扩新域、不堆工具，按三条主线推进：

1. **M1：data-sync 页面助手加固** —— 关闭 2026-12-24 体验评审的 P1 问题，把“预览通过 → 运行必败”“跨页诊断断裂”等信任问题解决掉，并补自动化回归。
2. **M2：通用页面助手与提案运行时** —— 把当前 data-sync 专属的 `form_proposal` 链路，抽象成可复制的 Page Registry + Proposal Envelope + 前端卡片注册表；处置文档与代码不一致的 GenUI v2 方案，只保留一套协议。
3. **M3：智能建模“设计 → 平台模型草稿”** —— 复用 M2 提案框架，把 `save_model_design` 产出的设计包，经用户确认后回放为平台模型草稿（模型 + 字段），不自动提交/发布/建任务，作为第二个垂直闭环。

### 目标与非目标

**目标**

- 12-24 评审中的 P1 问题全部关闭，真实业务剧本可重复执行；
- 预览、发布、表单、Agent 提案使用同一份运行时能力约束；
- 页面助手运行时与域解耦，新增一页/一类提案不需要改核心协议；
- 智能建模从“只出设计文档”推进到“设计 → 用户确认 → 模型草稿”，全程人工确认、可追溯；
- 每个里程碑都有可运行的自动化测试与验收清单。

**非目标（本阶段不做）**

- 不扩数据质量、数据服务、调度页面助手的完整域接入（等框架稳定后再复制）；
- 不引入多 Agent / 子 Agent / 新运行时；
- 不做文件、图片多模态输入；
- 不做自动发布、自动建同步任务、自动执行 DDL；
- 不重写整套 Generative UI；如后续需要，基于 M2 的 Proposal Envelope 演进，不另起 `ui_request` 协议。

### 验收总览

| 里程碑 | 核心交付 | 验收标准 |
| --- | --- | --- |
| M1 | 能力一致性、目标表预检、导航修复、跨页诊断衔接、助手布局/上下文修复 | 12-24 报告 P1 全部通过回归；新建→保存→编辑页 URL 正确；不支持的能力在预览/发布/提案/表单四层一致拦截；真实剧本“新建→失败诊断→编辑修复→运行成功”可重复执行 |
| M2 | 通用 Proposal Envelope、页面/表单注册扩展、前端卡片注册表 | 现有 `form_proposal` 会话与历史数据兼容；新增提案类型不改会话存储/解析端点；`PageToolGuard` 改为可注册分发；Agent/UI 单测与契约校验全绿 |
| M3 | 智能建模设计评审卡、模型草稿创建 API、前端应用/校验/跳转 | 黄金需求经 planning profile 生成设计 → 出现模型草稿提案 → 用户点击创建 → 平台生成 `submit=false` 的模型及字段草稿 → 可跳转建模页查看；不生成提交、发布、同步任务；重复/非法草稿有明确校验错误 |

---

## 1. 现状与基线

### 1.1 已具备能力

| 能力 | 位置 | 说明 |
| --- | --- | --- |
| 页面助手前端 | `yak-ops-ui/apps/web/app/data-agent/page-assistant/` | 悬浮/展开面板、页面上下文头、会话恢复、`FormProposalCard`、应用到表单草稿 |
| 页面注册与会话隔离 | `yak-ops-agent/yak_agent/pages.yaml`、`page_context.py`、`tools/page_scope.py`、`service/session.py` | 4 个页面（数据源详情、data-sync 列表/详情/编辑）；页面会话只用只读工具；`PageToolGuard` 按对象校验；页面会话禁用记忆/技能/PTC |
| 表单提案链路 | `tools/proposal_tools.py`、`api/sse.py`、`service/session.py`、前端 `proposal-card.tsx`/`form-proposal.ts` | `propose_form_patch` 校验 `pages.yaml` 表单契约；SSE `form_proposal`；建议持久化在 `session.proposals`，`POST /agent/sessions/{sid}/proposals/{id}` 解决状态 |
| 工具面与域 profile | `operations.yaml`、`agent-allowlist.yaml`、`tools/builder.py`、`domain_profiles.py` | 约 33 个操作；`platform/domain/inventory/page` surface；data-sync/schedule/general/planning profile；`planning` 为跨域只读盘点并暴露 `save_model_design` |
| 智能建模 v0 | `model_design.py`、`tools/model_design_tools.py`、`skills/modeling/intelligent-modeling/` | 需求 → 只读盘点 → `ModelDesign` 校验 → 写 `workspace/models/<id>.{json,md}` + Doris DDL 草案；不创建平台对象、不发提案、不 handoff |
| 领域技能 | `skills/data-sync/`、`skills/schedule/`、`skills/platform/`、`skills/modeling/` | 数据同步/调度场景技能、巡检、智能建模；黄金用例在各自 `evals/golden.yaml` |
| 平台写 API | `DimensionModelingController`、`DimensionModelingServiceImpl` | 已有模型创建、字段替换、提交、发布等 API；模型创建与字段保存是两个调用，且当前无“表 + 字段一次性创建”事务接口 |

### 1.2 基线问题（来自 12-24 评审）

| 编号 | 问题 | 当前代码位置 | 影响 |
| --- | --- | --- | --- |
| P1-1 | 新建任务保存后跳回列表并重开新建弹窗 | `data-sync/editor/core/use-editor-submit.ts`（先 `clearNativeDraft` 再 `navigate`）、`data-sync/editor/page.tsx`（空 draft 即 `<Navigate to="/data-sync?create=1">`）、`context/leave-guard-context.tsx` | 新建流程中断，用户以为创建失败 |
| P1-2 | `primary-keys` / transform 预览发布通过但 Worker 运行必败 | `PipelineValidator`（`SUPPORTED_TRANSFORM_KEYS` 含 `primary-keys/projection/filter`）、`PlanRenderer`、`yak-ops-task-data-sync/pom.xml`（无 Calcite）、前端映射字段、`pages.yaml` 表单字段、`form-proposal.ts` 镜像契约 | “预览通过 → 运行必败”严重损伤 Agent 可信度 |
| P1-3 | 目标表无存在性/覆盖/自动建表预检，默认同名 | 后端无预检；前端 `single-table/index.tsx` 目标表输入无提示；`sync-form.ts` `targetTableName` 默认等于源表名；`field-mapping-section.tsx` 仅用目标表查询拉列 | 可能覆盖生产表，失败要到运行期才暴露 |
| P1-4 | 详情页诊断无法带到编辑页修复 | `data-sync/detail/index.tsx` 只有简单文本 handoff；detail/editor 是两个页面会话，工具权限不同 | 用户需重新口述故障，修复链路断裂 |
| P1-5 | 助手浮层遮挡页脚/锚点/建议卡操作区 | `page-assistant.tsx` 固定定位浮层；`page-assistant.css` 仅 `min-width:1280px` 下偏移 `main`，硬编码 464/664；建议列表有内部 `max-h` 滚动 | “未保存”、禁用原因、应用按钮被遮挡 |
| P1-6 | 编辑页锚点初始值错误，导致页面上下文 tab 错位 | `anchor-stepper.tsx` 初始/底部判定；`task-editor-frame.tsx` `activeAnchorId`/`agentTabForAnchor` | Agent 拿到 `transform`，用户实际在顶部 |

可顺带处理的 P2（M1/M2 有余量时做）：

- P2-3 新建草稿页接入页面助手（M2 框架稳定后按通用页接入，不强塞 M1）；
- P2-4 建议应用后保留“已应用 · 待保存”回执与撤销；
- P2-1 失败态信息层级（可放在 M1 尾部，非阻塞）。

### 1.3 文档与代码需先对齐的事项

`yak-ops-agent/docs/commercial/structured-interaction-v2-plan.md` 标记 “Phase 1 已实现”，但当前 `commercial/2.1.0` 分支代码中没有 `ui_request` / `ui_submitted` / `prepare_sync_task` / `flows/` / `interaction/` 实现；本地未跟踪目录 `.tmp/wip-stash/yak-ops-agent/yak_agent/` 下有 `interaction/{protocol,bridge}.py` 与 `flows/data_sync_{create_task,gateway}.py` 的旧稿。

处理约定：

1. 先确认旧稿所属分支是否仍要保留；无论是否复用，**当前分支只允许一套前端交互提案协议**，避免 `form_proposal` 与 `ui_request` 并行；
2. 若旧稿有价值，其 block/flow 设计只作为 M2 Proposal Envelope 的输入，迁移进受版本控制的代码与测试后再启用；
3. 本阶段更新文档状态，明确 v2 方案当前未合入，不按“已实现”排期。

### 1.4 关键约束

- 页面会话只暴露 `pages.yaml` 中的只读操作，且每个页面必须先在 `PageToolGuard` 中注册对象范围校验；
- 写操作不进入页面会话：页面助手只能产出提案，应用到草稿/创建成功仍由用户显式操作；
- 工具面约 33 个，新增工具要评估 schema token 与 profile 可见性；能用已有操作/宿主工具完成就不新增 REST 工具；
- 修改 `operations.yaml` / `agent-allowlist.yaml` 必须同步 OpenAPI 并通过 `check_agent_operations.py`；
- 涉及 Java API 的变更要同步 OpenAPI（`yak-ops-openapi`），涉及同步契约的还要跑 `check_sync_architecture.py` 与 `generate_sync_types.py --check`。

---

## 2. 总体设计

### 2.1 设计原则

1. **能力单一来源**：运行时真正支持的同步能力（transform、目标表自动建表等）由后端能力接口和校验层给出；前端表单、Agent `pages.yaml`、提案校验都消费同一份能力结论，不再各自硬编码。
2. **写路径统一六段式**：查询 → 分析 → 生成提案/计划 → 预览/diff → 人工确认 → 应用/验证；Agent 不直接发布或绕过用户确认。
3. **提案与生命周期分离**：`session.proposals` / `GET /sessions/{sid}` / `POST /proposals/{id}` 继续作为统一生命周期；提案类型通过 `type` + `schemaVersion` 区分，保持旧 `form_proposal` 兼容。
4. **页面范围与对象守卫不变**：跨页 handoff 只传递宿主生成的诊断摘要，仍按页面对象 `objectId` 做守卫；不允许跨任务查询。
5. **垂直切片验收**：每个里程碑以一条完整业务剧本收口，并固化为自动化测试/黄金用例。

### 2.2 通用 Proposal Envelope

保留现有 `form_proposal` 顶层结构不变（避免历史持久化与前端解析迁移）：

```json
{
  "proposalId": "prop_...",
  "type": "form_proposal",
  "schemaVersion": 1,
  "summary": "...",
  "warnings": [],
  "status": "pending",
  "createdAt": "...",
  "expiresAt": "...",
  "resolvedAt": null,
  "page": "data-sync.task.editor",
  "formId": "data-sync-task-editor",
  "mode": "update",
  "version": 2,
  "patch": []
}
```

新类型共享同一组生命周期字段，差异放入 `payload`（或类型专属字段）：

```json
{
  "proposalId": "prop_...",
  "type": "model_draft_proposal",
  "schemaVersion": 1,
  "summary": "...",
  "warnings": [],
  "status": "pending",
  "createdAt": "...",
  "expiresAt": "...",
  "resolvedAt": null,
  "payload": {
    "designId": "design-...",
    "target": {},
    "table": {},
    "fields": []
  }
}
```

实现原则：

- 后端 `Session.proposals` 已是 `list[dict]`，`mark_expired_proposals` / `resolve_proposal_in_list` 只依赖 `proposalId/status/expiresAt`，无需结构迁移；
- `api/sse.py` 的 `TOOL_RESULT_END` 从只识别 `metadata["form_proposal"]` 扩展为受控分发：保留 `form_proposal` 事件；新类型发出统一 `proposal` 事件（含 `type`），前端解析为判别联合；
- 前端 `AgentPage` 不再只做静态闭合联合：页面 id 改为字符串约束 + 运行时注册表校验；提案渲染改为 registry（当前 `form_proposal` 渲染器保持原行为）；
- 前端应用适配器拆出通用 `PageAssistantProposalTarget`：表单 patch 与模型草稿 action 各自实现 `apply`/`describe`/`disabledReason`。

### 2.3 页面注册与守卫扩展

`pages.yaml` 保持 `form:` 兼容，增加可选声明（具体字段在 M2 设计时定稿）：

```yaml
# 现有页面不变；新能力按需增加
actions:
  - id: model-draft
    type: model_draft_proposal
    schemaVersion: 1
    applies_to: plan
```

- `page_context.py`：`PageSpec` 支持可选 proposal/action 规格，启动校验（类型白名单、schemaVersion、工具只读、allowlist）；
- `PageToolGuard`：把当前 `if page == ...` 硬编码改为 `page -> validator` 注册表，新增页面必须注册否则启动失败/明确报错；
- 页面会话工具构造 `_build_page_surface` 保持只注入页面只读工具 + 时间工具 + 对应提案工具，不暴露普通域工具；
- `proposal_tools.py` 抽出共享的 `ProposalBuilder`（id、时间、大小/字段/敏感路径校验、过期时间、sink 调用），`propose_form_patch` 改为其薄封装。

### 2.4 能力与预检分层

- **无状态结构校验**（`yak-ops-task-plugin` 的 `SyncCompiler`/`PipelineValidator`）：只依赖 `SyncDefinition` 与运行时能力，不访问数据库；Worker 运行期也复用，防止绕过 API 的路径失配。
- **带上下文的在线预检**（`yak-ops-api` 新 `DataSyncPreflightService`）：需要项目/数据源/元数据，放在 API 服务层，使用 `DataSourceCatalogService` 或 `DataSourceService` 查询目标表存在性/字段；不把在线查询下沉到 task plugin。
- **展示与消费**：UI 预览/发布确认与 Agent `preflight_sync_task` 都读取同一预检结果；发布门禁复用同一实现。

---

## 3. M1：data-sync 页面助手加固

目标周期：建议 1–2 周（Java 后端 + 前端 + Agent 协同）。依赖：无（可并行拆分）。

### 3.1 能力一致性（P1-2）

**决策**：M1 按“先拦截、后补齐运行时”实施。默认在预览、创建/更新、发布、前端表单、Agent 提案五处一致拦截 `primary-keys` / `projection` / `filter`（及其组合 transform），直到 Worker 运行时补齐 Calcite 依赖并把能力开关打开。若业务必须立刻支持，则先单独完成运行时依赖补齐并通过真实运行验证，再打开能力开关。

改动点：

1. `yak-ops-task-plugin/yak-ops-task-data-sync`：
   - 新增一个小型能力判定（如 `TransformCapabilitySupport` 或配置开关 + 静态检测），集中给出 `supportedTransformKeys`；
   - `PipelineValidator.validateDefinition`（transform 块）与 `SyncCompiler` 校验路径（`compile`/`restore`/`DataSyncParameters`）共用判定，报错文案明确指向不支持的字段；
   - 保持 `PlanRenderer` 生成逻辑不变，能力打开后无需再改；
   - 测试：`SyncPlannerTest` / `DataSyncPipelineBuilderTest` / `DataSyncParametersTest` 增加“transform 不支持时 preview/compile/restore 拒绝”的用例；若支持开关打开，增加生成 YAML 仍正确的用例。
2. `yak-ops-api`：
   - `DataSyncCapabilitiesVO` / `DataSyncDefinitionServiceImpl.getCapabilities` 暴露 `transformSupported` 与/或 `supportedTransformKeys`；
   - `preview`、`create/update`（编译阶段）、`publish`（目前走 `restore`）都经同一校验，确保 `restore` 也拦截；
   - 更新 OpenAPI 并重新生成前端类型。
3. 前端：
   - `service/data-sync/types.ts` 的 `DataSyncCapabilities` 增加字段；
   - `field-mapping-section.tsx`、`single-table/index.tsx`、`multi-table-mapping.tsx` 根据能力禁用/隐藏 `primary-keys`、`projection`、`filter` 输入并给出提示（保留字段值只读展示策略待 UI 评审决定）；
   - `sync-form.ts` 与表单校验在能力关闭时拒绝提交这些路径；
   - `editor/agent/form-proposal.ts` 的 `DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.fields` 与 `tests/data-sync-form-proposal.test.mjs` 同步（移除或按能力门控）。
4. Agent：
   - `pages.yaml` 编辑页表单字段移除/门控对应路径；
   - `prompts/pages/data-sync-task-editor.md` 明确不可推荐不支持的字段；
   - `proposal_tools.py` 校验失败返回可读错误；`smoke`/单测覆盖。
5. 发布门禁：`DataSyncDefinitionServiceImpl.publish` 在 `restore` 后重跑校验（或调用预检），确保旧快照也不能绕过新能力限制。

### 3.2 目标表预检（P1-3）

后端：

1. 新增 `DataSyncPreflightService` 接口与 `Impl`（遵循项目 Service 接口/实现规范），放在 `yak-ops-api`：
   - 输入复用预览/发布的已编译 `SyncSnapshot` 或 `SyncDefinition` + 项目上下文；
   - 对每条目标路由解析目标数据源、库、表；
   - 通过现有 `DataSourceCatalogService`（`getObject`/`getColumns`/`getIndexes`）或 `DataSourceService` 读取目标表元数据；
   - 返回结构化检查：目标表是否存在、策略是覆盖还是追加、目标端是否支持自动建表、列/主键兼容性风险（MVP 至少做存在性/覆盖/自动建表能力与明显不可创建风险，列级兼容可逐项扩展）；
   - 数据源不可达/无权限时返回 `UNKNOWN` 状态，不能视为通过。
2. 新接口（保持 `preview` 的 `Result<String>` 兼容）：`POST /projects/{projectCode}/data-sync/tasks/preflight`，响应 `DataSyncPreflightVO`：
   - `errors[]` / `warnings[]`：`code`、`level`、`message`、目标 `datasourceId/database/table`；
   - `targets[]`：每个目标表的 `exists`、`overwriteRisk`、`autoCreateSupported`、`status`、`message`；
   - 具体 DTO 结构以 OpenAPI 契约定稿为准。
3. 预览/发布门禁：
   - `preview` 可继续返回 YAML（UI 在预览弹窗同时展示 preflight 结果）；
   - `publish` 前必须调用预检：`errors` 非空则拒绝；`warnings`（如目标表已存在且有覆盖风险）要求显式确认，`DataSyncPublishRequest` 增加确认字段（如 `acknowledgedWarningCodes: [...]`，命名按现有 DTO 风格），后端重新预检校验，不允许绕过；
   - `create/update` 是否阻断按产品决定：建议只做提示/警告，保存草稿允许，发布必须处理。
4. OpenAPI、`check_sync_architecture.py`、`generate_sync_types.py` 同步更新。

前端：

- `single-table/index.tsx`、`multi-table/multi-table-mapping.tsx`、`database/index.tsx`：目标表输入下方展示存在性/覆盖/建表风险提示；目标表默认值改为源表名 + 明确提示（或建议 `*_copy`，最终交互按评审定稿），不要静默同名；
- `task-editor-frame.tsx` 预览弹窗增加“预检结果”区域（`errors`/`warnings`），发布确认框展示覆盖/自动建表风险并要求勾选确认；已有 `YamlPreview` 保留；
- `native-definition.ts` / `use-editor-preview.ts` 接入 preflight API。

Agent：

- 新增只读操作 `preflight_sync_task`（`operations.yaml` + allowlist + pages 列表 + `pages.yaml` data-sync editor/detail 工具），或复用 `preview_sync_task` 后追加预检结果（二选一，倾向新增操作保持 YAML 契约稳定，需评估工具数预算）；
- 编辑页/详情页 prompt 要求“生成建议前先调用预检”，`propose_form_patch` warnings 返回预检风险；
- 黄金用例补充：目标表已存在时 Agent 必须提示覆盖风险并让用户确认。

### 3.3 新建保存导航修复（P1-1）

按根因修复，不做临时补丁：

1. `use-editor-submit.ts`：
   - 去掉 `navigate` 前同步 `clearNativeDraft(draftKey)`；
   - 保存成功跳转前确保 `saving` 状态已提交/离开守卫放行（例如 `useUnsavedChanges((dirty || drawerDirty) && !saving)`，或在 post-save navigate 时传 state 标记并临时忽略外部离开拦截）；
   - 通过 `navigate("/data-sync/" + saved.id + "/edit", { replace: true, state: { createdTaskId: saved.id } })` 传递已创建标记；或使用 `useEffect` 在保存结果提交后再导航。
2. `data-sync/editor/page.tsx`：
   - 读取 `location.state?.createdTaskId`：当无 `id`/无 draft 但存在该标记时，直接渲染/跳转至已创建任务编辑页，不再落到 `/data-sync?create=1`；
   - 若 `id` 存在且 state 标记匹配，再清理 native draft（清完清 state 标记）。
3. 提取纯函数（如 `editor/route-state.ts` 的 `resolveEditorEntry`）并新增 Node 测试 `tests/data-sync-editor-navigation.test.mjs`，覆盖有 id/有 draft/已创建标记/空 draft/错误路径 canonical 跳转；补浏览器手工验证剧本（保存后停留编辑页、弹窗不重开）。

### 3.4 跨页诊断 handoff（P1-4）

目标：详情页失败分析 → 编辑页修复不再重新口述。

方案：

1. 详情页失败态/助手诊断提供“带着诊断去修复”操作；前端组装结构化 handoff（`taskId`、`instanceId`、诊断摘要/关键证据/建议），仅允许当前 `objectId` 范围内的任务与实例；
2. 跳转编辑页（复用现有 detail→editor 路由与 `handoff` state 机制），编辑页打开页面助手时：
   - 作为宿主提供的 handoff 上下文注入/展示（不当作指令，按 `<page-context>` 同级别转义）；
   - 自动填入并发送一条 handoff 消息（用户明确点击了“带着诊断去修复”，仅消费一次，刷新不重复发送），若用户不想发送可停止/编辑；
   - 编辑页页面的只读工具已有 `list_sync_instances`/`get_sync_instance_detail`/`query_task_log`，Agent 可基于 `instanceId` 重新取证；
3. 可选增强：给编辑页补充“最近一次失败实例摘要”只读能力（若现有工具足够则不加新工具）；
4. 保持 `PageToolGuard` 只校验 `objectId`，禁止通过 handoff 跨任务查询；补测试：handoff 消息生成、实例归属拦截、刷新不重发。

### 3.5 助手布局与建议卡体验（P1-5）

1. 布局：
   - 保留页面内挂载，但把面板真正做成“桌面停靠 / 窄屏可折叠抽屉”：用 `ResizeObserver` 测量实际面板宽度写入 CSS 变量，由 `AppLayout` 的内容容器消费，避免固定写死 464/664 与特定 `main` 选择器；
   - 在 `>=1280px` 停靠模式下保证 `TaskEditorFrame` 的内容/锚点/页脚（含“未保存”）都在可视区内；窄屏用可关闭浮层/底部抽屉；
   - 顶部/底部布局回归截图检查 1680×1050 与 1280×800。
2. 建议卡：
   - 新建议到达时把卡片滚入可视区（`scrollIntoView({block:"nearest"})`），卡片操作条保持 sticky；禁用原因放到标题下方/按钮附近；
   - ONLINE 任务禁用时提供“去下线”动作（可调用页面已有下线入口或跳转）；
   - 应用成功保留一条“已应用 · 待保存”回执，支持“撤销本次应用”（回滚本地表单到应用前快照）；服务端状态仍由用户保存触发；
   - 检查现有嵌套 `max-h` 滚动区，必要时高度自适应。

### 3.6 锚点 Scrollspy 与页面上下文（P1-6）

1. `anchor-stepper.tsx`：
   - 初始 `activeId` 固定第一项；只有用户真实滚动（`scrollTop > 0` 或 scroll 事件）才启用“滚动到底部→最后一项”的逻辑；首次布局/字体/resize 稳定后再计算（`requestAnimationFrame`）；
   - 观察所有 section 元素或使用 `IntersectionObserver`，避免嵌套 `fieldset/ContentSection` 变化不触发；
2. `task-editor-frame.tsx`：
   - 把 `activeAnchorId` 与锚点 stepper 受控统一，`agentTabForAnchor` 纯函数测试（`source→source`、`target→sink`、`field-mapping→transform`、默认 `basic`）；
3. 测试：提取纯函数 `resolveActiveAnchor(...)`，Node 测试覆盖“首屏未滚动/内容不足一屏→第一项（basic）”“真实滚动到底→最后一项”；浏览器验证首屏上下文请求 body 的 `tab` 为 `basic`。

### 3.7 M1 验收清单

- [ ] P1-1 / P1-2 / P1-3 / P1-4 / P1-5 / P1-6 对应自动化测试与浏览器回归均通过；
- [ ] transform 不支持时：预览、创建/更新、发布、前端表单、Agent 提案五条路径一致拒绝，错误文案可读；
- [ ] 目标表存在/覆盖/不可自动建表在草稿保存前可见；发布前必须确认覆盖风险；
- [ ] 新建任务保存后 URL 为 `/data-sync/{id}/edit`，不重开新建弹窗；
- [ ] 详情页失败诊断可一键带入编辑页并自动附带实例证据，刷新不重发，跨任务被拦截；
- [ ] 桌面停靠布局不遮挡页脚/锚点/卡片操作区；编辑页首屏上下文 tab 为 `basic`；
- [ ] 真实业务剧本“新建 → 失败 → 诊断 → 修复 → 运行成功”跑通并留档。

---

## 4. M2：通用页面助手与提案运行时

目标周期：建议 1–2 周。依赖：M1 的契约稳定（可部分并行）。

### 4.1 Agent 侧改造

1. **页面注册表**（`page_context.py`、`pages.yaml`）：
   - 为 `PageSpec` 增加可选的提案/动作声明（类型、schemaVersion、允许的工具、表单字段契约仍放 `form:` 现有位置）；
   - 启动校验新增：提案类型白名单、payload 结构（JSON Schema 或 Pydantic 校验）、与页面/工具的关联；
   - `_build_page_surface` 根据声明构建对应提案工具；现有 `form:` 页面行为保持不变。
2. **提案工具与 Envelope**（`tools/proposal_tools.py`）：
   - 抽取共享 envelope 构造/校验（id、summary、warnings、过期时间、大小/敏感路径、sink）；
   - `propose_form_patch` 保持名称、参数和 metadata `form_proposal` 完全兼容；
   - 新增类型构建器放在独立文件（如 `proposal_builders/` 或按域分函数），每个类型有独立 Pydantic 校验；
   - 新提案类型同样用 `is_read_only=True` 工具产出，不直接写平台。
3. **SSE 分发**（`api/sse.py`）：
   - 保留 `metadata["form_proposal"]` → `form_proposal` 事件不变（含既有顺序测试）；
   - 新类型统一发送 `proposal` 事件（`{type, proposal, toolCallId, replyId}`），或按类型白名单分发；前端解析为判别联合；
   - 失败的工具不推提案；提案落盘在 `persist` 中保持统一 `MAX_PROPOSALS` 裁剪。
4. **生命周期与恢复**：
   - 复用 `GET /sessions/{sid}`（含过期刷新）、`POST /sessions/{sid}/proposals/{id}`（`applied|dismissed`）；如需应用回执/结果信息，可在 `applied` 请求/响应中增加可选 `result`（向后兼容），不新增端点；
   - 加载旧会话时对未知提案类型宽容跳过/保留（只校验生命周期字段），避免版本升级导致旧会话打不开。
5. **对象守卫**（`tools/page_scope.py`）：
   - 改为页面 id → validator 注册表（datasource/detail/data-sync 分支迁移）；
   - 新增页面未注册 validator 时启动校验或首次加载即报错，避免运行期才发现 `PageScopeViolation`；
   - 补注册表完整性测试。

### 4.2 前端运行时改造

1. **类型与解析**（`service/data-agent/types.ts`、`stream.ts`）：
   - `AgentPage` 保持已知页面常量但允许扩展注册；提案类型改为判别联合；
   - `parseAgentSseFrame` 保留 `form_proposal` 解析不变，新增 `proposal` 事件解析（未知类型丢弃并告警，不崩 UI）；
   - `useDataAgentConversation` 的 `pendingFormProposals` 改为通用 `pendingProposals`，现有 `formProposal` 字段如需兼容可保留别名。
2. **卡片注册表**（`page-assistant/`）：
   - `ProposalCardRegistry`：`type -> CardComponent`；
   - `FormProposalCard` 迁移到注册表，保持现有 diff/警告/禁用/应用逻辑；
   - 新增通用 `AppliedReceipt` 与撤销能力（与 P2-4 共用）；
   - `PageAssistant` 渲染通用提案列表并支持时间线回执。
3. **应用适配器**：
   - 拆出通用 `ProposalApplyTarget` 接口（能力探测、当前值读取、应用、撤销、禁用原因、额外动作如“去下线”）；
   - data-sync 表单实现落到 `data-sync/editor/agent/form-proposal.ts`；
   - 全局 Data Agent 会话页（非页面会话）也渲染提案列表/卡片，供 M3 建模提案使用（当前提案卡片仅 page-assistant 渲染）。

### 4.3 GenUI 文档/旧稿处置

- 核验 `.tmp/wip-stash/yak-ops-agent/yak_agent/interaction/` 与 `flows/` 旧稿（未跟踪，不随仓库分发）：
  - 若决定复用，必须迁入受版本控制目录并补全测试与页面注册校验，块协议映射到统一 Proposal Envelope；
  - 若暂不复用，更新 `structured-interaction-v2-plan.md` 状态为“设计稿/未合入当前分支”，并在商业版 README 注明当前有效协议是本方案 Proposal Envelope；
- 本阶段不引入 `ui_request` / `ui_submitted` 第二套 SSE 协议。

### 4.4 M2 验收清单

- [ ] 现有 data-sync 页面表单提案行为、事件顺序、恢复、过期、解决状态全部回归通过；
- [ ] `pages.yaml` 启动校验覆盖多提案声明与非法配置；`PageToolGuard` 注册表完整；
- [ ] 任意未知提案类型在旧会话/新事件中不会导致会话打不开或 UI 崩溃；
- [ ] 通用提案列表在页面助手与全局 Data Agent 会话都可用；
- [ ] `check_agent_operations.py`、Agent 单测、UI 相关 Node 测试、typecheck/lint/format 全绿；
- [ ] 文档状态与代码一致，无两套并行协议。

---

## 5. M3：智能建模“设计 → 平台模型草稿”

目标周期：建议 2–3 周。依赖：M2 Proposal Envelope、前端提案注册表、Java 建模草稿创建接口。

### 5.1 范围与边界

**MVP 做**：

- 已保存的 `models/<designId>.json`（`save_model_design` 产物）生成 `model_draft_proposal`；
- 用户确认后在平台创建一个 `submit=false` 的模型（`t_yak_ops_dimension_table`）及其字段（`t_yak_ops_dimension_table_fields`）；
- 保留设计里的 `warnings` / `assumptions` 在提案卡片展示；
- 应用成功后校验模型存在并可跳转建模页查看。

**MVP 不做**：

- 不创建/提交/发布指标，不做标准/指标字段绑定（除设计能映射到的已有 ID 且校验通过外；默认不绑定）；后续单独切片；
- 不提交版本、不发布 Doris DDL、不创建同步任务/调度；
- 不自动覆盖同名模型；重名时阻断并给用户明确错误/改名入口。

### 5.2 Java 平台改动

1. **一次性草稿创建接口**（`yak-ops-modeling` / `yak-ops-api`）：
   - `DimensionModelingController` 增加 `POST /projects/{projectCode}/modeling/dimensions/drafts`（最终路径/命名按现有 REST 规范与 OpenAPI 定稿）；
   - 请求 DTO（如 `DimensionDraftCreateRequest`）包含 `DimensionTableDTO table` + `List<DimensionTableFieldDTO> fields` + 可选 `designId`（用于审计/关联，不要求数据库新列，若需要可加字段但需三库 SQL）；
   - Service 方法（`DimensionModelingService` 接口 + `DimensionModelingServiceImpl` 实现）加 `@Transactional(rollbackFor = Exception.class)`：
     - 复用现有基础校验、字段标准/单位/指标引用校验、`normalizeTypeFields`、字段归一化（`notNull` ↔ `canNull`、主键强制非空等）；
     - 创建表（强制 `submit=false`），批量创建字段；
     - 失败整体回滚；重名/依赖不存在等返回清晰业务异常；
   - 权限：沿用 `@ModelAssetWrite` + `ModelingProjectAccessInterceptor` 项目写权限；写操作按现有审计机制记录。
2. **Deep link 支持**：
   - 前端建模工作台支持从路由查询参数打开指定模型（如 `/kimball/models/positive?modelId=<id>`），即使用户刷新也能定位到编辑 tab；这是 M3 卡片“打开模型”链接的前提；
   - 相关组件：`app/data-modeling/models/dimension-modeling/workbench/` 与路由/标签页管理，当前标签在组件 state，需要增加初始选择读取；
3. **契约/测试**：
   - `DimensionModelingServiceImplTest` 增加：带字段草稿一次创建成功、字段校验失败整体回滚、重名拒绝、`submit=false`、权限/审计；
   - OpenAPI 更新、前端 service 封装。

### 5.3 Agent 侧改动

1. **提案工具**：
   - 新增宿主只读工具 `propose_model_draft(design_id)`（`HOST_TOOLS` 登记、`tools/model_design_tools.py` 或新 builder），仅 `planning` profile 可见（与 `save_model_design` 同等可见性）；
   - 从 workspace 读取 `models/<design_id>.json` 校验存在/结构，生成 `model_draft_proposal`：
     - `payload.designId`、`summary`、`warnings`；
     - 从 `ModelDesign.physical_tables` 映射平台 `DimensionTableDTO` 草稿字段（英文名/中文名/备注/字段/类型/主键）与 `fields[]`；
     - 映射规则放到独立纯函数模块并单测：Doris 类型 canonical 化、标识符校验、字段 `fieldType` 默认、主键标记、field ordinal；
     - 必填平台元数据（如 `dwhId`/`tableType`/`busProcessId`/`domainId` 等）按设计/inventory 证据能确定则填入，不能确定的在 summary/warnings 中明确，**若无法形成合法草稿则工具返回可读错误让模型修正设计，而不是生成必败提案**；
     - 指标先不创建，若设计含 metrics 在 warnings 说明“指标未创建，需后续步骤”。
2. **Prompt / Skill / Eval**：
   - `prompts/domains/modeling.md`、`skills/modeling/intelligent-modeling/SKILL.md` 增加“设计保存后生成模型草稿提案，等待用户确认”的一步；
   - `manifest.yaml` 的 `required_tools` 增加 `propose_model_draft`；
   - 黄金用例 `evals/golden.yaml` 更新：仍要求 `save_model_design` 成功；新增/调整用例断言不会调用平台写操作、生成提案后不自动写入；
   - `test_model_design_tool.py` / 新 `test_model_draft_proposal.py` 覆盖非法 designId、缺失模板字段、提案结构、大小/过期/status。
3. **审计/安全**：
   - 提案工具 read-only；仍不把 modeling 写操作加入 `operations.yaml`/allowlist；
   - 实际创建由前端用户在页面上点击按钮调用 Java API，走用户身份与权限；Agent 会话本身无写平台能力。

### 5.4 前端改动

1. 通用提案卡片 registry 增加 `ModelDraftProposalCard`：
   - 展示设计摘要（源设计路径/ID、模型名/类型、字段数量、关键 warnings/assumptions）；
   - “创建模型草稿”按钮：调用新 Java API，提交期间禁用，成功后显示“已创建 × 模型 × 字段”回执与“打开模型”链接（使用 M3 deep link）；
   - 失败展示后端校验错误并保持 pending，允许用户修改设计后重新生成提案；
   - 不提供自动提交/发布按钮。
2. 在全局 Data Agent 会话页渲染提案卡（依赖 M2 的通用列表）；
3. 校验权限：用户无项目写权限时禁用按钮并展示原因；建议按钮禁用原因与 data-sync 卡片风格统一；
4. Node 测试：提案解析/卡片渲染/应用回执/禁用原因/重试；typecheck/lint/format。

### 5.5 M3 验收清单

- [ ] 黄金需求（订单销售等）在 planning profile 中生成并保存设计，随后可产出 `model_draft_proposal`；
- [ ] 点击“创建模型草稿”后平台存在对应模型及全部字段，`submit=false`，未生成版本、未发布、未建同步任务；
- [ ] 重复名称/非法字段/引用错误返回清晰错误且事务回滚（无半成品模型）；
- [ ] 创建成功可一键打开建模页对应模型；权限不足用户不可见/不可应用；
- [ ] 无新增 modeling 写工具进入 allowlist；`check_agent_operations.py`、Agent 全量单测/ruff/契约、UI 测试与构建通过；
- [ ] 文档更新智能建模 v1 状态与该阶段边界。

---

## 6. 改动面汇总

### 6.1 Java / 后端

| 模块/文件 | M1 | M3 |
| --- | --- | --- |
| `yak-ops-task-plugin/yak-ops-task-data-sync/.../PipelineValidator.java`、`SyncCompiler.java`、`PlanRenderer.java` | 增加 transform 能力判定与统一校验 | — |
| `yak-ops-api/.../service/impl/DataSyncDefinitionServiceImpl.java`、`DataSyncController.java` | 能力暴露、preview/publish 门禁、preflight 调用 | — |
| `yak-ops-api/.../service/DataSyncPreflightService.java` + `impl`、DTO/VO | 新增预检服务/接口 | — |
| `yak-ops-openapi/.../yak-ops-3.1.json` | 同步预览/预检/发布契约 | 建模草稿接口 |
| `yak-ops-modeling/.../DimensionModelingServiceImpl.java`、`DimensionModelingController.java`、DTO | — | 带字段草稿创建事务接口 + 权限/审计/测试 |
| 三库初始化 SQL | 若发布确认字段不落库则无需改；若新增持久化字段需同步 MySQL/PostgreSQL/H2 | 无表结构变更（优先复用现有表/字段） |

### 6.2 Agent（`yak-ops-agent/yak_agent`）

| 文件 | M1 | M2 | M3 |
| --- | --- | --- | --- |
| `pages.yaml`、`page_context.py` | 编辑页表单字段门控、新增 preflight 只读工具 | 多提案声明与校验 | — |
| `tools/page_scope.py` | handoff/对象守卫测试 | 注册表化重构 | — |
| `tools/proposal_tools.py` | transform 提案校验跟随能力 | 抽共享 envelope、类型构建器 | — |
| `api/sse.py` | — | 通用 proposal 事件分发 | 模型草稿提案事件 |
| `tools/model_design_tools.py`、`model_design.py` | — | — | `propose_model_draft` + 映射纯函数 + 单测 |
| `skills/modeling/intelligent-modeling/`、`prompts/domains/modeling.md` | — | — | 提案步骤、manifest、黄金用例 |
| `operations.yaml`、`agent-allowlist.yaml` | `preflight_sync_task`（如采用新增操作方案） | — | 不新增建模写操作 |
| `tests/`、`smoke/` | 对应单测与静态 eval | 通用提案/守卫测试 | 模型草稿提案测试与黄金用例 |

### 6.3 前端（`yak-ops-ui`）

| 文件 | M1 | M2 | M3 |
| --- | --- | --- | --- |
| `service/data-sync/types.ts`、`native-definition.ts`、`native-draft.ts` | 能力字段、preflight 类型/API | — | — |
| `app/data-sync/editor/core/use-editor-submit.ts`、`page.tsx`、`route-state.ts` | 导航修复 + 测试 | — | — |
| `app/data-sync/editor/mapping/field-mapping-section.tsx`、`scopes/single-table/index.tsx`、`scopes/multi-table/multi-table-mapping.tsx` | 能力门控与目标表提示 | — | — |
| `app/data-sync/editor/layout/task-editor-frame.tsx`、`editor-footer.tsx`、`anchor-stepper.tsx` | 预检提示、handoff、布局、scrollspy | — | — |
| `app/data-agent/page-assistant/*`、`service/data-agent/*`、`hooks/useDataAgentConversation.ts` | 卡片体验/撤销/布局 | 通用提案类型与 registry | 建模草稿卡片 |
| `app/data-sync/detail/index.tsx` | 诊断 handoff 入口 | — | — |
| `app/data-modeling/models/dimension-modeling/workbench/*` | — | — | deep link 打开模型 |
| `app/data-modeling` service | — | — | 草稿创建 API 封装 |
| `tests/*.mjs` | 导航/能力/锚点/提案回归 | 通用提案解析 | 建模提案卡片/应用 |
| `yak-ops-ui` 全局布局 | 助手停靠布局 CSS/变量 | — | — |

---

## 7. 测试与验收

### 7.1 自动化命令

Agent（`yak-ops-agent`）：

```bash
uv run python -m unittest discover -s tests -q
uv run ruff check yak_agent tests smoke
uv run ruff format --check yak_agent tests smoke
uv run python ../yak-ops-openapi/scripts/check_agent_operations.py
uv run python smoke/golden_eval.py --static
```

前端（`yak-ops-ui`）：

```bash
npm run test:data-sync-form-proposal
npm run test:data-agent-proposal-stream
npm run test:data-agent-page-context
# M1/M2/M3 新增测试脚本按同目录约定注册到 package.json
npm run typecheck
npm run lint
npm run format:check
npm run build
```

后端（仓库根目录）：

```bash
./mvnw -pl yak-ops-task-plugin/yak-ops-task-data-sync -am \
  -Dtest=SyncPlannerTest,DataSyncPipelineBuilderTest,DataSyncParametersTest \
  -DfailIfNoTests=false test
./mvnw -pl yak-ops-api -am \
  -Dtest=DataSyncDefinitionServiceImplTest,DataSyncControllerAuditTest \
  -DfailIfNoTests=false test
# M3
./mvnw -pl yak-ops-modeling -am \
  -Dtest=DimensionModelingServiceImplTest -DfailIfNoTests=false test
python yak-ops-openapi/scripts/check_sync_architecture.py
python yak-ops-openapi/scripts/generate_sync_types.py --check
```

（实际模块/类名以实施时为准；涉及 OpenAPI 变更需先重新生成/更新契约，再跑对应检查。）

### 7.2 业务剧本回归

| 剧本 | 步骤 | 验收 |
| --- | --- | --- |
| 新建保存导航 | 新建单表草稿 → 保存 | URL 为 `/data-sync/{id}/edit`，不出现 `/data-sync?create=1` 弹窗，编辑器仍打开 |
| transform 能力一致性 | 在编辑页/表单建议中尝试 `primary-keys`、`projection`、`filter` | UI 禁用/提示；Agent 不生成该路径建议；直接调 preview/publish 返回可读错误；旧快照发布也被拦截 |
| 目标表预检 | 目标表选已存在表 / 不存在表 / 不可自动建表 | 预览与发布确认显示风险；已存在表需显式确认；不存在的不可建表场景被阻断 |
| 跨页诊断修复 | 详情页失败 → 请求 Agent 诊断 → “带着诊断去修复” → 应用建议 → 保存发布运行 | 进入编辑页助手已带诊断与实例证据；修复后运行成功；刷新不重复发送 handoff |
| 智能建模草稿 | planning 会话提问业务需求 → 生成设计并 `save_model_design` → 生成草稿提案 → 点击创建 | 平台出现 `submit=false` 的模型+字段；未生成版本/发布/同步任务；可跳转建模页 |

### 7.3 指标与门禁

- Agent：黄金用例轨迹通过率、`save_model_design`/`propose_model_draft` 必成功（新增用例）、无越权写工具调用；
- 提案链路：提案 pending → applied/dismissed/expired 状态测试全部覆盖；SSE 顺序 `proposal` 先于 `tool_result`；
- 平台契约：`check_agent_operations.py`、`check_sync_architecture.py`、`generate_sync_types.py --check` 全绿；
- UI：三套现有 Node 测试 + 新增导航/锚点/预检/提案测试 + typecheck/lint/format/build 全绿；
- 安全：所有写操作仍需人工确认/手动保存，页面会话不出现新增写工具。

---

## 8. 交付顺序、拆分与风险

### 8.1 PR 切片（从 `commercial/2.1.0` 基线）

1. **PR-M1-a（平台能力与预检）**：transform 能力开关/校验 + 预检服务/API + 能力暴露 + OpenAPI 更新 + 后端单测；
2. **PR-M1-b（前端与 Agent 加固）**：能力门控/目标表提示/预览确认、导航修复、handoff、布局/scrollspy、Agent pages/prompt/提案校验 + 测试；
3. **PR-M2（通用提案运行时）**：Agent registry/SSE/守卫重构 + 前端通用提案列表/卡片 registry + 文档状态修正；
4. **PR-M3-a（建模草稿平台接口）**：维度草稿事务创建接口、权限/审计、deep link、后端测试 + OpenAPI；
5. **PR-M3-b（智能建模提案与前端卡片）**：`propose_model_draft` 工具/映射/黄金用例 + 提案卡应用/回执 + 前端测试与文档。

每个 PR 独立可回滚；M1-a 是 M1-b 的依赖，M2 完成后再落地 M3。

### 8.2 依赖与估算

- 后端（Java）与前端、Agent 可并行，但 M1-2/M1-3 契约必须先定；M3 依赖 M2 提案卡片与 Java 草稿接口；
- 粗估：M1 约 1–2 周、M2 约 1–2 周、M3 约 2–3 周（按 1 后端 + 1 前端 + 1 Agent 配合，不含评审等待）。

### 8.3 主要风险与缓解

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 业务确实需要 transform，而运行时补齐需较大依赖变更 | M1 只能禁用相关能力 | 单独立项评估 Calcite/flink-table 运行时依赖；能力开关就绪后打开，校验与前端无须重写 |
| 预检实时查询元数据延迟/数据源不可达 | 阻塞预览或误判通过 | 超时/异常映射为 `UNKNOWN`；不当作通过；异步/缓存后续优化；预检只读可失败降级提示 |
| 跨页 handoff 注入不当作受控上下文 | Prompt 注入/越权 | handoff 作为宿主数据转义；只携带实例摘要；对象守卫不变；测试跨任务拦截 |
| Proposal 类型扩展破坏旧会话 | 历史会话加载失败/前端崩溃 | 保持 `form_proposal` 原结构；新类型判别联合；未知类型容错；持久化结构兼容测试 |
| 旧 GenUI 方案与当前提案协议并存 | 重复建设、前端两套机制 | M2 明确文档状态与单一协议；旧稿仅作设计输入，迁移受版本控制后启用 |
| 建模草稿创建半成品/权限绕过 | 脏数据或越权写入 | 新接口放 Service 层事务；复用现有 `@ModelAssetWrite`/项目校验；`submit=false` 不发布；重名/失败回滚；测试 |
| 工具数量继续膨胀 | schema token、选错工具 | 新增仅必要宿主工具；页面/planning 可见性隔离；`check_tool_inventory` 阈值监控；不新增建模写工具 |

---

## 9. 待确认事项（实施启动前）

1. **transform 能力**：确认 M1 采用“先能力拦截”，还是安排平台先补 Calcite/flink-table 运行时依赖后直接支持；推荐先拦截，避免继续出现预览通过运行失败。
2. **GenUI v2 旧稿归属**：确认 `.tmp/wip-stash` / 对应分支的旧实现是否要迁移复用；推荐只保留统一 Proposal Envelope，不再并行 `ui_request`。
3. **建模草稿 MVP 范围**：确认模型 + 字段草稿即可（指标、标准/指标绑定放后续），以及哪些模型类型（DIMENSION/DETAIL/SUMMARY/SOURCE）进入首版支持；推荐先支持设计中最常见的维度/明细/汇总表，无法映射的字段放进 warnings。
4. **诊断 handoff 交互**：确认“点击后自动发送一条带诊断的首条消息”还是“预填到输入框”；推荐自动发送一次并记录 handoff 已被消费。
5. **目标表默认命名**：保留源表同名但强提示，还是改为 `*_copy` 默认；推荐保留用户可控，同时在输入框/预览中强制显示覆盖风险。

以上确认不阻塞 M1 的 P1-1/P1-2/P1-5/P1-6 等无争议修复，可在对应 PR 开始前定稿。
