# PR B：工具治理与事件契约 — 详细方案

Status: 已合入 `upstream/main`（#1898），归档

Archived: 2026-11-23

Scope: `yak-ops-agent`，基于 PR A（上下文/压缩）、ReMe 记忆、thinking 时长修复均已合入后的 `main`

Last updated: 2026-11-23

## 1. 目标与范围

PR B 解决三件事：

1. **工具执行治理**：审计、耗时、参数脱敏从各工具内部收敛到统一的
   Agent `on_acting` 中间件，覆盖所有 toolkit 调用；
2. **启动期配置校验**：工具名冲突、保留名冲突在会话创建/启动时失败，
   工具数量/描述膨胀有可见告警；
3. **事件契约补齐**：补齐 `reply_start`、`tool_call_end`、
   `tool_result_start`、`exceed_max_iters`，并对 `hint_block`/`custom`/
   data block 明确“记录但不转发”。

包含项（来自 `docs/PLAN.md`）：

| 编号 | 事项 | 本 PR 交付 |
| --- | --- | --- |
| 2.3 | 审计/耗时收敛到工具中间件 | 统一 middleware；删除 runtime/PTC 重复审计；不做自动重试 |
| 2.4 | 工具名冲突检查 | registry 静态校验 + 组装后唯一性/保留名校验；422 拒绝会话 |
| 5.2 | SSE 剩余事件 | 新增 4 类事件；其余明确忽略策略 |
| 3.1 | 任务工具时间盒决策 | **决策：本 PR 不引入 TaskCreate/List/Get/Update**，写清触发条件 |
| 2.1 | 工具分组触发守卫 | 工具数量/schema token 告警；可配置硬上限；不做完整 ToolGroup |

不做：

- 不引入 AgentScope `Task*` 工具（见 §7）；
- 不做完整 ToolGroup 动态激活（见 §8）；
- 不引入自动重试（见 §4.4）；
- 不修改前端代码；新增事件只在 PR 描述中声明契约。

## 2. 当前工具面

`build_agent` 在启用记忆和 workspace 后实际注册 19 个显式工具：

| 来源 | 工具 | 数量 |
| --- | --- | --- |
| `operations.yaml` + allowlist | `list_sync_tasks` … `force_success_task_instance` | 15 |
| PTC（cocoon/unsafe） | `run_analysis_script` | 1 |
| workspace | `read_workspace_file`、`list_workspace_files` | 2 |
| ReMe 记忆 | `memory_search` | 1 |

Agent 内部还会加入：

- `CompressContext`（`context_config.compression_tool_enabled=True` 时，
  `_agent.py:121`、`:3377-3381`）；
- `Skill`（存在 skill 时，`_builtin/_skill.py:21`）；
- `reset_tools` 只在存在非 basic ToolGroup 时加入（`_builtin/_meta.py:25`）。

所以模型实际可见工具数为 **21**；显式工具 schema 估算
**2727 tokens**，加 `CompressContext`/`Skill` 约 **3.1k tokens**。
2.1 的 “>20 触发” 已经达到，本 PR 先告警，不阻断现有部署。

## 3. 2.3 统一工具中间件

### 3.1 设计

新增 `yak_agent/tools/audit_middleware.py`，实现 **Agent middleware**
`MiddlewareBase.on_acting`，而不是给每个 `FunctionTool` 挂 `ToolMiddlewareBase`：

```python
class ToolAuditMiddleware(MiddlewareBase):
    def __init__(self, *, caller: str = "", workspace_id: int | None = None) -> None: ...

    async def on_acting(self, agent, input_kwargs, next_handler):
        tool_call = input_kwargs["tool_call"]
        started = time.monotonic()
        final_response = None
        ok, error = False, "tool returned no final response"
        try:
            async for item in next_handler(**input_kwargs):
                if isinstance(item, ToolResponse):
                    final_response = item
                yield item
            if final_response is not None:
                ok = final_response.state == ToolResultState.SUCCESS
                error = None if ok else f"tool state: {final_response.state.value}"
        except asyncio.CancelledError:
            ok, error = False, "cancelled"
            raise
        except Exception as ex:
            ok, error = False, f"{type(ex).__name__}: {ex}"
            raise
        finally:
            audit.record_tool_call(
                tool_call.name,
                sanitize_tool_call(tool_call),
                ok,
                int((time.monotonic() - started) * 1000),
                error,
            )
```

