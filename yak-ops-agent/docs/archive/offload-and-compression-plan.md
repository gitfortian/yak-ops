# PR A 详细方案：上下文与压缩闭环

Status: 已实施（PR #1894），归档

Archived: 2026-11-23

Last updated: 2026-11-20

Scope: `yak-ops-agent`，一个 PR 交付 1.2 / 1.5 / 1.4 / 1.7 / 1.11。
本文件只做方案，不动 `yak-ops-ui`。

## 1. 目标

- 被压缩的上下文、被截断的工具结果、被移出的二进制块都能从 workspace 回读；
- 模型知道 `offload/...` 路径是什么、该用哪个工具读；
- 压缩工具可由模型在任务边界主动触发，自动压缩仍作为兜底；
- 接入 ReMe 之前有可计算的上下文余量门槛，避免 system prompt + 记忆
  顶爆小窗口模型；
- offload 文件与 session 生命周期一致，删除/迁移不会留下悬空路径。

## 2. 现状

- `SessionWorkspace`（`yak_agent/workspace.py`）只有 `offload()`、`read_file()`、
  `list_files()`，没有实现 AgentScope `Offloader` 协议；
- `build_agent()` 没有传 `offloader`，Agent 的压缩/截断只留
  `<<<TRUNCATED>>>` 提示，原文丢失；
- `ContextConfig(compression_tool_enabled=False)`，模型无法主动压缩；
- 自定义 offloader 不是 `WorkspaceBase`，`_get_system_prompt()` 不会自动拼
  workspace 说明（`_agent.py:3337-3341`）；
- `context` 为空但 system prompt + summary 超过阈值时，框架直接抛
  `RuntimeError`（`_agent.py:520-545`）；
- 删除 session 时 `persistence.delete_files()` 会 `rmtree` 整个 session 目录，
  offload 文件随之删除；但没有测试证明，也没有说明路径可迁移性。

## 3. Dify 源码对照

- 仓库：`langgenius/dify`，commit `d9622af455ba75ae85fef41dabc528e0b1474286`。
- 已读源码：
  - `api/core/memory/token_buffer_memory.py:95-103`
    `PreparedHistory.get_prompt_messages()` 按 `max_token_limit` 从最旧消息开始
    `pop(0)`，直到 token 数低于上限；
  - `api/core/memory/token_buffer_memory.py:338-348`
    `get_history_prompt_messages(max_token_limit=2000)` 是 chat/agent 的默认入口；
  - `api/core/app/apps/chat/app_runner.py:85`、`agent_chat/app_runner.py:80`
    每次运行前构造 `TokenBufferMemory`。

采纳：

1. **先算预算再发模型**：Dify 在构造 prompt 前按 token 上限裁剪历史；我们也在
   回合前计算 `system + tools + memory` 的余量，而不是等框架压缩时抛错。
2. **优先丢最旧内容**：Dify `pop(0)` 的顺序提示我们，offload/压缩应保留最近
   上下文；AgentScope 的 `reserve_ratio` 已实现这一点，我们只补充回读能力。

不采纳 / 差异：

- Dify 直接丢弃超出 token 上限的历史，没有摘要、没有 offload 文件；我们保留
  AgentScope 的 summary 机制，并把被压缩内容写盘供回读。
- Dify 的记忆是 DB 消息表 + `TokenBufferMemory`；我们仍是文件 + AgentState，
  不引入数据库。
- Dify 没有“压缩工具”概念；我们启用 AgentScope 的 `CompressContext` 工具。

## 4. 设计

### 4.1 SessionWorkspace 实现 Offloader

在 `yak_agent/workspace.py` 增加三个 `async` 方法与内部辅助函数：

```python
async def offload_context(self, session_id: str, msgs: list[Msg]) -> str:
    # 追加 JSONL：offload/context.jsonl；返回 "offload/context.jsonl"

async def offload_tool_result(self, session_id: str, tool_result: ToolResultBlock) -> str:
    # offload/tool_result-<safe-id>.txt；返回相对路径

async def offload_data_block(self, block: DataBlock) -> DataBlock:
    # Base64Source -> offload/data/<sha256(base64)>.<ext>
    # 返回 DataBlock(source=URLSource("workspace:///offload/data/..."))
```

细节：

