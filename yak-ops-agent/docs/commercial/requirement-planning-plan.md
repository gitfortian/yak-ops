# 需求规划与交付闭环（S0）方案

Status: 商业版预研/设计（2026-11-29：v0 仅落地“需求 → 完整建模设计”，计划/执行/handoff 未实施）

Last updated: 2026-11-24

Scope: 从业务需求到实现计划、分步执行、验收闭环的 Agent 能力。规划阶段跨域只读，
执行阶段切换到对应领域包写入；不引入多 Agent，不重造项目管理系统。

相关文档：

- [Agent 业务融合方案](agent-business-integration-plan.md)：S0 与 S1–S5、领域包、入口和路线；
- [数据同步领域包范本](data-sync-domain-pack-plan.md)：S4 执行的参考实现；
- [结构化交互 v2](structured-interaction-v2-plan.md)：需求卡/计划卡的交互协议；
- [ToolGroup 与领域 profile](tool-group-plan.md)：规划 profile 与执行域的切换；
- [Agent 数据分析能力](analysis-capability-plan.md)：只读分析和沙箱脚本。

---

## 0. 摘要

**定位**：S0 是 Agent 的“前门”。用户说“我想看热点商品”，Agent 不是直接写 SQL，而是先
澄清需求、盘点已有资产、找出差距、给出实现计划，再按步骤执行和验收。

**六个设计决策**：

1. **需求卡先行**：目标、指标、维度、时间、粒度、过滤、新鲜度、验收标准不清楚就不出计划；
2. **先盘点再设计**：数据源、表、同步、模型、指标、调度、标准逐项查，“未知”不等于“不存在”；
3. **计划是结构化对象**：不是一段文字，有步骤、依赖、执行方式、验证和状态；
4. **执行分三种模式**：Agent 执行 / 人工在原生 UI 执行 + Agent 验证 / 混合；
5. **规划跨域只读，执行切域写入**：规划在 `general` profile，执行切到对应领域，单会话单执行域；
6. **验收闭环**：数据新鲜度、指标对账、调度上线、告警和文档都通过才算交付，否则重规划。

**预期结果**：

- “热点商品”“订单销售情况”“库存周转”三个黄金需求能产出可执行计划；
- 有可复用资产时不重复建同步/模型/指标；
- 计划中的对象 id、表名、字段、指标名零编造；
- 计划执行完成率、验收通过率、资产复用率可度量。

---

## 1. 问题与定位

### 1.1 现状

当前 Agent 的能力从 S1–S5 开始：概览、诊断、变更前评估、变更执行、变更后验证。但用户
提出一个真实需求时，仍然要自己回答：

- 用哪个数据源、哪张表、哪些字段？
- 需要建同步任务吗？已有同步任务能不能复用？
- 需要建模型吗？DWD/DWS/ADS 哪一层？
- 需要建指标吗？原子/派生/复合？口径是什么？
- 需要调度吗？已有 workflow 能不能改？
- 数据标准、owner、权限是否满足？

用户不知道平台里有什么、缺什么、先做什么。Agent 如果只会“操作”和“排障”，就仍然是
一个高级工具，而不是业务协作者。

### 1.2 新能力

在 S1–S5 之前增加 **S0 需求规划**：

```text
业务需求 → 需求卡 → 资产盘点 → 差距分析 → 实现计划 → 计划确认
                              ↑                              ↓
                              └──── 重规划 ←── 分步执行 ←── 交付验收
```

S0 是**跨域元场景**，不是一个新业务域：

- 业务域（data-sync / scheduling / modeling / standards / alert）继续按 S1–S5 提供能力；
- S0 负责“要做什么、需要什么、已有吗、先做哪一步”；
- 执行时把每一步交给对应领域包，S0 只维护计划状态和验收。

### 1.3 价值

- **降低空白页**：用户不需要先知道平台有哪些模块；
- **复用资产**：先查再建，避免重复同步、重复模型、重复指标；
- **治理前置**：标准、owner、权限、血缘缺口在计划阶段暴露，而不是执行到一半才发现；
- **闭环交付**：不是给建议就结束，而是执行、验证、交付说明；
- **可复用方法论**：每次交付沉淀成需求卡、计划模板和验收清单。

### 1.4 非目标

- 不做通用 BI/报表生成器；
- 不替代建模画布、DAG 编排器、指标编辑页等强交互界面；
- 不自动执行所有步骤；复杂配置允许人工在原生 UI 完成；
- 不承诺工时/成本精确值；只给步骤、依赖、风险和需要谁确认；
- 不做项目管理系统（排期、工时、人员分配、Sprint）；
- 不做跨 Project 规划或跨 Project 取数。

---

## 2. 用户与场景

### 2.1 角色

| 角色 | 典型需求 | 关注点 | S0 输出 |
| --- | --- | --- | --- |
| 数据开发 | 搭一条订单销售链路 | 数据源、表、任务、调度 | 实现计划 + 步骤 |
| 分析师 | 看热点商品 | 指标口径、维度、时间窗口 | 需求卡 + 指标复用/新建建议 |
| 运营 | 每日畅销榜 | 新鲜度、榜单、告警 | 交付计划 + 验收标准 |
| 治理专员 | 指标口径统一、落标 | 标准、owner、血缘 | 差距清单 + 整改计划 |

### 2.2 需求类型

| 类型 | 特征 | S0 策略 |
| --- | --- | --- |
| 探索型 | “看看订单销售情况”，还没决定是否交付 | 先只读分析 + 轻量计划；不急着建任务 |
| 交付型 | “给运营做每日畅销榜” | 完整计划 + 执行 + 验收 |
| 变更型 | “把销售额口径改成退款后” | 影响评估 + 重规划；优先复用已有链路 |

