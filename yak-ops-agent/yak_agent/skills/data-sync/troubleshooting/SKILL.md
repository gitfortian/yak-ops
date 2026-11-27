---
name: data-sync-troubleshooting
description: 数据同步任务排查工作手册——实例状态语义、单实例/多实例排查路径、全量日志分析脚本、常见根因、耗时口径与高危红线。任务失败、实例挂起、耗时异常或需要全量日志根因分析时使用。
---

# 数据同步任务排查

## 适用场景

任务为什么失败、实例一直挂起、耗时异常、要不要重跑或停止；单实例小日志排查，以及多实例/全量日志的根因分析。

## 状态语义（实例 status → 含义与处置）

| 状态 | 含义 | 处置建议 |
| --- | --- | --- |
| SUBMITTED_SUCCESS / DISPATCH | 已提交、调度中 | 尚未开始执行，等待即可 |
| RUNNING_EXECUTION | 运行中 | 需要停止用 stop_task_instance（需确认） |
| FAILURE | 执行失败 | 读日志尾部定位根因 |
| SUCCESS | 成功 | — |
| KILL / STOP | 被手动停止或取消 | 确认是否为人为操作 |
| PAUSE / READY_PAUSE | 暂停 | — |
| NEED_FAULT_TOLERANCE | **挂起未结束**（有 startTime 无 endTime） | 不是失败，是卡住；可停止后重跑 |

## 排查路径（先判断规模）

1. **定位实例**：`list_sync_instances(status=FAILURE, page_size=50)`（或按 `taskCode`），
   再用 `get_sync_instance_detail(instance_id)` 确认状态、起止时间、workflowInstanceId。
2. **单实例、尾部够用**：`query_task_log(task_instance_id, limit=50)` 看日志最后几行，
   找第一条 `Caused by` / `ERROR`；不要一次拉 200 行。
3. **多实例、全量日志、聚合或排序**：先 `reset_tools(analysis=True)` 激活 analysis 组，
   再执行内置脚本（沙箱内处理完整日志，只返回结论）：

   ```text
   run_skill_script(
     skill="data-sync-troubleshooting",
     script="analyze_failures.py",
     args_json={"status": "FAILURE", "limit": 3}
   )
   ```

4. **证据口径**：每个结论带实例 id、taskName、`evidenceLine`、`evidence` 原文；
   不把原始日志写进回答。`download_task_log` 进入上下文前截断 16KB，
   只能用于直接看某段，不能当完整日志下结论。

## 内置脚本

统一按 `run_skill_script(skill="data-sync-troubleshooting", script="<脚本名>", args_json={...})` 调用。

`scripts/analyze_failures.py` 的参数与输出：

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `status` | `FAILURE` | 实例状态过滤 |
| `limit` | `3` | 最多分析的实例数（1-10） |
| `taskCode` | 空 | 只看某个同步任务（可选） |

输出每个实例：`instanceId`、`taskName`、`rootCause`、`evidence`、`evidenceLine`、
`logLines`、`errorLines`，以及 `pattern` 汇总（各根因的计数）。

`scripts/scan_stuck.py`：找「有开始时间、没有结束时间」且超过阈值的实例。

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `minMinutes` | `60` | 已运行超过多少分钟才算卡住（1-10080） |
| `statuses` | `RUNNING_EXECUTION,NEED_FAULT_TOLERANCE` | 状态列表，逗号分隔 |
| `limit` | `20` | 最多返回的实例数（1-50） |

输出：`thresholdMinutes`、`analyzed`、`stuckCount`、`stuck`（`instanceId`、
`taskName`、`status`、`startedAt`、`elapsedMinutes`）。

`scripts/search_logs.py`：在多份完整日志里查关键字，返回行号与截断原文。

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `instanceIds` | 必填 | 实例 ID 列表或逗号分隔，最多 20 个 |
| `keyword` | 必填 | 关键字（大小写不敏感） |
| `maxMatches` | `20` | 最多返回的命中行数（1-100） |

输出：`searchedInstances`、`failedInstances`、`totalMatches`、`truncated`、
`matches`（`instanceId`、`line`、`text`）。命中行超过上限时 `truncated=true`，
先用关键字收敛，不要直接读全量日志。

## 常见根因模式

- **唯一约束冲突**（`duplicate key ... violates unique constraint`）：目标表主键/唯一键冲突 → 建议 upsert 或去重；
- **Flink CDC job execution failed**：表层原因，需继续向下找 `Caused by`；
- **连接失败 / timeout**：数据源不可达，检查网络与账号；
- **数据倾斜 / checkpoint 失败**：看 Flink 侧日志，建议调并行度或 checkpoint 间隔。

## 耗时口径

- 耗时 = `endTime - startTime`；`endTime` 为空表示未结束（NEED_FAULT_TOLERANCE），不能参与耗时排序；
- 列表接口不返回 duration 字段，必须自行计算；多实例耗时排序走 `data-sync-overview`
  技能里的 `rank_durations.py`，不要先分页拉全量再在对话里比较。

## 反例

- ❌ 用 `query_task_log` 连续翻页，把几万行日志读进上下文；
- ❌ 只报表层 `Flink CDC job execution failed`，不追 `Caused by`；
- ❌ 把 `download_task_log` 的 16KB 截断内容当作完整日志下结论；
- ❌ 没有实例 id / 证据行就下结论。

## 参考资料

- `references/log-patterns.md`：唯一约束、Flink CDC、连接失败、checkpoint 等根因模式与 grep 方法。

## 高危操作红线

- 删除任务前先建议 `unpublish_sync_task`（仅停用）；
- `force_success_task_instance` 只在确认数据实际无误时使用（会把失败标成功）；
- 停止运行中实例前确认实例确实在运行态。