为什么用 `on_acting` 而不是 `ToolMiddlewareBase`：

- `on_acting` 只包住 `toolkit.call_tool`（`agent/_agent.py:2797-2858`），
  **权限检查、确认、上下文写入都在外层**，正好是审计边界；
- 能看到 `toolCallId`（`ToolCallBlock.id`），比逐工具 middleware 的审计
  更容易关联 SSE / 确认记录；
- 一个实例覆盖所有 toolkit 调用，包括 operations、PTC、workspace、
  `memory_search`，以及框架内部的 `CompressContext`/`Skill`；
  不会因为新增工具忘记挂 middleware；
- `Toolkit.call_tool` 会把普通工具异常收敛成
  `ToolChunk(state=ERROR)` → `ToolResponse.state=ERROR`
  （`_toolkit.py:300-380`、`_response.py:104-120`），审计只看最终 state，
  不需要解析工具输出。

挂载方式：

- `build_agent` 创建 `ToolAuditMiddleware(caller=..., workspace_id=project_code)`，
  用 `middlewares.insert(0, audit)` 放进 Agent 列表，使它在 `on_acting`
  链最外层；`memory` 没有 `on_acting`，不影响执行顺序；
- `create_session` / `load_session` 把 `identity.owner` 传给
  `build_agent(audit_caller=...)`；CLI/smoke 为空字符串；
- 不再改 `build_tools` / workspace / memory 工具的构造签名；
- `ToolMiddlewareBase` 作为备选方案记录：逐工具挂载会漏掉框架内部工具、
  需要穿透 4 个构造点、拿不到 call id，因此不采用。

边界：

- `on_acting` 只覆盖**实际执行**的调用；权限拒绝/未知工具/参数在进入
  `toolkit.call_tool` 前失败时不会产生审计条目，确认拒绝仍由
  `session_confirm` 审计；
- `CompressContext`/`Skill` 也会被审计；如果后续觉得噪音大，可在
  middleware 里按名字过滤，不影响其它工具；
- ReMe 内部 extraction agent 的 `daily_write`/`read`/`edit` 等工具不在
  主 agent toolkit 里，不经过本中间件；它们属于记忆引擎内部，已有
  memory queue 日志与失败降级，不混入工具审计。

### 3.2 审计参数脱敏

`on_acting` 拿到的是 `ToolCallBlock`，`tool_call.input` 是模型生成的 JSON
字符串；`sanitize_tool_call()` 先 `json.loads`（失败则只记 `{"rawChars": n}`），
再按当前 `tools/runtime.execute` 的规则脱敏：

| 输入 | 审计值 |
| --- | --- |
| `toolCallId` | 原样记录（用于关联确认/SSE） |
| key 以 `_json` 结尾（如 `config_json`/`datasource_json`） | `<json omitted>` |
| key 含 `password`/`passwd`/`secret`/`token`/`authorization`/`cookie`/`api_key` | `<redacted>` |
| `code`（PTC） | `{"chars": len(code)}` |
| 其它字符串 | 截断到 200 字符 |
| 嵌套 dict/list | 只保留顶层键，值按上述规则处理 |

审计条目增加 `session`（`agent.state.session_id`）、`caller`、`workspace`
（`project_code`），不记录工具输出正文；最终 `ToolResponse.metadata` 只
白名单记录 `backend`/`exitCode`/`durationMs`，避免任意 metadata 泄露。

### 3.3 删除重复审计

- `yak_agent/tools/runtime.py:87-132`：删除 `started`、`finally` 里的
  `audit.record_tool_call`，删除 `time`/`audit` import；
