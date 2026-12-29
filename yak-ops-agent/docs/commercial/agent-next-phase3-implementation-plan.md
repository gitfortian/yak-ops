# 商业版 Agent 第三阶段实施方案：数据质量域接入与建模落地闭环

Status: 商业版实施计划（M7/M9/M8/M10 已实施，自动化与接口级验证完成）
Last updated: 2026-12-29
Baseline: `commercial/2.1.0`（M1–M6 与能力配置框架已完成）
Scope: `yak-ops-agent`、`yak-ops-ui`、`yak-ops-openapi`；M7/M8 复用既有 `DataQualityController`，M10 复用既有 `WorkflowLineageController`，不新增平台写接口

相关文档：

- [第一阶段实施方案（M1–M3，已完成）](agent-next-phase-implementation-plan.md)
- [第二阶段实施方案（M4–M6，已完成）](agent-next-phase2-implementation-plan.md)
- [Agent 能力接入框架（配置驱动）](../agent/capability-framework.md)
- [Agent 业务融合方案](agent-business-integration-plan.md)
- [需求规划与交付闭环（S0）](requirement-planning-plan.md)
- [智能建模调研与 v0/v1/v2 落地](intelligent-modeling-research.md)

---

## 0. 摘要

第二阶段与能力配置框架完成后，Agent 已具备：

- 声明式工具注册表 + 评审白名单 + 领域 profile + 能力目录 `GET /agent/catalog`；
- 前端目录驱动的工具标签/活动分组、新建会话能力域选择、通用 HITL 确认卡、Proposal Envelope 与卡片注册表；
- data-sync 全生命周期、schedule 只读 + 处置、planning 跨域规划、建模盘点/模型草稿/原子指标草稿；
- 页面助手与跨域计划交接、只读验收、黄金用例与自动化门禁。

第三阶段不再补“框架能力”，而是用新框架把业务纵深做出来，并验证“新域接入主要靠配置”的目标：

1. **M7：数据质量域只读接入** —— 复用既有 `DataQualityController`（21 个路径 / 29 个操作），先接质量概览、覆盖缺口、规则/监控/执行/问题明细；补齐 OpenAPI 契约与领域包，作为能力配置框架的第二个真实领域样例。
2. **M8：数据质量处置闭环** —— 在只读诊断之上增加人工确认后的受控动作：运行质量监控、记录质量问题处理；执行后只读复查，不自动改规则/监控/标签。
3. **M9：建模落地检查与工作台页面助手（只读）** —— 把“模型草稿 → 提交版本 → 发布 DDL”之间的可见性补齐：建模工作台页面助手 + 只读字段/DDL 预览/发布历史检查，帮助用户发布前核对；提交与发布仍在原生页面由用户点击，不新增自动发布。
4. **M10：调度依赖与删除影响评估（轻量闭环）** —— 复用既有 `WorkflowLineageController`，在删除/下线工作流或任务前查询上下游依赖与删除约束，补 S3 影响评估；只承诺工作流依赖血缘，不冒充字段级数据血缘。

**本阶段不包含**：数据血缘 / 模型↔加工任务关系 API（独立平台项，仍明确标注不可用，不伪造）、data-sync transform 运行时能力、数据服务域、文件/图片输入、多副本/共享状态。

---

## 1. 现状与差距

### 1.1 已具备基线

| 能力 | 现状 | 关键位置 |
| --- | --- | --- |
| 能力配置框架 | `operations.yaml` + `agent-allowlist.yaml` + `domain.yaml` → catalog + profile 选择；前端动态标签/分组 | `yak_agent/catalog.py`、`yak_agent/tools/visibility.py`、`yak-ops-ui/apps/web/service/data-agent/catalog.ts` |
| 现有领域 | data-sync（读写全生命周期）、schedule（只读 + 停止/重试/重跑）、planning（跨域只读规划 + 计划卡）、modeling（盘点/设计/模型与指标草稿） | `skills/**`、`operations.yaml`、`agent-allowlist.yaml` |
| 提案与页面助手 | Proposal Envelope、卡片注册表、`pages.yaml` 只读页面工具面、跨页 handoff 白名单 | `yak_agent/tools/proposal_envelope.py`、`yak_agent/page_context.py`、`yak-ops-ui/apps/web/app/data-agent/**` |
| 评估与门禁 | 647 个 Python 单测、41 条静态黄金用例、契约检查、UI typecheck/build/10 个 Node 测试 | `tests/**`、`smoke/golden_eval.py`、`yak-ops-ui/package.json` |

### 1.2 数据质量域现状

代码中已经存在完整的 `DataQualityController`（`yak-ops-api/src/main/java/io/yak/ops/api/controller/DataQualityController.java`），运行时 OpenAPI 已暴露 21 个路径 / 29 个操作：

- 概览：`GET /projects/{projectCode}/data-quality/overview`
- 已发布模型表：`GET .../tables`、`GET .../tables/{dimensionTableId}`
- 规则：`GET/POST .../rules`、`GET/PUT/DELETE .../rules/{id}`、`POST .../rules/batch-status|batch-tags|batch-generate`
- 监控：`GET/POST .../monitors`、`GET/PUT/DELETE .../monitors/{id}`、`POST .../monitors/{id}/run`
- 执行：`GET .../executions`、`GET .../executions/{executionNo}`、`GET .../rule-executions`、`GET .../rules/{id}/executions`
- 问题处理：`POST .../rule-executions/{id}/handling`、`GET .../rule-executions/{id}/handling`
- 标签/数据源/模板：`GET .../tags`、`POST/DELETE .../tags`、`GET .../datasources`、`GET .../rule-templates`

