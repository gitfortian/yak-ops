---
name: data-service-troubleshooting
description: 数据服务排障手册——从调用日志、单 API 指标、告警事件和告警规则定位失败调用、慢调用与未读告警并输出证据；只读诊断，不修改配置、不确认告警。用户问 API 调用失败、耗时高、某个 API 最近调用情况、数据服务告警时使用。
---

# 数据服务排障

## 适用场景

- 哪些数据服务调用失败、错误码/错误信息分布、慢调用；
- 某个 API 最近调用日志、调用趋势/成功率/耗时；
- 数据服务告警事件、未读/未确认告警、某 API 的告警规则。

## 步骤

1. 涉及日期窗口先 `get_current_time`；概览/指标直接使用 `range`（24h/7d/30d），日志使用 `start_date`/`end_date`（yyyy-MM-dd）。
2. **定位范围**：
   - 最近失败调用：`list_data_service_logs(success=false, page_no=1, page_size≤10)`；
   - 慢调用：`list_data_service_logs(min_duration_ms=..., page_no=1, page_size≤10)`（阈值由用户或概览证据给出，不臆造）；
   - 某 API 调用：`get_data_service_metrics(api_id, range)` 或 `list_data_service_logs(api_id=..., page_no=1, page_size≤10)`；
   - API 配置：`get_data_service(api_id)` 查看 SQL/参数/超时/启停/发布版本/认证方式；
   - 运行时状态：`get_data_service_runtime(api_id)` 查看缓存/熔断状态、调用量/成功率/耗时与最近成功/失败时间。
3. **告警排查**：
   - 未读数量：`get_data_service_alert_unread_count(api_id?)`；
   - 告警事件：`list_data_service_alert_events(api_id?, acknowledged?, page_no=1, page_size≤10)`；
   - 某 API 规则：`list_data_service_alert_rules(api_id)`；
   - `webhookStatus`/`webhookError` 只按返回说明通知是否发送成功，不推断业务根因。
4. **判断口径**：
   - `success=false` 或 `httpStatus>=500` 视为调用失败（按原始 httpStatus/errorCode/errorMessage 说明）；
   - 4xx 多为调用方/参数问题，5xx 多为服务端/执行问题，仅作为方向提示；
   - `acknowledged=false` 表示未读/未确认，不等于问题已解决；
   - 无日志时明确说“无调用记录”，不能推断“运行正常”。
5. 只列最新一页并说明 `total`；`paramsJson` 只摘要必要业务参数，不整段输出或泄露凭据。

## 内置工具

```text
get_current_time()
get_data_service(api_id)
get_data_service_metrics(api_id, range?)
get_data_service_runtime(api_id)
list_data_service_logs(api_id?, consumer_id?, caller_type?, success?, keyword?, min_duration_ms?, start_date?, end_date?, page_no?, page_size?)
list_data_service_alert_events(api_id?, acknowledged?, page_no?, page_size?)
get_data_service_alert_unread_count(api_id?)
list_data_service_alert_rules(api_id)
```

## 输出

```text
对象：API id/名称/路径 / requestId / 告警事件 id / 规则 id
现象：调用状态、httpStatus、errorCode/errorMessage、耗时、指标值/阈值
时间：range 或 start_date/end_date、事件时间
证据：工具返回中的关键字段
建议：人工核对方向；不承诺自动修复或确认告警
```

## 反例

- ❌ 不调用工具、只凭用户描述判定某个 API 失败；
- ❌ 编造 `api_id`、`requestId`、告警事件 id 或规则 id；
- ❌ 把无调用日志解释为“服务正常”；
- ❌ 承诺修改 API 配置、重新发布或测试调用（未接入）；确认告警/启停 API 属于 `data-service-action` 的 HITL 写操作，本排障技能只做只读诊断。
