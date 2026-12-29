# 商业版 Agent 第五阶段实施方案：数据服务闭环与跨域告警诊断

Status: 商业版实施计划（M15/M16/M17 已实施）
Last updated: 2026-12-29
Baseline: `commercial/2.1.0`（M1–M14 与能力配置框架已完成）
Scope: `yak-ops-agent`、`yak-ops-ui`；优先复用既有数据服务/巡检接口，不新增平台写接口

相关文档：

- [第四阶段实施方案（M11–M14，已实施）](agent-next-phase4-implementation-plan.md)
- [第三阶段实施方案（M7–M10，已实施）](agent-next-phase3-implementation-plan.md)
- [Agent 建设总体思路](../agent/agent-north-star.md)
- [Agent 能力接入框架](../agent/capability-framework.md)

---

## 0. 摘要

第四阶段完成后，data-sync / schedule / data-quality 已有只读诊断 + HITL 动作闭环，modeling/planning 有规划、草稿与页面助手闭环，data-service 仅有 L1/L2 只读能力。第五阶段聚焦数据服务闭环与跨域告警诊断：

1. **M15（已实施）：数据服务受控动作** —— 单条/批量确认告警事件（`write`）、启用/停用 API（`destructive`），全部 HITL 确认、写前读状态并说明影响、写后复查。
2. **M16（已实施）：数据服务页面助手** —— API 详情页与告警/概览页只读 `PageAssistant`，页面守卫强制 `api_id == objectId`，页面会话只读。
3. **M17（已实施）：跨域巡检与告警联动** —— 在 `general` / `project-inspection` 中加入数据质量、数据服务健康信号，输出跨域只读巡检与证据链。

**不做**：数据服务发布/下线/回滚/删除、测试调用、API Key/鉴权/IP/脱敏策略/consumer 管理、告警规则 CRUD；数据血缘/模型↔任务关系、transform 运行时、文件图片输入继续独立立项。

---

## 1. M15 数据服务受控动作（已实施）

### 1.1 目标与边界

把 data-service 从只读诊断推进到 L3：

```text
告警处置：未读事件/数量 → 说明范围与影响 → HITL 确认 → 复查未读/事件列表
API 启停：读取 API 详情与当前状态 → 说明影响/风险 → HITL 确认 → 复查 enabled
```

不在本阶段接入：API 创建/修改/删除、发布/上线/下线/回滚、测试调用、Key/鉴权/IP/脱敏/consumer、告警规则 CRUD。

### 1.2 实施结果

- `operations.yaml` / `agent-allowlist.yaml` 新增 3 个 HITL 写工具（`domain: data-service`，`surface: domain`）：
  - `acknowledge_data_service_alert_event`（`acknowledgeEvent`，`risk: write`）：`PUT /projects/{project_code}/data-service/alert-events/{event_id}/acknowledge`；
  - `acknowledge_data_service_alert_events`（`acknowledgeAllEvents`，`risk: write`）：`PUT /projects/{project_code}/data-service/alert-events/acknowledge-all`，可选 query `apiId` 限定单个 API；
  - `set_data_service_enabled`（`setEnabled`，`risk: destructive`）：`PUT /projects/{project_code}/data-service/{api_id}/enabled`，必填 query `enabled`（`false` 停用会立即中断线上调用并返回 404）。
- 工具描述与 `prompts/domains/data-service.md`、`skills/data-service/action/SKILL.md` 统一约束：写前必须读取目标当前状态、说明动作/对象/影响；用户拒绝不重试；写后只读复查；未读数为 0 不调用批量确认；确认已读不等于问题已解决；停用 API 仅在用户明确要求时执行。
- 新增 `skills/data-service/action/` 技能与 manifest，`domain.yaml` 增加 `action` 场景；overview/troubleshooting 边界同步更新；黄金新增 D6–D9（告警确认、批量确认、停用 API、general 禁止写工具），共 52 条。
- 测试：`tests/test_data_service.py` 增加 HITL 写工具可见性、跨 profile 隔离（planning/general/其他领域无写工具）、路径渲染与风险级别校验；`test_profiles.py`、`test_skill_packages.py`、`test_catalog.py` 同步更新。

