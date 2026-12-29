# yak-ops-agent（AgentScope Python harness）

Data Ops 平台级智能助手（当前已接入数据同步任务/实例/日志与数据源目录；能力随工具领域扩展），基于 AgentScope 构建。
平台侧契约与安全边界见 `yak-ops-openapi/`（契约基线与 agent 白名单）。

## 定位

- 身份：`yak_agent/prompts/AGENT.md` 定义平台级助手身份与全局规则；具体能力由本次会话已接入的工具领域决定，未接入的模块不承诺操作；
- 消费方形态：外部 agent 进程（Python），通过 yak-ops REST API 接入；
- 编排：AgentScope `Agent`（ReAct 循环）开箱即用；本仓库零自定义框架代码；
- 安全模型：读工具自动执行（只读快路径）；写工具一律走 **HITL 人工确认**（`RequireUserConfirmEvent`），非交互模式默认拒绝写操作；
- PTC 对齐：`ContextConfig.tool_result_limit` 与客户端 16KB 截断保证中间结果不撑爆上下文。

## 系统提示词（文件化，不写死在代码里）

`yak_agent/prompts/` 按角色拆分，`build_agent` 按当前注册的工具领域自动组合：

```
prompts/
├── AGENT.md               # 平台身份 + 全局工作规范 + 能力边界
├── domains/
│   ├── data-sync.md       # 数据同步领域规则（创建/发布/实例/日志）
│   └── datasource.md      # 数据源目录规则
└── sections/
    ├── ptc.md             # 分析脚本（启用 PTC 时注入）
    └── workspace.md       # 工作区回读（有会话工作区时注入）
```

- 新增工具领域 = 在 `operations.yaml` 加 `domain` + 新增 `prompts/domains/<domain>.md`，无需改 Python 代码；
- 缺文件启动即失败（`main()` 会校验），部署可用 `YAK_AGENT_PROMPT_DIR` 指向自定义身份/规则目录；
- AgentScope 2.0 本身只接收 `system_prompt` 字符串（另有 `on_system_prompt` middleware），没有内置 agent.md 约定，因此这里用「文件 + 组合」的方式实现。

## 内置能力

| 能力 | 说明 |
| --- | --- |
| **Skill（技能）** | `yak_agent/skills/<domain>/<scenario>/` 标准包：`SKILL.md` + `manifest.yaml` + 可选 `scripts/`、`references/`、`assets/`。数据同步场景 `data-sync-create-task`、`data-sync-change-task`、`data-sync-troubleshooting`、`data-sync-overview`、`data-sync-verify-change`；调度场景 `schedule-overview`、`schedule-troubleshooting`、`schedule-action`、`schedule-impact`（工作流依赖与删除影响）；数据质量场景 `data-quality-overview`、`data-quality-troubleshooting`、`data-quality-action`；数据服务场景 `data-service-overview`、`data-service-troubleshooting`、`data-service-action`（告警确认/API 启停 HITL）；建模技能 `intelligent-modeling`（需求 → 完整模型设计 → 模型/原子指标草稿提案，planning profile）、`modeling-standard-check`（字段标准落标只读检查）；平台技能 `current-time`、`project-inspection`（跨域巡检）、`requirement-planning`（跨域实施计划与验收）。模型按需加载正文，脚本在 analysis 组执行 |
| **审计留痕** | 每次工具调用落 JSONL（`logs/audit/YYYY-MM-DD.jsonl`，`YAK_AGENT_AUDIT_DIR` 可改）：时间、工具、脱敏参数、成功与否、耗时——`parameters_json` 类参数只记占位符，不落盘数据源凭据 |
| **短期记忆** | Agent 内部 context：同一会话内后续问题复用已取数据（省 token） |
| **长期记忆** | ReMe 跨会话记忆（`daily/` + `digest/`）加一条常驻 profile：用户显式设定的称呼/偏好随 system prompt 注入，默认 300 token，「你是谁」类问题首轮即可用，无需先检索。详见下节 |
| **Middleware** | `CacheAwareReplyBudgetControlMiddleware`：单回复加权 token 预算（只计非缓存输入 + 输出 ×2，`YAK_AGENT_REPLY_TOKEN_BUDGET` 默认 25000），避免长会话把缓存命中的上下文重复计费；超限后收敛不再调工具——长回合的成本/时延护栏；`TracingMiddleware`：OpenTelemetry 全链路追踪，未配置 TracerProvider 时零开销，配置 collector（OTLP）后输出完整 span 树（reply/model_call/tool 层级含 token 计数与 HITL 状态） |
| **PTC（程序化工具调用）** | `run_analysis_script`：**默认关闭**（`YAK_AGENT_PTC_ENABLED=true` 才注册），开启后每次运行仍需人工确认。模型写 Python 脚本在受限执行器里跑，脚本经生成的只读 `yak_agent_sdk` 调 yak-ops API（含 `download_task_log` 全量日志），**只有结论进上下文**；SDK 不含任何凭据（宿主代理按每次运行的临时 token 注入身份），写操作在 SDK import 时硬禁，静态预检拒绝写符号，超时/输出截断/全量审计 |
| **会话工作区** | 每会话持久目录（`sessions/{sid}/workspace/`）：脚本产物跨轮存活；stdout 超长时自动 offload 落盘；`read_workspace_file` / `list_workspace_files` 只读工具回读（路径逃逸防护）。执行后端可插拔：本地=cocoon 沙箱（默认）或受限子进程，生产=DockerWorkspace |

