# 商业版 Agent 第四阶段实施方案：治理落标与指标闭环

Status: 商业版实施计划（M11–M14 已实施并完成浏览器 E2E）
Last updated: 2026-12-29
Baseline: `commercial/2.1.0`（M1–M10 与能力配置框架已完成）
Scope: `yak-ops-agent`、`yak-ops-ui`；优先复用既有建模/指标 API，不新增平台写接口

相关文档：

- [第三阶段实施方案（M7–M10，已实施）](agent-next-phase3-implementation-plan.md)
- [Agent 建设总体思路](../agent/agent-north-star.md)
- [Agent 能力接入框架](../agent/capability-framework.md)
- [智能建模调研](intelligent-modeling-research.md)

---

## 0. 摘要

第三阶段完成了数据质量域（只读 + HITL 处置）、建模发布前检查页面助手、调度依赖影响评估。第四阶段聚焦治理与指标纵深，不盲目扩 CRUD：

1. **M11（已实施）：标准落标只读检查** —— 新增确定性宿主工具 `audit_dimension_standards`，对比模型字段与字段标准/编码标准/命名词典，输出未落标字段、候选标准、绑定不一致项与命名提示；只读，不绑定/创建标准。
2. **M12（已实施）：指标工作台只读检查** —— 原子/派生/复合指标详情、版本历史与工作台页面助手；发布前检查清单，不自动提交/发布。
3. **M13（已实施）：数据质量页面助手** —— 数据质量概览页与运行详情页接入只读 `PageAssistant` + 页面上下文，复用 data-quality 只读工具并绑定当前执行/关联规则/处理记录。
4. **M14（已实施）：数据服务域只读接入** —— 新增 data-service 领域包与 8 个只读工具，覆盖调用概览、服务列表/详情/指标、调用日志、告警事件/未读数/告警规则。

**不做**：全量建模 CRUD、指标/标准自动绑定、自动发布/提交；数据血缘/模型↔任务关系仍为独立平台项。

---

## 1. M11 实施记录（2026-12-29）

### 1.1 工具与技能

- `yak_agent/tools/standard_tools.py`：`audit_dimension_standards(dimension_id)` 只读宿主工具，读取：
  - `GET /modeling/dimensions/{id}`、`GET /modeling/dimensions/{id}/fields`
  - `GET /modeling/field-standards/list`
  - `GET /modeling/code-standards/list`
  - `GET /modeling/naming-dictionaries/list`
- 计算并返回：
  - `summary`：字段数、已绑定/一致/不一致、未落标、候选匹配数、编码标准绑定数、命名警告数、`issueCount`；
  - `issues`（最多 50 条，`truncated` 标记）：未绑定字段标准（含同名/同中文名候选）、已绑定不一致（字段名/中文名/类型大类/长度/精度/可空性）、未绑定编码标准（含候选）、损坏引用、非 snake_case 命名；
  - `boundaries`：只读、类型大类兼容不等于 DDL 完全等价、缺失值不判定不一致。
- 仅 `planning` / `general` profile 暴露；`data-sync` / `schedule` / `data-quality` 不暴露。
- 新增 `skills/modeling/standard-check/` 技能与 manifest；`prompts/domains/modeling.md` 增加标准落标检查指引；catalog/host 白名单/evals 均已登记。

### 1.2 验证

- 单测 `tests/test_standard_audit.py` 覆盖候选匹配、绑定不一致、损坏引用、命名/截断、profile 可见性与 mocked API 流程；
- 黄金新增 M7（共 42 条），静态校验通过；
- 实测真实维度模型 `dim_product_e2e2`：7 字段、7 字段标准、3 编码标准、0 已绑定、7 未落标、2 个同名候选匹配，输出候选 `STD_PRODUCT_ID` / `STD_PRODUCT_CATEGORY` 等。

---

## 2. M12 指标工作台只读检查（已实施）

### 2.1 目标

复用 M9 的“只读页面助手 + 页面对象守卫”模式，补齐指标链路：

```text
指标工作台（原子/派生/复合）
  → 页面上下文（objectType=indicator-model，tab=atom/derived/composite）
  → 读取指标详情、版本历史
  → 发布前检查：名称/业务口径/计算函数/单位/小数位/关联维度/版本状态
  → 不提交版本、不发布；用户在原生页面点击
```