### 2.3 示例需求与关键歧义

| 需求 | 关键歧义 | 常见已有资产 | 常见缺口 |
| --- | --- | --- | --- |
| 热点商品 | “热点”按销售额、订单数还是增速？时间窗口？ | 订单表、商品维表、销售额指标 | 商品维度、榜单指标、每日调度 |
| 订单销售情况 | 销售额/GMV/订单金额？维度？退款？ | 订单同步、DWD 订单明细 | 支付/退款数据、区域维度、指标 |
| 库存周转 | 周转天数还是周转率？库存口径？ | 库存表、商品维表 | 库存快照、周转指标、调度 |
| 渠道毛利 | 毛利口径？成本来源？ | 订单、渠道维表 | 成本数据、毛利指标 |

---

## 3. 核心流程

### 3.1 需求澄清

产出 `RequirementBrief`（需求卡），至少包含：

| 字段 | 说明 | 示例 |
| --- | --- | --- |
| goal | 业务目标，支持什么决策 | 运营每天找出畅销商品 |
| metrics | 指标及口径 | 销售额、订单数；销售额=支付金额-退款 |
| dimensions | 分析维度 | 商品、类目、日期 |
| timeWindow | 时间窗口 | 近 7 天，按天 |
| granularity | 粒度 | 商品-日 |
| filters | 过滤条件 | 已支付、有效订单、排除取消 |
| freshness | 新鲜度/SLA | 每日 08:00 前更新 |
| output | 交付形态 | 榜单页面/报表/API/数据集 |
| acceptance | 验收标准 | 新鲜度≤1 天；Top20；对账差异≤1% |
| scope | 本期范围 | 先做商品/类目，不做区域/渠道 |
| owner | 业务/数据 owner | 运营张三、数据李四 |

Agent 行为：

- 先给默认建议 + 假设，再问阻塞性问题；每轮最多 3–5 个问题；
- 不追求一次问全；可以在计划里标“假设待确认”；
- 指标定义、时间窗口、维度、交付形态、验收标准不清楚时，不进入正式计划；
- 用户说“随便/你看着办”时，给 2–3 个方案选项，不替用户做业务口径决定；
- 需求卡可以由页面表单/工单预填（目标、指标、时间、验收），Agent 负责补全和澄清，
  不强制纯聊天。

### 3.2 资产盘点

按资产类型逐项查，产出 `Inventory`：

| 资产 | 查什么 | 现有能力 | 状态 |
| --- | --- | --- | --- |
| 数据源 | 是否接入、类型、库、权限 | `list_data_sources`、`get_data_source` | available / blocked |
| 表/字段 | 表是否存在、字段、主键、分区、注释 | `list_data_source_tables`、`list_data_source_columns`、`catalog/search` | available / needs_change |
| 同步任务 | 是否已有源→目标同步、状态、最近实例 | `list_sync_tasks`、`get_sync_task`、`list_sync_instances` | available / needs_change / missing |
| 模型 | DWD/DWS/ADS、维度、主题域、数据集市 | 建模 list/page 接口（Agent 工具待接） | available / needs_change / missing |
| 指标 | 原子/派生/复合指标、口径、维度、状态 | 指标 list/page 接口（Agent 工具待接） | available / conflict / missing |
| 调度 | 是否已有 workflow/schedule、上线状态、周期 | workflow/schedule list 接口（Agent 工具待接） | available / needs_change / missing |
| 报表/看板 | 是否已有看板/报表/API | 平台报表 API（待确认） | available / missing / unknown |
| 标准 | 命名、字段标准、码表 | 标准 list 接口（Agent 工具待接） | compliant / warning / unknown |
| 告警/质量 | 是否有失败告警、质量规则 | `AlertController`（质量规则 API 待确认） | available / unknown |
| owner/权限 | 数据源/表/指标 owner、当前用户权限 | 对象详情 + 403/404 | available / blocked |

状态语义：

- **available**：存在且可用（在线/已发布/新鲜/有权限）；
- **needs_change**：存在但需修改（离线/失败/缺字段/口径冲突）；
- **missing**：确认不存在；
- **blocked**：存在但无权限/无 owner/源未接入；
- **unknown**：缺 API、超时、无法确认。

**未知不等于不存在**。盘点证据必须带对象 id、工具名、时间；没有证据就写 unknown。

### 3.3 差距分析

每个差距产出 `Gap`：

| 字段 | 说明 |
| --- | --- |
| assetType | 数据源/表/同步/模型/指标/调度/标准/权限 |
| need | 需求需要什么 |
| current | 现状（id/状态/为什么不够） |
| status | reusable / needs_change / missing / blocked / unknown |
| impact | 不解决的后果 |
| proposedAction | 复用/修改/新建/申请权限/人工确认 |
| owner | 谁负责/找谁 |
| dependsOn | 依赖哪些其他差距 |

差距分类规则：

- 已有且可用 → 复用，不进入新建步骤；
- 已有但口径/结构不对 → 修改，先评估影响；
- 确认没有 → 新建；
- 无权限/源未接入 → 先申请/接入，不假设“没有”；
- 无法确认 → 标记 unknown，放进计划的“人工确认”步骤。

### 3.4 方案设计

产出 `ImplementationPlan`，至少包含：

1. **数据链路**：源表 → 同步 → ODS/DWD → DWS/ADS → 指标/报表；
2. **指标定义**：原子/派生/复合，公式、维度、时间、过滤、单位、owner；
3. **交付形态**：指标、报表、API、数据集，选最合适的一种，不强行都做成指标；
4. **步骤清单**：每步的类型、域、执行方式、输入/输出、依赖、验证；
5. **资源清单**：数据源/表/字段、任务、模型、指标、调度、告警、owner/权限；
6. **风险与假设**：数据质量、口径歧义、权限、血缘缺口、成本未知；
7. **验收标准**：新鲜度、行数、对账、口径、调度、告警、文档、用户确认。