### 技能标准包与分析工具组

- **包结构**：每个场景一个目录，`manifest.yaml` 声明 `name/version/group/required_tools`；启动期校验名字与 `SKILL.md` frontmatter 一致、`required_tools` 必须已评审（allowlist ∪ 宿主工具），不合法直接 422。没有 manifest 的旧技能默认 `basic`，保持兼容。
- **两个工具组**：`basic` 常驻；`analysis` 按需激活，承载 `run_skill_script`、`read_skill_resource`。模型侧没有日志查询工具：任何日志分析都先 `reset_tools(analysis=True)`，由技能脚本在沙箱内 `sdk.download_task_log` 下载完整日志并处理，只把结论带回上下文。
- **脚本只在沙箱内跑**：`run_skill_script` 从包内 `scripts/` 读源码，在 cocoon 沙箱执行，脚本经只读 SDK 调 API，**只有 stdout 结论回上下文**；审计记录脚本名、SHA-256、参数和退出码。分组 profile 不注册 `run_analysis_script`，现场写代码不能绕过评审过的脚本。
- **回退**：`YAK_AGENT_ANALYSIS_GROUP=false` 恢复平铺工具面（`run_analysis_script` 仍由 `YAK_AGENT_PTC_ENABLED` 单独控制）。

### 工具 profile 与域声明

- **工具分层**：`operations.yaml` / `agent-allowlist.yaml` 的 `surface` 标注层级——`platform`（跨域原语，所有 profile 常开，含通用任务/工作流实例；日志只在 analysis 脚本内下载）、`domain`（本域读写）、`inventory`（盘点只读投影）。启动期校验两处 metadata 一致，不一致直接 422。
- **profile 决定可见工具**：
  - `data-sync`（默认）= platform + 同步域 domain/inventory；
  - `schedule` = platform + 调度域 domain/inventory；
  - `general`（运维/巡检视图）= platform + 所有域 inventory + 各域**只读**域工具（概览/详情/preview）+ analysis，**没有写工具**；
  - `planning` = platform + 所有域 inventory，没有 analysis、没有写工具。
- **任务规划**：所有 profile 常驻 `TaskCreate/TaskList/TaskGet/TaskUpdate`，用于多阶段任务的拆解、依赖与进度跟踪；任务随 `AgentState.tasks_context` 持久化，不触发 HITL，也不授予写权限。需要交付用户审核/交接/验收的业务实施计划由 `planning` profile 的 `propose_execution_plan` 生成计划卡与 `plans/<id>.json|md`，任务清单不替代业务计划。使用规则见 `prompts/sections/tasks.md`。
- **技能过滤**：按所属域和 `required_tools` 可见性加载，写侧场景不会出现在只读 profile 里。
- **域声明**：`skills/<domain>/domain.yaml` 声明 `display_name`、`description`、prompt 片段、场景技能、工具域和 inventory 清单；校验场景 `SKILL.md`、prompt 文件、inventory 工具的 surface 与 allowlist。没有 `domain.yaml` 时按旧行为加载。
- **选择 profile**：`YAK_AGENT_PROFILE` 决定服务端默认 profile；前端新建会话时从 `GET /agent/catalog` 读取可用 profile，通过 `POST /agent/sessions {profile}` 选择能力域（页面会话仍由 `pages.yaml` 固定工具面）。选择结果按工作空间保存在浏览器本地。
- **能力目录**：`GET /agent/catalog` 返回 `defaultProfile`、`profiles[]` 与 `tools{}`（`label` / `category` / `domain` / `risk` / `surface` / `readOnly`）。前端工具标签与活动分组直接读取目录，未识别工具回退原始 id；新增工具只需改注册表与 allowlist，无需改前端映射。

### 接入新 API / 新能力（配置清单）

新增一个可由 Agent 调用的 REST 接口，默认只需要配置，不需要改 Python/TS 核心代码：

