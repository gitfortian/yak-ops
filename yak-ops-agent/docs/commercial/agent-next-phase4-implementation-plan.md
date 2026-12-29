# 商业版 Agent 第四阶段实施方案：治理落标与指标闭环

Status: 商业版实施计划（M11/M12 已实施并完成浏览器 E2E，M13+ 待启动）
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
3. **M13（候选）：数据质量页面助手** —— 把 data-quality profile 能力接入数据质量概览/执行详情页面上下文。
4. **M14（候选）：数据服务域只读接入** —— 按领域包模板接入 overview、服务列表、调用日志、告警事件。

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
- 接口级验证通过；浏览器端到端验收见 §4。

---

## 3. 浏览器端到端验收（2026-12-29）

环境：本地后端 `127.0.0.1:12345`、Agent `127.0.0.1:8090`、Vite `127.0.0.1:5173`；登录 `admin`；工作空间 `taxy`（`190617828672864`）。全部通过浏览器真实交互验证，未触发实际写操作。

- **M11 标准落标只读检查**：新建「实施规划」能力域会话，要求检查维度模型 `dim_product_e2e2`（`410e6f303f7b46cc88f0ec365bea451d`）标准落标；活动区动态展示宿主工具标签「检查模型标准落标」，回答给出 7 个字段全部未落标、候选标准 `STD_PRODUCT_ID` / `STD_PRODUCT_CATEGORY` 及中文名/可空性差异、绑定不一致 0 项。
- **M12 指标工作台页面助手（原子）**：打开 `/kimball/indicators/atom?indicatorId=87a8469a95de475899121e1b7282157f`（销售额），页面助手标题「指标工作台」、上下文「销售额 · 原子指标」；发布前检查调用「获取原子指标详情」「获取原子指标版本历史」，回答指出 `submit=false`、`currentVersion` 为空、`unitId` 为空等阻塞项，并声明只读。
- **M12 指标工作台页面助手（派生）**：打开 `/kimball/indicators/derivative` 并选择「当日商品销量」（`f3150bc6dab14f8795bd7faf9b6b55bf`），上下文「当日商品销量 · 派生指标」；版本查询调用「获取派生指标详情」「获取派生指标版本历史」，回答确认 v1、`submit=true`、无后续历史版本。
- **M12 指标工作台页面助手（复合）**：打开 `/kimball/indicators/compose` 并选择「商品平均单价」（`6762cc8e7cf941aaa36847264f586eff`），上下文「商品平均单价 · 复合指标」；版本查询调用「获取复合指标详情」「获取复合指标版本历史」，回答确认 v1、`submit=true`，并提示计算表达式与 `computeMode` 需人工确认。
- **非阻塞观察**：复合指标编辑页打开后标签即显示「有未保存修改」（尚未做任何编辑，页面助手只读未修改表单），疑似既有表单初始化 dirty 状态；未点击保存，不影响本轮验收。
- **结论**：M7–M12 浏览器端到端验收全部通过；M8 写动作仅验证到 HITL 确认卡片并拒绝，未产生真实写副作用；验收采用 DOM/ARIA 快照核对，未保存截图文件。

---

## 4. 后续候选

- **M13 数据质量页面助手**：在数据质量概览/执行详情页挂 `PageAssistant` + 页面上下文；复用已有 data-quality 只读工具。
- **M14 数据服务域只读**：审计 `DataServiceController` 等接口和 OpenAPI，按 domain pack 模板接入。
- **平台依赖**：数据血缘/模型↔任务关系 API、transform 运行时、文件图片输入继续独立立项。