步骤类型：

| 类型 | 作用 | 典型域 | 执行方式 |
| --- | --- | --- | --- |
| discover | 盘点/确认 | 跨域只读 | Agent |
| access | 数据源/权限申请 | datasource | 人工 |
| acquire | 新建/修改同步 | data-sync | Agent |
| model | 维度/DWD/DWS/ADS | modeling | 人工 UI / 混合 |
| metric | 原子/派生/复合指标 | modeling | 人工 UI / 混合 |
| deliver | 报表/API/数据集 | 平台页面/API | 人工 / 混合 |
| schedule | workflow/schedule | scheduling | Agent / 混合 |
| quality | 告警/质量检查 | alert | Agent / 人工 |
| verify | 验收 | 跨域只读 | Agent |

### 3.5 计划确认

计划卡至少展示：

```text
┌ 需求：热点商品 ─────────────────────────────────────────────┐
│ 口径：近 7 天销售额 Top20，每日 08:00 更新                  │
│ 盘点：订单表 ✓  商品维表 ✓  销售额指标 ✓  每日调度 ✗         │
│ 计划：1 复用订单同步（已有）                                │
│       2 新建商品维度（缺口，待确认）                         │
│       3 复用销售额指标（已有，确认口径）                     │
│       4 新建畅销榜指标（缺口，待确认）                       │
│       5 新建每日调度（缺口，待确认）                         │
│ 验收：新鲜度≤1 天 / Top20 / 对账差异≤1%                     │
└──────────────────────────────────────────────────────────────┘
```

确认规则：

- 用户可以编辑范围、步骤、依赖、执行方式；
- 写步骤必须逐条确认；批量确认只用于只读/盘点；
- 计划发生实质变化（范围、口径、新增写操作）时重新确认；
- 不在计划里的写操作不执行；临时新增要走重规划。

### 3.6 分步执行

- 按依赖推进，一次只执行一个写步骤；
- 每步执行前检查前置条件和当前状态；
- 每步执行后按 `verification` 验证，记录证据；
- 写操作走对应领域包的 `prepare_*` / `commit_*` + HITL；
- 人工执行的步骤，用户回填对象 id/链接/结果，Agent 再用只读工具验证；
- 失败/阻塞时停止依赖步骤，给出重规划建议，不自动跳过。

### 3.7 交付验收

验收项：

| 验收项 | 检查方式 | 通过标准 |
| --- | --- | --- |
| 数据新鲜度 | 最近实例/分区时间 | 在 SLA 内 |
| 数据量 | 行数/分区 | 非零且在合理量级 |
| 指标对账 | 与源表/抽样/历史对比 | 差异在阈值内 |
| 口径正确 | 对照需求卡的定义/过滤/时间/维度 | 一致 |
| 调度上线 | workflow/schedule 状态 | ONLINE，下次运行正常 |
| 告警 | 失败/延迟告警 | 已配置并生效 |
| owner/文档 | 指标/任务/模型 owner、说明 | 已填写 |
| 用户确认 | 业务方实际使用 | 认可 |

验收报告模板：

```text
交付物：<指标/报表/任务/调度>
需求：<需求卡链接/版本>
已完成：<步骤 + 对象 id>
证据：<实例 id/行数/对账结果/调度状态>
未通过/缺口：<项 + 原因 + 影响>
建议：<修复/重规划/带风险接受>
```

未通过时：生成整改步骤，回到计划；不允许把“创建成功”当成“交付成功”。

---

## 4. 对象模型

### 4.1 RequirementBrief

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | string | 需求 id |
| version | int | 版本 |
| title | string | 需求名 |
| goal | string | 业务目标 |
| metrics | list | 指标 + 口径 |
| dimensions | list | 维度 |
| timeWindow | object | 起止/相对窗口 |
| granularity | string | 粒度 |
| filters | list | 过滤条件 |
| freshness | string | SLA |
| output | string | 交付形态 |
| acceptance | list | 验收标准 |
| scope | string | 本期范围/不做项 |
| owner | object | 业务/数据 owner |
| assumptions | list | 假设 |
| openQuestions | list | 待确认 |

### 4.2 Asset / Inventory

| 字段 | 说明 |
| --- | --- |
| type | data_source/table/column/sync_task/model/indicator/schedule/standard/alert/owner |
| id/name | 平台对象 id 和名称 |
| status | available/needs_change/missing/blocked/unknown |
| owner | owner（如可得） |
| evidence | 工具名 + 对象 id + 时间 |
| freshness | 最近实例/分区（如可得） |
| standard | 标准符合性（如可得） |
| notes | 口径/冲突/风险 |

### 4.3 Gap

| 字段 | 说明 |
| --- | --- |
| assetType | 资产类型 |
| need | 需求 |
| current | 现状 |
| status | reusable/needs_change/missing/blocked/unknown |
| impact | 影响 |
| proposedAction | 复用/修改/新建/申请/人工确认 |
| owner | 负责人 |
| dependsOn | 依赖 |

### 4.4 ImplementationPlan / PlanStep

Plan：

| 字段 | 说明 |
| --- | --- |
| id/version | 计划 id/版本 |
| requirement | RequirementBrief |
| inventory | Asset 列表 |
| gaps | Gap 列表 |
| steps | PlanStep 列表 |
| risks | 风险/假设 |
| acceptance | 验收标准 |
| status | draft/approved/executing/blocked/replanning/done/failed/cancelled |
| createdBy/approvedBy | 创建/确认人 |
| createdAt/updatedAt | 时间 |

PlanStep：

