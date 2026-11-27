# 会话生命周期方案（4.1 / 4.2 / 4.4 / 4.3 / 4.6）

Status: 已实施，归档

Archived: 2026-11-23

Last updated: 2026-11-20

Scope: `yak-ops-agent`。一个 PR 交付，内部按 4.1 → 4.2 → 4.4 → 4.3 → 4.6
顺序提交；前端只声明适配，不改 `yak-ops-ui/**`。

## 1. 目标与非目标

目标：

- 回合与 SSE 连接解耦：前端断线不再取消正在执行的回合；
- 前端可用游标重放错过的 SSE 事件，最终事件不会丢；
- 提供中断接口，覆盖“运行中”和“等待确认中”两种暂停点；
- 提供会话状态、消息历史、标题/预览，支撑刷新恢复与历史列表。

非目标：

- 不做跨进程/多副本的事件共享（当前部署是单进程内存态）；
- 不做会话重命名、归档、搜索；
- 不引入数据库（沿用 `sessions/*.json` 与 `.meta.json`）；
- 4.5 忙时排队 / steering 不在本 PR。

## 2. 现状与问题

| 项 | 现状 | 问题 |
| --- | --- | --- |
| 4.1 | `api/server.py` 的 `event_stream()` 在 `finally` 里 `worker.cancel()`；事件只进 `Session.queue` | 浏览器断线/代理超时会直接杀掉回合；重连只能重新提问 |
| 4.2 | 无中断入口；确认只能是 approve/deny | 用户无法停止长时间运行或误触发的写操作 |
| 4.4 | 只有 `GET /sessions`（列表） | 刷新后无法知道会话是在运行、等确认还是空闲 |
| 4.3 | 只有磁盘上的 `AgentState.context` | 页面刷新后 `messages` 为空，活动时间线断层 |
| 4.6 | `meta` 只有 owner/workspace | 列表只能显示 `历史会话 · bcd32b` |

AgentScope 2.0.12 已提供两个关键能力，方案直接复用：

- `reply_stream(UserInterruptEvent(reply_id=...))`：中止“等待确认”的回合，
  自动把未完成的工具调用以 interrupted 结果关闭并结束回复
  （`_agent.py:1095-1106`）；
- 取消 asyncio task：`_reply_impl` 捕获 `CancelledError`，产出
  `ReplyEndEvent(finished_reason=interrupted)` 和兜底 assistant 消息，并在
  `finally` 中关闭未完成工具调用（`_agent.py:1294-1330`）。

## 3. 总体设计

```
POST /messages ──► Session.turn (TurnTask) ──► Agent.reply_stream
                          │
                          ├── EventLog.append(seq, payload)
                          │        ▲
GET /stream?after=seq ────┘        │ notify_all
                          │
                          └── terminal: done / error

GET /sessions/{sid}          ──► Turn 状态机
POST /sessions/{sid}/interrupt ─► parked: UserInterruptEvent / running: task.cancel()
GET /sessions/{sid}/messages ──► AgentState.context 序列化
GET /sessions              ──► meta.title / meta.preview
```

### 3.1 数据结构

```python
@dataclass
class Turn:
    turn_id: str
    task: asyncio.Task
    started_at: float
    status: Literal["running", "awaiting_confirmation", "interrupting"]
    reply_id: str = ""
    pending_event: RequireUserConfirmEvent | None = None
    confirm_future: asyncio.Future | None = None


@dataclass
class EventLog:
    events: deque[dict]          # {"seq", "at", "type", ...payload}
    next_seq: int = 1
    first_seq: int = 1
    condition: asyncio.Condition
    terminal: dict | None = None
```

`Session` 调整：

- 新增 `turn: Turn | None`、`event_log: EventLog`、`interrupt_requested: bool`；
- 删除 `queue`；`busy` 由 `turn` 派生（保留 property 兼容现有测试）；
- `pending_event` / `confirm_future` 迁移到 `Turn`，`/confirm` 从
  `session.turn` 读取。

### 3.2 回合状态机