- `yak_agent/ptc/runner.py:315,326,386`：删除三处 `record_tool_call`；
- PTC 工具（`tools/builder.py:82-104`）改为返回 `ToolChunk`：
  - `exitCode == 0` → `ToolResultState.SUCCESS`；
  - 非 0 或 `REJECTED:`/`REFUSED:` → `ToolResultState.ERROR`；
  - `metadata` 带 `backend`/`exitCode`/`durationMs`；
  - 文本仍是 `format_result(result)`，模型看到的内容不变；
  - `on_acting` 的最终 `ToolResponse.state` 会反映这个状态。
- 直接调用 `ptc.runner.run_analysis()` 的 smoke/CLI 不再写审计；审计只覆盖
  agent 工具调用。这是有意的边界，避免两套审计。
- HITL 拒绝/超时仍由 `session_confirm` / `session_confirm_timeout` 审计；
  `on_acting` 只审计**实际执行**的工具调用，不与确认审计重复。
- `Toolkit.call_tool` 会把普通工具异常收敛为 `ToolChunk(state=ERROR)` 并继续
  返回 `ToolResponse`，所以审计以最终 `ToolResponse.state` 为准；只有
  `DeveloperOrientedException` 会向上抛，由 middleware 的 except 记录。

### 3.4 重试决策

**本 PR 不做自动重试。** 原因：

- 操作里有创建/发布/删除/停止/强制成功，非幂等；重试可能重复副作用；
- `yak_client` 没有 idempotency key；
- Dify 的 `ToolEngine` 也是把异常映射为 tool error，不在工具边界自动重试
  （`tool_engine.py:148-172`）；
- 只读重试可以作为后续独立决策，先以审计数据判断 5xx/超时比例。

## 4. 2.4 工具名冲突与保留名

### 4.1 现状

- `Toolkit.add_tool()` 对同名工具只打 warning 并覆盖
  （`_toolkit.py:640-675`）；
- 构造 `Toolkit(tools=[...])` 不检查同组内重名；`_get_available_tools`
  用 dict 按 name 收敛，后注册的覆盖先注册的；
- `Skill`、`reset_tools`、`CompressContext` 是框架保留名。

### 4.2 设计

新增 `yak_agent/tools/validation.py`（或放在 `tools/registry.py`）：

```python
RESERVED_TOOL_NAMES = frozenset({"CompressContext", "Skill", "reset_tools"})

def validate_registry() -> None:
    # operation id 唯一；allowlist 条目必须是 operation id 或已知内建
    # tool id（当前只有 run_analysis_script），未知条目失败
    ...

def validate_tool_names(tools: list[ToolBase]) -> None:
    names = [tool.name for tool in tools]
    duplicates = sorted({name for name in names if names.count(name) > 1})
    reserved = sorted(set(names) & RESERVED_TOOL_NAMES)
    if duplicates or reserved:
        raise ToolConfigurationError(...)
```

调用点：

- `build_tools()` 开头调用 `validate_registry()`（YAML 静态错误在会话首次
  构建时暴露；`server.main()` 也在 uvicorn 启动前调用一次，属于进程启动校验）；
- `build_agent()` 在组装 operations + PTC + workspace + memory 后调用
  `validate_tool_names()`，再创建 `Toolkit`；
- 新增 `ToolConfigurationError(RuntimeError)`；`service/session.py` 捕获后
  抛 `ToolConfigurationExceeded(AgentSessionError)`，API 映射 **422**，
  返回中文 `detail`（配置写入者能定位到具体的重名/保留名）。

### 4.3 保留名处理

- `CompressContext`、`Skill`、`reset_tools` 永远保留；
- 不修改 AgentScope 内部工具名；
- 未来新增 operation/PTC/workspace/memory 工具时，新增测试防止撞名。

## 5. 5.2 SSE 事件补齐

### 5.1 新增事件

