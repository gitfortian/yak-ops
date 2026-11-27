# PR C：会话体验与运维收口 — 详细方案

Status: 已合入 `upstream/main`（`24c6aa5`），归档

Archived: 2026-11-23

Scope: `yak-ops-agent`，基于最新 `main`（PR A/ReMe/thinking 修复已合入；
PR B #1898 未合入，但本 PR 不依赖它的代码）

Last updated: 2026-11-23

## 1. 目标与范围

PR C 收口三件事：

1. **忙时会话体验**：当前 `POST /messages` 在 `session.busy` 时直接 409；
   改为可选的 FIFO 队列（入队、排队位置、取消），当前回合结束后自动
   依次执行；
2. **会话保留与清理**：按天数和容量清理 `sessions/` 下的 state/meta/
   workspace/offload，跳过运行中会话，不删除用户级 `memory/`；
3. **部署与存储结论**：单 worker/sticky session、文件存储硬伤、备份说明、
   后台卸载评估；只落结论和小修复（原子写），不引入数据库/Redis。

不包含：

- 不实现 SteeringMiddleware（列为第二阶段，见 §7）；
- 不实现多副本/共享队列；
- 不删除用户级 ReMe 记忆（`memory/`）；
- 不引入后台卸载执行器（4.11 只评估）；
- 不修改前端代码，只声明契约。

## 2. 当前状态

- 一个会话 = 一个进程内 `Agent` + `EventLog` + 可选 confirm future
  （`service/session.py:42-56`）；
- `send_message` 在 `session.busy` 时 `raise SessionBusy()`，API 映射 409
  （`api/server.py:231-247`）；
- `run_turn` 的 finally 设置 `busy=False`、`turn=None` 并持久化
  （`service/chat.py:259-269`）；
- `EventLog` 每回合 `reset()`，seq 单调，支持断线重放
  （`service/events.py:27-56`）；
- `persistence.persist` 直接 `write_text` 写 state/meta
  （`service/persistence.py:29-64`），没有原子替换；
- 删除会话：busy 时 409，否则清 EventLog/registry 文件和 workspace
  （`api/server.py:522-539`、`persistence.py:74-81`）；
- 没有 retention 配置或后台清理任务。

## 3. 4.5 忙时 FIFO 队列

### 3.1 交互契约

保持现有行为不破坏：**只有显式 `?queue=true` 才入队**；没有该参数时
busy 仍返回 409。

| 请求 | 条件 | 行为 |
| --- | --- | --- |
| `POST /agent/sessions/{sid}/messages` | 空闲 | 现有 SSE |
| 同上 `?queue=true` | 空闲且队列为空 | 现有 SSE（不排队） |
| 同上 `?queue=true` | 空闲但队列非空 | 入队（worker 即将启动下一项，保持 FIFO，不插队） |
| 同上 `?queue=true` | busy | 入队，返回 SSE：先 `queue_waiting`，轮到时继续该消息的正常事件 |
| 同上 | busy 且无 queue | 409 `SessionBusy`（不变） |
| `GET /agent/sessions/{sid}/queue` | 任意 | 返回 `{items:[{queueId,position,createdAt,messagePreview}], max}`（仅本人；磁盘未加载会话返回空） |
| `DELETE /agent/sessions/{sid}/queue/{queueId}` | 排队中 | 取消，返回 `{cancelled:true}` |
| `DELETE /agent/sessions/{sid}/queue/{queueId}` | 已开始 | 409 `QueueItemStarted` |
| `DELETE /agent/sessions/{sid}/queue/{queueId}` | 不存在 | 404 `QueueItemNotFound` |

队列满返回 **429** `SessionQueueFull`；配置：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `YAK_AGENT_SESSION_QUEUE_MAX` | `5` | 每会话排队上限；0=关闭 `?queue=true`（busy 仍 409） |

`GET /agent/sessions/{sid}` 增加 `queued` 数量；没有运行中 Turn 但队列非空时
`state="queued"`。

### 3.2 数据模型

`service/session.py`：

```python
@dataclass
class QueuedMessage:
    queue_id: str
    message: str
    created_at: float
    started: asyncio.Event
    attached: asyncio.Event   # SSE 已开始订阅本项，避免下一回合 reset 抢先
    cancelled: asyncio.Event
    turn_id: str = ""

@dataclass
class Turn:
    ...
    queue_id: str = ""   # 本回合来自哪个排队项，用于 cancel 409 判定
```

