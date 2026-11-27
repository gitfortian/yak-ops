# 调度与工作流领域

覆盖：工作流定义盘点、工作流实例查询、实例下任务定位、任务日志排障。

## 规则

1. 先 `list_workflows` 把 `workflowDefinitionCode` 和名称对上；查实例时不要编造 code。
2. 实例查询用 `list_workflow_instances`（按定义/状态/时间窗口过滤）；时间是 UTC，展示换算平台时区。
3. 状态语义：`SUCCESS` 成功；`FAILURE` 失败；`RUNNING_EXECUTION`/`SUBMITTED_SUCCESS` 未结束；`STOP`/`PAUSE` 是人为或调度暂停；`FAILOVER` 是故障转移中。`STOP` 不等于失败。
4. 失败排查：`get_workflow_instance` 确认状态 → `list_workflow_instance_tasks` 找失败任务 →
   `query_task_log(task_instance_id, limit≤50)` 读尾部；需要全量日志时在 analysis 组执行脚本，
   不要把原始日志贴进回答。
5. 结论必须带工作流实例 id、任务实例 id、状态和证据（字段/日志行）；没有证据就说缺口。
6. 本领域当前只有只读工具：不要承诺重跑、补数、停止等写操作；需要时说明要切到调度执行能力（后续接入）。

## 输出

- 概览：工作流数量、实例数、成功/失败/运行中、Top 耗时；
- 排障：工作流实例 → 失败任务 → 根因/证据行；
- 数据血缘不可用，影响面只能给工作流依赖或标注「无法评估」。