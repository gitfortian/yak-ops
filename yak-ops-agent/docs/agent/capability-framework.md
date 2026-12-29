# Agent 能力接入框架（配置驱动）

Status: 当前

Last updated: 2026-12-29

Scope: `yak-ops-agent` + `yak-ops-ui/apps/web` 的 Agent 前后端扩展方式。

## 目标

新增一个平台能力时，优先只改配置：

```text
OpenAPI 接口
  → agent-allowlist.yaml（评审边界：是否允许模型看到/调用）
  → operations.yaml（工具 schema：路径、参数、风险、描述）
  → 可选 skills/<domain>/domain.yaml + prompts/domains/<domain>.md + 场景技能
  → GET /agent/catalog 自动下发给前端（标签、活动分组、可选 profile）
```

普通只读/写工具不需要改 Python 核心或前端代码；写/破坏性工具由 `risk` 自动走 HITL 确认暂停。

## 后端配置

### 1. 白名单 `agent-allowlist.yaml`

```yaml
- operationId: queryWorkflowInstanceList
  tool: list_workflow_instances
  domain: schedule
  surface: platform      # platform | domain | inventory | page
  risk: readonly         # readonly | write | destructive
  note: 工作流实例列表
```

- `operationId` 必须存在于 `yak-ops-openapi` 生成的 `yak-ops-3.1.json`；
- `tool` 是模型看到/调用的工具名，建议 snake_case；
- 仅非模型工具使用 `kind: script | sdk`（例如 `run_analysis_script`、脚本 SDK `download_task_log`）。

### 2. 工具注册表 `operations.yaml`

```yaml
- id: list_workflow_instances
  domain: schedule
  surface: platform
  risk: readonly
  method: GET
  path: /projects/{project_code}/workflow-instances
  summary: 列出工作流执行实例（分页，最新在前）
  description: |
    模型何时调用、返回哪些字段、分页限制和注意事项。
  params:
    - { name: state_type, type: string, required: false, description: 状态过滤, location: query, as: stateType, enum: [...] }
    - { name: page_no, type: integer, required: false, description: 页码，从 1 开始, location: query, as: pageNo, min: 1, default: 1 }
  ui:                    # 可选
    label: 查询工作流实例
    category: exploring  # exploring | changed | ran | other
```

- 缺省显示标签取 `summary` 去掉末尾括注；缺省活动分组按 `risk`/`kind` 推导；
- 路径中的 `{project_code}` 由宿主注入，不需要 `params`；
- 敏感/固定值用 `const`，宿主注入值用 `inject`，模型不可见；
- 启动期会校验 `risk`/`surface` 以及 `ui` 字段，未知值直接 422。

### 3. 新业务域（可选）

```text
yak_agent/skills/<domain>/
  domain.yaml         # name / display_name / description / prompt / scenarios / tool_domains / inventory_tools
  <scenario>/SKILL.md + manifest.yaml + 可选 scripts/ references/ assets/
yak_agent/prompts/domains/<domain>.md
```

`domain.yaml` 声明后：

- 该域成为可选会话 profile，自动出现在 `GET /agent/catalog` 与前端能力域选择器；
- `inventory_tools` 只允许 `surface: inventory` 且必须在白名单；
- 所属域技能按其 `required_tools` 在当前工具面可见时加载。

### 4. 宿主工具（非 REST）

纯宿主侧能力（工作区读写、提案、任务清单等）不走 `operations.yaml`：

- 在 `tools/` 中实现构建函数并在 `tools/builder.py` 挂载；
- 在 `skill_packages.py` 的 `HOST_TOOLS` 登记（供技能 `required_tools` 校验）；
- 在 `catalog.py` 的 `_HOST_TOOLS` 补显示标签/分类；
- 需要模型调用则按既有方式返回 `ToolChunk`，需要前端卡片则走 Proposal Envelope。

## 前端框架

- **能力目录**：`useAgentCatalog()` / `GET /agent/catalog` 提供 `profiles[]` 与 `tools{label,category}`；活动时间线、工具详情、确认卡全部读目录，未知工具回退原始 id。
- **能力选择**：新建会话时 `CapabilitySelector` 展示目录里的 profiles，`POST /agent/sessions {profile}` 创建；已有会话 profile 不可变，需新建会话。选择按工作空间记录在 `localStorage`。
- **提案协议**：统一 `proposal` / `form_proposal` 事件，解析器注册表 `proposal-parsers.ts`、卡片注册表 `proposal-card-registry.tsx`；未知类型只读降级。
- **页面助手**：`pages.yaml` 固定只读工具面与 prompt；页面侧传 `AgentPageContext` 接入 `PageAssistant`。

## 校准命令

```bash
cd yak-ops-agent
.venv/Scripts/python -m unittest discover -s tests -q
.venv/Scripts/python ../yak-ops-openapi/scripts/check_agent_operations.py
.venv/Scripts/python smoke/golden_eval.py --static
.venv/Scripts/python -m ruff check yak_agent tests smoke

cd ../yak-ops-ui
npm run typecheck
npm run test:data-agent-catalog
```
