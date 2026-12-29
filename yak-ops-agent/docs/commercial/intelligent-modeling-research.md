# 智能建模外部调研：需求 → 完整模型设计

Status: 商业版预研/调研

Last updated: 2026-12-28

Scope: 只调研“业务需求 → 完整模型设计/语义模型”的产品与工程实践；**不含任务开发、调度执行**。
目的：判断“智能建模 v0（只出设计，不建任务）”这个方向是否成立，以及应该从哪些方面入手。

结论先行：

1. 这个方向成立，而且商业产品的核心产物也不是“设计文档”，而是**可校验的结构化模型**（实体、维度、事实、指标、关系、DDL/契约）。
2. 成熟产品普遍是**Catalog/语义层先行 + 人工确认**，不是让模型直接生成并上线任务。
3. 最值得抄的不是某个 AI 功能，而是四件事：**先盘点再设计、业务过程/粒度驱动、指标口径唯一、变更先出 diff**。
4. 任务开发（同步/调度）在 Dataphin 这类产品里是“模型发布后自动生成”的下一阶段；我们现在主动切在它之前，边界是合理的。
5. 你的平台已经有建模资产（业务过程、主题域、分层、维度、原子/派生/复合指标），所以 v0 应该做**复用优先的建模设计**，而不是纯文本生成。

---

## 1. 调研范围与方法

看了三类对象：

- **商业数据平台**：Snowflake、Databricks、Microsoft Fabric、阿里云 Dataphin/DataWorks；
- **开源建模/语义层**：dbt（Semantic Layer / MetricFlow）、SQLMesh；
- **方法论与治理标准**：Kimball 四步法与总线矩阵、Open Data Contract Standard、DataHub。

关注五个问题：

1. 输入是什么（自然语言、表、已有模型、指标）？
2. 中间产物是什么（语义模型、逻辑模型、物理模型、DDL、契约）？
3. AI 做到哪一步（建议/生成/创建/发布）？
4. 哪些环节强制人工确认？
5. 怎么验证（schema、口径、关系、质量）？

---

## 2. 外部产品/项目怎么做

### 2.1 核心产物是语义/逻辑模型，不是文档

**Snowflake Semantic Views**

- 把逻辑对象和物理表分开：逻辑表、关系（join key）、facts（行级数值）、metrics（聚合 KPI）、dimensions（分类/时间）。
- 支持 AI 向导、可视化 Semantic Studio、SQL `CREATE SEMANTIC VIEW` 三种创建方式。
- 有专门的校验机制和元数据视图（`SEMANTIC_VIEWS`、`SEMANTIC_DIMENSIONS`、`SEMANTIC_METRICS` 等）。
- 价值点：同一套指标定义同时服务自然语言 Agent、BI 和 SQL，避免报表各算各的。

**dbt Semantic Models / MetricFlow**

- 语义模型与 dbt 物理模型 1:1，YAML 就近维护；
- `entities` 分 primary/unique/foreign/natural，作为 join 图边；
- `dimensions` 只分 categorical/time，time 必须有 granularity；
- simple metric = 聚合 + 表达式，ratio/derived 依赖其他 metric；
- 查询时自动拼 join，指标有唯一命名空间。

**对我们的启示**：智能建模的输出应该是 `model.json`（可校验、可 diff、可生成 DDL/文档），Markdown 只是展示层。

### 2.2 方法论被固化成流程和检查表

**Kimball 四步法**

1. 选业务过程；
2. 声明粒度；
3. 列维度；
4. 列事实/度量。

之后才做表名、字段名、样例值、业务规则，并要求治理角色参与确认。

**Kimball 总线矩阵**

- 行 = 业务过程，列 = 一致性维度，格子 = 该过程是否关联该维度；
- 扫行检查维度是否齐全，扫列发现可复用的一致性维度；
- 详细版把每行展开成事实表/OLAP cube，记录 grain 和 fact list。

**Dataphin 规范建模**

- 基于 OneData：业务板块 → 数据域 → 业务过程 → 维度/原子指标/业务限定/时间周期 → 派生指标；
- 先做规范定义，再做可视化建模；模型发布后可自动生成物理代码和调度任务；
- 有资产地图、待发布列表、人工发布 gate。

