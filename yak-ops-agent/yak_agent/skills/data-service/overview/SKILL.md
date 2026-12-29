---
name: data-service-overview
description: 数据服务概览手册——API 运行与调用概览、服务清单、启停/发布状态和资产盘点；只读统计与输出口径。用户问数据服务整体运行情况、调用量与成功率、有哪些 API 或哪些 API 停用时使用。
---

# 数据服务概览

## 适用场景

项目数据服务 API 资产盘点、某时间范围（24h/7d/30d）的调用总量/成功率/平均耗时、热门 API、最近失败摘要，以及 API 启停/认证/发布状态清单。

## 步骤

1. 明确统计范围：`get_data_service_overview(range)` 支持 `24h`、`7d`、`30d`（不传由服务端默认 24h）；涉及相对日期需要核对服务端时间时先用 `get_current_time`。
2. **整体概览**：`get_data_service_overview`，记录 `range`、API 总数、运行/停用数、总调用量、成功/失败/客户端错误/服务端错误、成功率、平均耗时、返回行数、趋势、热门 API 与最近失败。
3. **服务清单**：`list_data_services`（`keyword`、`enabled`、`auth_mode`、`directory`、`page_no`、`page_size`）。单页默认 20、最多 100；先看 `total`，只列最新一页并说明总数。
4. **覆盖/资产缺口**：统计停用 API、未发布/草稿未发布 API（根据返回字段说明）；没有数据时明确说没有返回记录，不推断“全部正常”。
5. 需要单个 API 配置详情时，在 data-service/general 能力域下使用 `get_data_service(api_id)` 和 `get_data_service_metrics(api_id, range)`；只读，不修改配置。

## 内置工具

```text
get_current_time()
get_data_service_overview(range?)
list_data_services(keyword?, enabled?, auth_mode?, directory?, page_no?, page_size?)
```

## 输出

- 时间范围或过滤条件；
- 概览关键指标（以工具返回字段为准）；
- API 清单：id/名称/路径、启用状态、发布版本/草稿状态、认证方式、owner、目录、`total` 与分页说明；
- 停用/未发布等资产缺口（如有）；
- 只读说明与下一步（需要日志/告警/单 API 排障时转 `data-service-troubleshooting`）。

## 反例

- ❌ 不说明时间范围/过滤条件就下“运行正常/异常很多”的结论；
- ❌ 把无调用记录说成“运行正常”；
- ❌ 把 `total` 很大的列表逐页拉全量；
- ❌ 承诺创建/发布/下线 API（当前未接入）。

## 边界

- 调用失败排查、告警事件/未读数量 → `data-service-troubleshooting`；
- 确认告警、启用/停用 API → `data-service-action`（HITL 写操作）；
- 创建/修改/发布/下线/回滚/删除 API、管理 Key/鉴权/IP/脱敏/consumer/告警规则 → 当前未接入，引导人工在数据服务页面操作。
