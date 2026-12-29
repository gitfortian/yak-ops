---
name: data-quality-troubleshooting
description: 数据质量排障手册——从质量监控/规则执行/问题明细定位异常规则、检查结果、严重级别、处理状态与问题记录，并输出证据；只读诊断，不自动运行监控或处理问题。用户问质量检查为什么失败、哪些规则出问题、某个监控执行结果时使用。
---

# 数据质量排障

## 适用场景

- 哪些质量规则/监控最近执行失败或产生问题；
- 某次质量监控执行（executionNo）的结果与规则明细；
- 某个规则/监控的配置与最近问题；
- 未处理质量问题的清单与证据。

## 步骤

1. 涉及时间窗口先 `get_current_time`；接口时间字段按原样说明，不猜时区。
2. **定位范围**：
   - 最近问题：`list_data_quality_rule_executions(problem_only=true, page_no=1, page_size≤10)`；
   - 未处理问题：追加 `handle_status="UNHANDLED"`；
   - 最近监控执行：`list_data_quality_executions(execution_status?, check_result?, page_no=1, page_size≤10)`；
   - 按表/监控/规则：用 `dimension_table_id`、`monitor_id`、`rule_id` 过滤；id 必须来自工具返回或用户输入。
3. **下钻**：
   - 拿到 `executionNo` → `get_data_quality_execution(execution_no)` 查看状态、检查结果与规则摘要；
   - 拿到规则 id → `get_data_quality_rule(rule_id)` 查看配置/阈值；
   - 需要监控配置 → `list_data_quality_monitors`（支持 `dimension_table_id`、`monitor_id` 所在范围等过滤）。
4. **判断口径**：
   - `CHECK_FAILED` 是检查执行失败，不等于数据不合规；
   - `ORANGE`/`RED` 为异常检查结果，按返回的严重级别与规则维度说明；
   - `handle_status` 为 `UNHANDLED`/`NONE` 说明尚未处理，不能当作已解决；
   - 执行状态 `RUNNING`/`WAITING` 未完成，不判定通过或失败。
5. 只列最新一页并说明 `total`；跨页统计不要硬拉，必要时说明限制。

## 内置工具

```text
list_data_quality_rule_executions(problem_only?, handle_status?, severity?, check_result?, quality_dimension?, rule_scope?, rule_id?, monitor_id?, dimension_table_id?, datasource_id?, start_time?, end_time?, page_no?, page_size?)
list_data_quality_executions(monitor_id?, dimension_table_id?, execution_status?, check_result?, trigger_type?, has_unhandled_issue?, start_time?, end_time?, page_no?, page_size?)
get_data_quality_execution(execution_no)
get_data_quality_rule(rule_id)
list_data_quality_rules(keyword?, table_keyword?, template_code?, severity?, quality_dimension?, enabled?, monitor_id?, dimension_table_id?, page_no?, page_size?)
list_data_quality_monitors(keyword?, table_keyword?, datasource_id?, owner?, dimension_table_id?, tag_id?, page_no?, page_size?)
```

## 输出

```text
对象：表 / 监控 / 规则 / executionNo / 规则执行记录 id
现象：检查结果、执行状态、严重级别、质量维度、处理状态
时间：执行时间 / 统计窗口
证据：工具返回中的关键字段（id、状态、结果）
建议：人工核对与修复方向；不承诺自动处置
```

## 反例

- ❌ 不调用工具、只凭用户描述判定规则失败；
- ❌ 编造 `executionNo`、规则 id 或监控 id；
- ❌ 把 `CHECK_FAILED` 当作数据不合规，或把 `RUNNING`/`NOT_RUN` 当作通过；
- ❌ 把 `ORANGE`/`RED` 说成“已处理”而没有查看处理状态；
- ❌ 未确认用户意图或未说明影响就声称已运行监控/已处理问题。

## 边界

- 项目整体质量与覆盖率 → `data-quality-overview`；
- 运行监控、记录质量问题处理 → `data-quality-action`（HITL 写操作，写前读状态、写后复查）；
- 修改规则/监控/标签 → 当前未接入，说明需人工在数据质量页面操作；
- 任务/工作流失败根因 → 使用 schedule / data-sync 排障技能，不要混用质量结果替代日志证据。