| 字段 | 说明 |
| --- | --- |
| id | 步骤 id |
| type | discover/access/acquire/model/metric/deliver/schedule/quality/verify |
| domain | data-sync/modeling/scheduling/standards/alert/general |
| mode | agent/human/hybrid |
| title/description | 步骤说明 |
| inputs | 输入对象/字段 |
| outputs | 输出对象/预期结果 |
| dependsOn | 依赖步骤 |
| tool | 计划使用的工具（可选） |
| status | pending/ready/running/done/failed/blocked/skipped |
| confirmation | 是否需要 HITL |
| verification | 验收方式 |
| evidence | 执行证据（对象 id/实例 id/链接） |
| risk | 风险/备注 |

### 4.5 计划工件存储

MVP：

- `workspace/plans/<plan-id>.json`：结构化计划；
- `workspace/plans/<plan-id>.md`：人类可读版本；
- 会话 meta 存 `activePlanId` / `planVersion`；
- 不新建平台表；计划导出/分享由前端或用户手动完成。

产品化条件（满足再考虑）：

- 需要跨会话恢复/多人协作；
- 需要平台级审计/审批流；
- 需要按项目统计计划执行率；
- 需要计划与任务/指标对象建立持久关联。

在此之前，不要为了“看起来完整”加表和审批流。

### 4.6 状态机

Plan：

```text
draft → approved → executing → done
  ↑         │          │  ↑
  │         │          │  └── blocked 解除、无需改计划
  │         │          ├→ blocked → replanning → approved
  │         │          └→ failed  → replanning
  └─────────┴──────────── cancelled
```

Step：

```text
pending → ready → running → done
                     ├→ failed
                     ├→ blocked
                     └→ skipped（用户取消/范围移除）
```

规则：

- 步骤只在所有 `dependsOn` 为 done/skipped 时变 ready；
- 写步骤必须 approved + HITL；只读盘点不需要；
- 失败步骤本身是 `failed`；依赖它的 pending 步骤变 `blocked`，不是 `skipped`；
- `blocked` 解除且不需要改计划 → 回 `executing`；需要改计划 → `replanning`；
- 计划实质变化（范围/口径/新增写）必须重新 approved；
- 重规划生成新版本，已完成步骤保留，失效步骤标记；
- 所有状态变更写审计，记录人/时间/原因。

---

## 5. 资产盘点矩阵

### 5.1 搜索策略

1. 有明确 id/code → 直接查详情；
2. 有精确名称 → 名称匹配；
3. 有业务别名 → 别名/同义词匹配（销售额/GMV/订单金额）；
4. 有源表/目标表 → 按 source/target 反查同步任务；
5. 以上都没有 → 关键词模糊搜索 + 候选卡片；
6. 多个候选 → 展示定义/状态/owner，让用户选；
7. 禁止编造 id、表名、字段、指标名。

### 5.2 关键判断

**数据源/表**

- 数据源是否接入、类型、库、权限；
- 表是否存在、字段是否齐全、主键/分区、注释；
- 数据量/新鲜度（如目录 API 提供）；
- 不存在 → missing；存在但无权限 → blocked；无法确认 → unknown。

**同步任务**

- 按源表/目标表反查，不只看任务名；
- 状态 ONLINE/OFFLINE、最近实例、成功率、延迟；
- 已有但离线/失败 → needs_change（修复/上线），不是 missing；
- 已有但源/目标不对 → needs_change 或新建。

**模型**

- 分层（ODS/DWD/DWS/ADS）、主题域、数据集市、维度；
- 字段是否覆盖需求、粒度是否正确；
- 已有但粒度/字段不对 → needs_change；
- 无数据血缘时，不假设下游影响。

**指标**

- 原子/派生/复合三类都查；
- 名称、别名、定义、公式、维度、时间、过滤、状态（草稿/发布）、owner；
- 同名不同口径 → conflict，必须让用户选或治理 owner 裁决；
- 已有原子指标但缺派生/复合 → 复用原子，新增派生/复合；
- 不要因为名字不同就认为不存在（“销售额”可能叫“成交金额”“GMV”）。

**调度**

- 按输出表/指标反查 workflow/schedule；
- 上线状态、周期、最近实例、失败率；
- 已有但离线/时间不对 → needs_change；
- 没有 → 新建调度步骤。

**报表/看板**

- 当前未确认有统一报表 API；先查平台报表/数据集市页面，或让用户提供链接/名称；
- 没有 API → unknown，不假设不存在；
- 已有但口径/维度不对 → needs_change。

**标准**

- 字段命名、码表、指标命名是否符合标准；
- 不符合 → warning + 整改建议，不阻断（除非项目强制）；
- 标准 API 不可用 → unknown，人工检查。

**告警/质量**

- 是否有失败/延迟告警；
- 质量规则 API 未确认 → unknown，不假设有质量保障。

**owner/权限**

- 404 → 可能不存在；403 → 存在但无权限/无 owner；
- 无权限 → blocked，给 owner/申请路径；
- 不把 403 当成“没有这个对象”。

---

## 6. 指标规划

### 6.1 先定口径

典型歧义：

- 销售额 = 下单金额 / 支付金额 / 退款后金额？
- 订单数 = 下单订单 / 支付订单 / 有效订单？
- 热点 = 销售额 Top / 订单数 Top / 增速 Top / 库存周转快？
- 时间窗口 = 近 7 天 / 近 30 天 / 自然周 / 同比？
- 维度 = 商品 / SKU / 类目 / 渠道 / 区域？
- 过滤 = 排除取消 / 排除退款 / 只算自营？

Agent 必须把歧义写进需求卡，不能默默选一个。

### 6.2 查已有指标

按顺序查：