**对我们的启示**：不要把“建模”做成自由发挥的 DDL 生成；先把业务过程、粒度、维度、事实、指标口径固定成检查表，再让模型填。

### 2.3 复用优先：先盘点，再设计

- **Dataphin**：资产清单自动采集元数据，形成资产地图；建模前能看到已有资产分布。
- **Databricks Genie**：数据团队先配置 trusted datasets、metrics、business rules 和 verified answers，业务用户再消费。
- **DataHub / OpenMetadata**：统一搜索、lineage、ownership、contracts、quality signals，作为建模和消费的共同目录。

**对我们的启示**：智能建模 v0 必须先查：
- 数据源/表/字段是否存在；
- 已有同步任务是否覆盖该表（只作为“数据可用”证据，不创建任务）；
- 已有业务过程/主题域/分层/维度/指标，能否复用；
- 查不到标 `unknown`，不能当 `missing`。

### 2.4 AI 的边界：建议 + 人工确认，而不是自动上线

- **Microsoft Fabric Copilot**：只用表名、列名、主外键元数据生成 T-SQL，**不读表内数据**；明确要求人工 review；不能 undo，不能改已有查询。
- **阿里云 DataWorks Copilot**：定位是 SQL/Python/Notebook 编码助手，支持快捷找表和 `@` 挂载元数据；补全要按 Tab 采纳；文档没有承诺生成模型、指标或任务。
- **Databricks Genie**：builder 配置可信数据集/指标/规则，consumer 用自然语言问；`verified answers` 是质量杠杆，不是自动发布。
- **Dataphin**：规范定义和模型发布都有人工 gate；模型发布后才生成代码/调度。

**对我们的启示**：
- v0 只做“设计建议 + 校验 + 人工确认”，不写平台对象；
- 每个对象 ID、字段、指标必须带来源（工具 + 时间），零编造；
- 设计里明确 `assumptions` / `openQuestions` / `unknown`，不替用户拍口径。

### 2.5 变更先出 diff/plan，再执行

**SQLMesh Plan**

- Plan = 本地状态与目标环境的差异：新增/删除/直接修改/下游间接修改/缺失区间/影响日期；
- 区分 breaking / non-breaking，下游按最保守策略继承；
- Apply 前必须确认，backfill 区间明确；
- 不可逆/非幂等模型只能 preview。

**对我们的启示**：即使 v0 不写平台，也应该输出**设计 diff**：
- 复用哪些已有资产；
- 修改哪些（口径/字段/关系）；
- 新建哪些（维度/事实/指标/表）；
- 哪些是 breaking change（改口径、改粒度、删字段）；
- 哪些需要人工确认。

这比一段“方案说明”更容易 review，也为 v1 的创建/发布打基础。

### 2.6 治理信息随模型一起产出

**Open Data Contract Standard**

- 契约分节：schema、context、references、data quality、SLA、team/roles、servers、authoritative definitions、tags 等；
- 有 JSON Schema 伴生，标准优先；
- 适合把“需求验收标准”落成可检查的契约。

**DataHub**

- 搜索、lineage、ownership、PII、contracts、quality/assertions 一体；
- 模型不是孤立文件，而是目录里的一个可发现资产。

**对我们的启示**：模型设计包至少带：
- owner（业务/数据/定义负责人）；
- 质量规则（非空、唯一、枚举、范围、对账）；
- 新鲜度/SLA；
- 字段中文名/口径/单位；
- 来源与映射（源表 → 模型字段）；
- 已知缺口和风险。

---

## 3. 共性结论