```
idle
  └─ POST /messages ──────────────► running
running
  ├─ RequireUserConfirmEvent ─────► awaiting_confirmation
  ├─ reply_end/done/error ────────► idle
  └─ POST /interrupt ─────────────► interrupting ─► idle
awaiting_confirmation
  ├─ POST /confirm ───────────────► running
  ├─ 超时（4.8）─────────────────► running（全部拒绝）
  ├─ POST /interrupt ─────────────► interrupting ─► idle
  └─ RequireUserConfirmEvent 之外的事件继续处理
```

约束：

- 同一会话同时只有一个 `Turn`；`busy` 时再发消息仍返回 409；
- `interrupting` 期间重复 interrupt 返回 202（幂等），不再取消；
- `interrupting` 时删除会话仍返回 409，等 finally 释放；
- `/confirm` 与 `/interrupt` 的竞争由事件循环顺序决定：先到者生效，
  后到者按当前 `turn` 状态返回 409 或 202，不存在双写。

## 4. 4.1 SSE 解耦与重放

### 4.1.1 事件写入

新增 `service/events.py`：

```python
async def emit(session: Session, payload: dict) -> None:
    """Append one event to the session log and wake every subscriber."""
    async with session.event_log.condition:
        record = {"seq": session.event_log.next_seq, "at": now_iso(), **payload}
        session.event_log.next_seq += 1
        session.event_log.events.append(record)
        trim(session.event_log)              # 见 4.1.4
        if payload["type"] in ("done", "error"):
            session.event_log.terminal = record
        session.event_log.condition.notify_all()
```

`service/chat.py` 中所有 `session.queue.put(...)` 改为 `await emit(...)`，
包括 4.8 的超时 progress、confirm_required、tool/text delta、done/error。

`api/sse.py` 的 `forward_event` 签名改为接收 `emit`（或 `Session`），
不再直接操作队列。

### 4.1.2 订阅与重放

```python
async def subscribe(session, after: int):
    """Yield retained events with seq > after, then live events until terminal."""
    log = session.event_log
    if after + 1 < log.first_seq:
        yield {"type": "replay_reset", "firstSeq": log.first_seq, "seq": after}
        after = log.first_seq - 1          # 重放全部保留事件，前端按 seq 去重
    cursor = after
    while True:
        async with log.condition:
            await log.condition.wait_for(lambda: log.next_seq > cursor + 1)
            batch = [e for e in log.events if e["seq"] > cursor]
        for event in batch:
            cursor = event["seq"]
            yield event
            if event["type"] in ("done", "error"):
                return
```

要点：

- **不再取消 worker**：`event_stream()` 的 `finally` 只退出订阅，不触碰
  `worker`；worker 的生命周期只由回合结束/中断决定。
- 终态事件保留在日志里：客户端在 `done` 之后才重连也能拿到 `done` 并正常
  关闭流。
- 多个订阅者各自持有 cursor，互不影响。
- 心跳沿用 `EventSourceResponse` 的 ping（15s 注释帧），不需要业务事件。

### 4.1.3 SSE 帧契约

现有 `event` 与 `data` 不变，新增标准 `id` 字段：

```
id: 42
event: progress
data: {"type":"progress","seq":42,"phase":"analysis",...}
```

`sse_starlette` 的 dict 内容会转成 `ServerSentEvent(**data)`，支持 `id`。

### 4.1.4 保留策略

- 每个会话保留最近 `YAK_AGENT_EVENT_LOG_SIZE`（默认 1000）条事件；
- 回合结束后保留，供“完成后再重连”读取；新回合开始时按容量淘汰旧事件；
- 会话删除时随 `SESSIONS` 一起释放；
- 超出容量导致游标丢失时，发 `replay_reset`，前端改用消息历史恢复
  （4.3）。

## 5. 4.2 中断

### 5.1 接口

