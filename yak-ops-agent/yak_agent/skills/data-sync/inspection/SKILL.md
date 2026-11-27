---
name: data-sync-inspection
description: 数据同步巡检与任务健康度手册——按任务聚合失败率、p50/p95 耗时、挂起、短失败、连续无成功并与上一窗口对比，输出健康分、异常清单、证据和建议。用户问整体健康、最近哪里有问题、哪些任务需要关注或要巡检报告时使用。
---

# 数据同步巡检与任务健康度

## 适用场景

- 项目整体健康度、最近哪里异常、哪些任务需要关注；
- 用户要一份巡检报告，或问「最近有没有经常失败/变慢/卡住的任务」；
- 指定任务的全方位健康分析（`taskCode` 过滤）。

## 步骤

1. 涉及「最近 N 天 / 今天 / 昨天」先用 `get_current_time` 确认服务器时间；
2. `reset_tools(analysis=True)` 激活 analysis 组；
3. 执行健康评估（沙箱内聚合，只返回结论）：

   ```text
   run_skill_script(
     skill="data-sync-inspection",
     script="task_health.py",
     args_json={"days": 7, "limit": 20, "stuckMinutes": 60}
   )
   ```

4. 需要失败根因或跨任务共同模式时，再按 `data-sync-troubleshooting` 的说明执行
   `analyze_failures.py` / `aggregate_failures.py`；单个任务的细节再转
   `data-sync-overview` 或 `data-sync-troubleshooting`；
5. 按下面的报告格式输出。

## 健康分口径

| 维度 | 扣分 |
| --- | --- |
| 失败率 | `min(40, 失败率 × 40)` |
| 失败率环比恶化超过 10 个百分点 | 10 |
| p95 耗时超过上一窗口 1.5 倍 / 1.2 倍 | 15 / 8 |
| 挂起实例（有开始时间、无结束时间且超过 `stuckMinutes`） | 每个 10，最多 20 |
| 24 小时内没有成功实例 | 20 |
| 短失败（<60 秒的失败）≥3 次 | `min(10, (次数-2)×3)` |

等级：`healthy ≥90`、`watch 70–89`、`risk <70`。

`findings` 取值：`FAILURE_RATE`、`FAILURE_RATE_UP`、`DURATION_REGRESSION`、
`STUCK`、`NO_SUCCESS`、`FLAPPING`、`LOW_SAMPLE`、`NO_RUNS`。

## 输出格式

```text
结论：一句话说明整体健康程度和最需要关注的任务
健康分布：healthy x / watch y / risk z（窗口 + 样本量）
异常 Top N：<任务名>（<taskCode>）风险等级、健康分、命中项、证据（失败数/失败率/p95/挂起/最近成功）
建议：每条对应一个可执行动作（只读建议 vs 需确认的写操作分开写）
无法判断：样本不足（<3 个成功实例）、数据被截断、无上一窗口基线
```

## 证据口径

- 每条结论带 taskCode、指标值和窗口；不贴原始日志，只引日志行号（需要时转 troubleshooting）；
- `sample=true` 的任务必须说明样本不足，不能据此下强结论；
- `truncated=true` 时说明覆盖范围：实例只扫描到 500 条上限，或任务条数超过 `limit`；
- 无上一窗口数据时，不做环比结论。

## 反例

- ❌ 不跑脚本，凭印象说「最近不太稳定」；
- ❌ 把健康分低直接当成失败根因，不做根因分析；
- ❌ 对 `sample=true` 或 `truncated=true` 的结果不说明覆盖范围；
- ❌ 用巡检结论掩盖「当前接口无法验证」的数据问题。

## 边界

- 失败根因、全量日志 → `data-sync-troubleshooting`；
- 概览/趋势/耗时排行 → `data-sync-overview`；
- 处置动作（重跑/停止/删除）→ `data-sync-change-task`，需人工确认；
- 巡检只读，不直接修改任务或实例。