前端已有完整数据质量工作台（概览、表覆盖、规则、模板、监控、执行/问题页），但 Agent 侧存在三个缺口：

1. **契约基线缺口**：当前 `yak-ops-openapi/src/main/resources/openapi/yak-ops-3.1.json` 没有 `data-quality` 路径（运行时 `/v3/api-docs` 已暴露 21 个 quality 路径 / 29 个操作）。不重新生成契约就无法通过 `check_agent_operations.py`，也不能手改契约。
2. **Agent 领域缺口**：`operations.yaml` / `agent-allowlist.yaml` 没有数据质量工具；`skills/` 没有 `data-quality/` 领域包；catalog/前端选择器里也没有该 profile。
3. **治理闭环缺口**：质量失败/未处理问题只能通过 UI 查看；Agent 无法先只读盘点、再生成根因说明、再经 HITL 运行监控或记录处理。

### 1.3 建模落地现状

已有 `DimensionModelingController` 的完整生命周期 API（运行时契约）：

- 读取/字段：`GET .../dimensions/{id}`、`GET .../dimensions/{id}/fields`、`POST .../dimensions/drafts`
- 检查：`POST .../dimensions/{id}/ddl/preview`、`GET .../dimensions/{id}/publish-history`
- 人工提交/发布：`PUT .../dimensions/{id}/submit`、`POST .../dimensions/{id}/publish`

M3/M6 已能把设计回放为 `submit=false` 的模型/指标草稿，但用户从草稿到提交/发布仍缺少“发布前检查”辅助：

- Agent 无法读取单个模型详情、DDL 预览、发布历史，不能在模型工作台内解释缺字段/主键/DDL 风险；
- 模型工作台目前没有页面助手，也没有 `pages.yaml` 页面声明和对象范围守卫；
- `proposal` 的模型草稿卡只提供“打开模型”深链，不能在工作台里继续问“这个模型现在能不能提交/发布”。

### 1.4 关键约束

- 数据质量/建模 API 权限、审计、事务已由平台层实现，Agent 只做调用与展示，不复制业务校验；
- 写操作必须 `risk: write|destructive` 走 HITL，不能自动执行；页面助手只读，不能提交/发布/改规则；
- 数据质量状态、时间字段以接口原样返回为准，展示时说明时区/窗口口径，不自行编造；
- 不新增平台写接口、表结构、审批流；如复用现有接口缺字段，先记录缺口，不伪造；
- 现有测试对 profile 集合有硬编码断言（如 `test_domain_profiles.py` 期望 `{"data-sync", "schedule"}`、`test_catalog.py` 期望 4 个 profile），新增 `data-quality` 后必须同步更新；
- 修改 OpenAPI 只能通过“运行时导出 → `to-openapi-31.cjs` 治理 → 摘要覆盖表”的既定流程，禁止手改契约文件。

---

## 2. 总体设计

### 2.1 三条主线

```text
M7 数据质量只读接入
  OpenAPI 重生成 → operations/allowlist → data-quality domain profile + prompt + skills
  → catalog/前端选择器自动生效 → 黄金用例 + 浏览器 E2E

M8 数据质量处置
  只读诊断 → 影响/风险说明 → run_monitor / handle_issue（HITL）→ 只读复查
  → 技能约束 + 写工具权限测试 + E2E

M9 建模落地检查 + 页面助手
  模型工作台页面上下文 → PageToolGuard 对象绑定 → 只读字段/DDL/发布历史检查
  → 页面助手解释发布前检查清单；提交/发布仍由用户点击原生按钮
```

### 2.2 能力接入方式（验证框架）

M7 必须按 [capability-framework.md](../agent/capability-framework.md) 的配置路径接入，不写新的 Python 核心分支：

1. 重新生成 OpenAPI 基线，使 DataQuality 操作有稳定 `operationId`、中文 summary/description；
2. 在 `agent-allowlist.yaml` 增加评审条目（`operationId`、`tool`、`domain: data-quality`、`surface`、`risk`）；
3. 在 `operations.yaml` 增加工具记录（路径、参数、描述、分页/时间口径）；
4. 增加 `skills/data-quality/domain.yaml`、`prompts/domains/data-quality.md`、场景技能与黄金用例；
5. 前端不新增固定标签/分类代码，依赖 `GET /agent/catalog` 返回的 `label/category` 与 profile 列表。

### 2.3 工具预算

- `data-quality` profile 首个切片只读工具 ≤8，加 M8 处置工具 ≤11；平台原语共享，不新增重复工具；
- 数据质量只读工具中，只有概览与表覆盖率投影 `surface: inventory`（planning/general 可见）；其余 `surface: domain`（仅 data-quality profile 可见）；
- 写工具仅 `risk: write`，不影响 `general/planning` 的只读约束；
- 工具描述必须写明“数据质量域”、过滤 id 来源、分页上限与时间口径。

---

## 3. M7：数据质量域只读接入