- **路径**：全部在 `workspace/offload/` 下，返回 workspace 相对路径
  （不带 `workspace:///`），Agent 会把它拼进 system-reminder；模型可直接
  传给 `read_workspace_file`。
- **context.jsonl**：`deepcopy(msgs)` 后递归把内联 `Base64Source` 换成
  `workspace:///offload/data/...`，再 `msg.model_dump_json()` 逐行追加；
  空列表不写空行。重复压缩继续追加，不覆盖。
- **tool_result**：文本块直接拼接；`DataBlock` 写成
  `<data url='...' name='...' media_type='...'/>` 占位；文件名对
  `tool_result.id` 做 `re.sub(r"[^\w.-]", "-", id)`，冲突时追加 `(1)`、`(2)`。
- **data**：对 base64 文本做 sha256（与 WorkspaceBase 一致），
  `mimetypes.guess_extension` 推断扩展名，缺省 `.bin`；已存在则跳过写入；
  非 `Base64Source` 原样返回。
- **路径安全**：复用 `resolve()`，并让 `resolve()` 支持
  `workspace:///offload/...` 前缀（去掉 scheme 后再解析），继续拒绝 `..`
  逃逸。
- **同步 IO**：方法声明为 async 以匹配协议，内部直接读写（单进程、文件小）；
  不额外引入线程池。

### 4.2 接上 Agent 与 system prompt（1.5）

`agent/builder.py`：

```python
agent = Agent(..., offloader=workspace if workspace is not None else None)
```

`agent/prompt.py` 增加固定说明，`build_agent` 在 workspace 存在时追加：

```text
## 工作区与截断内容
压缩上下文和超长工具结果会保存到当前工作区：
- offload/context.jsonl：被压缩的历史消息（JSONL）
- offload/tool_result-<id>.txt：被截断的工具结果
- offload/data/：图片或二进制附件
看到 <<<TRUNCATED>>> 或 offload/... 路径时，使用 read_workspace_file 读取，
不要猜测被省略的内容。
```

只在 workspace 存在时追加；没有 workspace（无 offloader）时保持原文案，
避免模型调用不存在的工具。

### 4.3 启用压缩工具（1.4）

```python
context_config=ContextConfig(
    trigger_ratio=0.7,
    reserve_ratio=0.2,
    context_buffer_ratio=0.2,
    tool_result_limit=4000,
    compression_tool_enabled=True,
)
```

- 框架自动注册 `CompressContext` 工具（`_agent.py:122,222`），并把它设为
  always allowed；不需要加入 `operations.yaml` / allowlist。
- 工具数变化：15 个 REST + PTC 1 + workspace 2 + CompressContext 1 = 19，
  仍低于 2.1 的 20 个触发线；PR B 的守卫会锁住这一点。
- 自动压缩仍是兜底：`trigger_ratio=0.7` 到阈值触发；主动压缩把阈值降到
  `0.7-0.2=0.5`，模型只在任务边界按提示调用。

### 4.4 ReMe 前的余量校验（1.7）

新增 `yak_agent/agent/budget.py`：

```python
def estimate_tokens(text: str) -> int:
    # 与 AgentScope ModelBase.count_tokens 的字节/4 估算一致
    return (len(text.encode("utf-8")) + 3) // 4

def check_context_budget(
    *,
    context_size: int,
    trigger_ratio: float,
    system_prompt: str,
    tools: list[FunctionTool],
    memory_budget_tokens: int,
    reserved_tool_tokens: int,      # CompressContext schema
    reserved_prompt_tokens: int,    # AgentState.summary + skill instructions
) -> BudgetReport:
    threshold = int(context_size * trigger_ratio)
    used = estimate_tokens(system_prompt)
    used += sum(estimate_tokens(json.dumps(tool schema)) for tool in tools)
    used += memory_budget_tokens
    used += reserved_tool_tokens
    used += reserved_prompt_tokens
    return BudgetReport(ok=used < threshold, threshold=threshold, used=used,
                        available=threshold - used)
```

- `build_agent` 在创建 Agent 前调用；`memory_budget_tokens` 取
  `Settings.llm_memory_budget_tokens`（默认 0，即 ReMe 未接入时不做额外占用）。
- **深度 review 补漏**：`state.summary` 和 skill 说明也会进入模型输入，必须
  计入 `reserved_prompt_tokens`；否则恢复一个已有大摘要的会话仍可能在下一轮
  触发框架的“summary 不可压缩”错误。
