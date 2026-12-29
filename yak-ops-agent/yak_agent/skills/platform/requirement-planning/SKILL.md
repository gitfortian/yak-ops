---
name: requirement-planning
description: 跨域需求规划与实施计划手册——需求澄清、跨域只读盘点、差距分析，输出可回放的结构化实施计划（资产证据、步骤依赖、执行方式、交接页面、只读验收方式），并生成待用户确认的计划卡；也负责按计划验收步骤。用户要跨数据同步/建模/调度做落地规划、实施步骤、交付验收、待办计划，或要求验收/检查实施计划时使用；纯建模设计用 intelligent-modeling。
---

# 跨域需求规划与实施计划

## 定位

把一句跨域需求变成**可审核、可交接、可验收的实施计划**：

```text
需求澄清 → 跨域只读盘点 → 差距分析 → 步骤与依赖 → propose_execution_plan → 用户采用/逐步执行 → 只读验收
```

计划只是建议，不等于执行。不创建同步任务、模型、指标、调度或任何平台对象；不自动执行步骤。

## 1. 何时使用

- 用户要求“怎么落地 / 实施计划 / 分步骤 / 交付验收”，且涉及多个域或页面；
- 需求同时包含数据同步、模型/指标、调度、数据源等两个以上环节；
- 需要先盘点已有资产、识别缺口，再安排人工或领域执行。

纯建模（“设计一个订单销售模型 / 输出模型设计”）走 `intelligent-modeling`，不要用本技能抢路由；计划中若包含建模环节，可以把建模列为一个步骤，并引用已有设计/草稿提案。

## 2. 需求澄清

先确认或给出默认建议：

| 字段 | 说明 |
| --- | --- |
| goal | 业务目标与要支持的决策 |
| deliverables | 交付物：模型/表、同步任务、指标、调度等 |
| in_scope / out_of_scope | 范围边界 |
| acceptance | 可检验的验收标准 |
| constraints | 时间、口径、权限、层、刷新频率等 |

用户没说的给默认建议并继续产出计划；最多问 3–5 个阻塞问题。没有业务目标和验收标准时只提问，不保存空计划。

## 3. 跨域只读盘点（有预算）

盘点预算：总工具调用 ≤12 次；同一类盘点最多 1 次，优先用关键字/分页首页，不要枚举全量。

按需调用：

- 数据源/表/字段：`list_data_sources`、`list_data_source_tables`、`list_data_source_columns`；
- 同步：`list_sync_tasks`、`get_sync_task`；
- 建模：`list_business_processes`、`list_dw_layers`、`list_dimensions`、`list_atom_indicators`、`list_derived_indicators`、`list_composite_indicators`；
- 调度：`list_workflows`、`list_workflow_instances`；
- 时间：`get_current_time`。

规则：

- 对象 id、表名、字段、指标名必须来自工具返回或用户输入；禁止编造；
- 每条 `inventory` 结论带 `evidence`（工具名 + 对象 id + 观测时间）；`status=unknown` 可不带；
- 状态语义：`available` / `needs_change` / `missing` / `blocked` / `unknown`；
- **未知不等于不存在**；未接入的能力直接写缺口和人工检查项，不用相近域结论冒充；
- 数据血缘不可用：影响面用目标表/任务参数做弱关联，并标注无法完整评估。

## 4. 计划结构

输出一个 JSON 对象（完整字段见下），保存并生成提案：

