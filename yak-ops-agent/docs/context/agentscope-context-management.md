# AgentScope 2.0.12 Context 管理

Last updated: 2026-11-19

Scope: `building-blocks/context/` 四篇文档（overview / environment-awareness /
compress-context / offload-context）+ `agentscope/agent` 源码核对。

## 1. 上下文如何组装

每次模型调用的输入固定三层（`_prepare_model_input`，`_agent.py:3355`）：

```text
SystemMsg(system prompt)
  ├─ Agent 创建时的 system_prompt
  ├─ Toolkit 的 skill instructions（name + description）
  ├─ offloader 的 workspace instructions（仅当 offloader 是 WorkspaceBase）
  └─ on_system_prompt 中间件链（顺序执行）
UserMsg(state.summary)          # 压缩摘要，作为 user 消息
...state.context                # 最近未压缩消息 + 运行时 HintBlock
tools schemas                   # 工具定义也参与 token 统计
```

要点：

- summary 是 `UserMsg`，不是 system 消息；
- 工具 schema 计入上下文 token，压缩阈值按 "system + summary + context + tools" 计算；
- `compression_tool_enabled=True` 时压缩工具 schema 常驻，保持 prompt 缓存稳定。

## 2. 运行时状态注入（Environment Awareness）

实现：`_inject_runtime_state`（`_agent.py:1392`），在每次 reasoning 之前、压缩之后执行。
注入内容作为 `HintBlock` 追加到当前 assistant 消息，**不改 system prompt**，因此 prompt
caching 仍然有效。

| 维度 | 触发条件 | 注入内容 |
| --- | --- | --- |
| 时间 | 上下文无 `<current-time>`（首轮或刚压缩完），或距上次超过 `time_interval` 小时 | `<current-time>` + `<timezone>` |
| 计划任务 | 有 pending/in_progress 任务，且上下文无 Task* 工具调用、无旧任务提示 | 任务数量 + 提示调用 `TaskList` |
| 上下文用量 | 仅 `cur_iter == 0`，且 token 超过 `(trigger_ratio - context_buffer_ratio) × context_size` | 当前 token 数 + 压缩阈值；开启压缩工具且无进行中任务时提示可主动压缩 |
| 工具连续失败 | 最近 `tool_retries_limit`（默认 3）条结果都是同一工具、同一参数失败 | 提示停止重复调用、换思路 |

细节：

- 时间注入解析上一条注入的时间和时区，按带时区的时间比较；时钟回拨也会重新注入；
- 工具失败判定把参数 JSON 按 key 排序后比较；中间任何一次成功都会重置计数；
- `extra_fields` 只在其他维度触发时附带，不能单独触发；
- `emit_hint_event=True` 会产生 `HintBlockEvent`，前端可据此展示提示；
- 注入持久化在 context 中，让模型感知时间流逝和历史提示。

## 3. 上下文压缩（Compress Context）

入口 `compress_context()` 在 ReAct 循环的 Reasoning 分支里、**每次模型调用前**执行
（`_agent.py:1213`）。

算法（`_compress_context_impl`，`_agent.py:485`）：

1. 先限制图片数量（`max_image_num`，默认 5）；最旧的图片被移除，有 offloader 则落盘；
2. 统计 token：system prompt + summary + context + tool schemas；
3. 超过 `trigger_ratio × context_size`（`trigger_ratio` 最大 0.9）才压缩；
4. `context` 为空但 system+summary 超阈值 → 直接抛 `RuntimeError`；
5. 切分上下文：从尾部保留不超过 `reserve_ratio × context_size` 的最近消息；
   reserve 过大导致无可压缩内容时，降为 0 重试；
6. 边界消息可按 block 切分，迭代调整以保证 tool_call / tool_result 成对，
   且不把未完成的 tool call 压进摘要；
7. 生成结构化摘要，字段为：
   `task_overview` / `current_state` / `important_discoveries` /
   `next_steps` / `context_to_preserve`；
8. 压缩请求本身溢出时，从最旧消息开始丢弃后重试；
9. 失败默认降级为截断（`compression_fallback_to_truncation=True`）；
   设为 `False` 则抛错、上下文不变；