```
POST /agent/sessions/{sid}/interrupt
body: {"turnId": "..."}                    # 可选；传入时必须匹配当前回合
→ 202 {"accepted": true,  "state": "interrupting", "turnId": "..."}
→ 202 {"accepted": false, "state": "idle"} # 没有活动回合，或 turnId 已过期
→ 404 / 403                                # 会话不存在 / 越权
```

参考 Dify 的 stop 设计（`AppTaskService.stop_task` +
`AppQueueManager.set_stop_flag`）：停止请求是 **fire-and-forget**，不把
“任务已结束”当成错误。区别是 Dify 用 Redis 的
`generate_task_belong:{task_id}` 反查归属，我们用会话 owner/workspace 校验
加 `turnId` 比对，避免一个迟到的 stop 命中下一轮。

鉴权、workspace 复核与 `/messages` 完全一致。

### 5.2 等待确认中（parked）

1. 校验 `turnId`（如传入）与 `session.turn.turn_id` 一致，否则
   `accepted=false`；
2. 设置 `turn.status = "interrupting"`、`session.interrupt_requested = True`；
3. `turn.confirm_future.set_result(INTERRUPT_SENTINEL)`；
4. `_await_confirmation` 返回 `INTERRUPT`，`run_turn` 不走
   `UserConfirmResultEvent`，改为：

```python
msg = UserInterruptEvent(reply_id=paused.reply_id)
```

5. 逐条审计 `session_confirm_interrupted`（replyId、toolCallId、tool）；
6. AgentScope 关闭未完成工具调用并产出 `ReplyEndEvent(interrupted)`；
7. 回合正常收尾：`done`、`busy=False`、持久化。

不会执行任何等待中的工具。

### 5.3 运行中（running）

1. 校验 `turnId`；
2. 设置 `turn.status = "interrupting"`、`interrupt_requested = True`；
3. **协作式停止**：`forward_event` / 回合循环在每次事件后检查
   `interrupt_requested`，一旦置位就停止继续消费 `reply_stream`，并关闭
   生成器；这与 Dify 在 listener 每次循环检查 `_is_stopped()` 的语义一致，
   保证在“模型流式输出中途”也能尽快停住；
4. 对阻塞中的 `await`（模型 HTTP 调用、工具执行）同时调用
   `turn.task.cancel()` 兜底；
5. AgentScope 捕获 `CancelledError`，产出 interrupted 的 `reply_end` 与兜底
   assistant 消息（默认 `interruption_message`），关闭未完成工具调用；
6. `run_turn` 增加：

```python
except asyncio.CancelledError:
    if not session.interrupt_requested:
        raise                      # 进程关闭等外部取消，继续向上传播
    await emit(session, {"type": "done", "finishedReason": "interrupted"})
```

7. `finally` 照旧：`busy=False`、清 `turn`、持久化。

取消点如果在工具执行中，工具本身是否可中断取决于同步实现（HTTP 调用可被
取消）；无法中断的同步工具会在返回后由 AgentScope 关闭剩余调用。

### 5.4 审计

```json
{"tool": "session_interrupt",
 "params": {"session": "...", "caller": "...", "turnId": "...",
            "replyId": "...", "scope": "parked|running", "toolCalls": 2},
 "ok": true, "duration_ms": 0}
```

## 6. 4.4 会话状态

```
GET /agent/sessions/{sid}
→ 200 {
  "sessionId": "...",
  "state": "idle|running|awaiting_confirmation|interrupting|stale",
  "busy": false,
  "stale": false,                   // 仅磁盘记录残留时 true
  "turnId": "...",                  // idle 时 null
  "replyId": "...",                 // idle 时 null
  "startedAt": "2026-11-20T12:00:00+08:00",
  "pendingConfirmation": {          // 非等待确认时 null
    "replyId": "...",
    "toolCalls": [{"id":"...","name":"...","input":"..."}]
  },
  "title": "...",
  "preview": "...",
  "updatedAt": 1763...
}
```

- 会话在内存中：直接读 `turn` 与 `meta`；
- 只在磁盘：读 `meta` + state 文件 mtime，`state="idle"`，不构建 Agent；
- 越权返回 403，不存在返回 404，契约与现有错误映射一致。