### 3.1 M7-0：OpenAPI 契约重新生成与摘要治理

**步骤**：

1. 启动当前后端（已包含 `DataQualityController`），导出：
   ```bash
   curl -s http://127.0.0.1:12345/yak-ops/v3/api-docs -o api-docs.json
   ```
2. 在 `yak-ops-openapi` 目录执行升级治理：
   ```bash
   node scripts/to-openapi-31.cjs api-docs.json src/main/resources/openapi/yak-ops-3.1.json
   ```
3. 在 `summary-overrides.cjs` 增补数据质量 21 个操作的中文 summary/description（概览、表覆盖、规则、监控、执行、问题处理、标签、模板等），避免派生文本；
4. 检查 diff 仅包含预期的契约基线变化（新增 data-quality 路径、必要的 operationId/摘要），运行：
   ```bash
   python scripts/check_agent_operations.py
   ```
   此时尚未加白名单，允许脚本只报现有工具的既有结果；M7-a 完成后必须全绿；
5. 记录运行时 21 个 quality 操作的实际 `operationId`（当前为 `overview_2`、`listRules_1`、`runMonitor` 等；以重新导出结果为准），作为白名单 `operationId` 的唯一来源。

**验收**：契约文件包含 21 个 data-quality 操作；`to-openapi-31.cjs` 输出 `validation=ok`；没有手工编辑契约 JSON；`git diff` 可解释。

### 3.2 M7-a：数据质量工具与领域包

建议首切片工具（最终 operationId 在 M7-0 后确定）：

| 工具名 | 方法与路径 | surface | risk | 主要参数 |
| --- | --- | --- | --- | --- |
| `get_data_quality_overview` | GET `/projects/{project_code}/data-quality/overview` | inventory | readonly | `datasource_id`、`start_date`、`end_date`、`dimension_table_id` |
| `list_data_quality_tables` | GET `/projects/{project_code}/data-quality/tables` | inventory | readonly | `keyword`、`datasource_id`、`owner`、`unconfigured_only`、`unenabled_rule_only`、`monitor_missing_only`、分页 |
| `list_data_quality_rules` | GET `/projects/{project_code}/data-quality/rules` | domain | readonly | `keyword`、`table_keyword`、`template_code`、`rule_scope`、`severity`、`quality_dimension`、`enabled`、`datasource_id`、`dimension_table_id`、`monitor_id`、`linked`、`tag_id`、分页 |
| `get_data_quality_rule` | GET `/projects/{project_code}/data-quality/rules/{id}` | domain | readonly | `id` |
| `list_data_quality_monitors` | GET `/projects/{project_code}/data-quality/monitors` | domain | readonly | `keyword`、`table_keyword`、`datasource_id`、`owner`、`dimension_table_id`、`tag_id`、分页 |
| `list_data_quality_executions` | GET `/projects/{project_code}/data-quality/executions` | domain | readonly | `monitor_id`、`dimension_table_id`、`datasource_id`、`keyword`、`execution_status`、`check_result`、`trigger_type`、`has_unhandled_issue`、`tag_id`、`start_time`、`end_time`、分页 |
| `get_data_quality_execution` | GET `/projects/{project_code}/data-quality/executions/{execution_no}` | domain | readonly | `execution_no` |
| `list_data_quality_rule_executions` | GET `/projects/{project_code}/data-quality/rule-executions` | domain | readonly | `rule_id`、`monitor_id`、`dimension_table_id`、`datasource_id`、`rule_keyword`、`table_keyword`、`template_code`、`quality_dimension`、`check_result`、`issue_disposition`、`handle_status`、`problem_only`、`severity`、`rule_scope`、`tag_id`、`start_time`、`end_time`、分页 |

说明：

- `list_data_quality_rules` / `rule-executions` 参数较多，首版只暴露最常用过滤（关键字、表/监控 id、状态、严重级别、分页、时间窗口）；其余由服务端默认值处理，避免 schema 膨胀；
- 分页参数统一暴露 `page_no`/`page_size`，单页上限按现有接口 `checkPageParams` 约束（建议默认 5、最多 10，与 data-sync 工具一致）；
- 时间参数按接口 `LocalDate`/`LocalDateTime` 原样说明口径；不传时不臆造“今天/昨天”，需要时先用 `get_current_time` 并说明时区；
- 所有工具 `description` 写明“只读，不创建/修改规则、监控、标签”。

**领域声明**：

```yaml
name: data-quality
display_name: 数据质量
description: 质量概览、表覆盖缺口、规则/监控与执行/问题诊断
prompt: data-quality
scenarios:
  - overview
  - troubleshooting
tool_domains:
  - data-quality
inventory_tools:
  - get_data_quality_overview
  - list_data_quality_tables
evals: evals/golden.yaml
```

**Prompt 片段** `prompts/domains/data-quality.md`：

- 质量口径：先看概览/表覆盖，再看规则/监控，再看执行与问题；
- 必须引用真实对象 id、executionNo、ruleExecution id、状态与时间；
- 数据缺失/无权限/无监控时明确写“未配置/无数据/权限不足”，不推断通过；
- 本阶段只读：不承诺创建规则、处理问题、运行监控（M8 后更新边界）；
- 不把时间窗口或失败原因编造成事实。

**场景技能**：

