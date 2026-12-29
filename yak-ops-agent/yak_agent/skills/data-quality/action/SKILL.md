---
name: data-quality-action
description: 数据质量处置手册——手动运行质量监控、记录质量问题处理意见的前置状态检查、影响说明、HITL 确认与执行后复查；不创建/修改/删除规则、监控、标签。用户要求重新运行质量监控、针对质量问题填写处理意见时使用。
---

# 数据质量处置

## 适用场景

- 对现有质量监控手动触发一次执行（`run_data_quality_monitor`）；
- 对存在问题的质量规则执行记录填写处理意见（`handle_data_quality_issue`）。

**不在本技能范围**：创建/修改/删除规则、监控、标签，批量启停/打标签/生成规则，删除操作。需要这些动作时说明尚未接入，引导用户在数据质量页面人工操作。

## 前置检查（必须）

1. 涉及时间窗口先 `get_current_time`。
2. 运行监控：
   - 先用 `list_data_quality_monitors` 找到 `monitor_id`，并调用 `get_data_quality_monitor(monitor_id)` 读取当前配置（关联规则数、调度/状态）；
   - 说明将触发哪个监控（名称/表/规则数）、是否会产生新的执行记录、可能对下游/告警的影响；可选 `business_date` 有歧义时向用户确认，不臆造日期。
3. 记录问题处理：
   - 先用 `list_data_quality_rule_executions`（必要时 `problem_only=true` / `handle_status="UNHANDLED"`）确认目标规则执行的 id、检查结果、严重级别、处理状态；
   - 只有存在问题（ORANGE/RED/CHECK_FAILED 等）的记录才允许处理；已处理记录不要重复处理；
   - 处理意见内容来自用户或用户确认的事实，不编造“已修复”结论；超过 2000 字符时先概括并请用户确认。

## 执行与确认

- 两个工具都是 `risk: write`，调用会暂停等待用户确认；用户拒绝确认时立即停止，不重试同一动作。
- 调用前在正文说明：动作、对象 id/名称、当前状态、影响与风险。
- 执行成功后必须复查：
  - `run_data_quality_monitor` → `list_data_quality_executions(monitor_id=...)` 或返回的 `executionNo` 调 `get_data_quality_execution`；
  - `handle_data_quality_issue` → `list_data_quality_issue_handling(rule_execution_id=...)`；
- 异步执行时如实说明“已触发，当前状态 X，请稍后复查”，不声称已完成或通过。

## 内置工具

```text
run_data_quality_monitor(monitor_id, business_date?)
handle_data_quality_issue(rule_execution_id, content, handling_type?, feedback_type?)
```

## 输出

```text
动作：运行监控 / 记录问题处理
对象：monitorId / 监控名称 / 表 / ruleExecutionId
影响：会触发哪些检查、产生什么执行或处理记录
确认：已等待用户确认 / 用户拒绝
结果：调用结果 + 复查证据（执行状态/executionNo 或处理记录列表）
```

## 反例

- ❌ 未读取监控配置就直接运行监控；
- ❌ 对不存在/非问题记录调用处理接口；
- ❌ 编造处理意见或冒用他人处理；
- ❌ 用户拒绝确认后重试同一动作；
- ❌ 未复查就声称监控运行成功或问题已解决；
- ❌ 承诺创建/修改/删除规则或监控。
