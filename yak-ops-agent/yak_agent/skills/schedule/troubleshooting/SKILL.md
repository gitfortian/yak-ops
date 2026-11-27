---
name: schedule-troubleshooting
description: 调度与工作流排障手册——工作流实例状态语义、在实例下定位失败任务、读任务日志尾部、区分失败与停止/暂停、证据口径。工作流实例失败、重试失败或需要定位具体失败任务时使用。
---

# 调度与工作流排障

## 适用场景

工作流实例失败、部分任务失败、故障转移/重试后仍失败、要定位具体失败任务和日志证据。

## 状态语义

| 状态 | 含义 | 处置 |
| --- | --- | --- |
| SUCCESS | 成功 | — |
| FAILURE | 失败 | 定位失败任务并读日志 |
| RUNNING_EXECUTION / SUBMITTED_SUCCESS | 未结束 | 等待或按需停止（写操作，需确认） |
| STOP | 人为/调度停止 | 确认是否预期 |
| PAUSE / READY_PAUSE | 暂停 | — |
| FAILOVER | 故障转移中 | 观察，必要时看重试记录 |

## 排查路径

1. `list_workflow_instances(workflow_definition_code?, state_type=FAILURE, start_date, end_date, page_no, page_size≤50)`
   定位失败实例；时间按 UTC。
2. `get_workflow_instance(id)` 确认状态、起止时间、runTimes。
3. `list_workflow_instance_tasks(id)` 找到失败任务（state=FAILURE），拿任务实例 id。
4. `query_task_log(task_instance_id, limit≤50)` 读日志尾部，找第一条 `Caused by` / `ERROR`；
   需要更大范围时用 `download_task_log`（进上下文前截断 16KB），不要把原始日志贴进回答。
5. 结论带工作流实例 id、任务实例 id、任务名、证据行；没有证据就说缺口。

## 输出

```text
结论：一句话说明失败位置
证据：workflowInstanceId / taskInstanceId / state / 日志行
范围：时间窗口、检查的实例数
建议：重试/修复后观察（写操作标注「需确认」）
```

## 反例

- ❌ 只看工作流状态，不定位失败任务；
- ❌ 把 `STOP`/`PAUSE` 当失败；
- ❌ 用 16KB 截断日志当完整日志下结论；
- ❌ 没有任务实例 id / 日志行就猜根因。

## 边界

- 工作流定义、DAG、依赖血缘：当前只有定义列表和工作流依赖接口，数据血缘不可用，影响面要标注「无法评估」；
- 数据同步任务本身的排障 → `data-sync-troubleshooting`；
- 重跑/补数/停止等写操作：当前调度域未接入写工具，不要承诺执行。