### 6.1 跨重启的 turn 记录

参考 Dify 在生成前先创建 `Message` 行的做法（`message_based_app_generator.
_init_generate_records`），我们用轻量记录解决“进程重启后不知道上一轮是否
还在跑”：

- 回合开始时写 `meta.activeTurn = {turnId, replyId, startedAt}`；
- 回合正常/失败/中断结束时清除；
- 重启后若仍存在 `activeTurn`，状态接口返回 `state="stale"`、
  `stale=true`，表示上一轮没有正常收尾；
- 新消息可以直接覆盖 stale 记录，不阻塞会话；
- 历史仍以最后一次成功持久化的 `AgentState` 为准（不解析半成品）。

状态枚举相应扩展为：
`idle | running | awaiting_confirmation | interrupting | stale`。

## 7. 4.3 消息历史

```
GET /agent/sessions/{sid}/messages?limit=200
→ 200 {
  "sessionId": "...",
  "truncated": false,
  "messages": [
    {
      "id": "...",
      "role": "user|assistant",
      "createdAt": "...",
      "blocks": [
        {"type": "text", "text": "..."},
        {"type": "tool_call", "id": "...", "name": "...", "input": "..."},
        {"type": "tool_result", "id": "...", "name": "...",
         "state": "success|error", "output": "...", "truncated": true}
      ]
    }
  ]
}
```

规则：

- 数据源：内存 `session.agent.state.context`，否则读
  `sessions/{sid}.json` 的 `context`（不构建 Agent，不调用平台）；
- 只保留 `role in (user, assistant)`；丢弃 `system`、`hint`、`thinking`；
- 保留 `tool_call` / `tool_result`，便于前端恢复活动时间线；
- 单个 `tool_result.output` 截断到 `YAK_AGENT_HISTORY_TOOL_CHARS`（默认
  2000），置 `truncated=true`；
- 最多返回 `limit` 条（默认 200，最大 500），超出时保留最近的消息并置
  顶层 `truncated=true`；
- 顺序按 `context` 原始顺序（时间正序）；
- 运行中的回合：返回当前 `state.context` 已经产生的部分；历史接口不阻塞。

## 8. 4.6 标题与预览

- 首次用户消息时生成：
  - `title`：去掉首尾空白与换行，取第一行前 40 个字符；
  - `preview`：合并空白后前 120 个字符；
  - 都为空时 `title="新会话"`。
- 写入 `sessions/{sid}.meta.json`：`{owner, workspace, title, preview}`；
- `GET /agent/sessions` 每项新增 `title`、`preview`；老会话没有字段时
  `title` 回退 `历史会话 · {sid[:6]}`，`preview` 为空；
- 会话标题只在首条消息时写一次，后续消息不覆盖（不做重命名）。

参考 Dify：`ChatAppGenerator` 在创建对话时直接以 `query[:20] + "…"` 作为
初始名称（`message_based_app_generator._init_generate_records`），首条消息
后再用后台线程调用模型生成更自然的标题
（`message_cycle_manager.generate_conversation_name`）。本方案先做确定性的
截断标题；模型生成标题列为后续可选优化，不进入本 PR，避免给首轮增加一次
额外 LLM 调用。

## 9. 接口与事件汇总

| 方法 | 路径 | 说明 | 新增/变更 |
| --- | --- | --- | --- |
| POST | `/agent/sessions` | 新建会话 | 不变 |
| POST | `/agent/sessions/{sid}/messages` | 发起回合，返回 SSE | 行为变更：断线不取消 |
| GET | `/agent/sessions/{sid}/stream?after=` | 重连/重放 SSE | 新增 |
| POST | `/agent/sessions/{sid}/confirm` | 确认/拒绝 | 不变 |
| POST | `/agent/sessions/{sid}/interrupt` | 中断，body `{turnId?}`，202 `{accepted}` | 新增 |
| GET | `/agent/sessions/{sid}` | 会话状态（含 stale） | 新增 |
| GET | `/agent/sessions/{sid}/messages` | 消息历史 | 新增 |
| GET | `/agent/sessions` | 会话列表 | 增加 title/preview |
| DELETE | `/agent/sessions/{sid}` | 删除 | 不变 |

