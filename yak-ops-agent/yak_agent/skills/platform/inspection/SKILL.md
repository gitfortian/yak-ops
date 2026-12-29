---
name: project-inspection
description: 跨域健康巡检手册——同时评估数据同步任务、调度工作流、数据质量与数据服务：失败率、p50/p95 耗时、挂起、重试、无成功、上一窗口基线、质量执行/落标缺口与未读告警，输出全局健康分布、异常 Top N、证据和建议。用户问整体健康、哪里异常、最近哪些任务/质量/数据服务需要关注或要巡检报告时使用。
---

# 跨域健康巡检

## 适用场景

- 项目整体健康、最近哪里异常、哪些任务/质量/数据服务需要关注；
- 同时覆盖数据同步任务、调度工作流、数据质量（执行/告警/覆盖缺口）与数据服务（调用失败/未读告警）；
- 数据同步工作流由同步段统计，调度段不会重复计算；数据质量与服务为项目级概览信号（每域一个健康项）；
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

4. 需要单个域的根因/明细时切域（general 视图只做只读下钻）：
   - 数据同步 → `data-sync-troubleshooting` / `data-sync-overview`；
   - 调度工作流 → `schedule-troubleshooting` / `schedule-overview`；
   - 数据质量 → `get_data_quality_overview`、`list_data_quality_tables`、`list_data_quality_executions`、`list_data_quality_rule_executions`（按 executionNo/规则执行 id 查证据）；
   - 数据服务 → `get_data_service_overview`、`list_data_services`、`get_data_service`、`get_data_service_metrics`、`list_data_service_logs`、`list_data_service_alert_events`/`get_data_service_alert_unread_count`/`list_data_service_alert_rules`；
5. 按下面的报告格式输出。

## 健康分口径

| 维度 | 扣分 |
| --- | --- |
| 同步/调度失败率 | `min(40, 失败率 × 40)`，有失败至少扣 1 |
| 失败率环比恶化超过 10 个百分点 | 10 |
| p95 耗时超过上一窗口 1.5 倍 / 1.2 倍 | 15 / 8 |
| 挂起实例（有开始时间、无结束时间且超过 `stuckMinutes`） | 每个 10，最多 20 |
| 24 小时内没有成功实例 | 20 |
| 数据同步短失败（<60 秒）≥3 次 | `min(10, (次数-2)×3)` |
| 调度重试实例（`runTimes>1`）≥3 个 | 10 |
| 数据质量从未执行（`executionCount=0`） | 20 |
| 质量检查失败/红/橙执行 | `checkFailed` 每个 10 最多 40；红每个 15 最多 40；橙每个 5 最多 20 |
| 质量配置缺口（未配规则/规则未启用/缺监控表数） | 每个 5 最多 15 |
| 质量告警无接收方（`alertMissingMonitorCount`） | 每个 5 最多 10 |
| 数据服务失败率 | `min(40, 失败率 × 40)`，有失败至少扣 1 |
| 数据服务有 API 但窗口内零调用 | 10 |
| 数据服务未读告警 | 每个 5 最多 20 |
| 数据服务告警状态不可用 | 10 |

等级：`healthy ≥90`、`watch 70–89`、`risk <70`。

`findings`：`FAILURE_RATE`、`FAILURE_RATE_UP`、`DURATION_REGRESSION`、`STUCK`、
`NO_SUCCESS`、`FLAPPING`、`RETRY_HEAVY`、`LOW_SAMPLE`、`NO_RUNS`、
`QUALITY_NEVER_RUN`、`QUALITY_CHECK_FAILED`、`QUALITY_RED`、`QUALITY_ORANGE`、
`QUALITY_CONFIG_GAP`、`QUALITY_ALERT_MISSING`、`API_FAILURE_RATE`、`API_NO_TRAFFIC`、
`API_UNREAD_ALERTS`、`API_ALERT_STATUS_UNAVAILABLE`、`NO_APIS`。

## 输出格式

```text
结论：一句话说明整体健康程度和最需要关注的对象
分域分布：data-sync / schedule（不含同步工作流）/ data-quality / data-service 各自 healthy x / watch y / risk z
异常 Top N：域 + 对象名（id）风险等级、健康分、命中项、证据（失败数/失败率/p95/挂起/重试/最近成功；质量执行/缺口；服务调用/未读告警）
建议：按优先级给可执行动作（只读建议 vs 需确认的写操作分开写）
无法判断：样本不足（<3 个成功实例）、扫描被截断、缺少上一窗口基线、某域 API 不可用
```

## 证据口径

- 每条结论带域、对象 id/名称、指标值和窗口；不贴原始日志；
- `sample=true` 的对象必须说明样本不足；
- `truncated=true` 时说明覆盖范围：某个域只扫描到 500 条上限，或对象数超过 `limit`；
- `coverage.<domain>.complete=false` 表示该域样本不完整；`overlapRisk=true` 表示同步段扫描不完整，调度段可能仍含未排除的同步工作流，此时总计不能当作精确值；
- `signals.dataQuality` / `signals.dataService` 是项目级概览明细（质量执行/缺口/最近问题；服务调用/未读告警/最近告警事件）；`signals.<domain>.unavailable` 表示该域信号读取失败，不得当成健康；
- 健康单元是同步实例 + 工作流实例 + 质量/服务项目级概览项；task instance 是工作流节点，只用于下钻，不单独计健康分；
- 无上一窗口数据时不做环比结论；
- 没有 `startTime` 的排队实例不参与健康分（脚本按开始时间分窗口）；需要判断排队积压时单独查状态列表并说明；
- 数据血缘不可用，跨域影响面只能给已知依赖或标注「无法评估」。

## 反例

- ❌ 不跑脚本，凭印象说「最近不太稳定」；
- ❌ 把不同域的失败率直接相加；
- ❌ 用健康分代替根因分析；
- ❌ 对 `sample=true` / `truncated=true` 不说明覆盖范围；
- ❌ 把质量/数据服务信号读取失败（`unavailable`）说成健康；
- ❌ 在 general 视图承诺确认告警、启停 API、运行质量监控或重跑/停止任务（需切对应领域并走 HITL）。

## 边界

- 巡检只读；确认数据服务告警、启停 API 属于 data-service 会话 HITL；运行质量监控/处理质量问题属于 data-quality 会话 HITL；重跑、停止、删除等调度/同步写操作切到对应域并走人工确认；
- 调度段不统计包含同步节点的工作流（避免与同步段重复）；多任务工作流里的同步节点只按同步实例统计；
- 工作流实例下的任务详情在调度域工具里，general 视图只做全局发现与只读下钻；
- 数据同步的创建/修改属于 data-sync 域，不在巡检范围；
- 数据服务发布/下线/回滚/删除、API Key/鉴权/consumer/告警规则 CRUD、数据质量规则/监控修改不在巡检范围。