`Session` 增加：

```python
queue: deque[QueuedMessage]
queue_worker: asyncio.Task | None
idle_event: asyncio.Event
```

- 队列只在进程内，不落盘；进程重启后未开始的排队消息丢失（明确写入
  PR 描述和前端提示）；
- `idle_event` 在回合开始前 `clear()`、在 `run_turn` finally `set()`；
- `attached` 在队列 SSE **收到 subscribe 的第一个事件后** set（不是生成器
  启动时），worker 在下一项开始前等待它；这样“极快回合 + 下一个 reset”
  不会在客户端真正订阅前清掉本项事件。等待 5s 超时继续，慢/断线客户端
  不回滚队列；
- `queue_worker` 每个会话最多一个，队列空时退出，下一次入队时重建。

### 3.3 队列生命周期

```text
POST ?queue=true (busy)
  -> append item
  -> ensure queue_worker
  -> SSE: queue_waiting {queueId, position}
  -> worker waits idle_event
  -> pop item, _begin_turn：先设 busy/turn/turn.queue_id
     → reset EventLog → emit queue_started → 创建 run_turn task
  -> item.turn_id = turn.turn_id; item.started.set()
  -> 该 SSE 收到 started 后 subscribe(session, 0)，拿到首个事件后 set(attached)
  -> worker 等 attached（最多 5s，防慢客户端）后 await turn.task，继续下一项
```

- `_begin_turn` 从 `send_message` 抽出，正常消息和队列 worker 共用；
  返回 `(turn, turn_cursor)` 供 SSE 订阅；title/preview 仍只在缺失时设置；
- 当前不带 queue 的路径行为不变：reset 后先记 `turn_cursor` 再创建 task；
- 队列 worker 启动下一回合前清空/设置 `idle_event`，避免当前回合的
  `done` 与新回合事件串线；worker 在 `finally` 清空
  `session.queue_worker`，异常不会把会话永久标记为“队列运行中”；
- `run_turn` finally 保持现有顺序：`done` → `busy=False` → `turn=None`
  → `persist` → `idle_event.set()`；
- 入队项被取消：worker 跳过并设置 `cancelled`；等待中的 SSE 发
  `queue_cancelled` 后关闭；
- `_begin_turn` 在创建 task 前失败（reset/持久化异常）时，worker 必须把
  该项标为 `cancelled`、发 `queue_cancelled {reason:"start_failed"}`，再
  继续下一项；不能让等待 SSE 永久挂起；
- 会话删除：busy 仍 409；不 busy 时先取消所有排队项/关闭其 SSE，再
  删除文件和 registry；worker task 一并 cancel；
- 中断当前回合（`/interrupt`）不自动清空队列；用户可调用 DELETE 取消
  排队项，或等当前回合结束后队列继续；worker 把一回合的
  `CancelledError`/异常当作该回合结束，记录后继续下一项；
- 队列 SSE 在等待 `started` 时每 15s 发一次 `queue_waiting` 心跳
  （position 按当前队列重算）；`sse-starlette` 自带的 `: ping` 注释只保活
  连接，不携带位置，所以数据心跳仍需要。

### 3.4 SSE 事件（新增，additive）

| 事件 | payload | 说明 |
| --- | --- | --- |
| `queue_waiting` | `queueId, position, messagePreview` | 入队后立即发；preview 截断 120 字符；不属于 EventLog，不参与重放 |
| `queue_started` | `queueId, turnId` | 队列项真正开始时由 `EventLog` 记录，可从 seq 0 重放；`replyId` 以本回合后续事件为准，不依赖 PR B 的 `reply_start` |
| `queue_cancelled` | `queueId, reason` | reason ∈ `cancelled` / `session_deleted`；发后关闭流 |

- 原有 `progress`/`reply_start`/`tool_*`/`done` 等事件不变；
- `queue_started` 写入 EventLog，断线后从 `GET /stream?after=0` 仍可看到；
- `queue_waiting` 是当前请求的“安慰事件”，重连后不再重放；重连者用
  `GET /queue` 获取位置。

### 3.5 并发与边界

- `send_message` 判断“忙”的条件是 `session.busy or session.queue`：
  队列非空时，新的普通消息也返回 409，只有 `?queue=true` 才追加，
  避免普通消息插队；worker 再检查一次 `busy/turn`；