SSE 事件变化：

- 所有帧带 `id: <seq>`，`data` 内同时带 `seq`；
- 新增 `replay_reset`（游标过期时）；
- 终态仍为 `done` / `error`；中断通过 `reply_end(finishedReason=interrupted)`
  表达，不新增终态类型。

## 10. 配置

| 配置 | 默认 | 说明 |
| --- | --- | --- |
| `YAK_AGENT_EVENT_LOG_SIZE` | 1000 | 每会话事件保留条数 |
| `YAK_AGENT_HISTORY_MAX_MESSAGES` | 200 | 历史默认条数 |
| `YAK_AGENT_HISTORY_TOOL_CHARS` | 2000 | 单条工具结果截断 |
| `YAK_AGENT_CONFIRM_TIMEOUT_SECONDS` | 600 | 4.8 已有 |

## 11. 测试计划

### 单元

- `EventLog`：seq 单调、容量淘汰、`first_seq` 前移、terminal 记录；
- `subscribe`：`after=0` 全量重放、`after=last` 只收新事件、游标过期发
  `replay_reset`、终态后关闭；
- 标题截断：空消息、超长、换行、中文；
- 历史序列化：user/assistant 过滤、tool_call/result、输出截断、条数截断。

### 服务端

- **断线不杀手回合**：读取部分 SSE 后 `aclose()`，等待回合自然结束，
  断言 `done` 写入日志、工具调用完成、`busy=False`；
- **重放无重复执行**：断线后 `GET /stream?after=n` 拿到缺失事件，
  平台工具调用次数不变（用 fake agent 计数）；
- **运行中中断**：fake agent 长 await，`POST /interrupt` 后收到
  `reply_end(interrupted)`、`done`、`busy=False`，下一条消息正常；
- **游标过期**：容量淘汰后带旧 `after` 重连，收到 `replay_reset`；
- **turnId 防串扰**：用上一轮的 `turnId` 调 interrupt 返回
  `accepted=false`，当前回合不受影响；
- **stale 检测**：伪造 `meta.activeTurn` 后重启（清空 `SESSIONS`），
  status 返回 `state="stale"`，新消息可正常开始并覆盖；
- **确认等待中断**：不执行工具、逐条 `session_confirm_interrupted` 审计、
  Agent 收到 `UserInterruptEvent`、会话可继续；
- **中断幂等/空回合**：重复 interrupt 202；idle 时 409；
- **状态**：running / awaiting_confirmation / interrupting / idle 四态与
  pendingConfirmation 字段；
- **历史**：新建回合后读取、刷新后从磁盘读取、越权 403、不存在 404；
- **标题**：首条消息写 meta、列表返回、老会话回退；
- **竞态**：interrupt 后 confirm → 409；confirm 后 interrupt → 中断运行；
  删除 busy 会话 → 409。

### 浏览器 E2E（沿用 4.8 的短超时环境）

- 发送长任务 → 断网/刷新 → 页面用状态+历史恢复，回合继续；
- 确认弹窗中点“中断” → 弹窗关闭、时间线显示已中断、可继续对话；
- 历史列表显示标题/预览。

## 12. 前端适配（只声明，不在本 PR 实现）

- `service/data-agent/stream.ts`：
  - 记录最后收到的 `id`，断线后用 `GET /stream?after=` 或
    `Last-Event-ID` 重连；收到 `replay_reset` 时下拉历史；
  - 不要因组件卸载 abort 后端的回合（只关闭本地流）。
- `hooks/useDataAgentConversation.ts`：
  - 页面加载先 `GET /sessions/{sid}` 恢复运行状态，再 `GET /messages`
    填充历史；
  - 新增中断按钮，调用 `POST /interrupt`。
- 会话列表：展示 `title` / `preview`。
- 确认弹窗：等待期间允许中断；4.8 的超时 progress 到达时自动关闭。