1. **OpenAPI 契约**：确认接口已有 `operationId`；如需新接口/字段，按仓库规范先改 OpenAPI 并生成类型。
2. **评审白名单**：在 `agent-allowlist.yaml` 增加一条 `operationId` + `tool`（工具名）+ `domain` + `surface`（`platform`/`domain`/`inventory`/`page`）+ `risk`（`readonly`/`write`/`destructive`）。只有 `script`/`sdk` 类非模型工具才需要 `kind`。
3. **工具注册表**：在 `operations.yaml` 增加同名 `id` 记录：`domain`、`surface`、`risk`、`method`、`path`、`summary`、`description`、`params`（query/body/path，`as` 映射线上字段，`enum`/`min`/`max`/`json`/`const`/`inject` 按需）。`ui.label` / `ui.category`（`exploring`/`changed`/`ran`/`other`）可选；缺省用 `summary` 去掉末尾括注作为标签，按 `risk` 推断活动分组。
4. **新业务域**（可选）：增加 `skills/<domain>/domain.yaml`（`name`/`display_name`/`description`/`prompt`/`scenarios`/`tool_domains`/`inventory_tools`）、`prompts/domains/<domain>.md` 和场景技能 `SKILL.md`；profile 会自动出现在能力目录和前端选择器中。
5. **校验**：运行 `python ../yak-ops-openapi/scripts/check_agent_operations.py`，补充/运行 `tests/` 与黄金用例，确认新工具在对应 profile 可见、风险与 HITL 行为正确。目录接口会立即返回新工具的中文标签/分类，前端活动时间线、确认卡自动生效。

写操作由 `risk=write|destructive` 自动进入 HITL 确认暂停，不需要前端额外适配。只有需要专用交互卡片（如模型/指标草稿、实施计划）或页面助手上下文时，才需要额外实现后端提案工具 + 前端 `proposal-parsers.ts` / `proposal-card-registry.tsx` 或 `pages.yaml` 页面声明；普通查询与变更工具不需要。

### 长期记忆

- **常驻 profile**：`memory/<owner>/profile.json`（用户级，跨工作区生效）与 `memory/<owner>/w-<workspace>/profile.json`（工作区级，覆盖同名字段）。用户说「记住 / 你叫 X / 以后都…」时立即写入用户级，并随 system prompt 注入；预算 `YAK_AGENT_PROFILE_BUDGET_TOKENS`（默认 300，`0` 关闭读写）。
- **检索记忆**：ReMe 的 `daily/` 与 `digest/`（dream 每天 23:00 合并）；每轮按用户消息注入 hint（`YAK_AGENT_MEMORY_BUDGET_TOKENS`，默认 1500），`memory_search` 负责长尾检索。
- **存量兼容**：结构化 profile 为空时，用 `digest/personal/*.md` 的 `description` 作为初始化摘要。
- **删除语义**：`DELETE /agent/memory` 只清当前工作区；`?all=true` 才删除用户级 profile。

## 工具（数据同步 8 读 + 8 写，数据源目录 4 读）

| 数据源目录工具（只读，自动执行） | REST 端点 |
| --- | --- |
| `list_data_sources` | `GET /projects/{code}/datasources`（keyword/type 过滤，密码脱敏） |
| `get_data_source` | `GET .../datasources/{id}`（默认 database、连接配置，密码脱敏） |
| `list_data_source_tables` | `GET .../datasources/tables`（库下表 + primaryKeys） |
| `list_data_source_columns` | `GET .../datasources/tableColumns`（字段、类型、主键） |

新建/修改同步任务时，先用以上工具取得真实的 datasourceId、库、表和字段，再构造
`parameters`；不允许编造数据源 ID 或表名。

| 读工具（自动执行） | REST 端点 |
| --- | --- |
| `list_sync_tasks` | `GET /projects/{code}/data-sync/tasks`（keyword/status 过滤） |
| `get_sync_task` | `GET .../tasks/{taskCode}`（含 parameters 模板、revision、definitionVersion） |
| `preview_sync_task` | `POST .../tasks/preview`（校验参数并渲染 YAML，无副作用） |
| `get_sync_overview` | `GET .../overview` |
| `list_sync_instances` | `GET .../instances`（status/taskCode 过滤） |
| `get_sync_instance_detail` | `GET .../instances/{id}` |
| `download_task_log`（SDK，仅脚本内） | `GET /log/download-log`（完整日志文件一次下载；不暴露为模型工具，日志正文不进入对话） |

| 技能工具（analysis 组） | 说明 |
| --- | --- |
| `read_skill_resource` | 读取技能包 `references/`、`scripts/`、`assets/` 下的文本资源，单文件 64KB 上限、结果 16KB 截断 |
| `run_skill_script` | 执行技能包 `scripts/<name>.py`，`args_json` 作为 `ARGS` 注入；cocoon 沙箱内运行，只有 stdout 回上下文 |