- 启用压缩工具时，`used` 还要加上 `CompressContext` 的 schema 估算
  （框架在 `_prepare_model_input` 才注册它，不能漏算）。
- 无论预算是否为 0，**基础提示 + 工具 schema + 摘要 + skill 已超过阈值**时
  也失败；否则运行中会在压缩阶段抛框架 `RuntimeError`。
- 失败抛 `ContextBudgetError`；`service/session.create_session/load_session`
  捕获后转成 `ContextBudgetExceeded`（领域异常），`api/errors.py` 映射 422，
  文案保留具体阈值/占用，说明“请调大 LLM_CONTEXT_SIZE 或减少工具/记忆”。
- 成功时 `logger.info` 记录 `threshold/used/available`，便于接 ReMe 时观测。
- 新增 `YAK_AGENT_MEMORY_BUDGET_TOKENS`（默认 0）到 `Settings` /
  `.env.example`。

> 说明：这里用字节/4 估算，与 AgentScope `count_tokens` 的基类实现一致，
> 是启动期门槛而不是精确计费；真正压缩仍由框架按同一估算执行。

### 4.5 offload 生命周期（1.11）

- **删除**：`persistence.delete_files()` 的 `rmtree(SESSION_DIR / sid)` 已覆盖
  `workspace/offload/`；补测试证明 offload 文件随 session 删除。
- **可迁移性**：所有 offload 路径都是 workspace 相对路径或
  `workspace:///...`，不写绝对路径；session 目录整体移动后仍可读。
- **悬空引用**：context.jsonl 里的 DataBlock 已改写成 `workspace:///`；
  若文件被手工删除，`read_workspace_file` 返回 not found，不抛 500。
- **不做**：TTL/容量清理（PR C 的 4.12）；迁移工具（当前没有搬迁需求）。

## 5. 文件改动清单

| 文件 | 改动 |
| --- | --- |
| `yak_agent/workspace.py` | 三个 Offloader 方法、DataBlock/JSONL 辅助、`workspace:///` 解析 |
| `yak_agent/agent/prompt.py` | `OFFLOAD_INSTRUCTIONS` 文案 |
| `yak_agent/agent/builder.py` | `offloader=workspace`、追加说明、调用预算校验、启用压缩工具 |
| `yak_agent/agent/budget.py`（新） | token 估算与预算检查、`ContextBudgetError` |
| `yak_agent/service/errors.py` | `ContextBudgetExceeded(AgentSessionError)` |
| `yak_agent/service/session.py` | 捕获 `ContextBudgetError` 转领域异常 |
| `yak_agent/api/errors.py` | `ContextBudgetExceeded -> 422` |
| `yak_agent/config.py` | `llm_memory_budget_tokens` |
| `.env.example` | `YAK_AGENT_MEMORY_BUDGET_TOKENS=0` |
| `tests/test_offload.py`（新） | 协议、JSONL、data、路径安全、删除 |
| `tests/test_context_budget.py`（新） | 估算、阈值、0 预算、超限错误 |
| `tests/test_agent_config.py` | offloader 接线、prompt 说明、压缩工具 |

## 6. 测试计划

### Offloader

- `offload_context` 两次调用 → JSONL 行数累加，内容可 `read_file`；
- 内联 `Base64Source` → `workspace:///offload/data/<sha>.<ext>`，二次 offload
  同内容不重复写文件；
- `offload_tool_result` 文本拼接、DataBlock 占位、文件名非法字符替换、
  同 id 冲突后缀；
- `resolve("workspace:///offload/ctx")` 正确、`../` 逃逸仍被拒绝；
- `delete_files` 后 workspace/offload 不存在。

### Agent 接线

- `build_agent(workspace=...)` 后 `agent.offloader is workspace`；
- `_get_system_prompt()` 包含 `offload/context.jsonl` 与
  `read_workspace_file`；
- `compression_tool_enabled=True`、`context_buffer_ratio=0.2`；
- 调用一次 `_prepare_model_input()` 后 toolkit 中存在 `CompressContext`
  （或断言工具 schema 包含该名称）。

### 预算