```json
{
  "title": "热点商品销售分析落地计划",
  "requirement": {
    "goal": "支持每日热点商品销售分析",
    "deliverables": ["商品维、销售事实表", "每日同步任务"],
    "in_scope": ["DWD 层", "近 7 天口径"],
    "out_of_scope": ["实时链路"],
    "acceptance": ["热点商品 Top20 可按日查询", "数据每日 08:00 前就绪"]
  },
  "inventory": [
    {"asset_type": "table", "id": "orders", "name": "orders", "status": "available",
     "evidence": [{"tool": "list_data_source_tables", "object_id": "orders",
                   "observed_at": "2026-12-28T00:00:00Z"}]}
  ],
  "gaps": [
    {"description": "缺少目标表同步任务", "impact": "数据无法按日更新", "resolution": "创建同步任务"}
  ],
  "steps": [
    {"id": "step-1", "title": "生成模型设计与草稿提案", "domain": "modeling",
     "action_type": "model_design",
     "action": "使用 intelligent-modeling 输出设计与模型草稿提案",
     "depends_on": [], "execution_kind": "planning_agent",
     "handoff": {"instruction": "按需求与盘点结果生成"},
     "verification": {"description": "模型草稿存在且字段完整",
                      "tools": ["list_dimensions", "get_dimension_fields"]}},
    {"id": "step-2", "title": "创建并发布同步任务", "domain": "data-sync",
     "action_type": "handoff", "action": "在数据同步页面创建任务并发布",
     "depends_on": ["step-1"], "execution_kind": "native_page",
     "handoff": {"route": "/data-sync?create=1"},
     "verification": {"description": "任务存在且为 ONLINE",
                      "tools": ["list_sync_tasks", "get_sync_task"]}}
  ],
  "assumptions": ["主键/粒度暂按源表元数据假设"],
  "open_questions": ["退款是否计入销售额"],
  "validation_warnings": []
}
```

约束：

- `steps` 1–12 步；`id` 安全标识符且唯一；`depends_on` 引用已有步骤、无环；
- `execution_kind`：
  - `planning_agent`：只允许 `inspect` / `model_design` / `model_draft`，在当前规划会话继续；
  - `page_assistant`：只允许 `action_type=handoff`，路由仅 `/data-sync/{数字id}/edit`；带 `handoff.instruction`；只用于已确认可编辑的同步任务（OFFLINE 且非旧版只读），拿不准时改用 `native_page` 或 `manual`；
  - `native_page`：只允许 `action_type=handoff`，路由限 `/data-sync`、`/data-sync?create=1`、`/data-sync/{数字id}/edit|detail`、`/kimball/models/positive`、`/kimball/models/positive?modelId=...`；
  - `manual`：只给人工步骤说明；
- 写操作步骤只能标 `native_page` / `page_assistant` / `manual`，绝不能标 `planning_agent`；
- `verification.tools` 必须填写只读工具，且是规划 profile 可见的平台/盘点工具；不要填写工具、页面工具或宿主工具；
- 不写密码、Token、连接串；只写对象 id、名称、字段和结论。

## 5. 生成提案

调用 `propose_execution_plan(plan_json=完整 JSON)`。工具会：

- 校验 schema、依赖环、路由白名单、验收工具只读、证据要求；
- 写入 `plans/<planId>.json` 与 `plans/<planId>.md`；
- 生成 `execution_plan_proposal`，界面显示计划卡；用户采用/忽略，逐步点击执行；
- 不写任何平台对象，不自动执行。

校验失败时按错误修正 JSON，并在**同一轮再次调用**；仍失败才向用户说明缺口。不要把计划只写在回复文本里。

## 6. 验收

用户完成步骤后回到当前会话要求“验收计划/检查第 N 步”时：

1. 用 `read_workspace_file` 读取 `plans/<planId>.json`（或依据会话中的计划摘要）；
2. 只调用该步骤 `verification.tools` 中的只读工具核对实际对象；
3. 按步骤输出：
   - `已完成`：对象 id/状态/证据；
   - `未完成`：缺什么、对应哪个步骤；
   - `无法判断`：工具未接入/无权限/样本不足；
4. 没有工具证据不得判定完成，不凭用户口头“做完了”改结论。

## 7. 输出与边界

保存成功后向用户说明：计划 id、标题、步骤数、验收项数、关键缺口与待确认；告诉用户可在计划卡采用、逐步执行或在当前会话继续规划步骤。**未执行任何平台写操作。**

## 反例

- ❌ 把计划只写成回复段落，不调用 `propose_execution_plan`；
- ❌ 在 `planning_agent` 步骤里安排创建同步任务/发布/建表；
- ❌ 没有盘点证据就声称资产存在或缺失；
- ❌ 在步骤里写任意 URL、外链或把写路由交给页面助手；
- ❌ 验收时只凭用户说完成就判定完成。