| AgentScope event | SSE `type` | payload | 用途 |
| --- | --- | --- | --- |
| `REPLY_START` | `reply_start` | `replyId,name,role` | 首个 token 前创建消息气泡/拿到 replyId |
| `TOOL_CALL_END` | `tool_call_end` | `toolCallId,replyId` | 参数生成结束，收起“生成参数”状态 |
| `TOOL_RESULT_START` | `tool_result_start` | `toolCallId,tool,replyId` | 工具开始执行，显示进度 |
| `EXCEED_MAX_ITERS` | `exceed_max_iters` | `replyId,name` | 达到轮次上限；与 `reply_end.finishedReason` 并存 |

说明：

- `reply_start` 每个用户回合只发一次：HITL 恢复走 `is_awaiting` 分支
  （`_agent.py:1119-1148`），不会重复发送；前端按 `replyId` 幂等处理
  仍是推荐做法；
- `exceed_max_iters` 是 AgentScope 的 deprecated 兼容事件
  （`_event.py:430-440`）；`reply_end.finishedReason` 仍是权威终态，
  前端不能只依赖前者；
- `tool_result_start` 的 `tool` 字段与现有 `tool_start` 的 `tool` 命名一致。

### 5.2 明确忽略的事件

| event | 处理 |
| --- | --- |
| `HINT_BLOCK` | **不转发正文**。运行时 hint 含时间、任务、上下文用量等内部状态；只 `logger.debug` 记录 `block_id/source`，避免把内部 prompt 暴露给浏览器 |
| `CUSTOM` | `logger.debug` 只记录事件 name/id；当前只可能是 MCP progress，不转发 |
| `DATA_BLOCK_START/DELTA/END` | 当前无工具产生 DataBlock，`logger.debug`，不转发 |
| `TOOL_RESULT_DATA_DELTA` | 当前无工具产生，忽略 |
| `REQUIRE_EXTERNAL_EXECUTION` | 当前无 external tool，忽略 |
| `TOOL_RESULT_END` | 已映射为 `tool_result`，保持 |
| `REPLY_END` | 已映射，保持 |

`THINKING_BLOCK_DELTA` 继续不转发（保持只传 start/end 边界）。

### 5.3 契约稳定性

- 现有事件字段不变；
- 新事件都是 additive；旧前端忽略未知事件即可；
- 事件仍由 `EventLog.emit` 打 `seq/turnId`，重放/断线恢复自然覆盖新事件；
- 不新增终态事件（`done`/`error` 不变）。

## 6. 3.1 任务工具决策

**决策：本 PR 不注册 `TaskCreate/TaskList/TaskGet/TaskUpdate`。**

理由：

1. **没有消费方**：前端没有任务面板，后端没有
   `GET /sessions/{sid}/tasks`，也没有 `task_*` SSE；任务只存在
   `AgentState.tasks_context`，用户和前端看不见，收益无法兑现；
2. **成本明确**：4 个工具 schema 实测约 **2144 tokens**
   （`TaskCreate` 650 / `TaskList` 291 / `TaskGet` 260 / `TaskUpdate` 943），
   叠加当前 21 个工具后模型可见工具变成 25 个；任务描述还会进入状态文件；
3. **现有流程可控**：数据同步的典型流程是 create → preview → publish，
   或 list → detail → log，ReAct + system prompt 已能覆盖；`max_iters=12`
   足够；
4. **触发条件**：当出现“同一请求内 ≥3 个独立子任务、跨多轮保留计划”的
   真实需求，或前端提供计划面板时，另开 PR 引入 Task 工具 + 任务 API/SSE，
   并做 schema token/使用率的时间盒测量。

AgentScope 依据：

- `tool/_task/_create_task.py:28`、`_list_task.py:19`、`_get_task.py:21`、
  `_update_task.py:57` 是工具名/描述；
- `state/_task.py:10-40` 的 `Task` 存在 `AgentState.tasks_context`
  （`state/_state.py:288`），确实可持久化；