- `skills/data-quality/overview/SKILL.md`：质量健康度、覆盖率（未配置规则/未启用/缺监控表）、最近执行与问题统计口径；
- `skills/data-quality/troubleshooting/SKILL.md`：从问题规则执行 → 规则/监控/表上下文 → 归类（空值/唯一性/值域/及时性等）→ 输出证据与建议；`manifest.yaml` 声明 `required_tools`；必要时可激活 analysis 脚本做聚合（若需要，先只读）。
- 黄金用例 Q1–Q5：
  - Q1 概览：`get_data_quality_overview` + `list_data_quality_tables`；
  - Q2 覆盖缺口：`list_data_quality_tables`（`unconfigured_only`/`monitor_missing_only`）；
  - Q3 最近问题：`get_data_quality_overview` + `list_data_quality_rule_executions`（`problem_only`）；
  - Q4 执行详情诊断：`list_data_quality_executions` → `get_data_quality_execution` → `list_data_quality_rule_executions`；
  - Q5 规划态盘点（planning profile）：`get_data_quality_overview` + `list_data_quality_tables` 可见，写工具不可见。

**自动化测试**：

- 新增 `tests/test_data_quality.py`：registry 校验、data-quality profile 可见工具集合、其他 profile 不可见写/域工具、planning/general 仅见 inventory 两个工具、页面工具面不泄漏；
- 更新 `tests/test_domain_profiles.py`：声明 profile 集合变为 `{"data-sync", "schedule", "data-quality"}`；
- 更新 `tests/test_catalog.py`：catalog profile 集合包含 data-quality，默认 profile/描述/工具标签正确；
- 更新 `smoke/golden_eval.py` 静态校验与 `skills/data-quality/evals/golden.yaml`，黄金总数 31 → 36；
- 验证 `check_agent_operations.py`、`ruff`、全量 unittest。

**浏览器 E2E**：

- data-quality profile 会话询问“最近数据质量怎么样，有哪些表没配规则或监控？”；
- Agent 调用概览/表覆盖/规则/执行工具，返回摘要、缺口表和证据 id；
- 前端能力域选择器出现“数据质量”，活动时间线按 catalog 标签展示中文工具名；
- 无任何写工具或 HITL 确认触发。

---

## 4. M8：数据质量处置闭环（HITL）

### 4.1 工具范围

| 工具名 | 方法与路径 | surface | risk | 说明 |
| --- | --- | --- | --- | --- |
| `get_data_quality_monitor` | GET `/projects/{project_code}/data-quality/monitors/{id}` | domain | readonly | 写前读取当前监控配置 |
| `list_data_quality_issue_handling` | GET `/projects/{project_code}/data-quality/rule-executions/{id}/handling` | domain | readonly | 复查问题处理记录 |
| `run_data_quality_monitor` | POST `/projects/{project_code}/data-quality/monitors/{id}/run` | domain | write | 手动触发一次监控；可选 `business_date`（`yyyy-MM-dd`） |
| `handle_data_quality_issue` | POST `/projects/{project_code}/data-quality/rule-executions/{id}/handling` | domain | write | 记录问题处理；参数需先审计 DTO `DataQualityIssueHandlingRequest`（`handlingType`/`feedbackType`/`content`）及服务层枚举/校验后再定 schema |

**明确不做（本阶段保持只读/人工）**：

- 创建/修改/删除规则、监控、标签；
- 批量启停规则（`batch-status`）、批量打标签、批量生成规则；
- 删除监控/规则/标签；
- 数据质量页面助手（工作台会话 + 通用 HITL 卡已覆盖；页面助手作为后续候选）。

### 4.2 安全与技能约束

- 写操作仍由 `risk: write` 自动走 HITL 确认卡，页面/planning/general 不暴露写工具；
- `skills/data-quality/action/SKILL.md`（manifest 声明 `required_tools`）规定：
  1. 写前必须 `get_data_quality_monitor` 或 `list_data_quality_rule_executions` 读取当前状态；
  2. 说明将执行的动作、影响范围（哪张表/哪些规则/是否会产生执行记录）、不可逆/重复执行风险；
  3. 用户未确认不得重试同一动作；拒绝后给出替代建议；
  4. 执行后必须用只读工具复查（监控执行详情/问题处理记录），返回执行号/状态/处理记录；
- `handle_data_quality_issue` 的 `handlingType`/`feedbackType` 枚举值在实施前从后端 DTO/Service 校验逻辑中取值，不猜枚举；
- 运行监控是异步执行时，技能要求等待/复查状态并如实说明“已触发但尚未完成”，不谎报成功；
- 黄金用例 Q6（运行监控前说明影响并 HITL）、Q7（记录问题处理并复查）。

### 4.3 验收

- data-quality profile 暴露写工具且 `is_read_only=False`；`planning`/`general`/`data-sync`/`schedule` 不暴露；
- 浏览器 E2E：选择真实监控/问题记录，Agent 先说明影响，确认卡展示工具中文名与参数，确认后执行并用只读工具复查；拒绝路径不产生任何写入；
- 失败/冲突/权限不足有明确错误文案，不重试同动作；
- 测试覆盖 HITL 拒绝、跨项目/不存在 id、重复点击/状态变化（前端确认卡禁用与后端错误透传）。