| 写工具（需人工确认） | REST 端点 |
| --- | --- |
| `create_sync_task` | `POST .../tasks` |
| `update_sync_task` | `PUT .../tasks/{taskCode}`（带 expectedRevision 乐观锁） |
| `publish_sync_task` | `POST .../tasks/{taskCode}/publish` |
| `unpublish_sync_task` | `POST .../tasks/{taskCode}/unpublish` |
| `run_sync_task` | `POST /executors/start-workflow-instance`（workflowCode，需确认） |
| `delete_sync_task` | `DELETE .../tasks/{taskCode}`（不可恢复） |
| `stop_task_instance` | `POST .../task-instances/{id}/stop` |
| `force_success_task_instance` | `POST .../task-instances/{id}/force-success` |

宿主侧只读工具：`get_current_time`（agent 服务器当前时间：平台时区 Asia/Shanghai、UTC、接口用的 UTC `yyyy-MM-dd HH:mm:ss`、epoch 毫秒），用于时间问答与相对时间窗口计算，无需确认。

安全边界（宿主侧固化，模型不可见/不可传）：凭证注入（每请求的 session cookie 或 token）、projectCode 来自会话绑定的工作空间、`Result<T>` 业务码校验、16KB 截断、写操作 HITL 确认。

## 使用体验（完整 agent 流程示例）

```
你> 照着 orders_daily 建一个 orders_daily_v2，目标表改成 orders_v2
    → list_sync_tasks（找 orders_daily）→ get_sync_task（取参数模板）
    → preview_sync_task（校验 YAML）
    → —— 需要确认的操作 ——  create_sync_task({...})  确认执行? [y/N] y
    → 创建成功（OFFLINE）→ publish_sync_task（再次确认）→ 已上线
你> 最近一次失败是什么原因
    → list_sync_instances(status=FAILURE) → reset_tools(analysis=True)
    → run_skill_script(analyze_failures.py) → 结论 + 实例 ID/证据行
你> 把任务 42 删了
    → 模型先说明影响并建议以下线替代 → delete_sync_task（确认框）→ 用户拒绝则停止
```

## 安装

```bash
cd yak-ops-agent
python -m venv .venv
.venv/Scripts/python -m pip install -e . -i https://pypi.tuna.tsinghua.edu.cn/simple
```

依赖清单见 `pyproject.toml`（含 AgentScope、FastAPI/uvicorn、httpx、Pydantic、cocoon 沙箱等）；开发环境用 `pip install -e ".[dev]"` 一并安装 ruff 与 pre-commit。

CI 使用 uv 和已提交的 `uv.lock` 保证依赖可复现；本地推荐用同一套命令：

```bash
python -m pip install 'uv==0.13.6'
cd yak-ops-agent
uv sync --locked --extra dev
uv run python -m unittest discover -s tests -q
uv run ruff check yak_agent tests smoke
uv run ruff format --check yak_agent tests smoke
uv run python ../yak-ops-openapi/scripts/check_agent_operations.py
uv run python smoke/golden_eval.py --static
```

要求 Python 3.11+（AgentScope 2.0 硬要求）。

## 检查清单（提交前）

上游 `e90a07f3c9 chore(ci): keep frontend workflow only` 已移除 agent 的 GitHub Actions
workflow，本分支以本地检查为门禁，提交前必须全部通过：

1. `python -m unittest discover -s tests -q`（688 用例）；
2. `ruff check` / `ruff format --check`（`yak_agent tests smoke`）；
3. `python ../yak-ops-openapi/scripts/check_agent_operations.py`（allowlist/registry/OpenAPI 一致）；
4. `python smoke/golden_eval.py --static`（53 条黄金用例的工具面可见性）；
5. 开发完成后先做深度 review，再本地提交；不推送。

## 评估（黄金问题）

- 用例定义在 `skills/<domain>[/<scenario>]/evals/golden.yaml`：E1–E11（data-sync）、S1–S9 + W1–W2（调度/跨域/依赖影响）、Q1–Q7（数据质量）、D1–D9（数据服务）、I1–I4（巡检）、M1–M8（智能建模/发布前检查/标准落标/指标检查）、P1–P3（跨域实施计划），共 53 条；
- 每条断言工具轨迹：必须/任选工具、禁止工具、是否激活 analysis、单次结果是否超过 8KB（非 analysis 工具；analysis 工具单独计数），可选回答关键词；
- 静态检查（CI 可跑，不需要模型/后端）：

  ```bash
  .venv/Scripts/python smoke/golden_eval.py --static
  ```

  校验用例 schema、工具是否存在、以及在对应 profile 下是否可见；