- `_TaskToolBase.is_read_only=False`，但 `check_permissions` 固定 ALLOW
  （`tool/_task/_task_tool_base.py:22-45`）：任务工具不会触发 HITL，属于
  Agent 内部状态变更；EXPLORE 模式下权限引擎会跳过 `check_permissions` 并
  拒绝这类工具，未来若启用 EXPLORE 要单独处理。

## 7. 2.1 工具分组触发守卫

### 7.1 现状

- 21 个模型可见工具，schema 约 3.1k tokens；
- 全部在 `basic` 组；没有 ToolGroup 激活；
- `Toolkit` 的 `reset_tools` 只在存在非 basic 组时加入。

不限制的直接后果：所有 schema 每次模型调用都会重发（约 3.1k tokens ×
最多 12 轮），压缩更早触发，模型在相近工具间更容易选错/传错参数；
继续加工具最终会撞上 PR A 的上下文预算门槛（会话创建 422）。

### 7.2 本 PR 交付

在 `build_agent` 组装工具后计算：

```python
count = len(tools) + internal_tool_count(CompressContext=1, Skill=...)
schema_tokens = sum(_tool_tokens(tool) for tool in tools) + internal_estimate
logger.info("tool inventory: count=%d schema_tokens=%d", ...)
if count > settings.tool_count_warn:
    logger.warning("tool inventory above grouping trigger: ...")
if settings.tool_count_max and count > settings.tool_count_max:
    raise ToolConfigurationError(...)
```

配置：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `YAK_AGENT_TOOL_AUDIT_ENABLED` | `true` | 关闭时不挂 `ToolAuditMiddleware`，用于回滚 |
| `YAK_AGENT_TOOL_COUNT_WARN` | `20` | 达到即 warning（当前 21 会触发一次/进程） |
| `YAK_AGENT_TOOL_COUNT_MAX` | `0` | 0=不阻断；>0 时超过即拒绝会话 |
| `YAK_AGENT_TOOL_SCHEMA_WARN_TOKENS` | `6000` | schema 估算超过即 warning |

- **不默认硬失败**：当前已经是 21，硬失败会让现有部署无法创建会话；
  先用 warning + 可配置上限，等分组落地后再收紧；
- 警告按进程只打一次（避免每个会话重复刷日志），CI 测试验证触发；
- 完整 ToolGroup 分组不在本 PR：按域拆分（data-sync 核心留 basic，
  workspace/PTC/memory 视情况分组）会改变模型可见 schema 与激活流程，
  需要前端/提示词配合，另开 PR。

## 8. Dify 源码对照

Dify commit：`d9622af455ba75ae85fef41dabc528e0b1474286`

事实与引用：

1. Dify 的工具执行边界在 `ToolEngine.agent_invoke`：
   - 调用前 `agent_tool_callback.on_tool_start`
     （`api/core/tools/tool_engine.py:86`）；
   - 记录 `started_at = utc_now()`（`:88`）；
   - 成功时 `on_tool_end`（`:123`），并写入 `ToolInvoked`
     trace 的 `time_cost/started_at/ended_at`（`:130-140`）；
   - 失败时按 `ToolProviderCredentialValidationError` /
     `ToolNotFoundError` / `ToolParameterValidationError` /
     `ToolInvokeError` / `ToolEngineInvokeError` 分类调用
     `on_tool_error`（`:148-172`）。
2. Dify 的 `Tool.invoke` 负责参数类型转换与调用包装
   （`api/core/tools/__base/tool.py:49-87`），
   `get_llm_parameters_json_schema` 负责模型可见 schema（`:167`）。
3. Dify 的流式生命周期在 `stream_topic_events`：
   - 立即发送 PING（`api/core/app/apps/streaming_utils.py:35`）；
   - idle timeout 与 ping（`:52-55`）；
   - 收到 terminal event 即结束（`:70`）；
   - `StreamEvent` 枚举（`api/core/app/entities/task_entities.py:62-96`）；
   - `AgentThoughtStreamResponse` 带 `thought/observation/tool/tool_input`
     （`task_entities.py:180-194`）。
