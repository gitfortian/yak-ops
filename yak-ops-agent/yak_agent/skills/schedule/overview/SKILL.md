---
name: schedule-overview
description: 调度与工作流概览手册——工作流清单、最近执行、成功/失败/运行中计数、失败趋势、卡住实例、Top 耗时和状态口径；跨页聚合由 analysis 脚本完成。用户问调度整体情况、最近跑了什么、哪些工作流失败时使用。
---

# 调度与工作流概览

## 适用场景

项目整体调度情况、最近执行、成功/失败/运行中数量、按工作流统计、失败趋势、卡住实例、Top 耗时。

## 步骤

1. 涉及「最近 N 天 / 今天 / 昨天」先 `get_current_time`；接口时间是 UTC，展示换算平台时区。
2. 整体概览、失败趋势、卡住实例、Top 失败/耗时：`reset_tools(analysis=True)` 激活 analysis，
   执行 `workflow_health.py`（脚本在沙箱内翻页取数，只返回聚合结论）：

   ```text
   run_skill_script(
     skill="schedule-overview",
     script="workflow_health.py",
     args_json={"days": 7, "stuckMinutes": 60, "top": 10}
   )
   ```

3. `list_workflows` / `list_workflow_instances` 只用于确认单个定义、定位具体实例或看最新一页；
   单页固定 5 条，先看 `total`，不要逐页枚举全量。
4. 计数口径：成功 `SUCCESS`、失败 `FAILURE`、运行中 `RUNNING_EXECUTION`/`SUBMITTED_SUCCESS`；
   `STOP`/`PAUSE` 单独说明，不算失败。
5. `coverage.complete=false` 或 `truncated=true` 时，必须标注覆盖范围，不能把部分样本当全量结论。

## 内置脚本

`scripts/workflow_health.py` 参数：

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `days` | `7` | 统计窗口天数（1-30） |
| `stuckMinutes` | `60` | 运行超过多少分钟算卡住（1-10080） |
| `top` | `10` | Top 失败/耗时/卡住列表长度（1-20） |

输出：`counts`、`successRate`、`trend`（每日成功/失败/失败率）、`stuckCount`/`stuck`、
`topFailures`（工作流定义 + 失败数）、`topDurations`、`coverage`、`truncated`。

## 输出

- 时间窗口（UTC + 平台时区）；
- 工作流数、实例数、成功/失败/运行中；
- 失败趋势与 Top 工作流（按失败数或耗时）；
- 口径说明：成功率 = `SUCCESS / (SUCCESS + FAILURE)`，不含运行中/暂停。

## 反例

- ❌ 不说明窗口就下「最近调度很差」；
- ❌ 把 `STOP`/`PAUSE` 算进失败；
- ❌ 逐页拉上千条实例在对话里算趋势（应走 `workflow_health.py`）；
- ❌ 编造 workflowDefinitionCode 或工作流名称。

## 边界

- 单个失败实例的根因 → `schedule-troubleshooting`；
- 数据同步任务本身的定义/发布 → data-sync 域工具；
- 跨域健康巡检 → `project-inspection`（analysis 组）。