### 2.2 实施结果

- 新增 6 个只读工具：
  - 详情（inventory）：`get_atom_indicator`、`get_derived_indicator`、`get_composite_indicator`；
  - 版本历史（domain readonly）：`get_atom_indicator_versions`、`get_derived_indicator_versions`、`get_composite_indicator_versions`；
  - 复用既有 `list_atom/derived/composite_indicators`。
- `pages.yaml` 新增 `modeling.indicator.workbench`（`object_types: [indicator-model]`，`tabs: [atom, derived, composite]`）；页面工具包含 6 个指标只读工具；新增页面 prompt `modeling-indicator-workbench.md`。
- `PageToolGuard` 强制 `tab ∈ {atom, derived, composite}`，按 tab 限定对应类型的详情/版本工具，并绑定 `indicator_id == objectId`；跨类型/跨指标/其他工具全部拒绝。
- 前端 `DataIndicatorsWorkbench` 在当前编辑 tab（atom/derivative/compose）挂载 `PageAssistant`，上下文带 `objectType: indicator-model`、`objectId=recordId`、`tab=atom|derived|composite`；扩展 `AgentPage` / `AgentPageObjectType` / page-context 标签与默认问题；modifier/time-period tab 不挂助手。
- 测试：`tests/test_indicator_tools.py`、`test_profiles.py`、`test_page_context.py`、`test_page_agent.py`、`test_page_scope.py`；黄金新增 M8。
- 实测真实指标：原子指标 `87a8...`（销售额，submit=false，无版本）、派生指标 `f315...`（currentVersion=1，版本 V1）、复合指标 `6762...`（currentVersion=1，版本 V1）均可读取详情与版本历史。

### 2.3 验收

- 指标工作台页面助手可读取当前指标详情与版本历史，输出发布前检查清单；
- 跨类型/跨指标查询被守卫拒绝；页面会话无写工具；
- 接口级验证通过；浏览器端到端验收见 §5。

---

## 3. M13 数据质量页面助手（已实施）

### 3.1 目标与边界

把 data-quality 能力接入数据质量概览页和运行详情页，复用既有只读工具，不做页面内写操作：

```text
质量大盘（项目级概览）
  → data-quality.overview 页面上下文
  → 读取概览/表覆盖/规则/监控/执行/问题明细
  → 输出质量现状、覆盖缺口、风险与人工下一步

运行详情（单次 executionNo）
  → data-quality.execution.detail 页面上下文（objectId = executionNo）
  → 读取当前执行详情 + 关联监控/规则/规则执行处理记录
  → 解释结果/失败原因/处理状态；不运行监控、不提交处理意见
```

### 3.2 实施结果

- `pages.yaml` 新增两个只读页面：
  - `data-quality.overview`：`object_types: [data-quality]`，`object_id_required: false`，`tabs: [overview]`；工具为 10 个数据质量只读操作（概览、表覆盖、规则、监控、执行、规则执行、问题处理记录）。
  - `data-quality.execution.detail`：`object_types: [data-quality-execution]`，`object_id_required: true`，`tabs: [current, history, handling, log]`；工具为 `get_data_quality_execution`、`get_data_quality_monitor`、`get_data_quality_rule`、`list_data_quality_issue_handling`。
- `PageToolGuard` 新增两个分支：
  - 概览页只允许数据质量 10 个只读操作，拒绝写工具及跨域工具；
  - 运行详情页将 `execution_no` 绑定到 `objectId`（executionNo），`monitor_id` 必须等于当前执行 `monitorId`，`rule_id` 必须属于当前执行 `rules[].ruleId`，`rule_execution_id` 必须属于当前执行 `rules[].id`；拒绝其他执行/监控/规则及写工具。