- 真实轨迹（需要模型和 yak-ops 后端）：

  ```bash
  .venv/Scripts/python smoke/golden_eval.py --live --project-code <id>
  .venv/Scripts/python smoke/golden_eval.py --live --project-code <id> --ids E1,E5,E7
  ```

  按轨迹评分并输出 passRate / analysis 激活率 / 超限结果数 / 工具错误数，结果写到 `reports/evals/`；
  运行前会先做一次只读预检，凭据或后端不可用时直接退出 2，不把 401 轨迹计入通过率；
  默认通过率低于 90% 时退出码 1。评估不是 LLM judge，只断言可复现的轨迹事实。

## 配置

复制 `.env.example` 为 `.env`，只需填写模型接入：`LLM_BASE_URL`（openai-compatible 端点）、`LLM_API_KEY`、`LLM_MODEL`。

平台账号与项目不再写入配置：用户身份与工作空间由前端逐请求传入（见下方"鉴权两层"）。CLI 用 `--project-code` 指定工作空间，用 `--session-id` 或 `YAK_OPS_TOKEN` 认证。

## 运行

```bash
# 交互 CLI（写操作逐条确认）
.venv/Scripts/python -m yak_agent.cli --project-code <workspaceId>
# 单问（非交互，写操作自动拒绝）
.venv/Scripts/python -m yak_agent.cli --project-code <workspaceId> "现在有哪些同步实例在运行？"
# 确定性跨域巡检（不经过模型；外部 cron 可直接调用；--days 默认 7）
.venv/Scripts/python -m yak_agent.cli --project-code <workspaceId> --inspect --days 7
# 同一份检测交给模型解释（可选的叙述层）
.venv/Scripts/python -m yak_agent.cli --project-code <workspaceId> --inspect-ai --days 7
# HTTP 服务（给前端消费；默认 127.0.0.1:8090）
.venv/Scripts/python -m yak_agent.server
```

巡检报告：

- `--inspect` 直接运行 `project-inspection/project_health.py`，写 `reports/inspection/inspection-<project>-<UTC>.json` 和 `.md`；只要求 Yak Ops 地址/令牌与 cocoon 沙箱，不要求 LLM 配置；巡检覆盖数据同步、调度工作流、数据质量概览与数据服务概览/告警（质量/服务为项目级健康项与 `signals` 明细）；
- `state-<project>.json` 记录每个 finding 的 firstSeen/lastSeen/lastAlertedAt，报告区分「新增 / 持续 / 已恢复 / 待确认」；
- 同步或调度扫描不完整时，不把缺失项判为已恢复；
- 报告默认保留最近 90 份；`--report-dir` 可改目录；`--fail-on-high` 在存在新增/持续 high 时以退出码 1 结束；
- 报告包含工作流定义负责人（`userName`，定义负责人而非值班人）；定义缺失时显示“未提供”；
- `--alert` 可推送 webhook（`generic`/`wecom`/`dingtalk`），默认只发 high，持续异常按冷却窗口抑制；`--alert-dry-run` 只预览不发送。

## 智能建模（v0 设计 / v1 模型草稿）

从业务需求走到**完整模型设计**，不创建同步任务、调度或任何平台对象：

```bash
YAK_AGENT_PROFILE=planning .venv/Scripts/python -m yak_agent.cli --project-code <workspaceId> "给电商订单做每日销售分析模型：粒度商品-日，销售额=order_items.price 求和，目标层 DWS"
```

- 只读盘点：数据源/表/字段、已有同步任务、数据域、业务过程、分层、维度、原子/派生/复合指标、字段标准/编码标准/命名词典；
- 设计产物：`models/<id>.json`（结构化模型：需求/盘点/总线矩阵/维度/事实/指标/物理表/映射/质量/假设）+ `models/<id>.md`；
- DDL：host 根据物理模型生成 **Doris DDL 草案**，不发布、不执行；
- 校验：schema、类型、对象引用 provenance、主外键、指标依赖；跨引用缺口以 `validation_warnings` 返回；
- 边界：模型设计通过 `save_model_design` 保存；建表、建同步、配调度都不在本能力内。
- v1 模型草稿：planning profile 可用 `propose_model_draft` 生成 `model_draft_proposal`；
  用户在前端确认后创建 `submit=false` 的平台模型与字段草稿（不生成版本、不发布 DDL、不建同步任务，指标需后续确认）。
- v2 原子指标草稿：planning profile 可用 `propose_metric_draft` 从设计中的**新建原子指标**生成 `metric_draft_proposal`；
  `domain_id`/`bus_process_id`/可选 `bus_type_id`/`unit_id` 必须来自盘点工具，用户确认后复用既有
  `POST /projects/{code}/modeling/atom-indicators` 创建 `submit=false` 草稿（不生成版本、不发布、不创建派生/复合指标，不自动绑定标准），
  创建成功可深链 `/kimball/indicators/atom?indicatorId=<id>` 打开（刷新保持）。
