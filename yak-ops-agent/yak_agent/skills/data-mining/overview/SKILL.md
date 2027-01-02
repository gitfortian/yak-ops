---
name: data-mining-overview
description: 数据挖掘概览手册——内置算法目录、挖掘任务清单、最近执行与失败概况；只读统计与输出口径。用户问平台有哪些挖掘算法、项目有哪些挖掘任务、最近挖掘执行怎么样时使用。
---

# 数据挖掘概览

## 适用场景

- 平台预装了哪些数据挖掘算法、各算法参数与字段角色是什么；
- 项目里有哪些挖掘任务、状态与最近执行结果；
- 最近挖掘执行的成功/失败/运行中概况。

## 步骤

1. 涉及「今天 / 昨天 / 最近 N 天」先 `get_current_time` 明确窗口，不臆造时间。
2. **算法目录**：`list_mining_algorithms` 获取 5 个算法（KMEANS / APRIORI / LINEAR_REGRESSION / DECISION_TREE / ISOLATION_FOREST）的字段角色、参数、输出数据集与引擎能力（当前仅 PYTHON，单进程内存计算）。
3. **任务清单**：`list_mining_tasks`（支持 `keyword`、`algorithm_code`、`status` 过滤）；单页默认 5、最多 10，先看 `total`，只列当前页并说明总数。
4. **执行记录**：`list_mining_executions`（支持 `algorithm_code`、`status`、`task_id`、`start_time`、`end_time` 过滤）；单页默认 5、最多 10，不逐页枚举全量。
5. 输出统计口径：算法数、任务数（启用/停用）、最近执行状态分布；没有数据时明确说没有返回记录，不推断“全部正常”。

## 内置工具

```text
list_mining_algorithms()
get_mining_algorithm(code)
list_mining_tasks(keyword?, algorithm_code?, status?, page_no?, page_size?)
validate_mining_task(...)
list_mining_executions(task_id?, algorithm_code?, status?, start_time?, end_time?, page_no?, page_size?)
get_mining_execution(execution_no)
```

## 输出

- 算法目录摘要（算法编码、名称、字段角色数/参数数、输出数据集、引擎限制）；
- 任务清单（id、名称、算法、状态、最近执行与 revision）与 `total`；
- 最近执行摘要（executionNo、状态、错误码、耗时）与过滤条件；
- 只读说明与下一步（查看任务/执行详情转 `data-mining-troubleshooting`，创建任务转 `data-mining-create-task`）。

## 反例

- ❌ 不说明过滤条件/时间窗口就下结论；
- ❌ 把 `total` 很大的列表逐页拉全量；
- ❌ 编造算法编码、参数名或输出数据集；
- ❌ 声称已创建/修改/运行任务（需要 `data-mining-create-task` 或 `data-mining-troubleshooting` 的 HITL 写操作）；
- ❌ 承诺 PySpark 分布式引擎已可用（当前仅 PYTHON）。

## 边界

- 单个任务配置与执行根因 → `data-mining-troubleshooting`；
- 创建/修改/校验/运行/调度任务 → `data-mining-create-task`（写操作需用户确认）；
- 取消/重跑执行 → `data-mining-troubleshooting`（写操作需用户确认）；
- 数据源表结构与数据质量 → 使用 datasource / data-quality 领域技能，不混用。
