---
name: data-mining-troubleshooting
description: 数据挖掘排障手册——按错误码与执行记录定位失败原因（资源超限、超时、Python 环境、输入导出、输出写入、算法失败），并处理取消与重跑；取消/重跑为 HITL 写操作。用户问挖掘任务为什么失败、错误码含义或要取消/重跑时使用。
---

# 数据挖掘排障

## 适用场景

- 某个挖掘任务/执行失败，错误码 `RESOURCE_*` / `TIMEOUT` / `PYTHON_ENV_ERROR` / `INPUT_EXPORT_FAILED` / `OUTPUT_WRITE_FAILED` / `ALGORITHM_FAILED` / `INVALID_PLAN` / `CANCELED`；
- 执行一直处于 PENDING/RUNNING，需要取消；
- 运行后需要基于最新配置重跑。

## 步骤

1. **定位执行**：`list_mining_executions(task_id?, algorithm_code?, status?, start_time?, end_time?)` 按 `total` 与最新一页定位 `executionNo`；时间格式 `yyyy-MM-ddTHH:mm:ss`。
2. **读取详情**：`get_mining_execution(execution_no)` 获取状态、错误码、错误信息、输入/输出行数、峰值内存、耗时、`taskInstanceId`、`workflowInstanceId` 与结果摘要；必要时 `get_mining_task(task_id)` 查看任务配置。
3. **错误码口径**（以工具返回为准，不臆造）：
   - `RESOURCE_ROWS_LIMIT` / `RESOURCE_INPUT_BYTES`：输入超过 Python 引擎行数/字节上限 → 建议缩小数据范围或减少列；PySpark 引擎当前不可用，不承诺切换后立即执行；
   - `RESOURCE_MEMORY` / `TIMEOUT`：Python 进程内存超预算或执行超时 → 减少数据量/特征列/树数量/迭代次数，或降低 `k`/提高 `minSupport`；
   - `RESOURCE_CARDINALITY`：Apriori 事务×项集规模过大 → 提高 `minSupport`、减少事务/不同项或限制 `maxItemsetLength`；
   - `PYTHON_ENV_ERROR`：Worker Python 环境或依赖不可用 → 需管理员检查 `/opt/yak-ops/mining-venv`；
   - `INPUT_EXPORT_FAILED`：输入数据源连接/表/列/过滤条件问题 → 核对输入配置；
   - `OUTPUT_WRITE_FAILED`：输出表不存在且方言不支持自动建表、缺少列、权限或连接失败 → 核对输出配置/预建表；
   - `ALGORITHM_FAILED`：样本不足、空值/无效值等数据问题 → 查看任务实例日志并调整数据/参数；
   - `INVALID_PLAN`：配置无效 → 使用 `validate_mining_task` 校验修正；
   - `CANCELED`：任务已取消，可重跑。
4. **运行中处理**：状态 `PENDING`/`RUNNING` 时可 `cancel_mining_execution(execution_no)`（写操作，HITL 确认；先确认执行存在且仍在运行，说明影响）；取消后 `get_mining_execution` 复查状态。
5. **重跑**：`rerun_mining_execution(execution_no)`（写操作，HITL 确认；基于任务当前配置生成新的 `executionNo`，不复用旧快照）；重跑后复查新执行状态，不谎报完成。
6. **日志**：模型侧没有日志工具；需要任务实例日志时引导用户在执行详情页查看/下载（按 `taskInstanceId`）。

## 内置工具

```text
list_mining_tasks(keyword?, algorithm_code?, status?, page_no?, page_size?)
get_mining_task(task_id)
list_mining_executions(task_id?, algorithm_code?, status?, start_time?, end_time?, page_no?, page_size?)
get_mining_execution(execution_no)
cancel_mining_execution(execution_no)
rerun_mining_execution(execution_no, engine_type?)
```

## 输出

```text
对象：任务（id/名称/算法）与 executionNo
现象：状态、错误码、错误信息、耗时/内存/行数
时间：执行时间与查询窗口
证据：get_mining_execution 返回关键字段
建议：参数/数据/环境调整方向；是否建议重跑或取消；不承诺自动修复
```

## 反例

- ❌ 不查执行详情就凭错误码文本猜测根因；
- ❌ 编造 `executionNo`、任务 id 或错误信息；
- ❌ 把 `PENDING`/`RUNNING` 当作成功或失败；
- ❌ 承诺自动切换 PySpark 引擎或自动修复数据/环境；
- ❌ 未确认用户意图就调用取消/重跑，或用户拒绝后重试；
- ❌ 取消/重跑后不复查状态就声称已取消/已重跑。

## 边界

- 项目整体挖掘任务/执行概况 → `data-mining-overview`；
- 修改配置/创建任务/调整调度 → `data-mining-create-task`（写操作需确认）；
- 数据源连接与表结构问题 → datasource 领域；
- 工作流实例本身失败（非挖掘执行错误）→ schedule / 通用任务实例排障技能。