## 13. 实施顺序与提交拆分

| 提交 | 范围 | 主要文件 | 预估 |
| --- | --- | --- | --- |
| 1 | 4.1 EventLog + 解耦 + `/stream` | `service/events.py`(新)、`session.py`、`chat.py`、`api/server.py`、`api/sse.py`、tests | ~350 行 |
| 2 | 4.2 interrupt（parked/running） | `api/server.py`、`chat.py`、`service/errors.py`、tests | ~200 行 |
| 3 | 4.4 status | `api/server.py`、`persistence.py`、tests | ~120 行 |
| 4 | 4.3 history | `service/history.py`(新)、`api/server.py`、tests | ~220 行 |
| 5 | 4.6 title/preview | `persistence.py`、`api/server.py`、tests | ~100 行 |

每个提交单独跑全量测试，保证可 bisect。

## 14. 风险与开放问题

1. **取消语义**：`task.cancel()` 在同步工具执行中无法立即中断，只能等工具
   返回；需要在文档和前端提示里说明“中断是尽力而为”。
2. **进程重启**：内存事件日志丢失，重连只能依赖 4.3 历史；前端必须处理
   `stream` 404/重置。
3. **多副本部署**：内存态不共享，会话必须粘在同一进程；与现状一致，部署
   文档需注明。
4. **重放重复**：`replay_reset` 后全量重放可能重复，前端按 `id` 去重。
5. **历史体积**：工具输出截断与条数上限需要联调确认前端可接受。
6. **与 4.8 的衔接**：确认超时现在写 `progress`，改为 EventLog 后仍保留
   原事件类型与 payload。

开放问题（评审时确认）：

- ~~`interrupt` 空闲会话返回 409 还是 202~~：按 Dify 的 fire-and-forget
  语义改为 202 `{"accepted": false}`，前端不弹错误；
- 中断后是否保留 AgentScope 的兜底 assistant 消息（本方案保留）；
- 历史是否包含 `tool_call` 的完整 `input`（可能含敏感参数），本方案保留
  但可按需截断；
- 是否在首轮后追加“LLM 生成标题”（Dify 有，本方案暂不做）。

## 15. 验收清单

- [x] 浏览器断开 SSE 后回合继续执行，重连能补齐事件并收到终态；
- [x] 运行中中断在 1s 内结束回合，`busy` 释放，下一条消息可用；
- [x] 等待确认时中断不执行任何工具，审计逐条可查；
- [x] 状态、历史、标题在刷新和跨会话列表场景下正确；
- [x] 越权/不存在/忙时错误码与现有契约一致；
- [ ] 前端适配项已写入 PR 描述（尚未提 PR）；
- [x] 设计文档仍只保留本地。

浏览器 E2E（2026-11-20，经 Vite `/yak-ops/agent-api` 代理）：

- 普通回合：SSE `id` 1..6、`turnId` 一致、status idle、history 2 条、
  会话列表显示首条消息标题；
- 断线重放：读到 `id=3` 后 Abort，`/stream?after=3` 返回 4..56 且以
  `done` 结束；`Last-Event-ID: 50` 返回 51..56；
- 运行中中断：status=running 时 POST interrupt，收到
  `reply_end(finishedReason=interrupted)`、`done`，status 回到 idle；
- 等待确认中断：status=`awaiting_confirmation`（pending=`unpublish_sync_task`），
  interrupt 后 history 中该调用为 `interrupted`，审计含
  `session_interrupt` + `session_confirm_interrupted`，任务未被下线；
- 重启 stale：running 时杀进程重启，status 返回 `stale=true` 与旧
  `turnId`；再发消息正常完成并回到 idle。

## 16. Dify 源码参考与取舍

本节结论全部来自实际读取的源码，而非文档或二手描述。