---

## 5. M9：建模落地检查与工作台页面助手（只读）

### 5.1 背景与目标

M3/M6 已把“设计 → 模型草稿 / 原子指标草稿”打通，但用户拿到草稿后，在模型工作台里仍需人工判断：

- 字段是否完整、主键/分区/类型是否符合 Doris 要求；
- DDL 预览是否能通过；
- 是否已提交版本、是否有发布历史；
- 哪些问题必须先修再提交/发布。

M9 在模型工作台内提供只读页面助手，把这些检查前置；**提交与发布仍由用户在原生页面点击**，不新增自动发布能力。

### 5.2 后端只读工具与页面声明

新增只读操作（复用现有接口，不改 Java 业务逻辑）：

| 工具名 | 方法与路径 | surface | risk | 说明 |
| --- | --- | --- | --- | --- |
| `get_dimension` | GET `/projects/{project_code}/modeling/dimensions/{dimension_id}` | inventory | readonly | 读取单个模型详情；planning/general 可用于验收 |
| `get_dimension_publish_history` | GET `/projects/{project_code}/modeling/dimensions/{dimension_id}/publish-history` | domain | readonly | 发布历史检查 |
| `get_dimension_versions` | GET `/projects/{project_code}/modeling/dimensions/version-history/{dimension_id}` | domain | readonly | 版本历史检查 |

已有 `get_dimension_fields`、`list_dimensions`、`list_dw_layers`、`list_business_processes` 继续复用。

页面声明 `pages.yaml`：

```yaml
- id: modeling.dimension.workbench
  title: 维度模型工作台
  object_types: [dimension-model]
  object_id_required: true
  tabs: [fields, publish]
  prompt: modeling-dimension-workbench
  tools:
    - get_dimension
    - get_dimension_fields
    - get_dimension_versions
    - get_dimension_publish_history
    - list_dw_layers
    - list_business_processes
```

- `PageToolGuard` 增加 `modeling.dimension.workbench` 分支：对象类工具绑定 `dimension_id == objectId`，拒绝跨模型查询；`list_dw_layers`/`list_business_processes` 作为只读参考允许；
- 页面 prompt `prompts/pages/modeling-dimension-workbench.md`：发布前检查清单（字段/主键/DDL 预览/发布历史/阻塞项）、只能解释和建议、不能提交/发布/改字段。

### 5.3 前端页面助手接入

- 在 `yak-ops-ui/apps/web/app/data-modeling/models/dimension-modeling/workbench/index.tsx` 的当前编辑 tab 上挂 `PageAssistant`：
  - 上下文：`page: "modeling.dimension.workbench"`、`objectType: "dimension-model"`、`objectId: record.id`、`objectName`、当前 tab（字段/发布）；
  - 无编辑 tab 时不显示或禁用（只读列表不绑定对象）；
  - 建议问题：检查当前模型能否提交/发布、DDL 预览有什么风险、字段是否完整、发布历史；
  - 页面助手不提供表单修改提案（M9 不新增模型写提案；后续可复用提案框架扩展）。
- 类型与代理契约：扩展 `AgentPage` / `AgentPageObjectType` 联合类型，补 page-context label/default prompts；
- 测试：页面上下文 key/signature、Node 测试、typecheck/build；Agent 侧 `tests/test_page_context.py`、`tests/test_page_scope.py`、`tests/test_page_api.py` 增加该页面与跨模型拒绝用例；
- 黄金用例 M6（planning 规划验收模型草稿/已提交模型）：`get_dimension` + `get_dimension_fields`。
- **偏差说明**：`preview_dimension_ddl` 暂未纳入页面助手首版——该 POST 接口带 `@ModelAssetWrite`、需要项目写权限且依赖 Doris 连接，不适合作为页面只读助手工具；DDL 预览继续由用户在模型工作台“发布”对话框内触发。

### 5.4 验收

- 建模工作台打开已有模型，页面助手能读取单模型字段/DDL/发布历史，输出发布前检查清单与证据；
- 跨模型 id 被 `PageToolGuard` 拒绝；页面会话无写工具、无提交/发布动作；
- 刷新页面会话恢复，页面上下文更新正常；
- planning 规划验收可用 `get_dimension`/`get_dimension_fields` 做只读核对。

---

## 6. M10：调度依赖与删除影响评估（轻量闭环）

### 6.1 目标与边界

复用既有 `WorkflowLineageController` 的 5 个只读接口，补齐调度 S3“变更前影响评估”：

```text
准备删除/下线工作流或任务
  → 查工作流依赖（query-by-code / query-dependent-tasks）
  → 查运行实例与任务状态
  → 说明上下游依赖、删除约束与风险
  → 有依赖/运行中实例时阻断或给出先处理步骤
```

**边界**：只承诺**工作流依赖血缘**（任务/工作流之间的依赖），不冒充字段级数据血缘；删除/停用等写操作仍由用户在原生页面或 HITL 完成，不在本里程碑新增大范围调度写工具。

### 6.2 工具与技能

新增只读操作（`domain: schedule`，`surface: inventory` 或 `domain`，`risk: readonly`）：

