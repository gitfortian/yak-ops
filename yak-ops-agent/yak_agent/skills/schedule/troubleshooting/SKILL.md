---
name: schedule-troubleshooting
description: 调度与工作流排障手册——工作流实例状态语义、在实例下定位失败任务、由脚本下载完整日志并分析、区分失败与停止/暂停、证据口径。工作流实例失败、重试失败或需要定位具体失败任务时使用。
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

1. `list_workflow_instances(workflow_definition_code?, state_type=FAILURE, start_date, end_date, page_no, page_size≤5)`
   定位失败实例；时间按 UTC。先看 `total`、只取最新一页，不要逐页枚举全量。
2. `get_workflow_instance(id)` 确认状态、起止时间、runTimes。
3. `list_workflow_instance_tasks(id)` 找到失败任务（state=FAILURE），拿任务实例 id。
4. 日志只在脚本内处理：`reset_tools(analysis=True)`，执行
   `run_skill_script(skill="schedule-troubleshooting", script="analyze_task_log.py", args_json={"workflowInstanceId": <id>})`。
   脚本内下载完整日志并只返回根因、证据行和行数；不要把日志正文贴进回答。
5. 结论带工作流实例 id、任务实例 id、任务名、证据行；没有证据就说缺口。

## 内置脚本

`scripts/analyze_task_log.py` 参数：

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `workflowInstanceId` | 空 | 分析该工作流实例下的失败任务 |
| `taskInstanceId` | 空 | 直接分析指定任务实例（与上者二选一） |
| `limit` | `3` | 最多分析的任务数（1-5） |

输出：`workflowInstanceId`、`workflowState`、`analyzed`、`pattern`、`tasks`
（`taskInstanceId`、`taskName`、`state`、`rootCause`、`evidence`、`evidenceLine`、
`logLines`、`errorLines`）。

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
- ❌ 试图直接读日志正文，或把截断日志当作完整日志下结论（日志只在分析脚本内处理）；
- ❌ 没有任务实例 id / 日志行就猜根因。

## 边界

- 工作流定义、DAG、依赖血缘：当前只有定义列表和工作流依赖接口，数据血缘不可用，影响面要标注「无法评估」；
- 数据同步任务本身的排障 → `data-sync-troubleshooting`；
- 停止运行中实例、失败任务重试、完整重跑 → `schedule-action`（写操作需人工确认）；
- 补数、删除工作流定义、编辑排程当前未接入，不要承诺执行。