1. **核心产物是结构化模型**：实体、关系、维度、事实、指标、DDL/契约；文档只是视图。
2. **先盘点再设计**：目录/资产地图是建模的前置条件，复用优先。
3. **方法论前置**：业务过程 → 粒度 → 维度 → 事实，先定口径再画表。
4. **指标是一等公民**：唯一口径、公式、依赖、时间粒度、单位、owner 必须显式。
5. **设计要可 diff、可校验**：schema、主外键、关系、指标依赖、命名、DDL 方言都要能验证。
6. **AI 是 copilot**：建议、生成草案、解释、校验；上线/发布/执行必须人工 gate。
7. **治理随模型走**：owner、SLA、质量规则、lineage、contract 不是事后补文档。
8. **任务开发是下一阶段**：Dataphin 等产品会在模型发布后生成代码/调度，但这是独立能力；我们当前切在它之前是合理的产品边界。

---

## 4. 对 Yak Ops 智能建模的建议

### 4.1 建议的产物包

```text
models/<design-id>/
  requirement.json     # 目标、指标、维度、时间、粒度、过滤、新鲜度、验收
  inventory.json       # 资产 + 状态 + 证据（tool/objectId/observedAt）+ owner
  model.json           # 总线矩阵、维度、事实、指标、物理表、映射
  contract.yaml        # owner、SLA、质量规则、字段口径（可选）
  design.md            # 人类可读的建模设计卡
  validation.json      # schema/关系/指标/DDL/命名校验结果 + 缺口
```

`model.json` 建议至少包含：

- `businessProcess`：业务过程、事件、粒度声明；
- `busMatrix`：过程 × 一致性维度；
- `dimensions`：字段、主键、SCD、来源、样例值；
- `facts`：粒度、度量、外键、分区；
- `metrics`：原子/派生/复合，口径、公式、时间粒度、单位、依赖；
- `physical`：分层（ODS/DWD/DWS/ADS）、表名、字段类型、分区；
- `mappings`：源表/字段 → 模型字段；
- `quality`：非空/唯一/枚举/范围/对账；
- `assumptions` / `openQuestions` / `gaps`。

### 4.2 建议的 v0 流程（只读）

```text
需求澄清（≤5 个阻塞问题）
  → 资产盘点（数据源/表/字段、同步覆盖、已有业务过程/域/分层/维度/指标）
  → 设计（业务过程 → 粒度 → 维度 → 事实 → 指标 → 物理表 → 映射）
  → 校验（schema、主外键、关系、指标依赖、命名、DDL 方言）
  → 人工 review（确认/修改/补充假设）
  → 输出设计包（不写平台对象）
```

### 4.3 建议的校验规则（v0 必须有）

- 必填字段、枚举、类型；
- 主键/外键存在且类型兼容；
- 事实外键能关联到维度；
- 指标依赖存在、无环、粒度一致；
- 表名/字段名符合命名规范；
- DDL 能被目标方言解析（先 Doris，MySQL 可选）；
- 每个对象 ID 有 provenance（工具 + 时间）；
- `unknown` 与 `missing` 分开；
- breaking change 显式标注。

### 4.4 建议的评估指标

| 指标 | 目标 |
| --- | --- |
| 需求要素覆盖率（指标/维度/粒度/验收） | 100% 或显式 unknown |
| 对象编造率 | 0 |
| 可复用资产识别率（有可复用资产时） | ≥50% |
| 模型 schema 校验通过率 | 100% |
| 人工修改率（字段/口径/关系） | 有基线后逐季下降 |
| 首个设计产出时间 | ≤5 分钟（简单需求） |
| 设计一次确认通过率 | ≥70% |

### 4.5 v0 明确不做

- 不建同步任务、不建调度、不执行、不做 task handoff；
- 不发布 DDL、不创建维度/指标对象；
- 不做计划状态机/审批流；
- 不生成“看起来完整”但无法校验的自由文本模型。

### 4.6 v1 再考虑

- 设计 diff + 人工确认后，在建模模块创建维度/指标（逐条 HITL）；
- Doris DDL 预览（只预览，不发布）；
- 复用建议从“列出已有资产”升级为“推荐复用/修改/新建”；
- 与数据契约/质量规则联动。

任务开发（同步/调度）保持独立，等智能建模稳定后再评估是否 handoff。

---

## 5. 开放问题

