---
name: data-mining-create-task
description: 创建、修改、校验与运行数据挖掘任务的操作手册——算法选择、字段角色/参数/输出配置、校验估算、隐藏工作流与调度、HITL 确认与写后复查。用户要新建挖掘任务、修改参数、运行任务或配置调度时使用。
---

# 创建与运行挖掘任务

## 适用场景

- 用户要新建 K-Means / Apriori / 线性回归 / 决策树 / 孤立森林任务；
- 修改已有挖掘任务参数、字段角色或输出表；
- 运行挖掘任务、配置或调整定时调度。

## 步骤

1. **选择算法**：`list_mining_algorithms` 查看字段角色、参数（类型/默认值/范围）与输出数据集；需要细节再 `get_mining_algorithm(code)`。
2. **盘点现有任务**：`list_mining_tasks`（`keyword`/`algorithm_code`/`status`）避免重名；修改时先 `get_mining_task(task_id)` 读取当前配置与 `revision`。
3. **组织配置**（JSON 对象字符串）：
   - `input_json`：`datasourceId`、`database`、`schema`、`table`、可选 `whereClause`、`fieldRoles`（如 KMEANS 需要 `key` 与 `features`；APRIORI 需要 `transactionId` + `item` 或 `items` 二选一；回归/决策树需要 `label`）；
   - `params_json`：算法参数，参数名与范围来自算法描述符，不臆造；
   - `output_json`：`datasourceId`、`database`、`schema`、`tables`（数据集名 → 目标表名；APRIORI 需同时给出 `RULES` 与 `ITEMSETS`）、`writeMode`（`OVERWRITE`/`APPEND`）。
   - 字段角色、参数与表名必须来自用户输入或工具返回，禁止编造数据源/表/列。
4. **先校验**：调用 `validate_mining_task`，把 `errors` 逐条反馈并修正；关注 `warnings`、`estimatedRows`、`estimatedMemoryMb` 与 `recommendedEngine`。`valid=false` 不得继续创建/运行。
5. **写前确认**：创建/修改/运行/保存调度均为写操作，必须暂停等待用户确认，并说明动作、目标项目/任务、输入输出表与影响；用户拒绝后不重试。
6. **执行写操作**：
   - 创建：`create_mining_task`（会自动创建/上线隐藏执行工作流）；
   - 修改：`update_mining_task`（必须带 `expected_revision`，来自 `get_mining_task.revision`；配置冲突时重新读取）；
   - 运行：`run_mining_task`（停用或已有运行中执行会被拒绝）；
   - 调度：先 `get_mining_task_schedule` 读取现状，再 `save_mining_task_schedule`（`schedule` 为 JSON 字符串，含 `startTime`/`endTime`/`timezoneId`/`crontab`/`missedFirePolicy`）。
7. **写后复查**：创建/修改后 `get_mining_task` 复查 `revision` 与配置；运行后 `get_mining_execution` 或 `list_mining_executions` 复查状态，不谎报完成；调度保存后 `get_mining_task_schedule` 复查上线状态。

## 内置工具

```text
list_mining_algorithms()
get_mining_algorithm(code)
list_mining_tasks(keyword?, algorithm_code?, status?, page_no?, page_size?)
get_mining_task(task_id)
validate_mining_task(name?, algorithm_code, engine_type?, input_json, params_json?, output_json)
create_mining_task(name, algorithm_code, engine_type?, input_json, params_json?, output_json, remark?, worker_group?, tenant_code?)
update_mining_task(task_id, name, algorithm_code, engine_type?, input_json, params_json?, output_json, expected_revision, remark?, worker_group?, tenant_code?)
run_mining_task(task_id)
get_mining_task_schedule(task_id)
save_mining_task_schedule(task_id, schedule, enabled?)
```

## 输出

- 动作：创建/修改/运行/保存调度；
- 目标：任务名称与 ID、算法、输入输出表、调度表达式；
- 影响：会创建隐藏工作流、覆盖/追加输出表、触发执行或启用定时调度；
- 确认：用户明确同意后才调用写工具；
- 结果：任务 revision、执行 executionNo 或调度状态，并说明如何复查。

## 反例

- ❌ 未调用 `validate_mining_task` 或校验未通过就创建/修改任务；
- ❌ 编造数据源 ID、表名、列名、算法参数或 `revision`；
- ❌ 修改任务不带 `expectedRevision` 或忽略冲突提示；
- ❌ Apriori 只配置一个输出表、或不按描述符提供字段角色；
- ❌ 把 APRIORI 的 `RULES`/`ITEMSETS` 目标表写成同一张表；
- ❌ 用户未确认就调用写工具，或失败后重复提交同一写操作；
- ❌ 运行后未复查执行状态就声称“执行成功”。

## 边界

- 只读概览/统计 → `data-mining-overview`；
- 执行失败诊断、取消、重跑 → `data-mining-troubleshooting`；
- 数据源新增/授权/表结构 → 使用 datasource 领域技能；
- 工作流节点编排与调度中心高级配置 → 对应 schedule 领域，不在本技能内编造。
