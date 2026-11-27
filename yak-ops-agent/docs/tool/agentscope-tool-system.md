# AgentScope 2.0.12 Tool 体系

Last updated: 2026-11-19

Scope: `building-blocks/tool/` 五篇文档（overview / python-tool / mcp / skill /
manage-tools）+ `tool`、`skill`、`mcp`、`permission` 源码核对。

## 1. ToolBase

所有工具实现 `ToolBase`（`tool/_base.py:100`）。

| 字段 | 作用 |
| --- | --- |
| `name` / `description` / `input_schema` | 模型看到的工具定义 |
| `is_read_only` | 权限引擎只读快路径依据 |
| `is_concurrency_safe` | 是否允许并发执行 |
| `is_external_tool` | 是否需要外部执行 |
| `is_state_injected` | 是否注入 `_agent_state` |
| `is_mcp` / `mcp_name` | MCP 来源标识 |

关键方法：

- `check_permissions(tool_input, context)`：必须实现，返回 `PermissionDecision`；
- `check_read_only(tool_input)`：默认返回静态 `is_read_only`，可覆盖为输入相关判断
  （Bash 的 `ls` vs `rm`）；
- `match_rule` / `generate_suggestions`：权限规则匹配与建议；
- `call(**kwargs)`：工具逻辑，返回 `ToolChunk` 或 `AsyncGenerator[ToolChunk]`；
- `__call__`：框架入口，套用工具中间件，子类不要覆盖；
- 只接受关键字参数，传位置参数会 `TypeError`。

返回值：

- `ToolChunk`：流式分片，`content` / `state` / `is_last` / `metadata` / `id`；
- `ToolResponse`：聚合结果，状态优先级 **ERROR > INTERRUPTED > DENIED > SUCCESS**。

## 2. Toolkit

`Toolkit.__init__`（`_toolkit.py:88`）：

```python
Toolkit(
    tools=[...],                  # 进入 "basic" 组
    mcps=[...],                   # 进入 "basic" 组
    skills_or_loaders=[...],      # 进入 "basic" 组
    tool_groups=[ToolGroup(...)]  # 可动态开关的组
)
```

- `basic` 组永远激活，且不能出现在 `tool_groups` 参数里；
- 组名重复报错；工具名重复 warning 并覆盖；
- 有状态 MCP 必须在构造 Toolkit 前 `connect()`。

`_get_available_tools(groups)`：

1. 有 skill 时自动加入 `Skill` 查看器；
2. 存在非 basic 组时自动加入 `reset_tools`；
3. 只收集 basic + 当前激活组的工具；
4. 某个 MCP 列表失败只 warning，不影响整轮对话；
5. 调用未激活组的工具 → `ToolGroupInactiveError`，提示先调用 `reset_tools`。

`get_tool_schemas(groups)` 返回当前可用工具的 JSON Schema；schema 参与上下文 token 统计。

## 3. ToolGroup 与 Meta Tool

`ToolGroup(name, description, instructions, tools, skills_or_loaders, mcps)`：

- 非 basic 组必须有 `description`；
- `instructions` 在该组激活时返回给模型；
- 字符串 skill 路径自动包装成 `LocalSkillLoader`；
- 组可以同时包含普通工具、MCP、技能。

`ResetTools`（`tool/_builtin/_meta.py`）：

- 名称 `reset_tools`，`is_state_injected=True`，始终 ALLOW；
- 输入 schema：每个非 basic 组一个 boolean 字段；
- **语义是最终状态**：没有显式设为 `True` 的组都会被关闭；
- 调用后重写 `agent.state.tool_context.activated_groups`；
- 返回激活组及其 `instructions`；
- 激活状态随 `AgentState` 持久化。

注意：

1. 组切换会改变工具 schema，可能使 prompt 缓存失效；
2. `reset_tools` 是非只读工具，但自身 `check_permissions` 返回 ALLOW，不触发 HITL。

## 4. Skill

`Skill`（`skill/_base.py`）：`name`、`description`、`dir`、`markdown`、`updated_at`。

`LocalSkillLoader`（`skill/_local_loader.py`）：

- 扫描目录；`scan_subdir=True` 时递归查找 `SKILL.md`；
- frontmatter 中 `name` 和 `description` 必填，缺失则跳过；
- `markdown` 是 frontmatter 之后的正文；
- 按文件 mtime 缓存；读取用 `utf-8-sig`，兼容 Windows BOM。

运行机制：

1. Toolkit 收集所有 skill 的 name/description/dir；
2. 生成 `<agent-skills>` 提示块拼进 system prompt，只列名称和描述；
3. 自动注册 `Skill` 查看器（只读、始终 ALLOW）；
4. 模型调用 `Skill(skill="xxx")` 才读取完整 `SKILL.md`；
5. skill 不可直接调用，模型按指令使用已有工具执行。

## 5. MCP

| 配置 | 传输 | 生命周期 |
| --- | --- | --- |
| `StdioMCPConfig` | stdio（子进程） | 必须 stateful |
| `HttpMCPConfig` | HTTP / Streamable HTTP | stateful 或 stateless |