- 仓库：`https://github.com/langgenius/dify`
- 拉取方式：`git clone --depth 1 --filter=blob:none --sparse`
- commit：`d9622af455ba75ae85fef41dabc528e0b1474286`（2026-11-20）
- 本地路径：`D:/tianxy/code/research/dify`
- 已读取的关键文件：
  `api/core/app/apps/base_app_queue_manager.py`、
  `api/core/app/apps/chat/app_generator.py`、
  `api/core/app/apps/agent_chat/app_generator.py`、
  `api/core/app/apps/base_app_generator.py`、
  `api/core/app/apps/message_based_app_generator.py`、
  `api/core/app/apps/streaming_utils.py`、
  `api/core/app/task_pipeline/easy_ui_based_generate_task_pipeline.py`、
  `api/core/app/task_pipeline/message_cycle_manager.py`、
  `api/services/app_task_service.py`、
  `api/services/app_generate_service.py`、
  `api/controllers/service_api/app/completion.py`、
  `api/controllers/service_api/app/workflow_events.py`、
  `api/core/app/apps/agent_app/app_runner.py`。

### 16.1 证据表

| 结论 | 源码证据 |
| --- | --- |
| chat/agent_chat 先建 conversation/message 记录，再启动生成线程 | `chat/app_generator.py:204,234-236`；`agent_chat/app_generator.py:216,235-247` |
| 线程生成，HTTP 只消费队列 | 同上；`AppQueueManager` 的 `queue.Queue` 见 `base_app_queue_manager.py:64-66` |
| 有界 join 只用于 advanced_chat/pipeline/workflow，chat 路径没有 | `base_app_generator.py:36`（300s）、`:93-114`；调用点 `advanced_chat/app_generator.py:668-674`、`pipeline/pipeline_generator.py:413-419`、`workflow/app_generator.py:450-456` |
| stop 按 task_id 归属校验 | `base_app_queue_manager.py:61-62`（belong key TTL 1800）、`:189-204`（比对 owner 后写 stop flag，TTL 600） |
| listener 逐轮检查 stop flag，并每 10s 发 ping | `base_app_queue_manager.py:85-106`（`_is_stopped()` + `QueueStopEvent` + `elapsed_time // 10`） |
| stop 接口总是返回 200，不因任务结束报错 | `completion.py:489-536`（chat stop）；`app_task_service.py:403-429` 调 `stop_task` 但忽略返回值 |
| 停止时保存已生成答案并继续发 `message_end` | `easy_ui_based_generate_task_pipeline.py:325-373`；`_save_message` 在 `:356`、`:360` |
| 初始标题是 `query[:20] + "…"` | `message_based_app_generator.py:170` |
| 首条消息后异步线程生成标题 | `message_cycle_manager.py:94-105`（`Timer(1, ...)` daemon） |
| 订阅开始先发 ping，之后按间隔续 ping | `streaming_utils.py:35`（立即）、`:52-55`（间隔） |
| topic 订阅默认 `idle_timeout=300`（仅 advanced_chat/workflow 路径） | `message_based_app_generator.py:318-334`；调用点 `app_generate_service.py:292,348` |
| chat/agent_chat 没有客户端事件重放/续传接口 | 无对应 route；`retrieve_events` 只用于 advanced_chat/workflow；`agent_app/app_runner.py:866-917` 的 `last_event_id` 只作为后端取消游标（`_cancel_run(after=...)`） |
| workflow 有基于持久化快照的补偿重放 | `workflow_events.py:43`（`include_state_snapshot`） |
| 停止事件区分来源（用户/审核等） | `queue_entities.py:493-510`（`QueueStopEvent.StopBy`） |

### 16.2 采纳

1. **生产者/消费者分离**：worker 与 SSE 订阅解耦，订阅关闭不影响回合。
   我们的 `EventLog` 是 Dify “queue + Redis topic” 的单进程版本。
2. **按 turnId 停止 + 归属校验**：对应 Dify 的 `task_id` +
   `generate_task_belong`；迟到的 stop 不能命中下一轮。
3. **协作式停止**：每个事件后检查停止标志，配合取消阻塞 await；对应
   Dify `listen()` 的逐轮检查和 `QueueStopEvent`。
