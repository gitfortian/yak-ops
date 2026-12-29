---
name: data-quality-overview
description: 数据质量概览手册——质量覆盖率、规则/监控/执行统计、未配置规则或缺少监控的表、最近异常与未处理问题；只读统计与输出口径。用户问数据质量整体怎么样、哪些表没配质量规则/监控、质量合格率时使用。
---

# 数据质量概览

## 适用场景

项目数据质量整体情况、质量规则/监控覆盖率、哪些已发布模型表未配置规则或缺少监控、最近质量执行与未处理问题统计。

## 步骤

1. 涉及「今天 / 昨天 / 最近 N 天」先 `get_current_time`，再按接口需要的 `yyyy-MM-dd` 传 `start_date` / `end_date`；接口时区口径以返回为准，展示时说明窗口。
2. **整体概览**：`get_data_quality_overview`（可按数据源、维度表过滤）。
3. **覆盖缺口**：`list_data_quality_tables`，按问题选择过滤：
   - 未配置规则：`unconfigured_only=true`；
   - 规则存在但未启用：`unenabled_rule_only=true`；
   - 缺少监控：`monitor_missing_only=true`。
   单页默认 5、最多 10；先读 `total`，只列最新一页并说明总数。
4. 需要最近执行/问题时：`list_data_quality_executions` 或 `list_data_quality_rule_executions(problem_only=true)` 取最新一页，不要逐页拉全量。
5. 输出统计口径：规则数、监控数、已覆盖/未覆盖表数量、异常执行/问题数；没有数据时明确说没有返回记录，不推断“全部通过”。

## 内置工具

```text
get_data_quality_overview(datasource_id?, start_date?, end_date?, dimension_table_id?)
list_data_quality_tables(keyword?, datasource_id?, owner?, unconfigured_only?, unenabled_rule_only?, monitor_missing_only?, page_no?, page_size?)
```

## 输出

- 时间窗口或过滤条件；
- 质量概览关键指标（以工具返回字段为准）；
- 覆盖缺口：表名/表 id、缺失项（规则/启用/监控）、`total` 与分页说明；
- 最近异常/未处理问题摘要（如有）；
- 只读说明与下一步（如需要查看某条规则/执行，转 `data-quality-troubleshooting`）。

## 反例

- ❌ 不说明窗口/过滤条件就下“质量很好/很差”的结论；
- ❌ 把 `total` 很大的列表逐页拉全量；
- ❌ 没有数据就声称“全部检查通过”；
- ❌ 承诺创建/修改规则或监控（未接入）；运行监控属于 `data-quality-action` 的 HITL 写操作。

## 边界

- 单条规则/监控/执行/问题根因 → `data-quality-troubleshooting`；
- 修改规则/监控/标签 → 当前未接入，说明需要人工在数据质量页面操作；
- 运行监控、记录质量问题处理 → `data-quality-action`（HITL 写操作）；
- 数据血缘不可用，影响面只能给已知规则/表关联，不编造下游。
