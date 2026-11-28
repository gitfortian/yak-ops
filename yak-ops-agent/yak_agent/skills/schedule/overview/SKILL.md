---
name: schedule-overview
description: 调度与工作流概览手册——工作流清单、最近执行、成功/失败/运行中计数、Top 耗时和状态口径；大数据量聚合转 analysis 脚本。用户问调度整体情况、最近跑了什么、哪些工作流失败时使用。
---

# 调度与工作流概览

## 适用场景

项目整体调度情况、最近执行、成功/失败/运行中数量、按工作流统计、Top 耗时。

## 步骤

1. 涉及「最近 N 天 / 今天 / 昨天」先 `get_current_time`；接口时间是 UTC，展示换算平台时区。
2. `list_workflows(search_val, page_no, page_size≤5)` 取工作流定义，建立 `workflowDefinitionCode → name` 映射。
3. `list_workflow_instances(workflow_definition_code?, state_type?, start_date, end_date, page_no, page_size≤5)`
   按窗口查实例；先看 `total`、只取最新一页，不要一次拉全量。
4. 计数：成功 `SUCCESS`、失败 `FAILURE`、运行中 `RUNNING_EXECUTION`/`SUBMITTED_SUCCESS`；
   `STOP`/`PAUSE` 单独说明，不算失败。
5. 需要跨页聚合、耗时排序或失败趋势时，说明当前调度域还没有内置分析脚本，只给已取范围的结论并标注覆盖范围；
   不要把全量实例或日志拉进上下文。

## 输出

- 时间窗口（UTC + 平台时区）；
- 工作流数、实例数、成功/失败/运行中；
- Top 工作流（按失败数或耗时）；
- 口径说明：成功率 = `SUCCESS / (SUCCESS + FAILURE)`，不含运行中/暂停。

## 反例

- ❌ 不说明窗口就下「最近调度很差」；
- ❌ 把 `STOP`/`PAUSE` 算进失败；
- ❌ 编造 workflowDefinitionCode 或工作流名称。

## 边界

- 单个失败实例的根因 → `schedule-troubleshooting`；
- 数据同步任务本身的定义/发布 → data-sync 域工具；
- 跨域健康巡检 → `project-inspection`（analysis 组）。