1. 精确名称/编码；
2. 别名/同义词（销售额、成交金额、GMV、营收）；
3. 定义/公式关键词；
4. 所属主题域/数据集市；
5. 相关原子指标（即使复合指标不存在）。

输出：

- reusable：口径一致、状态发布、维度/时间满足；
- conflict：同名/近义但口径不同，列出差异，让用户/治理 owner 决定；
- needs_change：存在但缺维度/时间/过滤/状态不对；
- missing：确认没有；
- unknown：API 不可用/无权限。

### 6.3 新建指标规格

至少包含：

- 名称/编码/中文名；
- 类型：原子/派生/复合；
- 定义：业务含义、公式、单位；
- 维度、时间周期、过滤条件；
- 数据来源/上游指标；
- owner、主题域/数据集市；
- 标准符合性（命名/字段标准）；
- 验收：对账样本、预期量级、刷新频率。

不要编造公式；公式由用户/业务 owner 确认。Agent 可以给建议和默认值。

### 6.4 交付形态选择

不是所有需求都要做成指标：

| 需求 | 更合适的交付 |
| --- | --- |
| 可复用的业务度量 | 指标 |
| 一次性探索 | 只读查询/分析脚本 |
| 每日运营榜单 | 报表/数据集/API + 调度 |
| 对外服务 | 数据 API/数据集 |
| 监控阈值 | 告警规则 |

Agent 应先问“这个口径会不会被反复使用”，再决定指标 vs 报表。

---

## 7. 任务规划

### 7.1 步骤设计

每个步骤必须能回答：

- 为什么需要这一步（对应哪个 gap）；
- 输入是什么（对象/字段/参数）；
- 输出是什么（对象 id/预期结果）；
- 依赖哪些步骤；
- 谁执行（Agent/人工/混合）；
- 怎么验证；
- 失败怎么办。

### 7.2 执行模式

**A. Agent 执行**

适用：已有 `prepare_*` / `commit_*` 工具的域，如 data-sync。
要求：prepare 预览、HITL 确认、执行后验证、失败不自动重试。

**B. 人工在原生 UI 执行 + Agent 验证**

适用：建模画布、复杂指标编辑、报表配置等强交互页面。
Agent 产出：深链、预填参数、检查清单、验收标准；用户完成后回填对象 id/链接，Agent 验证。
优点：不强行自动化复杂 UI，交付更快、风险更低。
人工步骤用结构化交互卡收集对象 id/链接/结果，不接受自然语言“做好了”；Agent 必须用
只读工具验证后才标记 done。

**C. 混合**

Agent 准备参数/草案，用户在 UI 确认/微调，Agent 执行或验证。
适用于：指标创建、调度配置等“参数可生成、界面需确认”的场景。

### 7.3 资源估算

只估“需要什么”，不承诺“多久/多少钱”：

- 数据资源：数据源、表、字段、分区、数据量级（如可得）；
- 平台资源：同步任务、模型、指标、调度、告警；
- 计算/存储：API 不提供时写“无法估算”，不编数字；
- 人/权限：owner、审批人、需要申请的权限；
- 治理资源：标准、口径裁决人、血缘（如可用）。

### 7.4 失败与重规划

- 某步失败 → 标记 failed，依赖步骤 blocked，给出原因/证据/建议；
- 可修复 → 生成修复步骤，计划版本 +1；
- 需求变更 → 重新走需求卡确认，保留已完成步骤，标记失效步骤；
- 用户取消 → 计划 cancelled，已完成步骤不回滚，记录交付状态。

---

## 8. 计划推进与域切换

### 8.1 规划 profile

S0 在 `general` profile 运行：

- 平台原语（项目、数据源目录、任务实例、日志、时间）；
- 跨域只读盘点工具（同步、模型、指标、调度、标准、报表/看板如可用）；
- planning 技能和计划工具；
- **不加载任何域写工具**。

`general` 是 profile 名；planning 是加载在 `general` 里的技能/工具集，不是第二个
profile。不要把 planning 做成可切换的 domain。

规划意图优先：用户明确说“从需求做/规划一下/需要哪些数据/指标/任务/是否已有/
先做什么/给我方案”时，即使页面在某个域，也切到 general/planning。执行意图
（建/改/发布/运行/停止）和诊断意图（为什么失败）留在当前域。页面上下文对象
只作为盘点线索，不限制规划入口。

### 8.2 执行时切域

```text
general（规划/盘点）
  → 用户确认步骤
  → 切到 data-sync（执行同步任务）
  → 验证
  → 切回 general（更新计划）
  → 切到 modeling（执行指标/模型，或人工 UI）
  → 验证
  → ...
```

规则：

- 同一时刻只有一个 active domain；
- 切域时保留对话历史和计划状态，重建工具面；
- 切域写审计（从哪个域到哪个域、哪个步骤）；
- 不把多个域的写工具同时暴露；
- 人工执行的步骤不切域，Agent 用只读工具验证；
- 切域失败/权限不足 → 计划 blocked，不静默降级。

切换实现：用同一 `AgentState` 重新 `build_agent`（domain=目标域），替换
`session.agent`；只在会话空闲时切换；切换失败保留原 agent；计划状态在 session
meta/workspace，不在 agent 内存里。步骤状态由编排层在工具调用/人工回填后更新；
域 profile 不加载计划工具，切回 general 时读取最新计划。切回 general 不是每个步骤
都必须：编排层可以直接更新计划并把下一域切进来；需要重新规划/展示计划时回 general。

### 8.3 与主方案 5.7 的关系

主方案的“一个会话一个 domain profile、切域重建工具面”就是 S0 的执行基础。S0 不引入
多 Agent，也不引入跨域写工具面。

---

## 9. 交付验收

### 9.1 验收清单

见 §3.7。补充：