10. 应用结果：更新 summary/context；有 offloader 时把被压缩消息落盘并在摘要末尾追加路径；
    清理不再被保留消息引用的 Read 缓存；保留当前回复的 usage 统计。

手动与自主压缩：

- `await agent.compress_context()`：低于阈值时 no-op；可传一次性 `ContextConfig` 或
  `HintBlock` 指令；
- `compression_tool_enabled=True` 暴露 `CompressContext` 工具：
  到 `(trigger_ratio - context_buffer_ratio)` 时提示模型可压缩；
  工具内部按同一阈值判断；永远允许（跳过 HITL）；失败只返回错误、不改上下文；
- 自动压缩仍然是兜底。

## 4. 工具结果截断

每个工具结果返回后立即执行 `_split_tool_result_for_compression`（`_agent.py:3116`）：

- 超过 `tool_result_limit`（默认 50000 tokens）才截断；
- **保留前缀、截断/下沉后半部分**；边界文本按 token 比例截断，并用二分查找修正
  （中文前缀 token 密度不同，按比例估算会超限）；
- 保留部分追加：
  ```text
  <<<TRUNCATED>>>
  <system-reminder>The remaining content has been omitted for limited context.
  You can refer to the file in '<path>' for the truncated content if needed.</system-reminder>
  ```
- 没有 offloader 时，后半部分直接丢失，只留截断标记。

## 5. Offload

`Offloader` 是结构化协议（`workspace/_offload_protocol.py`）：

```python
async def offload_context(session_id: str, msgs: list[Msg]) -> str
async def offload_tool_result(session_id: str, tool_result: ToolResultBlock) -> str
async def offload_data_block(block: DataBlock) -> DataBlock
```

内置 `WorkspaceBase` 的实现（`workspace/_base.py:1052`）：

| 方法 | 落盘位置 | 行为 |
| --- | --- | --- |
| `offload_context` | `sessions/{session_id}/context.jsonl` | 每条消息一行 JSON，追加；内联 base64 抽到 `data/` 并改写为 `workspace://` URL |
| `offload_tool_result` | `sessions/{session_id}/tool_result-{id}.txt` | 文本拼接；重名追加 `(1)`、`(2)`；DataBlock 写占位 |
| `offload_data_block` | `data/<sha256-of-base64>.<ext>` | 按 base64 文本哈希去重；URLSource 原样返回 |

- 只有 `isinstance(offloader, WorkspaceBase)` 时，workspace 的 `get_instructions()`
  才会自动进入 system prompt；自定义 offloader 需要自己写说明；
- offload 文件必须能被 agent 的读取工具访问，否则不可回读。

## 6. 一次回复内的执行顺序

```text
Reasoning
  → compress_context()        # 每次模型调用前
  → _inject_runtime_state()   # 压缩之后再注入
  → _reasoning()              # 真正调模型
Acting
  → 执行工具
  → _split_tool_result_for_compression()   # 超限即截断/offload
  → 写入 context
```

压缩后时间会重新注入，因为摘要里没有 `<current-time>`。

## 7. 对 yak-ops-agent 的结论

| 项 | 现状 | 建议 |
| --- | --- | --- |
| 时区注入 | 未配置，默认 UTC | `InjectionConfig(timezone="Asia/Shanghai")` |
| 工具结果上限 | 1000 tokens | 上调到 4000–8000；日志走 PTC |
| Offloader | 未接 | 让 `SessionWorkspace` 实现 Offloader，落盘到 workspace 下 |
| 压缩工具 | 未开启 | `compression_tool_enabled=True` + `context_buffer_ratio=0.2` |
| 失败降级 | 默认开 | 保持 `compression_fallback_to_truncation=True` |
| SSE | 未转发 `HintBlockEvent` | 前端需要上下文提示时补事件 |

## 8. 源码索引

- `agentscope/agent/_agent.py:485` 压缩实现
- `agentscope/agent/_agent.py:1392` 运行时注入
- `agentscope/agent/_agent.py:2935` 压缩切分
- `agentscope/agent/_agent.py:3116` 工具结果截断
- `agentscope/agent/_agent.py:3355` 模型输入组装
- `agentscope/agent/_config.py` `ContextConfig` / `InjectionConfig`
- `agentscope/workspace/_offload_protocol.py` / `_base.py:1052`