- 标准落标只读检查（Phase 4 M11）：planning/general 提供宿主工具 `audit_dimension_standards(dimension_id)`，
  只读汇总字段数、已绑定/一致/不一致、未落标字段与同名候选字段标准、编码标准候选、snake_case 命名警告；
  不修改字段、不绑定/创建标准；技能 `modeling-standard-check`。
- 指标工作台只读检查（Phase 4 M12）：`modeling.indicator.workbench` 页面助手覆盖原子/派生/复合指标，
  读取指标详情与版本历史输出发布前检查清单；页面按 tab 限定类型并绑定 `indicator_id == objectId`，
  不提交版本、不发布。
- 数据质量页面助手（Phase 4 M13）：`data-quality.overview`（质量大盘）与 `data-quality.execution.detail`
  （运行详情）接入只读 `PageAssistant`；概览页复用数据质量只读工具，运行详情页绑定 `executionNo` 及关联监控/
  规则/规则执行处理记录；不运行监控、不提交处理意见。
- 数据服务域只读（Phase 4 M14）：`data-service` profile 提供调用概览、API 列表/详情/指标/运行时状态、
  调用日志、告警事件/未读数量/告警规则 9 个只读工具；`planning` 可见概览与服务列表盘点。
- 数据服务受控动作（Phase 5 M15）：`data-service` profile 增加 3 个 HITL 写工具——单条/批量确认告警
  （`write`）、启用/停用 API（`destructive`）；技能 `data-service-action`。写前读取状态并说明影响、拒绝不重试、
  写后只读复查；创建/发布/下线/回滚/删除 API、Key/鉴权/consumer/告警规则 CRUD 仍未接入，引导人工在页面操作。
- 数据服务页面助手（Phase 5 M16）：`data-service.overview`（API 计量）、`data-service.alerts`（告警）与
  `data-service.detail`（API 详情）接入只读 `PageAssistant`；详情页守卫强制 `api_id == objectId`，页面会话
  不支持确认告警/启停写操作，写操作需走 data-service 会话 HITL 或原生页面。
- 跨域巡检与告警联动（Phase 5 M17）：`project-inspection` 健康脚本新增 data-quality / data-service 项目级
  健康项与 `signals` 明细（质量执行/缺口、服务失败率/未读告警），`general` 视图补充跨域只读告警路由
  （数据服务告警 → API → 指标/日志/告警规则；质量异常 → 执行/规则 → 表/模型）；只读发现，写操作切对应领域
  走 HITL；同时修复 PTC SDK 路径参数别名替换。

## 跨域实施计划（M4）

`planning` profile 通过 `requirement-planning` 技能把跨域需求转成可审核、可交接、可验收的实施计划：

```bash
YAK_AGENT_PROFILE=planning .venv/Scripts/python -m yak_agent.cli --project-code <workspaceId> "帮我规划热点商品销售分析的落地：从源表同步、模型设计到调度巡检"
```

- **产物**：`plans/<planId>.json`（需求/验收、带证据的盘点资产、缺口、步骤依赖、执行方式、交接路由/指令、只读验收方式）+ `.md`；
- **提案**：`propose_execution_plan` 生成 `execution_plan_proposal`，前端显示计划卡；用户可“采用计划/忽略”，步骤按 `planning_agent`（当前会话继续）、`page_assistant`（跳转数据同步页面助手并带安全转义 prompt）、`native_page`、`manual` 分流；
- **边界**：规划会话不执行任何平台写操作；计划路由只允许本地白名单，验收工具必须是 planning 可见的只读工具；验收时先读计划工件，再调用步骤声明工具输出“已完成/未完成/无法判断”与证据；
- **前端协议**：提案解析与卡片渲染已注册化（`form_proposal` / `model_draft_proposal` / `metric_draft_proposal` / `execution_plan_proposal`），未知类型只读降级，不影响历史会话加载。

## 调度与工作流处置（M5）

`schedule` profile 提供 `control_workflow_instance`（`destructive`，HITL 确认），复用平台
`POST /projects/{projectCode}/executors/execute`：

- `STOP`：仅可停止的运行中/暂停过渡状态；
- `START_FAILURE_TASK_PROCESS`：仅 `FAILURE`，从失败任务继续重试（失败实例首选）；
- `REPEAT_RUNNING`：仅已结束实例，从头完整重跑（可能重复产出，仅在明确要求时使用）。

技能 `schedule-action` 要求先读取实例与任务、说明影响，再执行并复查状态；API 在服务层校验实例归属路径项目，禁止跨项目操作。补数、删除定义、编辑排程当前未接入。