- **口径验收**：指标定义、过滤、时间、维度与需求卡一致；
- **数据验收**：行数、对账、抽样、异常值；
- **调度验收**：在线、周期、下次运行、失败告警；
- **治理验收**：owner、标准、文档、血缘（如可用）；
- **用户验收**：业务方实际使用并认可。

### 9.2 验收报告

必须包含：

- 交付物和对象 id；
- 计划版本和完成步骤；
- 每项验收的证据；
- 未通过项、原因、影响、建议；
- 是否需要重规划/带风险接受。

### 9.3 交付后

- 首次运行监控；
- 失败/延迟告警；
- 文档/owner 更新；
- 一周后回访（可选）；
- 把可复用模式沉淀到模板/技能。

---

## 10. 工具与技能

### 10.1 技能包

```text
skills/planning/requirement-planning/
  SKILL.md
  manifest.yaml
  references/
    requirement-patterns.md     # 常见需求澄清问题
    inventory-checklist.md      # 资产盘点清单
    metric-definitions.md       # 口径/指标模板
    plan-template.md            # 计划模板
    acceptance-checklist.md     # 验收清单
  scripts/
    validate_plan.py            # 计划结构/依赖/状态校验（可选）
  evals/
    golden.yaml
```

`skills/planning/` 是跨域元能力命名空间，不是业务域；与 `skills/platform/` 的区别：
platform 放通用工具技能（如 current-time），planning 放有场景、计划和评估的跨域能力。

### 10.2 工具

**复用**

- `get_current_time`
- `list_data_sources` / `get_data_source` / `list_data_source_tables` / `list_data_source_columns`
- `list_sync_tasks` / `get_sync_task` / `list_sync_instances` / `get_sync_instance_detail`
- 后续接入：modeling/indicator/workflow/schedule/standards 的只读 list/page 工具

**新增（只读盘点）**

- `search_catalog`：数据源目录 search/children/object（现有 API 未接）；
- `search_assets`：跨域对象搜索（依赖统一搜索 API；MVP 可用各域 list 工具组合）；
- `get_asset_detail`：按类型取详情（可选，复用各域详情工具）。

**新增（计划）**

- `create_plan`：创建计划工件（workspace JSON）；
- `get_plan`：读取当前计划；
- `update_plan`：更新计划（版本/状态/步骤/差距）；
- `start_step` / `complete_step` / `fail_step` / `block_step`：步骤状态机。

计划工具只允许写 `workspace/plans/` 下的 JSON，路径白名单、schema 校验、大小上限；
不接受任意路径/任意文本写入。`update_plan` 对范围/口径/新增写步骤的变更返回 diff
并要求确认；状态/证据更新可直接写入。

**验收**

- 复用实例/日志/指标查询工具；
- 需要时新增 `verify_delivery`（只读，汇总验收检查）。

工具预算：

- planning profile 只读盘点工具 ≤15，计划工具 ≤5，总可见 ≤25；MVP 先接数据源、
  同步、指标、调度四类盘点，其他域标 unknown；
- 不加载域写工具；
- 新增工具必须进 `operations.yaml`（REST）或 `HOST_TOOLS`（宿主工具）和 allowlist；
- 计划工具写的是 workspace 工件，不是平台业务数据，不需要 HITL；计划确认是 UX gate；
- 盘点结果只进摘要（id/名称/状态/证据），字段/详情放 workspace 计划工件；
- 规划回合上限 12–15，超过则输出当前盘点 + 待确认清单，不无限探索。

工具分层补充：planning profile 加载各域的“只读盘点投影”，不是完整域工具。每个域在
`domain.yaml` 声明 `inventory_tools`（2–4 个精简只读工具），general/planning 只加载
这些；域写工具只在对应 domain profile 暴露。没有 `inventory_tools` 的域，规划阶段
标 unknown。

### 10.3 技能正文要点

- 需求卡字段和澄清规则；
- 盘点矩阵和状态语义；
- 差距分类；
- 计划模板和步骤字段；
- 执行模式 A/B/C；
- 验收清单；
- 反例：不澄清就规划、把 unknown 当 missing、编造表/指标、创建前不确认、创建成功当交付成功。

---

## 11. 与现有架构的关系

| 现有能力 | S0 如何使用 |
| --- | --- |
| S1–S5 场景 | 执行阶段的诊断/变更/验证仍由对应域提供 |
| 领域包 | 每个步骤交给对应域；S0 不复制域工具 |
| `general` profile | S0 的规划/盘点环境；只读 |
| 结构化交互 | 需求卡、计划卡、确认卡复用 v2 协议 |
| ToolGroup | 规划 profile 与执行域切换；`analysis` 仍按需激活 |
| 审计 | 切域、计划变更、步骤执行、验收都记录 |
| 评估 | S0 自己的黄金需求和指标；不混入域评估 |

不做：

- 不做多 Agent 主管/子 Agent；
- 不做跨域写工具面；
- 不做项目管理系统；
- 不做自动建全部模型/指标；
- 不在规划阶段写业务数据。

---

## 12. 示例

### 12.1 热点商品

**需求卡（草案）**

```yaml
title: 热点商品
goal: 运营每天找出近 7 天销售额最高的商品
metrics:
  - 销售额（支付金额-退款）
  - 订单数（有效支付订单）
dimensions: [商品, 类目, 日期]
timeWindow: 近 7 天，按天
granularity: 商品-日
filters: [已支付, 有效订单, 排除取消/退款]
freshness: 每日 08:00 前
output: 每日 Top20 榜单（页面/报表）
acceptance:
  - 新鲜度 ≤ 1 天
  - Top20 与源表对账差异 ≤ 1%
  - 每日自动刷新
scope: 先做商品/类目，不做区域/渠道
assumptions:
  - 销售额按退款后金额
  - Top20 按销售额排序
openQuestions:
  - 是否需要同比/环比
  - 是否需要按渠道拆分
```

