# AgentScope 2.0.12 Workspace

Last updated: 2026-11-19

Scope: `building-blocks/workspace/` 四篇文档（overview / run-workspace /
manage-resources / mcp-gateway）、`deploy/workspace-manager.md`，以及
`agentscope/workspace`、`agentscope/app/workspace_manager` 源码核对。

## 1. Workspace 是什么

Workspace 是 agent 的**执行与持久化环境层**，不只是目录。`WorkspaceBase` 统一管理：

| 能力 | 内容 |
| --- | --- |
| 内置工具 | `Bash`/`PowerShell`、`Read`/`Write`/`Edit`、`Glob`/`Grep`，全部绑定同一执行后端 |
| 技能 | `skills/` 下的 `SKILL.md`，按 agent 分区 |
| MCP | `.mcp` 声明 + 按 agent/session 隔离的客户端实例 |
| 上下文 offload | 压缩消息、被截断的工具结果、图片落盘，实现 `Offloader` 协议 |

统一目录结构：

```text
{workdir}/
├── .mcp          # 按 agent/session 的 MCP 声明
├── data/         # 卸载的多模态文件，sha256 去重
├── skills/       # .seed 模板 + 每个 agent 的独立分区
└── sessions/     # 每个会话的 context.jsonl 与 tool_result-*.txt
```

## 2. 后端实现

| 后端 | 运行环境 | 持久化 |
| --- | --- | --- |
| `LocalWorkspace` | 本机文件系统 | 主机 `workdir` |
| `BubblewrapWorkspace` | Linux bwrap 沙箱 | `host_workdir` 挂到 `/workspace`；不传则临时目录 |
| `DockerWorkspace` | Docker 容器 | 主机 `workdir` bind mount 到 `/workspace`；不传则临时容器 |
| `E2BWorkspace` | E2B 云沙箱 | 沙箱文件系统，元数据记录 id，重连恢复 |
| `DaytonaWorkspace` | Daytona 云沙箱 | 按标签重新挂接 |
| `K8sWorkspace` | Pod + PVC | 按工作区标识派生的名称重新挂接 |
| `OpenSandboxWorkspace` | OpenSandbox 沙箱 | 按 metadata 重连 |
| `AppleContainerWorkspace` | Apple Container | 包内已导出，文档总表未列 |

隔离差异：

- `LocalWorkspace` **没有沙箱**，工具直接在主机执行；
- `BubblewrapWorkspace` **共享主机网络命名空间**（含回环服务与云元数据地址），
  官方要求 `share_net=True`；
- `Docker` / `K8s` / 云沙箱提供文件系统与进程隔离，但**网络出口不由 workspace
  统一限制**——PTC 那种"只允许 yak-ops API host"的白名单不在这一层；
- 沙箱类后端的 MCP 服务运行在沙箱内部，主机通过 MCP Gateway 访问。

## 3. 接口

### 生命周期

```python
async with LocalWorkspace(workdir="...") as ws:
    ...
# 或
await ws.initialize()
...
await ws.close()
```

- `initialize()`：开通后端、恢复 `.mcp`、准备技能种子；
- `close()`：释放资源与连接；
- `reset()`：清空 MCP、技能、会话状态；**不会重新 seed** `skill_paths`；
- `purge_session(agent_id, session_id)`：清掉单个会话的 offload 文件与状态。

### 资源发现（装配 agent 用）

- `list_tools()`：6 个内置工具，绑定当前后端；Windows 下 shell 为 `PowerShell`；
- `list_mcps(agent_id, session_id)`：按 agent/session 返回 MCP 客户端；
- `list_skills(agent_id)`：按 agent 返回技能；
- `get_instructions()`：返回 workspace 说明，`Agent` 在 offloader 是
  `WorkspaceBase` 时自动拼进 system prompt；
- `get_backend()`：自定义工具可绑定同一执行环境。

### Offload（`Offloader` 协议）

- `offload_context(session_id, msgs)` → `sessions/{session_id}/context.jsonl`；
- `offload_tool_result(session_id, tool_result)` →
  `sessions/{session_id}/tool_result-{id}.txt`；
- `offload_data_block(block)` → `data/<sha256>.<ext>`。

### 动态资源管理

```python
await ws.add_mcp(client, agent_id="...", session_id="...")
await ws.remove_mcp("name", agent_id="...", session_id="...")
await ws.add_skill("./skills/web-search", agent_id="...")
await ws.remove_skill("web-search", agent_id="...")
```

## 4. 资源隔离

- **MCP**：按 `(agent_id, session_id)` 隔离，首次 `list_mcps` 才建连；有状态客户端
  不跨会话共享；`max_live_stateful_mcps` 做 LRU 上限；未挂载 `workdir` 的临时容器
  只把声明放内存，容器销毁即丢；
- **Skill**：按 `agent_id` 隔离；`skill_paths` 先写入 `skills/.seed`，每个 agent
  首次访问时复制出独立分区；`reset()` 后不会重新 seed；
- **会话**：`sessions/{session_id}/` 下存 `context.jsonl` 与 `tool_result-*.txt`。

## 5. MCP Gateway（沙箱后端）

