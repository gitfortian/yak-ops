---
name: data-sync-overview
description: 数据同步概览分析手册——项目健康度、最近执行、成功/失败统计、时间窗口口径和输出格式；跨页聚合或耗时排序时说明边界并转 analysis。用户问整体情况、最近跑了什么、成功失败数量时使用。
---

# 数据同步概览分析

## 适用场景

项目整体健康度、最近执行情况、成功/失败/运行中数量、按任务或时间窗口的统计。

## 步骤

1. **确定时间窗口**：涉及今天/昨天/最近 N 小时先 `get_current_time`；
   接口时间是 UTC，展示时换算平台时区。
2. **整体概览**：`get_sync_overview`。
3. **最近实例**：`list_sync_instances(status=..., task_code=..., page_size≤10)`，
   按时间窗口过滤；单页默认 5，先看 `total`，只列最新一页，不要一次拉全量。
4. **计数与对比**：按状态/任务聚合；跨页聚合、耗时排序或趋势分析属于大数据量场景，
   先 `reset_tools(analysis=True)`，再用下面的内置脚本；不要分页把全量实例/日志拉进上下文。
5. **输出**：时间窗口、任务数、实例数、成功/失败/运行中、Top 任务/实例、口径说明。

## 内置脚本

统一按 `run_skill_script(skill="data-sync-overview", script="<脚本名>", args_json={...})` 调用。

`scripts/rank_durations.py`：完成实例耗时排行，未结束实例单独计数。

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `status` | `SUCCESS` | 实例状态过滤 |
| `days` | `7` | 时间窗口天数（1-30） |
| `top` | `5` | 返回的 Top N（1-20） |
| `taskCode` | 空 | 只看某个同步任务（可选） |

输出：`windowDays`、`since`、`analyzed`、`unfinished`、`truncated`、`top`
（`instanceId`、`taskName`、`endTime`、`durationSeconds`、`duration`）。

`scripts/aggregate_failures.py`：失败实例按天/小时/任务聚合，可选抽样分类根因。

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `days` | `7` | 时间窗口天数（1-30） |
| `groupBy` | `day` | `day` / `hour` / `task` |
| `top` | `10` | 返回的分组数（1-20） |
| `classify` | `false` | `true` 时抽样最多 20 份日志分类根因 |

输出：`groups`（`key`、`count`）、`analyzed`、`truncated`；`classify=true` 时
额外返回 `causeSample` 与 `topCauses`（`cause`、`count`）；失败实例超过 20 个时
`causeTruncated=true`，说明根因分类只覆盖样本。分组数超过 `top` 或分类样本不足时
都要在回答里说明覆盖范围。

## 口径

- 成功率 = `SUCCESS / (SUCCESS + FAILURE)`，不含运行中/挂起，回答时注明；
- 耗时 = `endTime - startTime`；`endTime` 为空不计入；
- `NEED_FAULT_TOLERANCE` 是挂起，不是失败；
- 平台接口时间 UTC，展示用平台时区。

## 反例

- ❌ 不说明时间窗口就下「最近很差」的结论；
- ❌ 把挂起实例算进失败或耗时；
- ❌ 用未结束实例参与耗时排序；
- ❌ 为了统计跨页拉全量实例/日志进上下文。

## 边界

- 全量日志根因、多实例分类 → `data-sync-troubleshooting`；
- 耗时排序、趋势、批量聚合 → 激活 analysis 后使用脚本；没有合适脚本时如实说明限制。