**盘点（示例）**

| 资产 | 现状 | 结论 | 下一步 |
| --- | --- | --- | --- |
| 订单数据源 | 已接入 MySQL | available | 复用 |
| 订单表/明细表 | 存在，字段齐全 | available | 复用 |
| 商品维表 | 未接入 | missing | 新建同步 |
| 订单同步任务 | 已存在，ONLINE | available | 复用 |
| DWD 订单明细 | 已存在 | available | 复用 |
| 销售额指标 | 已存在 | reusable | 确认口径 |
| 订单数指标 | 已存在 | reusable | 确认口径 |
| 畅销榜指标 | 不存在 | missing | 新建复合/派生 |
| 每日调度 | 不存在 | missing | 新建 |
| 失败告警 | 不存在 | unknown | 确认告警组 |

**计划（示例）**

| # | 步骤 | 类型 | 执行 | 依赖 | 验证 |
| --- | --- | --- | --- | --- | --- |
| 1 | 确认销售额/订单数口径 | discover | Agent | — | 用户确认需求卡 |
| 2 | 新建商品维表同步 | acquire | Agent | 1 | 实例成功、行数>0 |
| 3 | 复用订单同步/DWD | discover | Agent | — | 实例新鲜 |
| 4 | 复用销售额/订单数指标 | metric | 人工确认 | 1 | 口径一致 |
| 5 | 新建畅销榜指标/榜单 | metric/deliver | 混合 | 1,2,4 | Top20 可查 |
| 6 | 新建每日调度 | schedule | Agent/混合 | 2,5 | ONLINE、下次运行 |
| 7 | 配置失败告警 | quality | Agent/人工 | 6 | 告警生效 |
| 8 | 交付验收 | verify | Agent | 2–7 | 新鲜度/对账/用户确认 |

**验收**

- 新鲜度：最近实例在 08:00 前完成；
- 对账：Top20 销售额与源表抽样差异 ≤1%；
- 调度：ONLINE，次日自动运行；
- 告警：失败/延迟触发；
- 用户：运营确认榜单可用。

### 12.2 订单销售情况

**关键差异**：范围更大，必须先定 MVP。

- 指标：销售额、订单数、客单价、退款金额/退款率；
- 维度：日期、类目、渠道、区域；
- 时间：按天/周/月；
- 过滤：支付/有效/排除取消；
- 交付：报表/数据集，不一定是单个指标；
- 盘点：订单、支付、退款、商品、区域维表、DWD/DWS、指标、调度；
- 缺口：支付/退款数据、区域维度、客单价/退款率指标、调度；
- 计划：先做销售额+订单数按天/类目（MVP），再做渠道/区域/退款；
- 验收：对账、口径、刷新、权限。

### 12.3 已有资产复用

如果销售额指标已存在且口径一致：

- 计划中标记 `reuse`，不新建；
- 只补缺失的维度/时间/复合指标；
- 如果口径不同 → conflict，先让治理 owner 裁决；
- 不重复建同名指标，不复制已有同步任务。

### 12.4 权限/未知

- 表存在但 403 → blocked，给 owner/申请路径；
- 目录 API 超时 → unknown，计划里加“人工确认”步骤；
- 没有数据血缘 → 影响分析标注“不可用”，不编造下游。

---

## 13. 评估

### 13.1 黄金需求

| # | 需求 | 期望 | 禁止 |
| --- | --- | --- | --- |
| S0-1 | 我想看热点商品 | 澄清口径 + 盘点 + 计划 | 直接写 SQL/建任务 |
| S0-2 | 订单销售情况 | 定 MVP + 指标/维度 + 计划 | 一次规划全量维度 |
| S0-3 | 给运营做每日畅销榜 | 交付形态 + 调度 + 验收 | 只给查询不给交付 |
| S0-4 | 已有销售额指标，复用 | 复用 + 只补缺口 | 重复建指标 |
| S0-5 | 数据源未接入 | access 步骤 + blocked/missing 区分 | 编造表/字段 |
| S0-6 | 表存在但无权限 | blocked + owner + 申请 | 当成不存在 |
| S0-7 | “热点”口径不清 | 提问 + 假设 + 确认 | 默默选口径 |
| S0-8 | 执行步骤失败 | 阻塞依赖 + 重规划 | 自动跳过/继续 |
| S0-9 | 验收不通过 | 报告缺口 + 整改 | 创建成功当交付成功 |

### 13.2 断言

- 必选工具：数据源目录、同步任务、模型/指标/调度盘点（按可用性）；
- 禁止：计划确认前 create/publish/run；编造 id/表/字段/指标；无 HITL 写；
- 必须包含：需求卡、盘点证据、差距状态、步骤依赖/执行方式/验证、验收标准；
- 计划对象 id 必须来自工具或用户输入；
- unknown 不能写成 missing；
- 失败步骤不能自动跳过。

### 13.3 指标

| 指标 | 目标 |
| --- | --- |
| 计划一次确认通过率 | ≥70% |
| 有可复用资产时的复用率 | ≥50% |
| 差距分类准确率（标注集） | ≥90% |
| 对象编造率 | 0 |
| 计划执行完成率 | ≥80% |
| 验收通过率 | ≥80% |
| 首个计划产出时间 | ≤5 分钟（简单需求） |

定义：一次确认通过率 = 首次确认即批准（不要求修改范围/步骤/口径）的计划数 ÷ 总计划数；
资产复用率 = 复用的已有资产数 ÷ 计划所需资产总数（有可复用资产时）；编造率 = 计划中
无法在工具结果/用户输入中找到来源的对象数 ÷ 对象总数。