- `_begin_turn` 在 `await event_log.reset()` 之前就设置 `busy=True`/`turn`，
  避免 retention 后台任务在 reset 的 await 窗口误判为空闲并删除会话；
- 一个会话严格串行：同一时刻最多一个 `Turn`；队列只改变等待位置；
- 队列项取消只对“尚未 begin_turn”的项生效；已开始的项走
  `/interrupt`。cancel 判定：仍在 deque → 取消；不在 deque 但
  `session.turn.queue_id` 匹配 → 409；worker 已 pop 但尚未 begin_turn 的
  窗口极小，此时返回 404（该项即将执行）；
- 队列不持久化，不支持多进程；如果同一 session 被两个进程服务，行为
  未定义（见 4.10）；
- 队列满时拒绝而不是无限堆积；审计记录 enqueue/cancel/start；
- **前端适配**：`?queue=true`、三个新事件、GET/DELETE queue、
  429 处理；现有不带 queue 的调用完全不改。

## 4. 4.12 会话保留与清理

### 4.1 配置

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `YAK_AGENT_SESSION_RETENTION_DAYS` | `0` | 0=不按天清理；>0 时删除最后活动早于 N 天的会话 |
| `YAK_AGENT_SESSION_MAX_MB` | `0` | 0=不按容量清理；>0 时按最旧优先删到阈值以下 |
| `YAK_AGENT_SESSION_CLEANUP_INTERVAL_SECONDS` | `3600` | 后台清理周期 |
| `YAK_AGENT_SESSION_CLEANUP_BATCH` | `50` | 单次最多处理的候选数 |
| `YAK_AGENT_SESSION_CLEANUP_DRY_RUN` | `false` | 只记录不删除，用于首次启用 |

默认关闭（两个阈值都为 0），避免升级后静默删除历史；`.env.example`
给出 30 天示例，PR 描述写明启用方式。

### 4.2 扫描与删除规则

新增 `service/retention.py`：

```python
@dataclass(frozen=True)
class RetentionStats:
    scanned: int
    deleted: int
    skipped_loaded: int
    bytes_freed: int

def cleanup_sessions(settings, *, now=None, dry_run=None, sessions=None) -> RetentionStats
async def retention_loop(settings) -> None
```

- 候选以 **meta 为权威**：只处理有 `<sid>.meta.json` 且 meta 含
  `owner`/`workspace` 的 sid；没有 meta 的孤立 state（无法确认归属）不删，
  避免把 `SESSION_DIR` 里的非会话 JSON 当成会话；meta-only 孤儿可以删；
- `last_activity` = state/meta/workspace（含 `offload/`）文件的最大 mtime；
  不是创建时间，避免“长期活跃的旧会话”被误删；
- 删除 = `persistence.delete_files(sid)`：state/meta/workspace 一起删；
  不触碰 `memory/`（用户级 ReMe 记忆独立）；
- **跳过所有 `sid in SESSIONS` 的会话**（不仅是 busy/turn/queue）：进程内
  已加载的会话如果只删磁盘文件，内存中的 AgentState 仍可继续并重新写回，
  会造成“删了但没删干净”；保留清理只处理磁盘上未被当前进程加载的会话。
  已加载但需要清理的会话由用户显式 DELETE，或在重启后成为磁盘候选。
  代价：长进程内被访问过的会话不会自动过期；这是“内存状态与磁盘一致”
  的安全取舍，写进 PR 风险。
- 清理循环只跑在事件循环线程里；`_begin_turn` 在 await reset 前已设置
  busy/turn（§3.5），不会在清理与回合启动之间留下“空闲窗口”；
- 按容量清理：先算所有会话目录的总大小（含已加载会话），再按
  last_activity 升序删除**未加载候选**，直到总量 <= `MAX_MB`；已加载会话
  计入总量但不可删，若仅靠候选无法降到阈值以下，记录 warning 并留待
  重启/显式删除；每批最多 `CLEANUP_BATCH` 个；
- `dry_run` 只记日志/返回 stats，不删；
- 后台任务在 FastAPI lifespan 启动；关闭时 cancel；单进程；
- 启动时先跑一次清理，再按 interval 循环；`RETENTION_DAYS`/`MAX_MB` 均为 0
  时不启动任务；`interval <= 0` 视为只跑一次；负值按 0 处理并 warning；