1. **逻辑 vs 物理深度**：v0 输出到逻辑模型 + DDL 草案，还是只到逻辑模型？建议前者，DDL 只做草案不发布。
2. **DDL 方言**：Doris 优先（平台已有 DDL 模块），MySQL 可选；需要确认。
3. **建模流派**：默认 Kimball 星型/总线矩阵；Data Vault/宽表作为可选模板，不混在默认流程里。
4. **产物存储**：workspace 文件 vs 项目级模型目录；v0 建议 workspace + 可导出。
5. **人工 review 形态**：当前没有计划卡 UI，先用 Markdown 设计卡 + 对话确认；后续再接结构化卡片。
6. **复用边界**：v0 只读已有建模资产；是否允许“复制已有维度/指标作为草案”需要确认。

---

## 6. 参考来源

| 来源 | 关键结论 |
| --- | --- |
| [Snowflake Semantic Views](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/semantic-model-spec) | 逻辑表/关系/facts/metrics/dimensions；多入口创建；有校验和元数据视图 |
| [dbt Semantic Models](https://docs.getdbt.com/docs/build/semantic-models) | 语义模型与物理模型 1:1；entity 类型；categorical/time 维度；simple/ratio/derived 指标 |
| [dbt Models](https://docs.getdbt.com/docs/build/models) | 文件即模型、项目即上下文、模型间引用、仓库内执行 |
| [Databricks Genie](https://docs.databricks.com/aws/en/genie/) | 可信数据集 + 指标 + 业务规则 + verified answers；builder/consumer 分离；Unity Catalog 治理 |
| [Microsoft Fabric Copilot](https://learn.microsoft.com/en-us/fabric/data-warehouse/copilot) | NL→SQL 只用 schema 元数据；人工 review；不能 undo/改已有查询 |
| [阿里云 DataWorks Copilot](https://help.aliyun.com/zh/dataworks/user-guide/dataworks-copilot) | 编码助手 + 快捷找表 + `@` 挂载元数据；Tab 采纳；不覆盖建模/任务 |
| [阿里云 Dataphin 产品概述](https://help.aliyun.com/zh/dataphin/fullmanaged/product-overview/what-is-a-dataphin) | 规范建模（总线矩阵/数据域/业务过程/原子/派生指标）；可视化建模；发布后生成代码/调度；人工发布 gate |
| [Kimball 四步法](https://www.kimballgroup.com/data-warehouse-business-intelligence-resources/kimball-techniques/dimensional-modeling-techniques/four-4-step-design-process/) | 业务过程 → 粒度 → 维度 → 事实；治理参与确认 |
| [Kimball 总线矩阵](https://www.kimballgroup.com/data-warehouse-business-intelligence-resources/kimball-techniques/dimensional-modeling-techniques/enterprise-data-warehouse-bus-matrix/) | 行=业务过程，列=一致性维度；扫行/扫列做完整性检查；按行分阶段实施 |
| [SQLMesh Plans](https://sqlmesh.readthedocs.io/en/stable/concepts/plans/) | 变更先出 plan/diff；breaking/non-breaking；backfill 区间；apply 确认 |
| [Open Data Contract Standard](https://bitol-io.github.io/open-data-contract-standard/latest/) | schema/quality/SLA/team/references 等分节；JSON Schema 伴生 |
| [DataHub Features](https://docs.datahub.com/docs/features) | 搜索、lineage、ownership、contracts、quality；统一目录 |

说明：Dataphin/DataWorks 的“智能建模”细文档未完全公开，本文以产品概述页为准；Huawei DataArts 的公开页未检索到可引用内容，暂不纳入结论。

## 7. v0 实施落地（2026-11-28）

按 review 后的范围实现：

- **Profile**：复用 `planning`（跨域只读），不新增 `modeling` profile；planning 可见 7 个建模盘点工具
  （业务过程、分层、维度、维度字段、原子/派生/复合指标）+ `save_model_design`。
- **盘点工具**：数据源/表/字段、同步任务、建模资产均为只读；建模盘点操作使用 `surface: inventory`，
  只在 planning/general 暴露。
- **产物**：`models/<id>.json`（requirement/inventory/dimensions/facts/metrics/physical_tables/
  mappings/quality_rules/assumptions/open_questions/validation_warnings）+ `models/<id>.md`。
- **DDL**：由 host 从 `physical_tables` 生成 Doris 草案（不发布、不执行）；模型不手写 DDL。
- **校验**：schema、Doris 类型、主键、`existing_ref` 必须存在于 inventory 为硬校验；缺失物理表、
  未定义维度、空 evidence 等跨引用问题记为 `validation_warnings`，随设计保存，避免一次校验失败
  就丢掉 draft。provenance 由模型声明，仍需人工抽查。
- **边界**：不创建同步任务/调度/平台对象；不写平台表；不做 handoff/执行。
- **评估**：M1 订单销售模型、M2 商品畅销榜模型、M3 退款缺口模型；断言必须盘点、必须成功保存、
  禁止任务写工具；`require_tool_success` 保证 save 失败会让用例失败，允许中间重试。
- **回合预算**：planning profile `max_iters=30`（其他 profile 12）；建模需要盘点 + 设计 + 校验，
  后续按基线收紧。

已知限制：

- 没有数据画像（行数/distinct/空值率），主键/粒度是元数据假设，必须标 `assumptions`；
- 建模资产的字段/口径详情只覆盖维度字段，指标详情依赖 list 字段；
- DDL 是草案，未做 Doris 语法解析；分区语句以注释提示，需人工确认；
- owner 取已有资产 `director`/定义负责人，不是值班人。

## 8. v1 落地：设计 → 平台模型草稿（2026-12-28）

在 v0 设计产物基础上增加受控落地闭环，仍然保持人工确认边界：

- **提案**：planning profile 新增只读宿主工具 `propose_model_draft`，读取 `models/<id>.json`，
  把物理表映射为 `model_draft_proposal`（`designId`、表、字段、warnings/assumptions）；
  指标不会自动创建，工具不写平台。
- **平台草稿 API**：`POST /projects/{projectCode}/modeling/dimensions/drafts` 在同一事务创建
  `submit=false` 的模型及字段；复用 `@ModelAssetWrite` + `ModelingProjectAccessInterceptor` 项目写权限、
  `@OperatorLog` 审计；字段缺失/重复、模型重名、引用错误均返回明确业务异常并整体回滚。
- **前端应用**：全局 Data Agent 会话渲染模型草稿提案卡；无项目写权限或建议过期时禁用应用；
  用户点击后调用平台 API，成功显示“× 个字段”回执与建模页 deep link
  `/kimball/models/positive?modelId=<id>`。
- **边界**：不自动创建指标/标准绑定，不生成版本、不提交/发布 Doris DDL、不创建同步任务或调度；
  首版只支持 DIMENSION / DETAIL / SUMMARY / SOURCE，DIM 仍走原生建模页面。
- **评估**：黄金 M1-M3 继续要求 `save_model_design` 成功；新增 M4 校验 `propose_model_draft`
  成功且全程不调用平台写工具。

## 9. v2 落地：原子指标草稿（2026-12-29）

在模型草稿之外增加受控原子指标草稿闭环：

- **提案**：planning profile 新增 `propose_metric_draft` 宿主工具，从 `models/<id>.json` 读取新建原子指标，
  结合 `list_data_domains` / `list_business_processes` 的真实 ID 映射为 `metric_draft_proposal`；
  派生/复合指标和复用已有指标不生成草稿。
- **平台复用**：不新增重复接口，直接复用既有 `POST /projects/{projectCode}/modeling/atom-indicators`
  的事务创建、`@ModelAssetWrite`、`@OperatorLog`、`submit=false` 与唯一/域过程校验。
- **前端**：指标草稿提案卡按项目写权限/过期状态禁用，确认后创建 `submit=false` 原子指标草稿，
  显示回执并支持 deep link `/kimball/indicators/atom?indicatorId=<id>`（刷新保持）。
- **边界**：不生成版本、不发布、不创建派生/复合指标，不自动绑定字段标准/编码标准；标准仅只读盘点。
- **评估**：新增黄金 M5 校验 `propose_metric_draft` 成功且规划会话无平台写工具调用。