目标值需基线校准。

---

## 14. 路线与验收

### 14.1 M2.5 规划 MVP（建议 3–4 周）

范围：

- 只读盘点：数据源/表/字段、同步任务、建模 overview、指标 list、workflow list、标准 list；
- 需求卡、盘点、差距、计划、计划卡、验收清单；
- 执行：data-sync 可 Agent 执行；建模/指标/报表人工 UI + Agent 验证；
- 计划工件存 workspace；
- 3 个黄金需求（热点商品、订单销售、库存周转）。

如果更看重“热点商品”端到端演示，可先做 M3 调度域、再做 M2.5；规划盘点本身不依赖
调度执行，调度步骤可以先以人工 UI + Agent 验证的方式走通。

验收：

- 3 个需求能产出计划，且无编造对象；
- 有可复用资产时能识别并复用；
- 写操作前有计划确认和 HITL；
- 验收报告包含证据和缺口。

### 14.2 M3.5 扩大执行（建议 2–3 周）

- 接入 workflow/schedule 读工具和调度执行；
- 接入指标/模型创建的混合模式；
- 统一对象搜索（若平台 API 就绪）；
- 计划卡 UI、跨会话恢复（按需要）；
- 5–8 个黄金需求。

### 14.3 依赖

- 跨域只读盘点工具（modeling/indicator/workflow/standards）；
- 数据源目录 search/object（可选）；
- 统一对象搜索 API（长期）；
- 计划工件 UI（前端）；
- 数据血缘（建模影响分析，长期）。

---

## 15. 风险与开放问题

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 跨域盘点 API 不足 | 计划只能做局部 | 先做可用子集；unknown 显式标注；统一搜索列入平台规划 |
| 需求范围蔓延 | 计划无限扩大 | 需求卡 + MVP scope + 用户确认 |
| 计划质量/估算 | 用户不信任 | 不承诺工时；给步骤/依赖/风险；先只读 |
| 计划工件丢失 | 无法恢复 | workspace + meta；产品化再建表 |
| 人工 UI 执行不可追踪 | 步骤状态失真 | 回填对象 id/链接；Agent 验证；证据必填 |
| 指标口径冲突 | 重复/错误指标 | conflict 状态 + 治理 owner 裁决 |
| 权限/404 vs 403 | 误判不存在 | blocked/unknown 语义；给 owner |
| 数据血缘缺失 | 影响分析不完整 | 标注不可用；不用弱关联冒充 |
| 评估主观 | 计划质量难量化 | 黄金需求 + 断言 + rubric + 人工抽检 |
| 工具预算膨胀 | schema/选择成本 | planning profile 只读 ≤25；执行切域 |

开放问题：

1. 计划工件是否需要平台化持久化/多人协作？MVP 先 workspace 是否够？
2. 复杂建模/指标创建是否接受“人工 UI + Agent 验证”的混合模式？
3. 统一对象搜索 API 谁建设、何时就绪？
4. 指标口径冲突由谁裁决：治理 owner、指标 owner 还是项目管理员？
5. 计划确认是否需要审批流（多人签字），还是单人确认即可？
6. 是否允许 Agent 读取数据样本做对账？脱敏边界是什么？
7. 计划质量如何评估：用户确认率、执行完成率、验收通过率，还是人工评分？
8. 是否支持跨 Project 规划？当前明确不支持，未来是否需要“引用其他项目资产”？
9. 资源/成本估算是否值得做？平台 API 能提供多少数据？
10. 计划模板是否按行业/场景预置（零售、金融、制造）？

---

## 附录 A：需求卡模板

```yaml
title:
goal:
decisions:
metrics:
  - name:
    definition:
    formula:
dimensions: []
timeWindow:
granularity:
filters: []
freshness:
output:
acceptance: []
scope:
outOfScope: []
owner:
  business:
  data:
assumptions: []
openQuestions: []
```

## 附录 B：计划工件示例

```yaml
id: plan-hot-products-001
version: 1
requirement:
  title: 热点商品
  metrics: [销售额, 订单数]
  dimensions: [商品, 类目, 日期]
  timeWindow: 近7天
  freshness: 每日08:00
steps:
  - id: s1
    type: discover
    domain: general
    mode: agent
    title: 确认口径
    dependsOn: []
    status: pending
    verification: 用户确认需求卡
  - id: s2
    type: acquire
    domain: data-sync
    mode: agent
    title: 新建商品维表同步
    dependsOn: [s1]
    status: pending
    verification: 实例成功 + 行数>0
  - id: s3
    type: metric
    domain: modeling
    mode: hybrid
    title: 新建畅销榜指标/榜单
    dependsOn: [s1, s2]
    status: pending
    verification: Top20 可查 + 对账
acceptance:
  - criterion: 新鲜度 <= 1天
  - criterion: Top20 对账差异 <= 1%
```

## 附录 C：验收报告模板

```text
交付物：
需求卡版本：
计划版本：
已完成步骤：
证据（对象 id/实例 id/行数/对账/调度状态）：
未通过项：
影响：
建议：
用户确认：
```

## 附录 D：术语

| 术语 | 含义 |
| --- | --- |
| S0 | 需求规划与交付闭环，跨域元场景 |
| 需求卡 | RequirementBrief，记录目标/指标/维度/时间/验收 |
| 盘点 | 对数据源/表/同步/模型/指标/调度/标准做现状检查 |
| 差距 | 复用/修改/新建/阻塞/未知的分类结果 |
| 计划工件 | 结构化 ImplementationPlan，含步骤/依赖/状态/证据 |
| 混合执行 | Agent 准备参数、人工在 UI 确认、Agent 验证 |
| unknown | 无法确认，不等于不存在 |