- 新增页面 prompt：`prompts/pages/data-quality-overview.md`、`prompts/pages/data-quality-execution-detail.md`；明确只读边界与 `CHECK_FAILED`/`ORANGE`/`RED`/`RUNNING` 口径，且不承诺读取历史运行记录/原始日志 tab（引导页面查看）。
- 前端：`DataQualityOverviewPage` 挂载静态 `PageAssistant` 上下文（`data-quality / overview`）；`DataQualityExecutionDetailPage` 在执行加载成功后挂载页面助手，上下文包含 `executionNo`、`monitorName`、当前详情 tab；扩展 `AgentPage` / `AgentPageObjectType` / 页面标题、tab 标签与默认问题。
- **E2E 发现并修复的缺陷**：`get_data_quality_rule` 的 `operations.yaml` 路径模板曾写为 `{id}`，而路径参数名为 `rule_id`，`runtime.render_path` 按参数名替换导致请求实际打到 `/rules/{id}` 并返回 `NumberFormatException`。已将路径模板改为 `{rule_id}` 并增加 `render_path` 回归测试 `test_rule_detail_path_renders_rule_id`；全量审计其余 operations 路径占位符无同类问题。
- 测试：`tests/test_page_context.py`、`test_page_scope.py`、`test_page_agent.py`、`test_data_quality.py`；前端 `tests/data-agent-page-context.test.mjs`。新增 7 个单测（M13 完成时全量 666 用例通过；M14 完成后全量 673 用例通过）。

### 3.3 验收

- 概览页页面助手标题「数据质量概览 / 概览」，调用概览、表覆盖、监控、规则、执行、问题明细等只读工具并输出风险与缺口；
- 运行详情页页面助手标题「数据质量运行详情」，上下文绑定 `ods_products_质量监控` 与当前 tab；调用执行详情、关联监控、规则详情、处理记录工具，正确按 `RUNNING` 说明未完成、不判定通过/失败；
- 页面会话无写工具；跨执行/跨监控/跨规则与写操作由 `PageToolGuard` 拒绝；浏览器 E2E 与接口级验证均通过。

---

## 4. M14 数据服务域只读接入（已实施）

### 4.1 目标与边界

按 domain pack 模板把数据服务域接入 Agent，复用既有数据服务 API，不新增平台写接口：

- 只读：调用概览、API 列表/详情/指标、调用日志、告警事件/未读数量/告警规则；
- 不接入写操作：创建/修改/删除 API、发布/上线/下线/回滚/测试调用、API Key/鉴权/IP 访问/脱敏策略/consumer 管理、确认告警事件、创建/修改/删除告警规则。

### 4.2 实施结果

- `operations.yaml` / `agent-allowlist.yaml` 新增 8 个只读工具（`domain: data-service`）：
  - 盘点（inventory）：`get_data_service_overview`（`overview_1`，range 24h/7d/30d）、`list_data_services`（`listApis`，支持 keyword/enabled/authMode/directory 分页）；
  - 详情与指标（domain）：`get_data_service`（`getApi`）、`get_data_service_metrics`（`apiMetrics`，range 24h/7d/30d）；
  - 日志与告警（domain）：`list_data_service_logs`（`pageLogs`，支持 api/consumer/callerType/success/keyword/minDurationMs/日期过滤）、`list_data_service_alert_events`（`pageEvents`，支持 apiId/acknowledged）、`get_data_service_alert_unread_count`（`unreadCount`）、`list_data_service_alert_rules`（`listRules`）。
- 新增领域包：`skills/data-service/domain.yaml` + `prompts/domains/data-service.md` + 场景技能 `overview`、`troubleshooting` 及 manifest + 黄金 D1–D5；catalog 自动出现「数据服务」profile，前端能力域选择器无需改代码。
- 契约校验增强：`yak-ops-openapi/scripts/check_agent_operations.py` 支持展开 `$ref` 引用对象 query schema（`DataServiceLogQuery`、`DataServiceAlertEventQuery`）的属性集合，从而校验平铺 query 参数名（apiId/consumerId/...）与契约一致；OpenAPI 契约本身无需变更。
- 测试：新增 `tests/test_data_service.py`（可见性、跨 profile 隔离、路径参数渲染与占位符一致性）；更新 profile/catalog/domain/skill/permission/PTC/task 测试。全量 673 用例、静态黄金 48/48 通过。

### 4.3 验收

- `data-service` profile 只暴露 8 个只读工具，无写工具/跨域工具；`planning` 可见概览+服务列表两个盘点工具，`general` 可见 8 个只读工具；
- 浏览器端到端验证能力域选择器出现「数据服务」，会话可调用概览、服务列表、调用日志、告警事件、未读数量、API 详情、单 API 指标与告警规则并输出证据；全流程只读，无写副作用。