- 清理在事件循环线程内同步执行（batch 50 限制阻塞时长），不使用
  `to_thread`，避免 `SESSIONS` 快照与加载竞态；
- 审计只记录 `{scanned,deleted,bytesFreed,dryRun}`，不记录会话内容；
- **ReMe memory 不随会话清理**：`memory/session/dialog/<agent-state-session-id>.jsonl`
  与 daily/digest 属于用户级记忆，retention 删除会话后 transcript 会成为孤儿；
  本 PR 记录该事实，清理归 memory 侧保留策略（后续项），不在 PR C 混入。

### 4.3 原子写（4.14 的文件存储硬伤）

`persistence.persist` 当前直接 `write_text`，进程崩溃可能留下半截 JSON。
PR C 增加：

```python
def _write_atomic(path: Path, text: str) -> None:
    tmp = path.with_name(f"{path.name}.tmp-{os.getpid()}")
    try:
        tmp.write_text(text, encoding="utf-8")
        os.replace(tmp, path)   # 同目录原子替换
    except OSError:
        tmp.unlink(missing_ok=True)
        raise
```

state 和 meta 都走原子写；失败仍保持现有 `persist` 不抛错语义。

### 4.4 Dify 对照

Dify commit `d9622af455ba75ae85fef41dabc528e0b1474286`：

- `MessagesCleanService` 按 `days`/`end_before` 计算截止时间
  （`api/services/retention/conversation/messages_clean_service.py:260-309`）；
- 游标分页 + batch（`_cursor`、`batch_size`）逐批扫描
  （`:329-421`）；
- `dry_run` 不执行删除（`:479-489`）；
- 删除时先清关联记录再删主记录，并记录批次/删除数
  （`:488-570`）；
- `MessagesCleanPolicy` 把“哪些该删”与“怎么删”解耦
  （`messages_clean_policy.py:22-60`）。

采纳：按时间/批次/dry-run/策略分离/统计；不采纳 DB SQL、Redis、计费
套餐策略（自托管无租户计费）。文件存储下用 mtime + rmtree 代替 SQL
游标。

## 5. 4.10 / 4.14 / 4.11 结论

### 5.1 4.10 多副本

**结论：维持单 worker + sticky session，不引入 Redis/共享队列。**

依据：`SESSIONS`、`EventLog`、`Turn.task`、ReMe registry、本 PR 队列都在
进程内；多副本会导致同一 sid 的回合/事件/确认分裂到不同进程。
部署要求写入 README/PR：

- `uvicorn` 单 worker；
- 网关按 `sessionId` sticky；
- 扩容前先做共享事件/会话存储，不在本 PR 实现。

### 5.2 4.14 文件存储复核

**结论：继续文件存储，不引入数据库；补齐原子写和备份说明。**

硬伤与处理：

| 硬伤 | 处理 |
| --- | --- |
| 非事务写入 | state/meta 原子替换；workspace/offload 是追加/独立文件 |
| 单进程写 | 4.10 单 worker；多进程不支持 |
| 磁盘满 | retention 容量阈值 + 日志告警；不自动删活跃会话 |
| 备份 | `sessions/` + `memory/` 两个目录；`metadata/` 索引可重建；文档写清 |
| 无查询能力 | 会话列表/状态已有 API；不需要 DB 查询 |

### 5.3 4.11 后台卸载评估

**结论：本 PR 不做后台卸载执行器，先收集数据。**

- PTC 已有 `durationMs/exitCode`（`ptc/runner.py`）和 audit（PR B 合入后
  `on_acting`）可统计 p95；
- 触发条件：PTC/长工具 p95 超过前台阈值（暂定 30s）且并发导致事件循环
  明显阻塞；
- 届时单独 PR 做后台任务 + `task_*` 事件，不在 PR C 混入。

## 6. SteeringMiddleware 评估（第二阶段）

AgentScope 2.0.12 提供 `SteeringMiddleware` + `SteeringQueue`：

- `SteeringQueue.submit` 必须绑定**当前 active reply 的 reply_id**
  （`middleware/_steering_queue.py:143-170`）；
- `SteeringMiddleware` 在 reasoning 边界注入 HintBlock，输入在工具调用期间
  等待下一次 reasoning（`_steering.py:25-125`）；
- `finish_reply` 把未消费输入退回为 `unconsumed`
  （`_steering_queue.py:184-190`）。

与本 PR 的 FIFO 区别：

