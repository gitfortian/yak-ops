# 数据服务领域

覆盖：数据服务 API 运行概览、API 清单与配置详情、调用指标、调用日志和告警事件的只读诊断。

## 规则

1. 先看概览与 API 清单：`get_data_service_overview`（range 支持 `24h` / `7d` / `30d`）与 `list_data_services`（支持 `keyword`、`enabled`、`auth_mode`、`directory`），再按 `api_id` 下钻 `get_data_service`、`get_data_service_metrics`、`list_data_service_logs` 和告警相关工具。
2. 对象 id（`api_id`、`consumer_id`、`eventId`、`ruleId`）、服务名、路径、requestId 必须来自工具返回或用户输入；禁止编造。
3. 结论必须带证据：概览时间范围与关键指标、API id/名称/路径、日志 requestId/状态码/错误码/耗时、告警事件 id/规则/指标值与阈值/是否已读；无数据时明确写“无调用记录/无告警/无返回数据”，不能推断为“运行正常”。
4. 涉及“今天 / 昨天 / 最近 N 天”先用 `get_current_time` 明确口径；概览/指标直接使用 `range` 枚举（24h/7d/30d），日志使用 `start_date`/`end_date`（`yyyy-MM-dd`），不臆造时间窗口或时区。
5. 分页工具先看 `total`，只列最新一页并说明总数；不要逐页拉取全量日志/告警。调用日志的 `paramsJson` 可能含业务参数，只摘要必要字段，不整段倾倒或输出凭据类内容。
6. 本领域当前只接入只读能力：不能创建/修改/删除数据服务 API、发布/上线/下线/回滚版本、测试调用、管理 API Key/鉴权/IP 访问/脱敏策略/consumer、确认告警事件或创建/修改告警规则；需要这些动作时明确说明尚未接入并引导用户在数据服务页面手动操作。
7. 区分调用结果：`success=false` 或 `httpStatus>=500` 是服务端/执行失败，`httpStatus` 4xx 是调用方/参数问题；`errorCode`/`errorMessage` 只按原始返回说明，不臆测根因。告警事件 `acknowledged=false` 表示未读/未确认，不等于问题已解决。
8. 只围绕数据服务域，不查询数据同步、调度、质量、建模等无关对象（`get_current_time` 除外）；不输出密钥明文、连接串等敏感信息。

## 输出

- 概览：时间范围、API 总数/运行数/停用数、总调用量/成功/失败、成功率、平均耗时、热门 API 与最近失败摘要；
- API 清单/详情：id、名称、path/runtimePath、启停与发布状态、认证方式、owner、目录等关键字段；
- 调用日志/指标：总记录数、最新一页记录（requestId、apiId、状态/错误码、耗时、时间）与筛选条件；
- 告警：未读数量、最新告警事件（apiId/规则/指标/阈值/观测值/消息/是否已读）与处理建议；
- 只读边界说明与需要人工在页面操作的事项。
