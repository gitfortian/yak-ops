---
name: schedule-action
description: 调度与工作流实例处置手册——停止运行中实例、失败任务重试、完整重跑的前置状态检查、影响说明、HITL 确认与执行后验证。用户要求停止工作流、重试失败工作流或重跑工作流时使用。
---

# 调度与工作流实例处置

## 适用场景

- 停止一个运行中的工作流实例；
- 对失败（FAILURE）的工作流实例从失败任务继续重试；
- 对已结束实例完整重跑（仅用户明确要求全量重跑时）。

补数、删除工作流定义、修改排程不在本技能范围；如实说明尚未接入，不要调用其他域的写工具替代。

## 前置检查（必须）

1. 先用 `get_current_time` 确认当前时间（如涉及相对时间窗口）。
2. 用 `get_workflow_instance(workflow_instance_id)` 读取**当前实时状态**，
   不要只依赖 `list_workflow_instances` 的列表摘要或用户口述。
3. 用 `list_workflow_instance_tasks(workflow_instance_id)` 查看实例下任务，
   说明失败任务或运行中的任务；需要根因时转 `schedule-troubleshooting`。
4. 根据状态选择唯一合法动作：

| 当前状态 | 可用动作 | 说明 |
| --- | --- | --- |
| `RUNNING_EXECUTION` / `READY_PAUSE` / `READY_STOP` / `SERIAL_WAIT` | `STOP` | 停止当前运行；当前执行不可恢复，后续可重新触发 |
| `FAILURE` | `START_FAILURE_TASK_PROCESS` | **失败实例首选**：从失败任务继续重试 |
| `SUCCESS` / `FAILURE` / `STOP` / `PAUSE`（已结束状态） | `REPEAT_RUNNING` | 从头完整重跑；可能重复产出，仅在用户明确要求全量重跑时使用 |
| `SUBMITTED_SUCCESS` / `PAUSE` / `FAILOVER` 等不能匹配的状态 | 不执行 | 说明状态不适用与原因，等待状态变化或请用户确认 |

状态与动作不匹配时不得尝试工具；不要猜一个动作试错。

## 执行与确认

- 调用 `control_workflow_instance(workflow_instance_id, action)` 前，在正文里明确：
  - 实例 id、名称、当前状态；
  - 选择该动作的理由与影响（如停止会中断哪些任务；重试/重跑可能产生哪些下游变化）；
  - 是否需要用户确认（写操作会暂停等待确认）。
- 该工具是写操作，必须走 HITL 人工确认；用户拒绝确认时停止，不重试同一动作。
- 执行成功后再次调用 `get_workflow_instance`（必要时 `list_workflow_instance_tasks`）核对状态变化；
  状态异步更新时说明“已触发，当前状态 X，请稍后复查”，不要声称任务已经成功。

## 内置工具

```text
control_workflow_instance(
  workflow_instance_id=123,
  action="START_FAILURE_TASK_PROCESS" | "STOP" | "REPEAT_RUNNING"
)
```

- `STOP`：仅运行中/可停止状态；
- `START_FAILURE_TASK_PROCESS`：仅 `FAILURE`；
- `REPEAT_RUNNING`：仅已结束状态，完整重跑。

## 输出

```text
动作：STOP / START_FAILURE_TASK_PROCESS / REPEAT_RUNNING
对象：workflowInstanceId / 名称 / 动作前状态
影响：会停止或重跑的任务范围
确认：已等待用户确认 / 用户拒绝
结果：动作调用结果 + 动作后状态（get_workflow_instance 证据）
```

## 反例

- ❌ 未读当前状态就直接调用 `control_workflow_instance`；
- ❌ 对 `FAILURE` 默认使用 `REPEAT_RUNNING` 而没有优先 `START_FAILURE_TASK_PROCESS`；
- ❌ 对运行中的实例调用 `REPEAT_RUNNING` 或 `START_FAILURE_TASK_PROCESS`；
- ❌ 用户拒绝确认后重试同一动作；
- ❌ 没有重新读取实例就声称“已经恢复成功”；
- ❌ 把补数/删除/修改排程说成已支持。