| 工具名 | 方法与路径 | surface | 说明 |
| --- | --- | --- | --- |
| `list_workflow_lineages` | GET `/projects/{project_code}/lineages/list` | inventory | 项目工作流依赖全览 |
| `get_workflow_lineage` | GET `/projects/{project_code}/lineages/{workflow_code}` | domain | 单个工作流定义上下游依赖 |
| `get_workflow_lineage_by_name` | GET `/projects/{project_code}/lineages/query-by-name` | domain | 按工作流名称查询依赖 |
| `list_dependent_tasks` | GET `/projects/{project_code}/lineages/query-dependent-tasks` | domain | 查询依赖指定工作流/任务的下游 |
| `verify_workflow_task_delete` | POST `/projects/{project_code}/lineages/tasks/verify-delete` | domain | 删除任务前的依赖阻断校验（只读校验，不删除） |

- 技能 `skills/schedule/impact/SKILL.md`：删除/下线前必须先查依赖与运行中实例，输出依赖列表、影响说明、阻断结论与替代方案；
- 黄金用例 W1（删除工作流前查依赖与说明）、W2（跨工作流依赖/运行中实例阻断）；
- 只读校验接口 `verify-delete` 风险保持 `readonly`，因为它不执行删除；在工具描述中明确“只校验，不删除”。

### 6.3 验收

- `schedule` profile 可见依赖工具；`planning`/`general` 至少可见项目级依赖总览（若 `inventory`）；
- 删除场景回答包含：依赖方、被依赖方、运行中实例、阻断/允许结论、证据；
- 不把工作流依赖表述为字段级数据血缘；数据血缘缺失时明确标注。

---

## 7. 平台依赖与边界

| 事项 | 处理 |
| --- | --- |
| OpenAPI 契约缺少 DataQuality | M7-0 重新导出/治理，不手动编辑 JSON；派生摘要用 `summary-overrides.cjs` 补齐 |
| 数据血缘 / 模型↔加工任务关系 API | 仍为独立平台项，不在第三阶段实现；data-quality/planning 影响面继续标注“数据血缘不可用”，不伪造 |
| 模型提交/发布 DDL | 不在 Agent 自动执行；M9 只读检查 + 用户在原生页面操作 |
| data-sync transform 运行时能力 | 不在本阶段；保持现有能力门控与说明 |
| 文件/图片输入 | 不在本阶段；放后续候选（`file-image-input-plan.md`） |
| 数据服务域 | 不在本阶段；后续按同一领域包模板接入 |

---

## 8. 交付顺序与 PR 切片

已确认按 **M7 → M9 → M8 → M10** 实施：

| 顺序 | 切片 | 内容 | 依赖 | 预估 |
| ---: | --- | --- | --- | --- |
| 1 | PR-M7-0 | OpenAPI 重生成 + 数据质量 summary overrides + 契约 diff 审核 | 运行中的后端 | 已完成 |
| 2 | PR-M7-a | data-quality 只读工具、白名单、domain/prompt/skills、黄金 Q1–Q5、配置/测试更新 | PR-M7-0 | 1.5–2d |
| 3 | PR-M7-b | 浏览器 E2E（data-quality profile + 能力选择器）与文档记录 | PR-M7-a | 0.5d |
| 4 | PR-M9-a | 建模只读工具（get_dimension / version-history / publish-history）+ pages.yaml + PageToolGuard + 单测 | 无（M3/M6 已有） | 1–1.5d |
| 5 | PR-M9-b | 建模工作台 PageAssistant 接入 + 页面上下文类型/标签/Node 测试 + E2E | PR-M9-a | 1.5–2d |
| 6 | PR-M8 | 质量处置只读辅助 + `run_monitor` / `handle_issue`（HITL）、技能、Q6/Q7、测试/E2E | PR-M7 | 2–3d |
| 7 | PR-M10 | 调度依赖查询工具、`schedule/impact` 技能、W1/W2、测试/E2E | 无（API 已有） | 1–2d |

合计约 1.5–2 周（Agent + UI + 契约，不含评审等待）。M7/M9 与 M10 可部分并行，但共享 profile/catalog/测试文件时按顺序合并。

---

## 9. 测试与验收门禁

Agent（`yak-ops-agent`）：

```bash
.venv/Scripts/python -m unittest discover -s tests -q
.venv/Scripts/python -m ruff check yak_agent tests smoke
.venv/Scripts/python -m ruff format --check yak_agent tests smoke
.venv/Scripts/python ../yak-ops-openapi/scripts/check_agent_operations.py
.venv/Scripts/python smoke/golden_eval.py --static
```

契约（`yak-ops-openapi`）：

```bash
node scripts/to-openapi-31.cjs api-docs.json src/main/resources/openapi/yak-ops-3.1.json
python scripts/check_agent_operations.py
```

前端（`yak-ops-ui`）：

```bash
npm run typecheck
npm run test:data-agent-catalog
npm run test:data-agent-page-context
npm run test:data-agent-proposal-stream
# M9 新增页面上下文/助手测试脚本按现有命名注册
npm run build
```

指标：

- 黄金用例新增 Q1–Q5、Q6–Q7、M6、W1–W2（共 31 → 41 条），静态校验全绿；
- data-quality profile 只读/写工具可见性断言、跨 profile 隔离断言；
- 页面助手跨模型拒绝、页面会话只读断言；
- 浏览器 E2E 至少覆盖：数据质量只读诊断、数据质量 HITL 动作、模型工作台只读检查；
- 所有新增工具必须在 catalog 中返回中文标签/分类，前端无需硬编码。