4. Dify 没有 `ToolMiddleware` 等价物；审计/耗时在 ToolEngine 和 callback
   层完成。Dify 的 `TaskState` 是应用/工作流执行状态
   （`task_entities.py:26-56`），不是 agent 的 TODO 列表，
   没有 `TaskCreate/TaskList`。

采纳 / 不采纳：

| Dify 做法 | 结论 | 原因 |
| --- | --- | --- |
| 工具调用前/后/异常三态对称回调 | 采纳 | 我们的 `ToolAuditMiddleware` 用同一 before/after/error 结构 |
| 记录 `started_at`、`time_cost`、trace | 采纳 | 审计记录 `duration_ms`；不引入 Dify trace SDK |
| 按异常类型给用户可解释错误 | 采纳思路 | 工具异常继续原样抛给 AgentScope；审计记录异常类型，不吞错 |
| ToolEngine + provider/callback 体系 | 不采纳 | 我们只有 FunctionTool，不需要 provider 抽象 |
| 工具边界自动重试 | 不采纳 | 写操作非幂等；见 §3.4 |
| Dify 的 PING/idle 心跳 | 不采纳 | `sse-starlette` 已有 keepalive；我们只保留 `stream_idle` 语义 |
| Dify 的 workflow/node 事件命名 | 不采纳 | 前端契约已按 `tool_*`/`reply_*` 命名，保持兼容 |
| `HINT_BLOCK` 类似 thought 全量下发 | 不采纳 | 运行时 hint 含内部状态；只记录不转发 |

## 9. AgentScope 2.0.12 源码依据

| 事实 | 证据 | 对方案的影响 |
| --- | --- | --- |
| `MiddlewareBase.on_acting` 包住 `toolkit.call_tool`，权限/确认/上下文写入在外层 | `middleware/_base.py:124-168`、`agent/_agent.py:2797-2858` | 审计挂这里；拿到 `tool_call.id/name/input` |
| `ToolMiddlewareBase.on_tool_call` 是逐工具洋葱链 | `tool/_base.py:42-97` | 备选；需要穿透所有构造点，且漏掉框架内部工具，不采用 |
| `Toolkit.call_tool` 把普通异常收敛为 `ToolChunk(state=ERROR)`，并在 finally 返回 `ToolResponse` | `tool/_toolkit.py:300-380`、`_response.py:51-120` | 审计只看最终 `ToolResponse.state`，不解析工具输出 |
| `FunctionTool` 成功也返回 `ToolChunk(state=RUNNING)` | `tool/_adapters.py:180-195` | 不能靠中间 chunk 判成功；最终 `ToolResponse` 才是 SUCCESS |
| `ToolResponse.state` 取值 `success/error/interrupted/denied` | `tool/_response.py:51-65`、`message/_block.py:194-201` | 失败状态集合和错误记录 |
| `Toolkit.add_tool` 对重名只 warning 并覆盖 | `tool/_toolkit.py:640-675` | 必须在构建期自己检查重名 |
| `ToolGroup` 不检查组内工具重名 | `tool/_tool_group.py` | 同上 |
| `Skill` 存在时自动注册，`reset_tools` 在非 basic 组时注册 | `_builtin/_skill.py:21`、`_builtin/_meta.py:25` | 保留名集合 |
| 压缩工具名 `CompressContext`，在 reasoning 前加入 toolkit | `agent/_agent.py:121`、`:3377-3381` | 预留名；`on_acting` 会审计到 |
| 事件枚举/载荷 | `event/_event.py:25-66`、`:339-361`、`:430-440` | 5.2 映射依据 |
| Task 工具/状态 | `tool/_task/*`、`state/_task.py:10-40`、`state/_state.py:288` | 3.1 决策依据 |

## 10. 文件改动清单