| 维度 | FIFO（本 PR） | Steering（下一阶段） |
| --- | --- | --- |
| 语义 | 当前回合结束后执行的新消息 | 注入当前回合的补充指令 |
| 需要 replyId | 不需要 | 需要 |
| 回合边界 | 新 `Turn` | 同一 `Turn` 内 |
| 持久化 | 进程内，重启丢失 | 进程内，reply 结束退回 |

**决策：本 PR 只做 FIFO；Steering 需要前端先拿到 replyId 并明确“补充指令
不是新问题”的交互，另开 PR。** 不在本 PR 挂 `SteeringMiddleware`，避免
两套语义混用。

## 7. Dify 队列对照

Dify `AppQueueManager` 是**单个任务**的事件队列，不是用户消息队列：

- `listen()` 1s 轮询 + 每 10s `QueuePingEvent`（`base_app_queue_manager.py:76-105`）；
- `stop_listen()` 用 execution state 终止；`set_stop_flag` 用 Redis +
  用户校验（`:111-128`、`:189-207`）；
- `MessageBasedAppQueueManager._publish` 遇到 `QueueMessageEndEvent` 等
  终态事件停止监听（`message_based_app_queue_manager.py:33-58`）。

采纳：终态/停止/心跳语义（我们的 `EventLog`/`done` 已覆盖，队列事件
用 `queue_*`）；不采纳 Redis、per-task 队列和用户 stop flag 架构——我们
是单进程会话级队列，直接复用 EventLog。

## 8. 文件改动清单

| 文件 | 改动 |
| --- | --- |
| `yak_agent/service/session.py` | `QueuedMessage`、`Session.queue/queue_worker/idle_event`、入队/取消辅助 |
| `yak_agent/api/server.py` | `_begin_turn` 抽取、`?queue=true`、queue GET/DELETE、status `queued`、delete 取消队列、lifespan 启动 retention |
| `yak_agent/service/chat.py` | `run_turn` finally 设置 `idle_event`；不改回合语义 |
| `yak_agent/service/events.py` | 可选：`queue_started` 直接 `emit`（已有 emit 能力；不改结构） |
| `yak_agent/service/retention.py` | 新增扫描/清理/后台循环 |
| `yak_agent/service/persistence.py` | 原子写 state/meta |
| `yak_agent/config.py` | queue/retention 配置 |
| `.env.example` | 队列/保留/清理示例（保留默认关闭） |
| `README.md` | 单 worker + sticky、备份目录、retention 启用说明 |
| `yak_agent/service/errors.py` / `api/errors.py` | `SessionQueueFull`（429）、`QueueItemNotFound`（404）、`QueueItemStarted`（409） |
| `tests/test_session_queue.py` | 入队/顺序/取消/满/删除会话/事件 |
| `tests/test_retention.py` | 天数/容量/dry-run/busy 跳过/不删 memory/原子写 |
| `tests/test_session_status.py` | `queued` 字段 |

## 9. 测试计划

1. **队列**
   - 空闲 `?queue=true` 走普通 SSE，不产生 queue 事件；
   - busy 无 queue → 409；
   - busy + queue → `queue_waiting`，回合结束后 `queue_started` + 完整事件；
   - 两项排队按 FIFO 执行；
   - 取消未开始项 → `queue_cancelled`，不执行；
   - 队列满 → 429；
   - 删除会话（不 busy）取消队列并清理；
   - 中断当前回合后队列继续；
   - 事件 seq/turnId/重放：`queue_started` 从 EventLog 可重放。
2. **Retention**
   - 超过天数删除；未超过保留；
   - 已加载 SESSIONS（含 busy/queue）跳过；
   - 容量上限按最旧删除；
   - dry-run 不删；
   - 不删除 `memory/`；
   - 原子写后 state/meta JSON 完整。
3. **回归**
   - 全量 `unittest`、`ruff check`、`ruff format --check`（changed files）。
4. **手工**
   - 浏览器：连续发送两条消息，第二条显示排队，第一条结束后自动开始；
   - 刷新页面后 GET /queue 位置正确；
   - retention dry-run 日志与 stats。

## 10. 风险与回滚