---

## 10. 风险与缓解

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| OpenAPI 重新生成引入无关 diff | 契约评审噪音大 | 先单独 PR-M7-0，只接受 data-quality 与摘要治理相关 diff；保留生成前后操作数统计 |
| 数据质量接口参数/枚举复杂 | 工具 schema 膨胀、模型传错 | 首版只暴露核心过滤参数；枚举来自 OpenAPI/服务端；缺省用服务端默认；技能给出调用示例 |
| 运行监控/处理问题误触发或重复操作 | 脏数据/重复记录 | 写前读状态 + 影响说明 + HITL；拒绝后不重试；执行后只读复查；不暴露批量/删除 |
| 质量监控异步执行 | 模型误报成功 | 技能与工具说明要求复查执行状态，区分“已触发/执行中/完成/失败” |
| 模型工作台页面上下文不稳定 | 助手拿错模型 | PageToolGuard 强制绑定 objectId；跨模型调用拒绝；无编辑 tab 不创建页面上下文 |
| 新增 profile 导致既有测试/目录断言失败 | CI 断 | 在 PR-M7-a 同步更新 `test_domain_profiles.py`、`test_catalog.py`、前端 catalog 测试与 README 工具表 |
| 建模工作台结构复杂（多 tab/未保存状态） | 接入成本 | 只读助手不做表单 patch；仅在已保存/已加载的模型 tab 挂载；复用现有 `PageAssistant`，不新写浮层 |

---

## 11. 启动前待确认（已确认）

1. **数据质量首切片范围**：按先只读 M7、再 `run_monitor`/`handle_issue` 两个写动作 M8 推进；暂不接规则/监控创建删除。
2. **M8 写动作优先级**：先 `run_data_quality_monitor`，再 `handle_data_quality_issue`。
3. **M9 页面助手范围**：首版只做模型工作台；原子指标工作台后续按反馈扩展。
4. **M9 不新增模型写工具**：提交/发布仍由用户在原生页面点击。
5. **数据质量域页面助手**：暂不做页面内嵌助手，先做工作台 profile。
6. **实施顺序**：已确认 **M7 → M9 → M8 → M10**；M10（调度依赖与删除影响）正式纳入第三阶段。

---

## 12. 后续候选（不在本阶段）

- **数据血缘 / 模型↔加工任务关系 API**：平台级元数据与关系查询，就绪后升级规划/验收与影响分析；
- **文件与图片输入**：需求文档/报错截图/字段映射样例上传，按 `file-image-input-plan.md` 独立立项；
- **数据服务域接入**：按同一 `domain.yaml` + operations 模板接入；
- **工作空间级能力开关与管理策略**：在会话级 profile 选择之上增加租户/工作空间默认与配额。

---

## 13. 实施记录（2026-12-29）

### 13.1 M7-0 契约基线

- 使用当前后端运行时 `/v3/api-docs` 导出并治理，将数据质量 21 个路径 / 29 个操作加入 `yak-ops-openapi/src/main/resources/openapi/yak-ops-3.1.json`，同时在 `summary-overrides.cjs` 补齐 29 条中文摘要。
- 合并时保留契约里人工维护的 `SyncDefinition/SyncIntent/SyncEndpoint/SyncTable/...` 等 data-sync 模型（运行时 springdoc 会生成同名泛化 schema），并补入运行时新增的 117 个操作、173 个 schema（含数据质量、建模草稿/DDL/发布、数据服务、数据源目录等当前分支接口）；`to-openapi-31.cjs` 增加 `data-quality`、`data-service` 等 tag 归一化并清理旧 unmapped 标记。
- `check_agent_operations.py`、`check_sync_architecture.py`、`generate_sync_types.py --check` 全部通过。

### 13.2 M7 数据质量只读

- `operations.yaml` / `agent-allowlist.yaml` 新增 8 个只读工具：`get_data_quality_overview`、`list_data_quality_tables`（inventory）、`list_data_quality_rules`、`get_data_quality_rule`、`list_data_quality_monitors`、`list_data_quality_executions`、`get_data_quality_execution`、`list_data_quality_rule_executions`（domain readonly）。
- 新增 `skills/data-quality/domain.yaml`、`prompts/domains/data-quality.md`、`overview` / `troubleshooting` 技能、黄金 Q1–Q5；catalog 自动出现「数据质量」profile，前端选择器无需改代码。
- 测试：`tests/test_data_quality.py`、`test_domain_profiles.py`、`test_catalog.py`、`test_profiles.py`、`test_skill_packages.py` 更新；实测工具直连后端返回 `ods_products` 质量概览/规则/监控数据。

### 13.3 M8 数据质量处置

- 新增 `get_data_quality_monitor`、`list_data_quality_issue_handling` 只读辅助，以及两个 `risk: write` 动作：`run_data_quality_monitor`（POST `/monitors/{id}/run`，可选 `business_date`）、`handle_data_quality_issue`（POST `/rule-executions/{id}/handling`，`content` 必填 ≤2000 字符，`handling_type` 默认 `COMMENT`）。
- 新增 `skills/data-quality/action` 技能与 manifest，更新 domain prompt、overview/troubleshooting 边界；黄金 Q6/Q7。
- `planning`/`general`/`data-sync`/`schedule` 不暴露数据质量写工具；工具权限测试与 profile 测试已覆盖。