---

## 5. 浏览器端到端验收（2026-12-29）

环境：本地后端 `127.0.0.1:12345`、Agent `127.0.0.1:8090`、Vite `127.0.0.1:5173`；登录 `admin`；工作空间 `taxy`（`190617828672864`）。全部通过浏览器真实交互验证，未触发实际写操作。

- **M11 标准落标只读检查**：新建「实施规划」能力域会话，要求检查维度模型 `dim_product_e2e2`（`410e6f303f7b46cc88f0ec365bea451d`）标准落标；活动区动态展示宿主工具标签「检查模型标准落标」，回答给出 7 个字段全部未落标、候选标准 `STD_PRODUCT_ID` / `STD_PRODUCT_CATEGORY` 及中文名/可空性差异、绑定不一致 0 项。
- **M12 指标工作台页面助手（原子）**：打开 `/kimball/indicators/atom?indicatorId=87a8469a95de475899121e1b7282157f`（销售额），页面助手标题「指标工作台」、上下文「销售额 · 原子指标」；发布前检查调用「获取原子指标详情」「获取原子指标版本历史」，回答指出 `submit=false`、`currentVersion` 为空、`unitId` 为空等阻塞项，并声明只读。
- **M12 指标工作台页面助手（派生）**：打开 `/kimball/indicators/derivative` 并选择「当日商品销量」（`f3150bc6dab14f8795bd7faf9b6b55bf`），上下文「当日商品销量 · 派生指标」；版本查询调用「获取派生指标详情」「获取派生指标版本历史」，回答确认 v1、`submit=true`、无后续历史版本。
- **M12 指标工作台页面助手（复合）**：打开 `/kimball/indicators/compose` 并选择「商品平均单价」（`6762cc8e7cf941aaa36847264f586eff`），上下文「商品平均单价 · 复合指标」；版本查询调用「获取复合指标详情」「获取复合指标版本历史」，回答确认 v1、`submit=true`，并提示计算表达式与 `computeMode` 需人工确认。
- **M13 数据质量概览页面助手**：打开 `/data-quality`，页面助手标题「数据质量概览 / 概览」，默认问题触发概览、表覆盖、监控、规则、执行、问题明细等只读工具，输出 `ods_products` 覆盖情况、0 次执行、告警接收组缺失等风险；声明只读不运行监控/提交处理/修改配置。
- **M13 数据质量运行详情页面助手**：本地触发一次监控执行 `dq-1798529873455-ca4fbba3`（`ods_products_质量监控`），打开运行详情页，助手上下文「ods_products_质量监控 · 本次运行记录」；解释执行时正确调用执行详情与关联监控，强调 `RUNNING` 未完成不能判定通过/失败；查询规则执行记录 1 历史处理意见返回空记录，未做写操作。E2E 中暴露的 `get_data_quality_rule` 路径参数缺陷已修复并复测通过。
- **M14 数据服务域只读**：新建会话切换能力域「数据服务」，提问 API 列表/24h 调用概览/最近日志/未读告警，活动区正确展示「获取数据服务调用概览」「分页查询数据服务 API 列表」「分页查询数据服务调用日志」「获取数据服务未读告警数量」「分页查询数据服务告警事件」；追问 API 6 详情/7 天指标/告警规则时调用「获取数据服务详情」「获取单个数据服务调用指标」「获取数据服务告警规则列表」，回答给出 API 配置、调用统计（3 次调用 100% 成功、无告警规则）及只读边界说明；全流程未执行写操作。
- **非阻塞观察**：复合指标编辑页打开后标签即显示「有未保存修改」（尚未做任何编辑，页面助手只读未修改表单），疑似既有表单初始化 dirty 状态；未点击保存，不影响本轮验收。
- **结论**：M7–M14 浏览器端到端验收全部通过；M8 写动作仅验证到 HITL 确认卡片并拒绝，未产生真实写副作用；M13/M14 仅执行只读查询；验收采用 DOM/ARIA 快照核对，未保存截图文件。

---

## 6. 后续候选

- **平台依赖**：数据血缘/模型↔任务关系 API、transform 运行时、文件图片输入继续独立立项。
- **后续领域扩展**：按同一 domain pack 模板继续接入其余领域只读/受控写能力（数据服务写操作暂不开放）。
