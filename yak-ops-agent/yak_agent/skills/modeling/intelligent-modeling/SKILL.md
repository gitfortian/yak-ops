---
name: intelligent-modeling
description: 智能建模手册——从业务需求澄清、资产盘点，到完整维度模型设计（业务过程/粒度/维度/事实/指标/物理表/映射/质量），输出结构化 model-design.json 与 Doris DDL 草案，并可生成待用户确认的模型草稿/原子指标草稿提案；不创建同步任务、调度或任何平台对象。用户提出建模、数仓模型、维度/事实表、指标口径、指标草稿、表设计或 DDL 需求时使用。
---

# 智能建模

## 定位

把一句业务需求变成**完整、可校验的建模设计**，止步于设计：

```text
需求澄清 → 资产盘点 → 模型设计 → 校验 → 人工 review → 输出设计包
```

不创建同步任务、不建调度、不执行 SQL、不发布 DDL、不创建平台对象。

## 1. 需求澄清

先补齐这些字段；用户没说的，给默认建议并继续产出 draft，每轮最多 3–5 个问题：

| 字段 | 说明 |
| --- | --- |
| goal | 业务目标，支持什么决策 |
| metrics | 指标及口径（销售额、订单数、退款率…） |
| dimensions | 分析维度（商品、类目、日期…） |
| time_window | 时间窗口（近 7 天、自然月…） |
| granularity | 事实粒度（商品-日、订单…） |
| filters | 过滤条件（已支付、有效订单…） |
| freshness | 新鲜度/SLA（每日 08:00 前…） |
| acceptance | 验收标准（Top20、差异≤1%…） |
| target_layer | 目标层：ODS/DWD/DWS/DIM/ADS，默认 DWD |

**默认产出 draft，不要只提问不产出**：

- 只要业务目标和至少一个指标/维度存在，就必须形成设计并调用 `save_model_design`；
- 未确认的口径、主键、粒度、同步链路写进 `assumptions` / `open_questions`，并在回复里列出；
- 只有连业务目标或指标都没有时，才只提问、不保存；
- `save_model_design` 是本任务的交付物：盘点预算用完就保存 draft，不要只输出文字；
- 数据源/同步链路缺失是 `inventory` 的 `missing/blocked/unknown`，不是拒绝出设计的理由；
- 用户说“随便/你看着办”时给 2–3 个方案选项，选默认方案并在 assumptions 里写明。

## 2. 资产盘点（只读）

盘点有预算：业务过程/分层/维度/指标/标准各最多 1 次；维度字段只查 1 个候选；
表/字段只查候选源；总盘点工具调用 ≤10 次。达到预算后立即设计并保存，
未查到的写 `unknown`，不要为了“查全”耗尽回合。

按需调用，不要一次拉全量：

- 数据源/表/字段：`list_data_sources`、`list_data_source_tables`、`list_data_source_columns`；
- 同步覆盖：`list_sync_tasks`、`get_sync_task`（只看是否已有源→目标同步，不创建）；
- 建模资产：`list_data_domains`、`list_business_processes`、`list_dw_layers`、`list_dimensions`、
  `get_dimension_fields`、`list_atom_indicators`、`list_derived_indicators`、
  `list_composite_indicators`；
- 标准口径：`list_field_standards`、`list_code_standards`、`list_naming_dictionaries`（只读盘点，不自动绑定）。

状态语义：

- `available`：存在且可用；
- `needs_change`：存在但字段/口径/分层不对；
- `missing`：确认不存在；
- `blocked`：无权限/源未接入；
- `unknown`：没查到或没有 API。

**未知不等于不存在**。每个盘点结论必须带 evidence：工具名 + 对象 id + 时间；
没有证据就写 `unknown`。

## 3. 模型设计

按 Kimball 四步 + 物理落地：

1. **业务过程**：选一个业务过程/事件，写清它回答什么问题；
2. **粒度**：事实表一行代表什么（如“商品-日”）；
3. **维度**：一致性维度、字段、主键、SCD（none/type1/type2）、来源；
4. **事实**：度量、聚合方式、外键、分区键、来源；
5. **指标**：原子/派生/复合，口径、公式、时间粒度、单位、依赖、owner；
6. **物理模型**：层（ODS/DWD/DWS/DIM/ADS）、表名、字段类型、主键、分区；
7. **映射**：源表/字段 → 目标表/字段 + 转换；
8. **质量规则**：非空、唯一、枚举、范围、对账；
9. **假设与缺口**：主键/粒度没有数据画像时标“元数据假设”；缺表/缺字段/权限问题写清。

总线矩阵：多业务过程时给 `bus_matrix`（过程 × 一致性维度）；单过程可省略。

## 4. 保存设计

设计完成后调用一次 `save_model_design`，参数是完整 JSON（对象或字符串）。工具会：

- 校验 schema、主键/外键、指标依赖、provenance、Doris 类型；
- 生成 `models/<id>.json` + `models/<id>.md`；
- 从物理模型生成 Doris DDL 草案（不发布、不执行）。

`save_model_design` 校验失败时，按错误信息修正 JSON，并在**同一轮再次调用**；
仍失败才向用户说明缺什么。不要因为一次校验失败就结束回合。

### 生成平台模型草稿提案（可选，用户确认后落地）

设计保存成功后，如果用户希望把设计落成平台草稿，可调用一次 `propose_model_draft`：