- `memory_budget_tokens=0` 且基础提示足够 → ok；
- 小 `context_size`（如 2000）+ 大 memory budget → `ContextBudgetError`；
- 创建会话时转换为 `ContextBudgetExceeded`，HTTP 422；
- 工具 schema 计入 used（增加一个大 description 应降低 available）。

### 现有回归

- 全量 unittest、ruff check/format；
- 历史接口对截断工具输出的 `truncated=true` 不变；
- 4.1/4.2 的确认、中断、重放测试仍通过。

## 7. 风险与取舍

1. **offload 体积增长**：本 PR 不做容量控制，PR C 的 4.12 统一清理；
   在此之前 context.jsonl 可能随长会话变大，需要在 PR 描述中提示。
2. **模型不读 offload**：通过 system prompt 明确路径与工具；工具描述已有
   `read_workspace_file`，不做额外强制。
3. **压缩工具被滥用**：框架只在没有进行中任务时提示调用，且压缩失败会返回
   错误工具结果；不额外加权限拦截。
4. **预算估算偏差**：字节/4 是 AgentScope 默认估算，对中文可能偏乐观；
   门槛只做“明显不够”的拦截，真正阈值仍由框架计算。
5. **多会话共享 workspace**：当前一 session 一 workspace，
   `session_id` 参数只用于协议兼容；若未来共享 workspace，需要按 session
   子目录拆分（与 WorkspaceBase 对齐）。

## 8. 验收标准

- [ ] 压缩后 summary 里出现 `offload/context.jsonl` 提醒，模型能用
      `read_workspace_file` 读到被压缩消息；
- [ ] 超长工具结果被截断后，reminder 指向 `offload/tool_result-*.txt`，
      文件内容包含完整尾部；
- [ ] 二进制块落盘为 `offload/data/<sha>.<ext>`，重复块不重复写；
- [ ] 模型能调用 `CompressContext`，自动压缩仍在 70% 兜底；
- [ ] `YAK_AGENT_MEMORY_BUDGET_TOKENS` 设置过大时，会话创建返回 422 且
      文案可操作；默认 0 不影响现有行为；
- [ ] 删除 session 后 offload 文件不残留；
- [ ] 全量测试与 ruff 通过，文档仍只保留本地。

## 9. 实施顺序

1. `workspace.py` Offloader + 路径解析 + 单测；
2. `prompt.py` 说明 + `builder.py` 接线 + 配置测试；
3. `context_budget.py` + 领域异常 + 422 映射 + 单测；
4. 压缩工具开关 + 工具 schema 断言；
5. 生命周期删除测试、全量回归、浏览器回归（普通压缩/长工具结果）。

每个提交独立可测试；PR 创建前按 [DISCIPLINE.md](../DISCIPLINE.md) 第 9 节
核对 Dify 源码行号是否漂移。

## 10. 来源归属（Dify vs 自研）

| 内容 | 来源 | 说明 |
| --- | --- | --- |
| “先算 token 预算再发模型、优先丢最旧内容” | Dify 思路 | `api/core/memory/token_buffer_memory.py:95-103,338-348`；Dify 用 `pop(0)` 裁剪历史 |
| Offloader 三个方法、`context.jsonl`/`tool_result-*.txt`/`data/<sha>` 布局、base64 哈希去重 | AgentScope 协议/实现 | `agentscope/workspace/_offload_protocol.py`、`_base.py:1052-1215`；Dify 没有 offload |
| `workspace:///` 相对路径与回读 | AgentScope 约定 + 自研实现 | `_base.py:1192-1225` 使用 `workspace:///`；本项目的 `resolve()` 支持该前缀 |
| 压缩工具启用与缓冲比例 | AgentScope 内置工具 + 自研接线 | `_agent.py:122,222,3377-3385`；Dify 无对应工具 |
| `OFFLOAD_INSTRUCTIONS` system prompt | 自研 | 解决自定义 Offloader 不会自动注入说明（1.5） |
| 预算公式、summary/skills 计入、422 映射、错误文案 | 自研 | Dify 只有消息裁剪，没有“固定提示+工具+记忆”门槛 |
| 文件名清洗、长度上限、删除生命周期、测试 | 自研 | 本项目的文件/单进程约束 |

结论：**没有复制 Dify 代码**。Dify 只贡献了“预算前置 + 丢最旧”的设计思路；
Offloader、压缩工具和预算门槛主要基于 AgentScope 协议与自研实现。