| 风险 | 处理 |
| --- | --- |
| 队列流等待期间客户端断线 | SSE generator finally 关闭等待任务；队列项仍会执行，用户可 GET 历史/流重连 |
| 当前回合结束后 EventLog 重置与队列 SSE 竞态 | `started` 在 `_begin_turn` 完成 reset 后设置；队列 SSE 拿到首个事件后 set `attached`，worker 才继续下一项 |
| 普通 SSE 与下一回合 reset 的旧竞态 | 现有 EventLog 重放边界，本 PR 不改变；极端慢/未订阅客户端可能错过上一回合尾部，队列项用 `attached` 规避 |
| 队列项取消与 worker pop 竞态 | `cancelled` 事件 + worker 二次检查；已开始走 interrupt |
| 进程重启丢队列 | 明确不持久化；前端提示“未开始消息需重发” |
| 排队消息使用入队时的 session auth | 登录过期后开始执行会工具 401；用户取消/重发，队列不持久化 |
| retention 误删活跃会话 | 跳过所有已加载 SESSIONS（busy/turn/queue 自然包含）；默认关闭；dry-run |
| 原子写在 Windows 被占用 | 同目录 `os.replace`；失败清理 tmp、保留旧文件并 log，不回退/覆盖旧文件 |
| 多 worker | 不支持；4.10 写清 sticky/单 worker |

回滚：

- `YAK_AGENT_SESSION_QUEUE_MAX=0` 关闭 `?queue=true`（busy 仍 409）；
- retention 两个阈值设 0 即关闭；
- 原子写是内部替换，不影响接口。

## 11. 前端适配

- 文件：`yak-ops-ui/apps/web/**`（由前端同事维护，本 PR 不修改）
- 改动：消息发送按需加 `?queue=true`；接入排队事件和队列管理接口
- 契约：
  - `POST /agent/sessions/{sid}/messages?queue=true`，busy 时返回 SSE，
    首个事件 `queue_waiting {queueId,position,messagePreview}`；
  - `queue_started {queueId,turnId}`；
  - `queue_cancelled {queueId,reason}`；
  - `GET /agent/sessions/{sid}/queue`、`DELETE /agent/sessions/{sid}/queue/{queueId}`；
  - 429 `SessionQueueFull`；
  - 不带 `queue=true` 的调用完全不变；未知事件忽略；
  - `queue_waiting` 每 15s 心跳一次，前端按 `queueId` 幂等更新位置，
    不要当成新排队项。
- 原因：忙时直接 409 会让用户丢消息；队列需要可见位置和取消能力
- 验收：连发两条消息，第二条显示排队位置；第一条结束后第二条自动开始；
  取消排队项后不再执行；刷新后 GET queue 能恢复位置。

## 12. 交付顺序

1. `feat(agent): add per-session FIFO message queue`（4.5）
2. `feat(agent): add session retention and atomic persistence`（4.12 + 4.14 原子写）
3. `docs(agent): record single-worker and offload decisions`（4.10/4.11，仅 PR 描述）
4. 全量测试、ruff、浏览器验收，更新 PR 描述。

PR C 单独分支 `feat/agent-session-ops`，基于最新 `main`；不依赖 PR B
（#1898）的功能。但两者都会改 `api/server.py`、`service/session.py`、
`api/errors.py`、`config.py`，存在少量同文件 hunk 冲突；无论谁先合入，
后合入方 rebase 解决即可，功能上互不依赖。

## 13. 实施记录（2026-11-21 / 审核至 2026-11-22）

219 tests 通过（新增 test_session_queue 22 例、test_retention 15 例、
config 2 例），ruff check / format 全过。与方案的差异与审核修复：

- **worker 时序更严格**：方案 §3.5 设想的"worker 已 pop 但尚未 begin_turn"
  窗口在实现中不存在——worker 先 `idle_event.wait()` 再 pop，pop 与
  `_begin_turn` 的同步占用（busy=True）之间无 await，事件循环内原子；
  排队项在 worker 通过 idle 等待前一直留在 deque，普通消息因此始终看到
  非空队列而返回 409（FIFO 防插队）。
- **`QueuedMessage.cancel_reason`**：方案事件表之外新增字段，用于把
  `cancelled` / `session_deleted` / `start_failed` 传给等待中的 SSE；
  `queue_cancelled` 帧由等待 SSE 统一发出，worker 不直接 emit，避免重复。
- **初始 position 在入队时取**：SSE 生成器首次运行前 worker 可能已启动
  前面的项，延迟计算会显示错误位置；心跳位置仍实时计算。