4. **停止也持久化部分结果**：Dify 停止时保存已有 answer；我们依赖
   `run_turn` 的 `finally` 持久化 AgentState 与 interrupted 兜底消息。
5. **回合开始写轻量记录**：对应 Dify 先建 message 行；我们写
   `meta.activeTurn`，用于重启后的 stale 检测。
6. **标题先截断、后可选模型生成**：Dify 的首条消息即时名称 + 异步模型标题；
   本方案先只做前者。
7. **立即 ping + 周期 ping**：沿用 Dify 的连接保活思路，依赖
   `EventSourceResponse` 的 ping 注释帧（15s），不额外发业务事件。

### 16.3 不采纳 / 差异

- Dify 用 Redis pub/sub + DB；我们保持单进程内存 EventLog + 文件持久化。
  多副本时把 EventLog 换成 Redis 实现，接口不变。
- **重放范围更正**：Dify 的 chat/agent_chat 流没有客户端重放，能恢复的只有
  已落库的历史消息；只有 workflow 提供 `include_state_snapshot` 快照补偿。
  我们为所有会话提供内存重放（超出 Dify 当前能力），历史接口作为游标
  过期后的兜底。
- **空闲超时更正**：`idle_timeout=300` 只作用于 advanced_chat/workflow 的
  topic 订阅；chat 的队列监听没有空闲超时。我们暂不设置，避免 600s 确认
  等待期间被断开。
- **join 范围更正**：chat 路径的 worker 线程没有 `_join_worker_thread`
  包装，断线同样不会取消线程，但缺少有界回收；我们不复刻线程，回合由
  任务状态与事件日志管理。
- Dify stop 对已结束任务仍返回 200；我们返回 202 并带 `accepted` 布尔，
  语义相同但对前端更可观测。

### 16.4 二次审核补漏（实施前确认）

1. **实时订阅不能用“共享 deque + 游标”**：慢订阅者会因容量淘汰漏事件。
   改为每个订阅者一个 `asyncio.Queue` 做实时广播，deque 只负责重放；
   淘汰只影响重放，不影响在线订阅者。
2. **每个新回合开始时清空事件日志**（保留单调递增的 `seq`），否则
   `POST /messages` 的 `after=0` 会把上一回合的事件重放给新消息。
3. **所有事件带 `turnId`**，前端才能把 interrupt 绑定到当前回合；`turnId`
   由 `emit()` 统一补，避免每个 payload 手写。
4. **确认暂停的顺序**：先设置 `turn.status=awaiting_confirmation`、
   `confirm_future`，再发 `confirm_required`，消除“确认先到、future
   尚未创建”的窗口。
5. **游标校验**：`after` 大于 `next_seq` 时钳制到 `next_seq-1`；`after`
   落后于 `first_seq` 发 `replay_reset`；已消费终态后再订阅发
   `stream_idle` 并关闭。
6. **删除会话要关闭订阅者**：`EventLog.close()` 向所有队列投递
   `error` + `None`，避免空闲 `/stream` 永久挂起。
7. **工具结果序列化**：`ToolResultBlock.output` 可能是字符串或
   `[{type:"text",...}]`；状态包含 `success/error/interrupted/denied/
   running`；历史转换统一取文本后截断。
8. **meta 必须合并写**：`persist()` 先读旧 meta，再写
   `owner/workspace/title/preview/activeTurn`，不能丢掉标题。
9. **磁盘会话的鉴权**：status/history 只读 meta 的 owner/workspace，
   fail-closed，不构建 Agent。
10. **interrupt 标志按回合存**：放在 `Turn` 上，新回合重置，避免上一轮
    的 `interrupt_requested` 影响下一轮。
11. **终态只发一次**：`done/error` 在 `run_turn` 的单一出口发出，
    中断和异常路径不得重复；发完 terminal 再清 `turn`。
12. **前端契约新增**：`stream_idle`、`replay_reset` 两种事件，以及所有
    事件里的 `turnId`；写入 PR 的“前端适配”。