- `design_id` 使用 `save_model_design` 返回的设计 id；
- `dwh_id` 必须来自 `list_dw_layers` 的分层 id；
- 物理表不止一张时用 `table_name` 指定目标表；`table_type` 可选 DIMENSION/DETAIL/SUMMARY/SOURCE；
- DETAIL 表必须传来自 `list_business_processes` 的 `bus_process_id`；
- 工具只生成 `model_draft_proposal`（待用户确认），不写平台；用户在界面点击“创建模型草稿”后才会创建 `submit=false` 的草稿；
- 指标不会随模型草稿自动创建；未提供的 ID 不得编造，返回错误时向用户说明缺少的盘点信息。

### 生成平台原子指标草稿提案（可选，用户确认后落地）

设计保存成功后，如果用户希望把某个指标落成平台草稿，可调用一次 `propose_metric_draft`：

- 首版只支持 `metric_type=atomic` 且 `status=new` 的指标；派生/复合指标和复用已有指标不生成草稿，需人工在指标页处理；
- `design_id` 使用 `save_model_design` 返回的设计 id，`metric_name` 必须存在于设计的 `metrics` 中；
- `domain_id` 必须来自 `list_data_domains`，`bus_process_id` 必须来自 `list_business_processes`；
  可选 `bus_type_id`、`unit_id` 也必须使用盘点返回的真实 ID，禁止编造；
- `calculate_function` 可传 COUNT/SUM/AVG/MAX/MIN/RATE/RANK/OTHER；未传时工具按公式前缀推断（如 `sum(...)` → SUM）；
- 一次只提交一个指标提案，工具只生成 `metric_draft_proposal`（待用户确认），不写平台；用户在界面点击“创建指标草稿”后才会创建 `submit=false` 的原子指标草稿；
- 不生成版本、不发布、不创建派生/复合指标，不自动绑定字段标准/编码标准；字段标准/编码标准/命名只做只读盘点并在回复中说明。

JSON 必填 section：

```json
{
  "title": "订单销售模型",
  "requirement": {"goal": "...", "metrics": ["..."], "dimensions": ["..."],
    "time_window": "近7天", "granularity": "商品-日", "acceptance": ["..."],
    "target_layer": "DWD"},
  "inventory": [{"asset_type": "table", "id": "orders", "name": "orders",
    "status": "available", "evidence": [{"tool": "list_data_source_tables",
    "object_id": "orders", "observed_at": "2026-11-28T00:00:00Z"}]}],
  "dimensions": [{"name": "dim_product", "business_name": "商品维", "status": "new",
    "fields": [{"name": "product_id", "data_type": "VARCHAR(32)", "role": "key"}]}],
  "facts": [{"name": "fct_sales", "business_name": "销售事实", "status": "new",
    "grain": ["product_id", "dt"],
    "measures": [{"name": "sales_amount", "aggregation": "sum", "expression": "payment_value"}],
    "foreign_keys": ["dim_product"]}],
  "metrics": [{"name": "sales_amount", "business_name": "销售额", "metric_type": "atomic",
    "definition": "支付金额合计", "formula": "sum(payment_value)",
    "dimensions": ["dim_product"], "status": "new"}],
  "physical_tables": [
    {"name": "dim_product", "logical_name": "dim_product", "layer": "DWD",
     "table_type": "dimension", "columns": [{"name": "product_id",
     "data_type": "VARCHAR(32)", "nullable": false}], "primary_key": ["product_id"]},
    {"name": "fct_sales", "logical_name": "fct_sales", "layer": "DWD",
     "table_type": "fact", "columns": [
       {"name": "product_id", "data_type": "VARCHAR(32)", "nullable": false},
       {"name": "dt", "data_type": "DATE", "nullable": false},
       {"name": "payment_value", "data_type": "DECIMAL(18,2)"}],
     "primary_key": ["product_id", "dt"], "partition": "dt"}
  ],
  "mappings": [{"source_table": "orders", "source_fields": ["product_id"],
    "target_table": "fct_sales", "target_fields": ["product_id"]}],
  "quality_rules": [{"target_table": "fct_sales", "rule": "product_id 非空", "severity": "high"}],
  "assumptions": ["订单表主键假设为 order_id，需数据验证"],
  "open_questions": ["退款口径是否含部分退款？"]
}
```

规则：

- 每个维度/事实都必须有对应物理表（`logical_name` 匹配）；
- 事实 `foreign_keys`、指标/总线矩阵的 `dimensions` 必须是已定义维度；
- `status=reuse/modify` 必须给 `existing_ref`，且该 id 必须出现在 `inventory`；
- `status=new` 不能带 `existing_ref`；
- 字段类型用 Doris 类型（`VARCHAR(n)`、`DECIMAL(p,s)`、`DATETIME`、`DATE`、`BIGINT` 等）；
- 所有对象名用安全标识符（字母/数字/下划线，不以数字开头）。

## 5. 输出与边界

保存成功后，向用户说明：

- 设计 id、维度/事实/指标数量；
- 复用了哪些已有资产、新建了哪些、哪些是假设/待确认；
- DDL 是草案，未发布；
- 模型草稿/指标草稿若已生成，只列出待确认提案与下一步点击，不声称已创建；
- **未创建任何任务、调度或平台对象**。

## 反例

- ❌ 不盘点就画表/编造表名字段；
- ❌ 把 `unknown` 写成 `missing`；
- ❌ 没有数据画像就把主键/粒度说成“已验证”；
- ❌ 复用维度/指标但不查字段和口径；
- ❌ 设计完直接承诺建同步任务/调度；
- ❌ 把 DDL 草案说成已发布。