| 文件 | 改动 |
| --- | --- |
| `yak_agent/tools/audit_middleware.py` | 新增 `ToolAuditMiddleware(MiddlewareBase.on_acting)`、参数脱敏 |
| `yak_agent/tools/validation.py` | 新增 registry/assembled 校验、保留名、inventory |
| `yak_agent/tools/registry.py` | 调用静态校验（或 validation 导入） |
| `yak_agent/tools/builder.py` | PTC 返回 `ToolChunk`；删内部审计 |
| `yak_agent/tools/runtime.py` | 删除 `audit`/`time` 和 finally 审计 |
| `yak_agent/ptc/runner.py` | 删除三处 `record_tool_call` |
| `yak_agent/agent/builder.py` | 创建 audit middleware、校验工具名、inventory、接收 `audit_caller` |
| `yak_agent/api/sse.py` | 4 个新事件 + 忽略策略 |
| `yak_agent/api/server.py` | `main()` 启动前调用 `validate_registry()` |
| `yak_agent/config.py` | tool 数量/schema 阈值 |
| `yak_agent/service/errors.py` | `ToolConfigurationExceeded` |
| `yak_agent/api/errors.py` | 422 映射 |
| `yak_agent/service/session.py` | 传 `audit_caller`；捕获工具配置错误 |
| `tests/test_tool_audit.py` | `on_acting` 审计/脱敏/异常/ToolResponse 状态 |
| `tests/test_tool_validation.py` | 重名/保留名/静态校验/inventory |
| `tests/test_sse_events.py` | 新事件与忽略策略 |
| `tests/test_tool_permissions.py` | 保持现有权限不变量，新增工具名唯一性断言 |

## 11. 测试计划

1. **审计中间件（`on_acting`）**
   - `next_handler` 返回 `ToolResponse(state=SUCCESS)`：审计 `ok=True`、
     `duration_ms>=0`、记录 `toolCallId`；
   - `ToolResponse(state=ERROR/DENIED/INTERRUPTED)`：审计失败，错误只记状态；
   - 上游抛 `DeveloperOrientedException`：审计失败并继续抛；
   - 流式多 chunk + 最终 `ToolResponse`：chunk 原样透传，只审计一次；
   - 取消：审计 `cancelled`；
   - `code`/`*_json`/`password` 参数脱敏；审计输出不含原文；
   - `ToolResponse.metadata` 只白名单记录 `backend`/`exitCode`/`durationMs`。
2. **PTC**
   - `run_analysis_script` 成功/失败返回 `ToolChunk` 状态正确；
   - 失败时模型仍收到原 JSON 文本；
   - 删除内部审计后，`on_acting` 审计仍带 backend/exitCode（来自 PTC
     `ToolChunk.metadata`）。
3. **校验**
   - operation id 重复 → `ToolConfigurationError`；
   - allowlist 未知条目（既不是 operation 也不是 `run_analysis_script`）→ 错误；
   - 组装后重名 → 422 `ToolConfigurationExceeded`；
   - `CompressContext`/`Skill`/`reset_tools` 保留名冲突 → 422；
   - 正常 21 工具通过。
4. **inventory**
   - 超过 warn 阈值只 warning 一次；
   - `tool_count_max>0` 超限失败；
   - schema token 估算包含显式工具。
5. **SSE**
   - `reply_start`/`tool_call_end`/`tool_result_start`/`exceed_max_iters`
     的 payload、`seq/turnId`；
   - `HINT_BLOCK` 不产生前端事件、日志不含 hint 正文；
   - `CUSTOM`/data block 不产生事件；
   - 现有事件与重放行为不变。
6. **回归**
   - 全量 `unittest`、`ruff check`、`ruff format --check`（changed files）。

手工/联调验收：

- 前端收到 `reply_start` 后创建气泡，首个 `text_delta` 不重复建；
- `tool_call_end` 后参数卡片进入“已生成”；
- `tool_result_start` 后显示执行中，`tool_result` 后完成；
- 达到 `max_iters` 时 `reply_end.finishedReason=exceed_max_iters`，
  前端显示“轮次上限”提示；
- 审计 JSONL 中每次工具调用一条，无 runtime/PTC 重复条目；
- 工具名冲突时创建会话返回 422，错误信息含冲突名。

