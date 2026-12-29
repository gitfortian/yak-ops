---
name: data-service-action
description: 数据服务处置手册——确认数据服务告警事件、启用/停用 API 的前置状态检查、影响说明、HITL 确认与执行后复查；不创建/修改/删除 API 或告警规则。用户要求确认数据服务告警已读、停用或启用数据服务 API 时使用。
---

# 数据服务处置

## 适用场景

- 将单条数据服务告警事件标记为已读/已确认（`acknowledge_data_service_alert_event`）；
- 批量确认项目或指定 API 的未读告警（`acknowledge_data_service_alert_events`）；
- 启用或停用数据服务 API（`set_data_service_enabled`）。

**不在本技能范围**：创建/修改/删除数据服务 API、发布/上线/下线/回滚版本、测试调用、管理 API Key/鉴权/IP 访问/脱敏策略/consumer、创建/修改/删除告警规则。需要这些动作时说明尚未接入，引导用户在数据服务页面手动操作。

## 前置检查（必须）

1. 涉及时间窗口先 `get_current_time`。
2. 确认单条告警：
   - 先用 `list_data_service_alert_events(acknowledged=false)` 或 `get_data_service_alert_unread_count` 找到目标事件 id、所属 API、规则/指标/消息、当前是否已读；
   - 只对未读事件调用确认；已读事件不要重复确认；事件 id 必须来自工具返回，禁止编造。
3. 批量确认告警：
   - 先用 `get_data_service_alert_unread_count(api_id?)` 与 `list_data_service_alert_events(acknowledged=false, api_id?, page_no=1, page_size≤10)` 确认未读数量、范围（全项目还是指定 API）；
   - 未读数为 0 时不要调用写工具，直接说明没有未读告警；
   - 若用户只要求某 API，必须传 `api_id` 并在正文说明范围；不要默认扩大到全项目。
4. 启用/停用 API：
   - 先用 `get_data_service(api_id)` 读取当前 `enabled` 状态、名称、path/runtimePath、发布版本与草稿状态；
   - 停用（`enabled=false`）会立即中断线上调用、调用方收到 404（历史调用记录保留），仅在用户明确要求时执行；若目标已是相同状态，不要重复调用，说明当前状态即可；
   - 说明动作是启用还是停用、对象 id/名称/path、影响与风险。

## 执行与确认

- 三个工具均为写操作（`set_data_service_enabled` 为 `destructive`），调用会暂停等待用户确认；用户拒绝确认时立即停止，不重试同一动作。
- 调用前在正文说明：动作、对象 id/名称、当前状态、影响与风险。
- 执行成功后必须复查：
  - 单条/批量确认 → `list_data_service_alert_events`（可按目标 id / api_id 过滤）+ `get_data_service_alert_unread_count`；
  - 启用/停用 → 重新调用 `get_data_service(api_id)` 核对 `enabled` 状态；
- 确认告警只代表“已读/已确认”，不代表问题已解决；不要声称根因已修复。

## 内置工具

```text
acknowledge_data_service_alert_event(event_id)
acknowledge_data_service_alert_events(api_id?)
set_data_service_enabled(api_id, enabled)
```

## 输出

```text
动作：确认单条告警 / 批量确认未读告警 / 启用或停用 API
对象：eventId / apiId / API 名称与 path / 当前状态
影响：会影响哪些未读事件，或停用后线上调用中断（404）
确认：已等待用户确认 / 用户拒绝
结果：调用结果 + 复查证据（未读数量/事件列表或 API enabled 状态）
```

## 反例

- ❌ 未读取当前状态就直接调用确认或启停；
- ❌ 编造告警事件 id 或 API id；
- ❌ 未读数为 0 仍调用批量确认；
- ❌ 用户只要求某个 API 的告警却默认确认全项目；
- ❌ 用户拒绝确认后重试同一动作；
- ❌ 未复查就声称告警已清或 API 已停用；
- ❌ 把“确认已读”说成“问题已解决”；
- ❌ 承诺创建/修改/删除 API、发布/回滚或管理告警规则。