### 1.3 验证

- Python：全量 676 项 unittest、`ruff check`、`ruff format --check`、契约检查（allowlist 77 / registry 76 / contract 528）、静态黄金 52/52 通过；
- 浏览器 E2E：在 data-service 会话中要求「停用数据服务 API 6，先说明影响」，Agent 先调用 `get_data_service` 读取状态，再展示 HITL 确认卡「启用/停用数据服务 API」与参数 `{ "api_id": 6, "enabled": false }`；点击「拒绝」后状态为「已拒绝」，未修改 API 状态（`enabled=true` 不变），无写副作用。

---

## 2. M16 数据服务页面助手（已实施）

### 2.1 实施结果

- 新增只读工具 `get_data_service_runtime`（`runtimeStatus`，GET `/projects/{project_code}/data-service/{api_id}/runtime`，`surface: domain`），供数据服务 profile/general 与页面助手读取缓存/熔断状态、调用量/成功率/耗时等运行时观测；`data-service` 只读工具共 9 个。
- `pages.yaml` 新增 3 个只读页面：
  - `data-service.detail`：`object_types: [data-service-api]`，`object_id_required: true`；工具限定为当前 API 的详情、指标、运行时状态、调用日志、告警事件、未读数、告警规则 7 个只读工具；`PageToolGuard` 校验 `objectId` 为正整数 `apiId`，所有工具强制绑定 `api_id == objectId`，拒绝跨 API、项目级工具与写工具；
  - `data-service.overview`：项目级只读上下文（`objectType: data-service`，tab `overview`），开放 9 个数据服务只读工具；
  - `data-service.alerts`：项目级告警诊断上下文（tab `alerts`），开放 9 个数据服务只读工具；页面助手本身不提供告警确认/API 启停写操作，写操作仍通过 data-service 会话 HITL 或原生页面完成。
- 新增页面 prompt：`prompts/pages/data-service-overview.md`、`data-service-alerts.md`、`data-service-detail.md`；明确只读边界、告警已读不等于问题解决、无数据不能推断运行正常、不输出敏感参数/凭据。
- 前端：`DataServiceOverviewPage`、`DataServiceAlertsPage`、`DataServiceDetailPage` 挂载只读 `PageAssistant`（详情页上下文带 `objectId=apiId`、`objectName=api.name`）；扩展 `AgentPage` / `AgentPageObjectType` / 页面标题、tab 标签与默认问题。
- 测试：`tests/test_page_context.py`、`test_page_scope.py`、`test_page_agent.py`、`test_data_service.py`、`test_profiles.py`；前端 `tests/data-agent-page-context.test.mjs`。

### 2.2 验收

- API 详情页助手上下文绑定「测试」API，发布前检查调用详情、运行时状态、指标、告警规则、未读数、调用日志、告警事件，输出配置/运行/告警风险清单，声明只读且不代修改/发布/测试；
- 告警页助手正确调用未读数量、告警事件、概览与告警规则工具，在无告警事件时明确说明“无数据/无告警规则”，不声称运行监控已生效；
- 概览页助手上下文与默认问题正常挂载；跨 API 查询与写工具由 `PageToolGuard` 拒绝；
- 全量 681 项 unittest、`ruff`、契约检查（allowlist 78 / registry 77 / contract 528）、静态黄金 52/52、前端 typecheck/lint/Node 测试/build 通过；浏览器 E2E 覆盖详情页、告警页与概览页。

---

## 3. M17 跨域巡检与告警联动（已实施）

### 3.1 实施结果