## 12. 风险与回滚

| 风险 | 处理 |
| --- | --- |
| 删除 runtime/PTC 审计导致直接调用无审计 | 明确审计边界是 agent 工具调用；smoke/CLI 不承诺审计 |
| PTC 返回 `ToolChunk(ERROR)` 改变模型行为 | 保留原 JSON 文本；只改 state，联调验证模型仍能读取 stderr |
| `reply_start` 重复（已核实不存在） | HITL 恢复走 `is_awaiting` 分支不重发；前端按 `replyId` 幂等兜底 |
| 21 工具 warning 每个会话刷日志 | 进程级只警告一次 |
| `on_acting` 看不到权限拒绝/参数解析失败 | 确认拒绝由 `session_confirm` 审计；本 PR 只审计实际执行，边界写进 PR |
| 保留名集合过宽导致误报 | 当前 operation 无冲突；测试覆盖；未来新增工具先检查 |
| 工具配置错误导致会话 422 | 属于部署配置错误，启动/首次会话暴露；日志含具体名称 |
| `ToolAuditMiddleware` 影响流式时延 | 只透传 chunk，不缓冲；耗时统计在流结束后 |

回滚：设置 `YAK_AGENT_TOOL_AUDIT_ENABLED=false` 可移除审计中间件（校验和
inventory 保留）；新增 SSE 事件为 additive，前端忽略即可；配置阈值可关闭
硬上限。

## 13. 前端适配

- 文件：`yak-ops-ui/apps/web/**` 由前端同事维护，本 PR 不修改；
- 新增事件：
  - `reply_start {replyId,name,role}`
  - `tool_call_end {toolCallId,replyId}`
  - `tool_result_start {toolCallId,tool,replyId}`
  - `exceed_max_iters {replyId,name}`
- 现有字段不变；未知事件应忽略；
- `HINT_BLOCK` 不下发，前端不需要处理；
- 验收：断线重放后，新事件仍按 `seq` 恢复；HITL 恢复期间前端状态不重建。

## 14. 交付顺序

1. `feat(agent): add tool audit middleware`（2.3，含 PTC 改造）
2. `feat(agent): validate tool names and inventory`（2.4 + 2.1）
3. `feat(agent): complete tool lifecycle SSE events`（5.2）
4. `docs(agent): record task-tool decision`（3.1，仅本地文档/PR 描述）
5. 全量测试、ruff、手工 SSE 验收，更新 PR 描述。

PR B 单独分支 `feat/agent-tool-governance`，基于最新 `main`（PR A/ReMe/thinking
修复已合入），不依赖未合并 PR。

## 15. 实施结果（2026-11-20）

- 新增 `tools/audit_middleware.py`：`on_acting` 审计，覆盖所有 toolkit 调用；
- 新增 `tools/validation.py`：registry/assembled 校验、保留名、inventory；
- `tools/builder.py`：PTC 返回 `ToolChunk`，删除 runtime/PTC 内部审计；
- `agent/builder.py`：接入审计 middleware、工具名校验、inventory、`audit_caller`；
- `api/sse.py`：`reply_start`、`tool_call_end`、`tool_result_start`、
  `exceed_max_iters`，以及 hint/custom/data 忽略策略；
- `service/session.py` + errors：工具配置错误映射 422；
- 配置：`YAK_AGENT_TOOL_AUDIT_ENABLED`、`YAK_AGENT_TOOL_COUNT_WARN/MAX`、
  `YAK_AGENT_TOOL_SCHEMA_WARN_TOKENS`。

验证：

- `unittest discover`：213 tests OK；
- `ruff check` / `ruff format --check`：通过；
- 手工 inventory：21 个模型可见工具，warning 一次；
- 手工真实 Agent 工具调用：审计 JSONL 一条，含 `toolCallId/session/caller`；
- PTC 成功/非零退出分别返回 `SUCCESS`/`ERROR` ToolChunk。