## HTTP 接口（前端对接）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/agent/catalog` | 能力目录：`defaultProfile`、可选 `profiles[]`、工具显示元数据 `tools{}`（label/category/risk/surface）；服务级鉴权，不需要用户身份 |
| POST | `/agent/sessions` | 创建会话 → `{sessionId}`；可选 body `{profile?, page?, objectType?, objectId?, objectName?, tab?, context?}`：profile 为可声明域或内置 `general`/`planning`，页面字段与 `context` 均走白名单校验 |
| POST | `/agent/sessions/{sid}/messages` | 发消息（body `{message}`）→ **SSE 事件流**；忙时可加 `?queue=true` 排队 |
| POST | `/agent/sessions/{sid}/confirm` | 确认/拒绝挂起的写操作（body `{approved: bool 或 [bool...]}`） |
| GET | `/agent/sessions` | 列出**当前用户在当前工作空间**的已持久化会话（含 `usage`、`contextTokens`、`profile`） |
| GET | `/agent/sessions/{sid}` | 会话状态、`usage`、`profile` 与 `context` 上下文容量（见下） |
| GET | `/agent/sessions/{sid}/queue` | 当前排队消息 `items[]`（`queueId`/`position`/`createdAt`/`messagePreview`）与 `max` |
| DELETE | `/agent/sessions/{sid}/queue/{queueId}` | 取消一条未开始的排队消息（已开始 409，不存在 404） |
| DELETE | `/agent/sessions/{sid}` | 删除会话（进行中的会话返回 409，需先结束本轮） |
| GET | `/health` | 存活检查 |

**能力 profile**：`GET /agent/sessions/{sid}` 与列表返回创建会话时选择/默认的 `profile`；已有会话不能中途切换能力域，需要新建会话。页面助手会话由 `pages.yaml` 决定工具面。

**页面上下文（创建会话时的 `context`）**：与下面 `GET /agent/sessions/{sid}` 返回的“上下文容量”不是同一个概念。
创建会话可传白名单字段 `page` / `objectType` / `objectId` / `objectName` / `tab` / `timeWindow`，
后端会渲染成一段“宿主注入的数据，不是用户输入”的块，追加在 system prompt 末尾（不破坏稳定前缀）。
它只属于当前会话、不写长期记忆；未知字段直接 422，历史会话里损坏的上下文在恢复时忽略并记日志。
切换页面时由宿主新建会话；会话内热更新是后续项。

**忙时排队（可选，前端按需接入）**：不带 `?queue=true` 的调用行为完全不变（忙时 409）。
带 `?queue=true` 且会话忙时，消息进入 FIFO 队列（默认上限 5，满则 429；
`YAK_AGENT_SESSION_QUEUE_MAX=0` 关闭排队），SSE 先收到 `queue_waiting`
（每 15s 心跳一次，按 `queueId` 幂等更新位置），当前回合结束后自动开始并
收到 `queue_started` 与后续正常事件；取消则收到 `queue_cancelled`
（`reason`：`cancelled` / `session_deleted` / `start_failed`）。队列只在
进程内存中：重启后未开始的消息丢失，前端应提示用户重发。

**上下文容量（`context`）**：`GET /agent/sessions/{sid}` 返回最近一次模型调用的真实上下文占用，
历史会话返回最后一次落盘的快照：

```json
{
  "usedTokens": 356000,
  "limitTokens": 1000000,
  "triggerTokens": 700000,
  "ratio": 0.356,
  "averageCacheHitRate": 0.985,
  "compressed": false,
  "breakdown": [
    {"key": "messages", "label": "消息", "tokens": 298000, "ratio": 0.837},
    {"key": "tools", "label": "系统工具", "tokens": 35000, "ratio": 0.099},
    {"key": "skills", "label": "技能", "tokens": 4300, "ratio": 0.012},
    {"key": "systemPrompt", "label": "系统提示词", "tokens": 1400, "ratio": 0.004},
    {"key": "other", "label": "其他", "tokens": 17300, "ratio": 0.048}
  ]
}
```

- `usedTokens` 是**原始**输入 token（含缓存读取），不是计费口径；`usage` 仍是计费口径（缓存读取不计费），两者不要相加。
- `breakdown` 按组件估算后归一化到 `usedTokens`，合计恒等于 `usedTokens`；`other` 含压缩摘要与格式开销。
- `averageCacheHitRate` = 累计 `cacheInputTokens / inputTokens`；`limitTokens` 取 `LLM_CONTEXT_SIZE`，`triggerTokens` 为 70% 压缩阈值。
- `GET /agent/sessions` 列表额外返回 `contextTokens`，便于会话列表展示。

**鉴权两层**：