- 工具名命名空间：`mcp__{server_name}__{tool_name}`；
- 服务端标记 `readOnlyHint` 的工具会被权限系统当作只读；
- `enable_tools` / `disable_tools` 过滤暴露工具，二者不能有交集；
- `set_runtime_headers()` 只支持 Streamable HTTP，用于轮换 token；
  不持久化，in-flight 请求保持旧快照；协议头优先；
- `stream_progress=True` 时进度以 `CustomEvent(name="mcp_progress")` 进入回复流；
- 不经过 Toolkit 也可以 `await client.list_tools()` 拿到 `MCPTool`。

## 6. Python Tool

### FunctionTool

`tool/_adapters.py:39`：

```python
FunctionTool(
    func,
    name=None,
    description=None,
    input_schema=None,          # dict 或 Pydantic BaseModel
    is_concurrency_safe=True,   # 默认 True
    is_read_only=False,         # 默认 False
    is_state_injected=False,
    middlewares=None,
    permission=None,            # 不传 => 默认 ASK
)
```

- name/description/schema 自动从函数名、docstring、类型注解推断；
- 支持 `from __future__ import annotations`；
- **默认权限是 ASK**；只读工具自动执行靠的是权限引擎的只读快路径。

### 工具中间件

`ToolMiddlewareBase.on_tool_call(tool, input_kwargs, next_handler)`：

- 洋葱模型，第一个注册的最外层；
- `next_handler(**kwargs)` 永远返回 async generator；
- 可改写参数、重试、转换 chunk、埋点；
- 只在 `call()` 内生效；agent 级 `on_acting` 包住整个工具槽（含权限检查）。

### 外部执行

`is_external_tool=True` 且不实现 `call`；调用时产生
`RequireExternalExecutionEvent` 并暂停，外部通过 `ExternalExecutionResultEvent` 回填。
内置 `AskUser` 是例子。

与 HITL 的区别：写确认是权限 ASK → `RequireUserConfirmEvent`，工具仍在 agent 进程执行；
外部执行是工具根本不在 agent 进程跑。

### 内置工具

`Bash` / `PowerShell` / `Read` / `Write` / `Edit` / `Glob` / `Grep` /
`TaskCreate` / `TaskGet` / `TaskList` / `TaskUpdate` / `AskUser`。

- `Write`/`Edit` 强制先读后写；`Edit` 要求 `old_string` 唯一；
- `Read` 支持文本分页、图片、PDF（>10 页需 `pages`）；
- `Bash` 分层安全检查（注入模式、只读命令、危险命令、敏感路径）；
- `PowerShell` 全部 ASK；
- 默认危险文件包含 `.env`、`.ssh/`、`.gitconfig` 等。

## 7. 权限系统

`PermissionMode` 五种：

| 模式 | 行为 |
| --- | --- |
| `DEFAULT` | 默认 ASK；只读/ALLOW 规则/tool 显式 ALLOW 可放行 |
| `ACCEPT_EDITS` | 工作目录内文件读写/文件系统命令自动允许 |
| `EXPLORE` | 只读模式，修改类全部拒绝 |
| `BYPASS` | 跳过安全检查，只保留 deny/ask 规则（危险） |
| `DONT_ASK` | 所有 ASK 转 DENY，适合无人值守 |

`DEFAULT` 判定顺序（`permission/_engine.py:122`）：

```text
deny 规则 → ask 规则 → 只读快路径 → tool.check_permissions
→ allow 规则 → 默认 ASK
```

- `bypass_immune=True` 的安全 ASK 在 DEFAULT/ACCEPT_EDITS 下不能被 allow 规则覆盖；
- `PermissionContext` 包含 mode、工作目录、allow/deny/ask 规则，随 `AgentState` 持久化。

## 8. 对 yak-ops-agent 的结论

- 工具全部是 `FunctionTool`，放在 basic 组；
- 只读工具 `is_read_only=True` → 只读快路径 ALLOW；
- 写/破坏性工具 `is_read_only=False` → 默认 ASK → 我们的 HITL；
- 存在 skill 时 Toolkit 自动多注册 `Skill` 查看器，实际工具数比 registry 多 1；
- 领域扩展后应改用 `ToolGroup` + `reset_tools`，减少 schema token 和选错工具；
- registry 的 `risk` 字段是权限唯一防线，写操作误标 readonly 会绕过 HITL；
- 保持 `DEFAULT` 权限模式，不要使用 `BYPASS` / `DONT_ASK` 作为交互默认；
- 工具中间件可用于统一审计/重试/耗时，覆盖未来框架自带工具；
- MCP 当前不需要；未来可用 `MCPClient` + `set_runtime_headers` 透传逐用户身份。

## 9. 源码索引

- `agentscope/tool/_base.py` ToolBase / ToolMiddlewareBase
- `agentscope/tool/_toolkit.py` Toolkit / 工具可用性
- `agentscope/tool/_tool_group.py` ToolGroup
- `agentscope/tool/_builtin/_meta.py` reset_tools
- `agentscope/tool/_builtin/_skill.py` Skill 查看器
- `agentscope/skill/_base.py` / `_local_loader.py` Skill 加载
- `agentscope/mcp/_config.py` / `_mcp_client.py` MCP
- `agentscope/permission/_engine.py` / `_types.py` / `_context.py` 权限