- **入队容量检查收敛到 `enqueue_message`**（同步原子），删除 send_message
  中的重复前置检查，并发 send 不会双双通过容量检查。
- **cancel 端点不加载磁盘会话**：`DELETE /queue/{qid}` 只查已加载
  `SESSIONS`，磁盘会话经 meta 鉴权后直接 404，避免仅为 404 而把会话载入
  内存导致 retention 永久跳过。
- **`_begin_turn` 创建 task 后 `await asyncio.sleep(0)`**：修复一个
  实施审核发现的既有 bug——task 在 `run_turn` 第一步前被 cancel 会让
  coroutine 从未进入 try/finally，`session.busy` 永久卡 True；让出一个
  loop tick 后，后续 cancel 必然落入 run_turn 自身的异常处理。
- **容量告警移出 batch 守卫**：batch 被按天阶段耗尽时，容量超限仍然告警。
- **入队路径 title 落盘**：排队消息设置 title/preview 后立即 persist，
  会话列表立即可见标题。
- **第三轮审核（2026-11-22）修复**：
  - `GET /queue` 对磁盘会话（重启后未懒加载）此前会因 `session=None`
    引用 `.queue` 抛 `UnboundLocalError`（500）；现在 meta 鉴权后返回
    `{items:[], max}`，并补回归测试；
  - 队列 SSE 改用 `_begin_turn` 返回的 `turn_cursor` 订阅（此前从 0 开始，
    seq 跨回合单调导致每条排队消息都收到一个无意义的 `replay_reset`）；
    并过滤 `turnId` 不匹配的事件，避免 attach 超时后把下一回合的输出
    当成该排队消息的事件；
  - 等待心跳在 worker 已 pop、尚未 `started` 的窗口不再报 `position=0`，
    统一报 1（它是下一条）；
  - 按天清理在 batch 限制下改为 mtime 升序（最旧优先），避免新过期会话
    挤占老会话的删除名额；
  - retention 跳过空 sid（名为 `.meta.json` 的文件会让 `delete_files("")`
    的 `rmtree` 指向 `SESSION_DIR` 本身），补回归测试。
- 4.10/4.14/4.11 结论落在 README「部署与存储边界」与 PR 描述（无代码）。
- 端到端验收（2026-11-22，前端代码零改动）：
  - 环境：隔离实例 8091（PR C 代码，QUEUE_MAX=3，独立 sessions/audit/memory
    目录）+ 第二个 vite（5174，`YAK_AGENT_URL` 指向 8091）+ 真实登录
    （admin，工作空间 test）+ 真实 LLM/平台后端；原 8090 旧代码进程未动；
  - 后端 HTTP E2E（客户端脚本直连 8091）：identity/basic/busy 409、队列
    全链路（waiting/position/心跳幂等/GET /queue/started/turnId/FIFO/
    cancel 200/404/429 队满/中断后队列继续/replay 含 queue_started）、
    删除会话（busy 409→完成后 200→queue/status 404）全部 PASS；
  - 重启与崩溃：正常重启后磁盘会话 `GET /queue` 空（P1 修复验证）；
    回合中途 `taskkill /F` 后 state 文件仍是完整 JSON，重启后 stale 识别
    正确、新回合可续跑；
  - retention E2E（8092，days=1/1MB/interval=2s）：过期删除、新鲜保留、
    孤立 state 与裸 `.meta.json` 保留、容量最旧优先、已加载会话跨周期
    跳过；审计 `{scanned,deleted,bytesFreed,dryRun}` 与删除结果对账；
  - 浏览器回归：前端会话列表读出全部测试会话；真实发送消息后时间线
    （progress/思考/工具卡片/已完成）渲染正常；刷新后历史与工具时间线
    完整恢复；busy 时前端自身禁用输入（既有行为），8091 access log 确认
    前端请求未携带 `?queue=true`（契约保持）；
  - 发现（既有行为，非 PR C 回归）：真实 agent 被打断时 AgentScope 吞掉
    任务取消，回合以 `reply_end(finishedReason=interrupted)` 收尾，`done`
    事件不带 reason——前端区分打断需依据 `reply_end`（PLAN.md 前端跟进
    第 1 项已覆盖）；
  - 环境插曲：LLM provider chat/completions 一度限流挂起（/models 正常、
    completions 30s 超时），恢复后挂起回合自动完成并落盘，服务端处理
    正确。