沙箱内的 stdio MCP 无法直接跨边界，方案是在沙箱内跑一个 FastAPI 网关：

- 主机侧用 `GatewayMCPClient` / `GatewayMCPTool` 适配，对 Toolkit 来说与本地 MCP
  无区别；
- 主机→网关通过后端 `exec_shell` 执行 `curl`，请求在沙箱内发起；
- 网关只监听沙箱回环，使用每次 `initialize()` 生成的 Bearer token；
- Bubblewrap 共享网络，额外用实例随机数防止端口竞争导致 token 泄漏；
- 网关端点：`/health`、`/mcps`、`/mcps/{name}/tools`、
  `/mcps/{name}/tools/{tool}`、`/mcps/{name}/runtime-headers`。

## 6. Workspace Manager（部署侧）

多租户服务里，谁用哪个 workspace、缓存与淘汰由 `WorkspaceManagerBase` 负责。

| 策略 | 共享范围 |
| --- | --- |
| `PER_AGENT`（默认） | 同一 `(user_id, agent_id)` 的所有 session 共用一个 workspace |
| `PER_SESSION` | 每个 session 独立 |
| `PER_USER` | 同一 user 的所有 session 共享（不分 agent） |

- `workspace_id` 在创建 session 时计算一次并持久化；显式指定会覆盖策略；
- 管理器按 `workspace_id` 缓存，命中 O(1)，未命中加 `asyncio.Lock` 防止重复创建；
- 空闲 TTL 默认 3600 秒驱逐；沙箱类后端有后台 sweeper；
- `close_all()` 在应用关闭时统一释放；
- 单机用 Local/Bubblewrap/Docker，横向扩容用 E2B/Daytona/OpenSandbox/K8s。

## 7. 对 yak-ops-agent 的结论

### 现状

`yak_agent/workspace.py` 的 `SessionWorkspace` 是一个自定义最小目录助手：

- 不是 `WorkspaceBase`，没有 `.mcp` / `data/` / `skills/` 布局；
- 提供持久目录、PTC stdout offload、`read_workspace_file` / `list_workspace_files`；
- PTC 沙箱是独立的 cocoon 执行器，不走 workspace 后端。

### 短期：只实现 Offloader，不引入完整 Workspace

直接拿 `LocalWorkspace` 当 offloader 有一个坑：

- `Agent` 只在 `isinstance(offloader, WorkspaceBase)` 时把 `get_instructions()`
  拼进 system prompt；
- `LocalWorkspace` 默认指令会告诉模型"你有 Bash/Read/Write/git，按项目建目录"，
  **但我们的 toolkit 并没有注册这些工具**，会造成能力声明与实际工具不一致。

因此短期建议：

1. 在 `SessionWorkspace` 上实现 `offload_context` / `offload_tool_result` /
   `offload_data_block`，落盘到 `offload/`；
2. 在 system prompt 里补一句"被截断的内容在 `offload/...`，用
   `read_workspace_file` 回读"；
3. 不引入 Bash/Write 等工具，保持当前最小工具面。

### 中期：可迁移到 WorkspaceBase + WorkspaceManager

如果以后需要文件工具、技能热管理、MCP，或 PTC 之外还要通用沙箱：

- `LocalWorkspace(workdir=...)` 作为每个 `(用户, 工作空间)` 的工作区；
- 用 `WorkspaceManager` 管生命周期：把 `agent_id` 编码成
  `yak-sync-{workspaceId}`，或在创建会话时显式传入
  `workspace_id = hash(userKey, workspaceId)`；
- 只暴露精选工具（如 `read_workspace_file` / `list_workspace_files`），
  不暴露 Bash/Write；
- 删除会话用 `purge_session()`，不再自己删目录。

### 其他

| 项 | 结论 |
| --- | --- |
| PTC 后端 | 不建议直接换成 `DockerWorkspace`：只读 SDK + 出口白名单代理是 PTC 的核心约束，workspace 不提供等价能力 |
| 技能 | 当前 `LocalSkillLoader` 已够用；`skills/.seed` 分区适合多 agent 共享技能，我们单 agent 暂不需要 |
| MCP | 当前不需要；未来接平台 MCP 网关时可直接用 `MCPClient` / workspace 的 MCP 管理 |
| 安全 | `LocalWorkspace` 无沙箱；如引入文件工具，必须配权限模式/工作目录，不能默认放开 |
| 多租户 | Manager 的 `PER_AGENT` / `PER_USER` 与 `(用户, 工作空间)` 模型接近，但需要把 workspace 维度编码进 agent_id 或显式 workspace_id |

## 8. 源码索引

- `agentscope/workspace/_base.py:261` `WorkspaceBase`
- `agentscope/workspace/_local_workspace.py:65` `LocalWorkspace`
- `agentscope/workspace/_sandboxed_base.py` 沙箱基类与 MCP gateway 生命周期
- `agentscope/workspace/_offload_protocol.py` `Offloader`
- `agentscope/workspace/_docker/_docker_workspace.py:43` `DockerWorkspace`
- `agentscope/workspace/_utils.py:21` `DEFAULT_WORKSPACE_INSTRUCTIONS`
- `agentscope/app/workspace_manager/_base.py:18` `IsolationPolicy` / Manager