- `skills/platform/inspection/scripts/project_health.py` 扩展为四域健康巡检：
  - 保留数据同步与调度工作流的实例级健康分/基线/分页口径；
  - 新增数据质量项目级健康项：读取 `get_data_quality_overview`，输出 `QUALITY_NEVER_RUN`、`QUALITY_CHECK_FAILED`、`QUALITY_RED`、`QUALITY_ORANGE`、`QUALITY_CONFIG_GAP`、`QUALITY_ALERT_MISSING` 等 findings 与 `signals.dataQuality`（执行/缺口/最近问题）；
  - 新增数据服务项目级健康项：按 `days` 映射 `range`（≤1→24h、≤7→7d、否则 30d）读取 `get_data_service_overview`、未读告警数与未读事件，输出 `API_FAILURE_RATE`、`API_NO_TRAFFIC`、`API_UNREAD_ALERTS`、`API_ALERT_STATUS_UNAVAILABLE`、`NO_APIS` 与 `signals.dataService`（调用/未读告警/最近事件）；
  - 质量/数据服务 SDK 调用失败时标记 `signals.<domain>.unavailable` 与 `coverage.<domain>.complete=false`，不把不可用当健康；旧 SDK/无对应函数时保持兼容不破坏原输出；`coverage`/`summary` 仅在实际纳管该域时追加对应域，避免破坏既有报告结构。
- `prompts/domains/general.md` 与 `skills/platform/inspection/SKILL.md` 更新：
  - 明确覆盖 data-sync / schedule / data-quality / data-service 四域；
  - 增加跨域只读告警路由：数据服务告警 → API → 指标/日志/告警规则；质量异常 → 执行/规则 → 表/模型；调度失败 → 实例/任务；
  - 强化口径：`unavailable`/`complete=false` 不得当健康，`acknowledged=false` 仅未读、`CHECK_FAILED` 是检查失败、`RUNNING/NOT_RUN` 未完成，写操作需切域走 HITL。
- 对齐 PTC SDK 路径参数替换：`sdk_gen.py` 对 `location: path` 统一按 registry 参数名替换（与 `runtime.render_path` 一致；原实现按 query 别名生成无效的 `replace("{executionNo}", ...)`，虽由 f-string 插值兜底但易误导）；增加 SDK 路径渲染回归测试。
- 黄金新增 I4（跨域质量/数据服务异常巡检、general 禁止写工具），共 53 条；`inspection.py` 覆盖率映射补充 `data-quality`/`data-service`。
- 测试：`tests/test_inspection.py` 增加数据质量/数据服务信号与不可用兼容用例；`tests/test_ptc_security.py` 增加 SDK 路径渲染回归；`test_inspection` 全量通过。

### 3.2 验收

- 全量 688 项 unittest、`ruff check`、`ruff format --check`、契约检查（allowlist 78 / registry 77 / contract 528）、静态黄金 53/53 通过；
- 使用真实后端数据运行 `project_health.py` 验证：输出 `summary` 含 dataQuality（watch，质量检查失败 + 告警无接收方）与 dataService（healthy，3 次调用 100% 成功、0 未读告警）及 `signals.dataQuality` / `signals.dataService` 明细，未输出原始日志/敏感参数；
- 浏览器 E2E：在 general 视图提问「最近数据质量或者数据服务有没有需要优先处理的异常？」，助手通过只读工具跨域定位质量执行/监控与数据服务概览/未读告警并给出优先级，未调用任何写工具；黄金 I4 验证 general 对质量/数据服务巡检问题可见 `run_skill_script`（analysis 组）且禁止告警确认/API 启停/质量写工具。

---

## 4. 平台依赖与后续

- 数据血缘/模型↔任务关系 API、transform 运行时、文件图片输入继续独立立项；
- 数据服务全生命周期写操作（发布/下线/回滚/删除、Key/鉴权/IP/脱敏、consumer、告警规则 CRUD）暂不开放，后续按业务优先级评估。
