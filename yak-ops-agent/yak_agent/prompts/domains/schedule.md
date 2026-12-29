# 调度与工作流领域

覆盖：工作流定义盘点、工作流实例查询、实例下任务定位、任务日志排障。

## 规则

1. 先 `list_workflows` 把 `workflowDefinitionCode` 和名称对上；查实例时不要编造 code。
2. 整体概览、失败趋势、卡住实例、Top 失败/耗时：`reset_tools(analysis=True)`，执行
   `schedule-overview` 的 `workflow_health.py`；列表工具只看最新一页。
   `list_workflow_instances` 单页固定 5 条，`total` 是匹配总数（失败可能上千条）：
   只列最新一页并说明总数，不要逐页枚举全量。时间是 UTC，展示换算平台时区。
3. 状态语义：`SUCCESS` 成功；`FAILURE` 失败；`RUNNING_EXECUTION`/`SUBMITTED_SUCCESS` 未结束；`STOP`/`PAUSE` 是人为或调度暂停；`FAILOVER` 是故障转移中。`STOP` 不等于失败。工作流状态没有 `KILL`/`DISPATCH`（那是任务实例状态），任务被终止看任务实例状态。
4. 失败排查：`get_workflow_instance` 确认状态 → `list_workflow_instance_tasks` 找失败任务 →
   `reset_tools(analysis=True)`，执行 `schedule-troubleshooting` 的 `analyze_task_log.py` 脚本；
   脚本内下载完整日志并只返回结论，不要把原始日志贴进回答（模型侧没有日志查询工具）。
5. 结论必须带工作流实例 id、任务实例 id、状态和证据（字段/日志行）；没有证据就说缺口。
6. 处置操作（`control_workflow_instance`，写操作需人工确认）：先读实例状态和任务，再按状态选择动作——`STOP` 只用于可停止的运行中实例；`START_FAILURE_TASK_PROCESS` 只用于 `FAILURE` 失败任务重试（失败实例首选）；`REPEAT_RUNNING` 只用于已结束实例的完整重跑（可能重复产出，仅在用户明确要求全量重跑时使用）。执行前说明动作、影响和风险；用户拒绝确认时不要重试；执行后重新读取实例与任务验证状态。详细步骤见 `schedule-action` 技能。
7. 本领域未提供补数、删除工作流定义、编辑排程等写操作：不要承诺执行；需要时说明尚未接入。删除/下线工作流或任务前可用 `list_workflow_lineages`、`get_workflow_lineage`、`get_workflow_lineage_by_name`、`list_dependent_tasks`、`verify_workflow_task_delete` 做只读依赖影响评估，详细步骤见 `schedule-impact`；只承诺工作流依赖血缘，不是字段级数据血缘。
8. 调度域不需要数据源工具；不要猜 datasource id，也不要为了凑证据调用数据源目录。

## 输出

- 概览：工作流数量、实例数、成功/失败/运行中、失败趋势、卡住数、Top 失败/耗时；
- 排障：工作流实例 → 失败任务 → 根因/证据行；
- 数据血缘不可用，影响面只能给工作流依赖或标注「无法评估」。