### 13.4 M9 建模发布前检查与工作台页面助手

- 新增只读工具 `get_dimension`（inventory）、`get_dimension_versions` / `get_dimension_publish_history`（domain readonly），复用 `get_dimension_fields`、`list_dw_layers`、`list_business_processes`。
- `pages.yaml` 新增 `modeling.dimension.workbench`（`object_types: [dimension-model]`，只读 6 工具）；`PageToolGuard` 新增加固：模型类工具绑定 `dimension_id == objectId`，拒绝跨模型查询；新增页面 prompt `modeling-dimension-workbench.md`。
- 前端 `DimensionModelingWorkbench` 在当前编辑 tab 挂载 `PageAssistant`，扩展 `AgentPage` / `AgentPageObjectType` / page-context 标签与默认问题；页面会话只读，无保存/提交/发布工具。
- 实测 `get_dimension` / `get_dimension_fields` / 版本历史/发布历史工具可读取真实维度模型；Agent API 能创建 `modeling.dimension.workbench` 页面会话。黄金新增 M6。
- 偏差：`preview_dimension_ddl` 未纳入首版（POST 接口带 `@ModelAssetWrite` 且需 Doris 连接），DDL 预览继续由原生发布对话框触发。

### 13.5 M10 调度依赖与删除影响

- 新增 5 个只读工具：`list_workflow_lineages`（inventory）、`get_workflow_lineage`、`get_workflow_lineage_by_name`、`list_dependent_tasks`、`verify_workflow_task_delete`（domain readonly，只校验不删除）。
- 新增 `skills/schedule/impact` 技能与 manifest，更新 schedule domain prompt；黄金 W1/W2。
- 实测 `list_workflow_lineages` / `get_workflow_lineage` 读取真实工作流依赖数据；文档与 prompt 明确仅承诺工作流依赖血缘，不冒充字段级数据血缘。

### 13.6 验证状态

- Python：全量 unittest、`ruff check`、`ruff format --check`、`check_agent_operations.py`、静态黄金 41/41 通过；
- 前端：`npm run typecheck`、10 个 Node 测试脚本、`npm run build` 通过；
- 运行时：重启 Agent 服务后 `/agent/catalog` 返回 5 个 profile（含 data-quality）与 74 个工具元数据；创建 `data-quality` 会话与 `modeling.dimension.workbench` 页面会话成功；
- 说明：接口级/组件级验证完成，浏览器端到端验收见 13.7；数据质量写动作未在真实数据上执行（避免产生副作用），由 HITL/单测/权限测试覆盖。

### 13.7 浏览器端到端验收（2026-12-29）

环境：本地后端 `127.0.0.1:12345`、Agent `127.0.0.1:8090`、Vite `127.0.0.1:5173`；登录 `admin`；工作空间 `taxy`（`190617828672864`）。全部通过浏览器真实交互验证，未触发实际写操作。

- **M7 数据质量只读诊断**：`/data-agent/new` 能力域选择器展示 5 个 profile（数据质量 / 数据同步 / 调度与工作流 / 运维巡检 / 实施规划）及描述，选择「数据质量」后按工作空间持久化为 `data-quality`；提问质量概览后活动区动态展示「获取数据质量概览」「列出数据质量表及覆盖状态」「列出数据质量监控」「列出数据质量监控执行记录」「列出数据质量规则」，回答核对 `ods_products` 覆盖、0 次执行与告警接收组缺失等缺口。
- **M8 数据质量 HITL 动作**：继续要求运行 `ods_products_质量监控`，Agent 先调用「获取数据质量监控详情」，再展示 HITL 确认卡片「手动运行数据质量监控」及参数 `{ "monitor_id": 1 }`（拒绝/确认执行按钮）；点击「拒绝」后状态变为「已拒绝」，Agent 明确说明未发起运行、未产生执行记录，数据无变更。
- **M9 维度模型工作台页面助手**：打开 `/kimball/models/positive?modelId=410e6f303f7b46cc88f0ec365bea451d`（商品维 / `dim_product_e2e2`），展开页面助手后标题为「维度模型工作台」，绑定上下文「商品维 · 模型编辑」；发送默认问题后活动区展示「获取维度模型详情」「获取维度模型字段」「获取维度模型版本历史」「获取维度模型发布历史」「列出数仓分层」「列出建模业务过程」，回答给出 currentVersion=0、无版本/发布历史及发布阻塞项，并声明只读不代保存/发布。
- **M10 调度依赖与删除影响**：新建「调度与工作流」能力域会话，提问工作流依赖血缘；活动区展示「获取项目工作流依赖总览」「按名称查询工作流依赖」「查询工作流依赖详情」「查询依赖指定工作流/任务的下游任务」，回答确认「我的工作流」(`191780971547808`) 无上下游、项目仅有「测试」工作流自环，并明确说明这是工作流依赖血缘、不是字段级数据血缘。
- 补充：M11/M12 的浏览器端到端验收记录见 [第四阶段实施方案 §5](agent-next-phase4-implementation-plan.md#5-浏览器端到端验收2026-12-29)。
