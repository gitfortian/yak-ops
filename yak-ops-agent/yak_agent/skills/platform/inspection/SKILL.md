---
name: project-inspection
description: 跨域健康巡检手册——同时评估数据同步任务与调度工作流：失败率、p50/p95 耗时、挂起、重试、无成功和上一窗口基线，输出全局健康分布、异常 Top N、证据和建议。用户问整体健康、哪里异常、最近哪些任务需要关注或要巡检报告时使用。
---

# 跨域健康巡检

## 适用场景

- 项目整体健康、最近哪里异常、哪些任务需要关注；
- 同时覆盖数据同步任务和调度工作流；数据同步工作流由同步段统计，调度段不会重复计算；
- 指定窗口的巡检报告。

## 步骤

1. 涉及「最近 N 天 / 今天 / 昨天」先用 `get_current_time` 确认服务器时间；
2. `reset_tools(analysis=True)` 激活 analysis 组；
3. 执行跨域健康评估（沙箱内聚合，只返回结论）：

   ```text
   run_skill_script(
     skill="project-inspection",
     script="project_health.py",
     args_json={"days": 7, "limit": 20, "stuckMinutes": 60}
   )
   ```

4. 需要单个域的根因时切域：
   - 数据同步 → `data-sync-troubleshooting` / `data-sync-overview`；
   - 调度工作流 → `schedule-troubleshooting` / `schedule-overview`；
5. 按下面的报告格式输出。

## 健康分口径

| 维度 | 扣分 |
| --- | --- |
| 失败率 | `min(40, 失败率 × 40)`，有失败至少扣 1 |
| 失败率环比恶化超过 10 个百分点 | 10 |
| p95 耗时超过上一窗口 1.5 倍 / 1.2 倍 | 15 / 8 |
| 挂起实例（有开始时间、无结束时间且超过 `stuckMinutes`） | 每个 10，最多 20 |
| 24 小时内没有成功实例 | 20 |
| 数据同步短失败（<60 秒）≥3 次 | `min(10, (次数-2)×3)` |
| 调度重试实例（`runTimes>1`）≥3 个 | 10 |

等级：`healthy ≥90`、`watch 70–89`、`risk <70`。

`findings`：`FAILURE_RATE`、`FAILURE_RATE_UP`、`DURATION_REGRESSION`、`STUCK`、
`NO_SUCCESS`、`FLAPPING`、`RETRY_HEAVY`、`LOW_SAMPLE`、`NO_RUNS`。

## 输出格式

```text
结论：一句话说明整体健康程度和最需要关注的对象
分域分布：data-sync healthy x / watch y / risk z；schedule（不含同步工作流）healthy x / watch y / risk z
异常 Top N：域 + 对象名（id）风险等级、健康分、命中项、证据（失败数/失败率/p95/挂起/重试/最近成功）
建议：按优先级给可执行动作（只读建议 vs 需确认的写操作分开写）
无法判断：样本不足（<3 个成功实例）、扫描被截断、缺少上一窗口基线
```

## 证据口径

- 每条结论带域、对象 id/名称、指标值和窗口；不贴原始日志；
- `sample=true` 的对象必须说明样本不足；
- `truncated=true` 时说明覆盖范围：某个域只扫描到 500 条上限，或对象数超过 `limit`；
- `coverage.<domain>.complete=false` 表示该域样本不完整；`overlapRisk=true` 表示同步段扫描不完整，调度段可能仍含未排除的同步工作流，此时总计不能当作精确值；
- 健康单元是同步实例 + 工作流实例；task instance 是工作流节点，只用于下钻，不单独计健康分；
- 无上一窗口数据时不做环比结论；
- 没有 `startTime` 的排队实例不参与健康分（脚本按开始时间分窗口）；需要判断排队积压时单独查状态列表并说明；
- 数据血缘不可用，跨域影响面只能给已知依赖或标注「无法评估」。

## 反例

- ❌ 不跑脚本，凭印象说「最近不太稳定」；
- ❌ 把两个域的失败率直接相加；
- ❌ 用健康分代替根因分析；
- ❌ 对 `sample=true` / `truncated=true` 不说明覆盖范围。

## 边界

- 巡检只读；重跑、停止、删除等写操作切到对应域并走 HITL 确认；
- 调度段不统计包含同步节点的工作流（避免与同步段重复）；多任务工作流里的同步节点只按同步实例统计；
- 工作流实例下的任务详情在调度域工具里，general 视图只做全局发现；
- 数据同步的创建/修改属于 data-sync 域，不在巡检范围。