1. **服务层**（保护 agent 服务本身）：配置 `YAK_AGENT_SERVICE_TOKEN` 后所有端点要求 `Authorization: Bearer <token>`；未配置时仅接受 loopback 调用，非本机来源 401。
2. **用户层**（数据权限边界，与原后端同一套登录认证）：前端每次请求携带三个头——`X-Yak-Session-Id`（登录换得的 sessionId）、`X-Yak-User-Id`（平台用户 id）、`X-Yak-Workspace-Id`（当前工作空间，即 projectCode）。服务端用 sessionId 调 `GET /users/get-user-info` 反查用户并校验前端传入的 user id 一致，再调 `GET /projects` 校验该工作空间已授予该用户（401/403 透传）。会话与工作空间强绑定，之后**所有工具调用与 PTC 脚本都以该用户身份、该工作空间为 projectCode 执行**。归属键优先用「用户 id + createTime」派生；`createTime` 缺失的历史用户退化为登录 session 绑定的进程内非持久身份，会话只在当前进程内可用、不落盘，避免自增 id 复用继承旧会话。确认动作的调用方写入审计。

SSE 事件类型：

| 事件 | 说明 |
| --- | --- |
| `progress` | 安全的用户可见阶段提示（`phase` / `title` / `status`），不包含模型内部推理文本 |
| `text_delta` | 回复文本增量（`delta`，带 `replyId` / `blockId`） |
| `thinking_start` / `thinking_end` | 思考阶段边界（同一 `blockId` 分组）；前端只展示阶段状态与耗时 |
| `thinking_delta` | 原始内部推理增量；服务端不向浏览器转发 |
| `tool_start` | 工具调用开始（`tool`、`toolCallId`） |
| `tool_call_delta` | 工具入参 JSON 片段（`delta`） |
| `tool_result_delta` | 工具结果文本片段（`delta`） |
| `tool_result` | 工具调用结束（`state`：success/error/denied/interrupted） |
| `usage` | 单次模型调用 token 用量（含 cache 计数；`contextTokens` 为本次调用的真实上下文大小） |
| `reply_end` | 一轮回复结束（`finishedReason`：completed/interrupted/exceed_max_iters/error，含 `error`） |
| `confirm_required` | 写操作待确认，含 `toolCalls[]` |
| `queue_waiting` | 消息已排队（`queueId`/`position`/`messagePreview`，每 15s 心跳；仅 `?queue=true` 请求，不参与断线重放） |
| `queue_started` | 排队消息开始执行（`queueId`/`turnId`；写入 EventLog，可重放） |
| `queue_cancelled` | 排队消息被取消（`queueId`/`reason`），发后关闭流 |
| `done` / `error` | 本次消息流结束 / 异常 |

**确认期间连接保持打开**——前端收到 `confirm_required` 后调用 `/confirm` 并在同一连接继续接收后续事件。`reply_end` 表示一次模型回复结束，`done` 才表示整轮 Agent 执行结束。

会话按轮持久化（`AgentState` 序列化，`YAK_AGENT_SESSION_DIR` 可配），服务重启后按会话 ID 懒加载恢复；`createTime` 缺失的历史用户不写盘，仅当前进程内可用。服务端口与绑定地址：`YAK_AGENT_PORT` / `YAK_AGENT_HOST`。

## 部署与存储边界

- **单 worker + sticky session**：`SESSIONS`、`EventLog`、确认 future、ReMe
  registry 与消息队列都在进程内，多副本会把同一会话的回合/事件/确认分裂到
  不同进程。要求 uvicorn 单 worker，网关按 `sessionId` sticky；扩容前需先做
  共享事件/会话存储（未实现）。
- **文件存储**：state/meta 原子写（tmp + `os.replace`），崩溃只会留下完整
  旧文件或完整新文件。备份只需 `sessions/`（会话状态与工作区）与 `memory/`
  （用户级长期记忆）两个目录；`logs/audit/` 为审计留痕，可按需归档。
- **保留清理（默认关闭）**：`YAK_AGENT_SESSION_RETENTION_DAYS`（按最后活动
  天数）与 `YAK_AGENT_SESSION_MAX_MB`（按总容量、最旧优先）都为 0 时不启动
  清理任务。启用后只删除**未被当前进程加载**的会话（state/meta/workspace/
  offload 一起删），不删除用户级 `memory/`；首次启用建议
  `YAK_AGENT_SESSION_CLEANUP_DRY_RUN=true` 观察日志。进程重启后，此前被
  访问过而未清理的会话会重新成为清理候选。

## 已知边界

- 前端 assistant drawer 的对接接口由 HTTP 服务（`python -m yak_agent.server`）提供，CLI 为本地运维入口；
- 工具调用审计以 JSONL 形式落盘（`logs/audit/`），可配置重定向；
- 创建/修改任务需要v2 同步需求 `parameters`（scope 和 intent） JSON——system prompt 引导模型从 `get_sync_task` 取模板修改并用 `preview_sync_task` 验证，避免凭空构造；
- 验收（5 个只读 Golden 问题、冷启动稳定性、写操作全生命周期演练）在开发环境以真实模型与真实后端执行；验收脚本强依赖 LLM 与内网后端、运行会产生真实副作用与调用成本，因此**不随仓库分发**。
