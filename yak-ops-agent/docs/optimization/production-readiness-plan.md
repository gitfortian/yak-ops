# Agent 生产就绪与功能侧接入 — 开发计划

Status: 进行中（H2 已完成；H1/H3–H5/H7–H10 待实施）

Scope: `yak-ops-agent`（AgentScope 2.0.12）

Last updated: 2026-11-23

本文承接 [PLAN.md](../PLAN.md) 的 PR A/B/C 阶段，覆盖 PR A/B/C 之后发现的
安全边界、CI、部署、会话生命周期、异步 IO、工具扩展准备和前端契约问题。
执行顺序以 `PLAN.md §2.2` 为准；本文给出每项的现象、方案、改动面、验收和测试。

## 1. 背景与结论

PR A/B/C 已完成，当前后端具备：

- 单进程、单业务域（数据同步）的完整 Agent 闭环：ReAct、HITL 写确认、
  SSE 事件日志与断线重放、中断、历史恢复、FIFO 队列、保留清理、ReMe 记忆、
  Offloader/压缩、PTC 只读脚本、工具审计；
- 252 个后端测试通过，ruff check/format 通过，allowlist/registry/契约校验通过；
- 前端已接入会话创建/列表/状态/历史/重命名/删除/中断/确认/消息流/断线重连。

结论：**当前数据同步域的功能侧可以开始，但应先关闭 P0 项；上测试/生产前
必须补生产接入链路。**

本阶段不做：多副本/Redis/数据库、SteeringMiddleware、任务规划工具、
结构化输出、RAG/SOP、MCP、客户端工具。这些已有结论见
[backlog.md](backlog.md) 与 [PLAN.md](../PLAN.md)。

## 2. 执行顺序总表

| 顺序 | ID | 事项 | 优先级 | 依赖 | 预估 | 状态 |
| ---: | --- | --- | --- | --- | --- | --- |
| 1 | H2 | Python CI + 契约校验 + 依赖锁定 | P0 | 无 | 0.5–1d | 已完成（PR #1900，CI 全绿） |
| 2 | H8 | HTTP 层集成测试 | P1 | H2 | 1–2d | 待开始 |
| 3 | H1 | PTC 沙箱与凭证边界 | P0 | H2（可并行） | 1–2d | 待开始 |
| 4 | H9 | 配置一致性与启动校验 | P1 | 无 | 0.5–1d | 待开始 |
| 5 | H3 | 生产接入与部署（单 worker + sticky session） | P0 | H1、H9 | 1–2d | 待开始 |
| 6 | H4 | 会话空闲回收（单进程） | P1 | 无 | 1d | 待开始 |
| 7 | H5 | 身份校验异步化 + 短 TTL 缓存 | P1 | 无 | 1d | 待开始 |
| 8 | H7 | 前端/API 契约对齐 | P1 | 无 | 0.5–1d | 待开始 |
| 9 | H10 | 删除竞态与持久化可观测性 | P2 | 无 | 0.5d | 待开始 |

排序理由：

1. **先有门禁**：H2 让后续每个 PR 自动跑测试、ruff 和契约校验，避免边修边回归；
2. **先锁基线**：H8 用 HTTP 层测试保护后面的会话/鉴权/SSE 改动；
3. **先修安全**：H1 不修，功能侧一旦使用 PTC，登录 sessionId 和宿主 `.env` 都可能
   进入模型上下文或脚本沙箱；
4. **再谈上线**：H9 让 `.env` 配置真正生效，H3 才有可部署的配置基础；
5. **稳定后再扩域**：H4/H5 解决长期驻留和事件循环阻塞；H7 对齐前端契约；
   H10 收尾硬化。

## 3. H2：Python CI + 契约校验 + 依赖锁定

详细方案（含 Dify/DataHub 对照、workflow 草案、uv 步骤）见
[../archive/python-ci-plan.md](../archive/python-ci-plan.md)。本节只保留摘要。

### 3.1 现状

- 没有 Python CI：`.github/workflows/ui-tests.yml:36-38` 只跑前端 data-agent
  契约测试；`backend-tests.yml` 的触发路径不包含 `yak-ops-agent/**`；
- `yak-ops-openapi/scripts/check_agent_operations.py` 只能手工执行；
- 只有 `pyproject.toml`，没有锁文件；`agentscope==2.0.12`、`reme-ai==0.4.2.3`
  是精确版本，其余是最小版本。

### 3.2 方案

1. 新增 `.github/workflows/agent-ci.yml`：
   - 触发：`pull_request` / `push`，路径包含 `yak-ops-agent/**`、
     `yak-ops-openapi/**`、workflow 文件本身；
   - Python 3.11（主） + 3.12（可选矩阵）；
   - 安装：`python -m pip install -e ".[dev]"`；
   - 执行：
     - `python -m unittest discover -s tests -q`
     - `python -m ruff check yak_agent tests smoke`
     - `python -m ruff format --check yak_agent tests smoke`
     - `python yak-ops-openapi/scripts/check_agent_operations.py`
   - 缓存 pip 依赖；超时 20 分钟。
2. 依赖锁定：优先 `uv`（`uv lock` + `uv sync --frozen --extra dev`）；如果团队
   不接受新工具，用 `pip-tools` 生成 `requirements.lock`，CI 用
   `pip install -r requirements.lock`。不要只锁两个包。
3. `check_agent_operations.py` 建议同时校验 README 的工具表数量，避免
   “operations/allowlist 改了、README 没改”。

### 3.3 改动面

- 新增：`.github/workflows/agent-ci.yml`、锁文件；
- 可能修改：`yak-ops-agent/pyproject.toml`（可选把 dev 依赖补全）、
  `yak-ops-openapi/scripts/check_agent_operations.py`（README 校验）；
- 跨边界说明：`.github/**` 不属于 `yak-ops-agent/**`，添加前需用户确认。

### 3.4 验收

- 任意修改 `yak-ops-agent/**` 的 PR 会自动触发该 workflow；
- 故意提交一个失败测试或格式错误，PR 检查必须变红；
- 契约校验失败（allowlist/registry/契约不一致）时 CI 变红。

### 3.5 测试

不需要新增业务测试；用一个临时 PR 验证触发路径和失败传播即可。

## 4. H8：HTTP 层集成测试

### 4.1 现状

现有测试大多直接调用 route 函数（例如 `tests/test_confirm.py:52`、
`tests/test_session_titles.py:72`），没有经过 FastAPI 路由、请求解析、
SSE 序列化、异常处理和状态码映射。路由层改动没有回归保护。

### 4.2 方案

新增 `tests/test_http_api.py`，使用
`httpx.AsyncClient(transport=ASGITransport(app=server.app))`（或 Starlette
`TestClient`），不调用真实 LLM，用假的 `reply_stream`：

- 鉴权：缺 header → 401；workspace 非数字 → 400；上游 401/403 → 映射；
- 会话：创建、列表、状态、历史、重命名、删除；
- 消息：SSE 帧的 `event`/`data`/`id`，`done` 终态；
- 忙时：无 `?queue=true` → 409；有 queue → `queue_waiting`、队列满 429；
- 确认：数量不匹配 → 422；无待确认 → 409；
- 中断：202 与 `accepted` 语义；
- 重连：`GET /stream?after=N` 重放与 `stream_idle`；
- 跨用户/跨工作空间：404/403。

### 4.3 改动面

- 新增：`tests/test_http_api.py`、必要的假 Agent/Session fixture；
- 不改业务代码；如果测试暴露出路由/SSE 问题，单独提交修复。

### 4.4 验收

- 路由层覆盖上述主路径；
- 测试不依赖真实模型、网络或 Java 后端；
- CI（H2）中稳定运行，不因顺序/时间抖动失败。

## 5. H1：PTC 沙箱与凭证边界

### 5.1 现状与风险

已确认的三条链路：

1. `ptc/runner.py:327-340` 在 `workspace.root` 生成 `yak_agent_sdk.py`，
   `sdk_gen.py:31-38` 把 `_SESSION_ID`/`_TOKEN` 写成字面量，执行后不删除；
2. `read_workspace_file` 可以读 workspace 内任意文件
   （`workspace.py:78-91`、`tools/workspace_tools.py:13-21`），模型可以读到
   用户的登录 sessionId；
3. `_run_cocoon` 默认让 cocoon 挂载当前目录（`--ro .`），并传
   `allow_network=True`（`ptc/runner.py:145-157`）；已实测沙箱内可读 agent
   根目录的 `.env`、可 `import yak_agent.config` 并加载环境变量。网络代理只是
   脚本环境变量，不是运行时策略，脚本可以绕过。

影响：与 README “凭证由宿主注入、模型不可见/不可传”的安全边界不一致；
在多租户/对外环境不可接受。

### 5.2 目标

- PTC 脚本和模型都拿不到用户 sessionId、平台 token、LLM key；
- 沙箱只看到本次运行需要的工作目录，不挂载 agent 根目录和 `.env`；
- PTC 仍能读写 yak-ops 只读 API、仍能保留用户脚本产物；
- 审计能复盘“跑了什么”，但不把敏感正文写入日志。

### 5.3 方案

1. **认证改由代理注入**：每次 `run_analysis` 启动一个 per-run 的本地代理
   （闭包持有本次 `YakAuth`），代理转发时注入 `Cookie: sessionId=...` 或
   `token`，并剥离脚本传入的认证头。生成的 SDK 只保留 `_BASE_URL`/`PROJECT`，
   不再有 `_SESSION_ID`/`_TOKEN`。不要复用全局 `_PROXY_STATE` 做跨用户认证。
2. **SDK 自包含**：去掉 `sys.path.insert(0, _AGENT_ROOT)`。把最小 HTTP/envelope
   逻辑生成进 `yak_agent_sdk.py`，或把无凭证的 `yak_client.py` 复制到运行目录；
   脚本不再能 import `yak_agent.config`、读取宿主 `.env`。
3. **Cocoon 显式隔离**：不要依赖默认 `--ro .`；显式传 `ro`/`rw`，把可读范围
   限制在运行目录（或空 staging 目录）；`work` 指向本次运行目录。脚本产物
   与 SDK/脚本体分开放，运行结束删除 SDK/脚本体，保留用户产物。
4. **网络策略**：短期保留 `allow_network=True` 以保证 SDK 可达，但必须满足
   “无凭证 + 无宿主挂载”；同时在 `script_rejected` 中拒绝直接网络库
   （`socket`、`urllib`、`http.client`、`requests`、`httpx`、`aiohttp` 等），
   只允许 SDK 走代理。若后续 Cocoon 支持目标白名单，再收紧到 yak-ops host。
5. **工作区读拒绝**：`read_workspace_file`/`list_workspace_files` 拒绝
   `.env`、`yak_agent_sdk.py`、`.ptc/**` 等运行文件；`SessionWorkspace.read_file`
   加同样的拒绝名单，作为纵深防御。
6. **审计**：记录 `scriptSha256`、`scriptChars`、`backend`、`exitCode`、
   `durationMs`、SDK 调用次数；默认不落脚本正文。若合规需要正文，单独配置
   目录和权限，不要混入现有 JSONL。
7. **回归测试**：`tests/test_ptc_security.py` 断言生成 SDK 不含
   `_SESSION_ID/_TOKEN`；`read_file("yak_agent_sdk.py")` 报错；沙箱探针不能
   读取 `.env`；PTC 只读 SDK 仍能工作。Cocoon 不可用时跳过集成断言。

### 5.4 改动面

- `yak_agent/ptc/runner.py`：per-run 代理、隔离运行目录、清理、审计字段；
- `yak_agent/ptc/sdk_gen.py`：无凭证 SDK、静态拒绝清单；
- `yak_agent/workspace.py`、`yak_agent/tools/workspace_tools.py`：读拒绝；
- `yak_agent/audit.py`：PTC 审计入口（如需要）；
- 新增：`tests/test_ptc_security.py`；
- README/PTC 文档：更新安全边界说明。

### 5.5 验收

- 运行一次 PTC 后，workspace 内不存在含 `_SESSION_ID`/`_TOKEN` 的文件；
- `read_workspace_file("yak_agent_sdk.py")` 返回拒绝；
- 沙箱内不能读取 agent 根目录 `.env`；
- `run_analysis` 仍能调用只读 SDK 并返回结论；
- 全部单测与 ruff 通过。

### 5.6 不做

- 不在本项引入 Docker/远程沙箱；沿用 cocoon；
- 不实现跨平台的网络命名空间/防火墙；目标白名单留作后续增强。

## 6. H9：配置一致性与启动校验

### 6.1 现状

以下配置从 `os.environ` 直接读取，写进 `.env` 不生效，但 `.env.example`
又列出了它们：

- `YAK_AGENT_SESSION_DIR`（`service/persistence.py:11-16`，模块导入时读取）；
- `YAK_AGENT_AUDIT_DIR`（`audit.py:24-27`，调用时读取）；
- `YAK_AGENT_HOST`/`YAK_AGENT_PORT`（`api/server.py:851-852`）；
- `YAK_AGENT_SERVICE_TOKEN`（`api/deps.py:19-20`，且 `.env.example` 未列出）；
- `YAK_AGENT_PTC_ALLOW_UNSAFE`、`YAK_AGENT_REPLY_TOKEN_BUDGET`
  （`config.py:140-142`）。

另外 `Settings.load()` 不在启动时执行；缺 LLM 配置时服务能起来，第一次请求
才 `SystemExit`。

### 6.2 方案

1. 把所有运行时配置收进 `Settings`：`service_token`、`host`、`port`、
   `session_dir`、`audit_dir`、`ptc_allow_unsafe`、`reply_token_budget`；
2. 在应用启动（`lifespan` 或 `main()`）调用 `Settings.load()`，失败即退出；
3. `persistence`/`audit` 改为显式 `configure(settings)` 或函数参数注入，不在
   模块导入时读 `os.environ`；
4. `.env.example` 补 `YAK_AGENT_SERVICE_TOKEN`，并注明“服务令牌必须通过进程
   环境或 `.env` 提供，不能由模型/前端传入”；
5. 更新 README 配置表。

### 6.3 验收

- 把 `YAK_AGENT_SESSION_DIR`、`YAK_AGENT_AUDIT_DIR`、`YAK_AGENT_HOST/PORT`、
  `YAK_AGENT_SERVICE_TOKEN` 写进 `.env` 后确实生效；
- 缺少 `LLM_BASE_URL/API_KEY/MODEL` 时进程启动失败，报错清晰；
- 现有测试改用显式 settings，不依赖模块级全局初始化顺序。

## 7. H3：生产接入与部署

### 7.1 现状

- 唯一代理是 Vite dev/preview：`yak-ops-ui/apps/web/vite.config.ts:36-44`
  + `agent-proxy.ts:31-57`；生产 `vite build` 只产出静态文件；
- Java 没有 `/agent-api` 路由，生产请求会落到 Java 的 SPA fallback；
- 没有 agent 的 Dockerfile、compose、systemd、启动脚本；`yak-ops-ui/Dockerfile`
  是 Vite dev server，不是生产服务。

### 7.2 方案

1. **确定拓扑**：优先外部网关（nginx/traefik）把
   `/yak-ops/agent-api/` 转发到 `127.0.0.1:8090`，规则必须放在 `/yak-ops/`
   之前；网关负责 cookie → `X-Yak-Session-Id` 的映射，并转发
   `X-Yak-User-Id`/`X-Yak-Workspace-Id`。不推荐在 Java 里写 SSE 代理。
2. **部署资产**：
   - `yak-ops-agent/Dockerfile`：`python:3.11-slim`、非 root、安装 `.[dev]`
     之外的最小运行依赖、暴露 8090、`HEALTHCHECK /health`；
   - `docker-compose.yml`：agent + 网关示例，挂载 `sessions/`、`memory/`、
     `logs/`；单 worker；
   - systemd unit 示例；`YAK_AGENT_HOST=127.0.0.1`、
     `YAK_AGENT_SERVICE_TOKEN` 由环境注入。
3. **网关要点**：
   - `proxy_buffering off`、`X-Accel-Buffering: no`，否则 SSE 会被缓冲；
   - `proxy_read_timeout` 大于确认超时（默认 600s）和 PTC 上限（300s）；
   - 不要改写 `Last-Event-ID`/`?after=`；
   - 只允许 `/agent-api/` 路径，禁止直接暴露 8090。
4. **启动校验**：H9 的 `Settings.load()` 在启动时执行；缺配置直接失败。
5. **部署文档**：单 worker + sticky session、备份 `sessions/` + `memory/`、
   retention 默认关闭、审计目录归档。

### 7.3 改动面

- 新增：`yak-ops-agent/Dockerfile`、compose/systemd 示例、网关配置示例、
  部署 README；
- 可能修改：`api/server.py`（启动校验、健康检查）、`README.md`；
- 跨边界说明：Java/网关配置属于平台/运维范围；如需改 Java，先取得用户授权。
  优先只提供网关配置，不改 Java。

### 7.4 验收

- 用生产构建的 UI 打开 Data Agent 页面，创建会话、发消息、SSE 正常流式输出；
- 刷新/断线重连能收到 `after` 之后的事件；
- 确认弹窗、中断、队列（如果前端接入）在代理后仍工作；
- 重启 agent 后，磁盘会话可恢复；`/health` 正常；
- 网关不缓冲 SSE（观察首 token 时间）。

## 8. H4：会话空闲回收

### 8.1 现状

- `SESSIONS` 只在删除会话时移除（`service/session.py:109,221`）；
- retention 明确跳过已加载会话（`service/retention.py:95-97`）；
- memory registry 的 `in_use` 依赖 `SESSIONS`，所以被访问过的会话及其
  ReMe 实例会一直驻留；长跑进程内存和磁盘都会持续增长。

### 8.2 方案

1. `Session` 增加 `last_used`（monotonic）；在创建、加载、发消息、回合结束、
   状态/历史查询时更新；
2. 新增 `evict_idle_sessions(settings)`：
   - 候选：`turn is None`、`not busy`、`not queue`、`pending_event is None`、
     `now - last_used >= idle_seconds`；
   - 按 `last_used` 最旧优先；淘汰前 `persistence.persist(session)`；
   - 从 `SESSIONS` 移除，写 `session_evict` 审计；memory registry 按现有
     `in_use` 逻辑自然可淘汰；
   - 配置 `YAK_AGENT_SESSION_IDLE_SECONDS`（默认 1800，0 关闭）和
     `YAK_AGENT_SESSION_MAX_LOADED`（默认 100，0 关闭）。
3. 触发：回合结束后检查一次；`create_session`/`load_session` 时检查；
   可选后台循环（复用 retention loop），不要在每次请求里全量扫描。
4. retention 文档更新：已加载会话被淘汰后才进入清理候选。

### 8.3 验收

- 加载超过 `max_loaded` 后，最旧空闲会话被淘汰；再次请求能懒加载恢复；
- busy/awaiting_confirmation/queue 会话绝不被淘汰；
- 淘汰后 `memory` scope 可被 ReMe registry 回收；
- 测试覆盖淘汰、跳过、恢复、审计。

## 9. H5：身份校验异步化

### 9.1 现状

`request_identity` 是同步函数（`api/deps.py:47-91`），内部用 `urllib`
调 `/users/get-user-info` 和 `/projects/{code}`（`yak_client.py:107-111`）；
所有路由都是 `async def`。Java API 慢一次，整个事件循环（包括其他会话 SSE）
都会被阻塞。`list_sessions` 还在事件循环里对全部会话文件做 `stat`
（`api/server.py:170-193`）。

### 9.2 方案

1. 用 `httpx.AsyncClient` 实现 `fetch_user_async`、`verify_workspace_async`；
   `request_identity` 改为 `async def`；所有路由 `await`；
2. 进程内 TTL 缓存：key 为 `session_id`，缓存用户信息 + 工作空间校验结果，
   TTL 30–60 秒；401/403 立即失效；缓存有上限，避免无限增长；
3. `list_sessions` 的文件扫描用 `asyncio.to_thread`，或后续加索引；
4. 保持“每次请求仍校验工作空间”的安全语义，只是允许短 TTL 复用；
5. 测试：缓存命中/过期/401 失效；慢上游不阻塞并发请求（用延迟 mock）。

### 9.3 验收

- 请求路径中不再出现同步 `urllib` 身份校验；
- 上游延迟 1s 时，其他请求/健康检查仍能及时响应；
- 401/403 不被缓存；用户/工作空间变更在 TTL 内可见。

## 10. H7：前端/API 契约对齐

### 10.1 现状

- 前端不发送 `?queue=true`，不调用 queue GET/DELETE、memory API
  （`docs/PLAN.md:135` 已列出）；
- Python 额外发出 `reply_start`、`tool_call_end`、`tool_result_start`、
  `exceed_max_iters`（`api/sse.py:19-28,73-91,131-140`），前端
  `parseAgentSseFrame` 对未知类型返回 `null`，会静默丢弃；
- `session_status` 会返回 `state: "queued"`（`api/server.py:663`），前端
  `AgentSessionState` 还没有这个枚举；
- `reply_end.finishedReason=error` 前端仍可能把消息标成 complete；
- `yak-ops-openapi` 里的 `/agent/*` 是旧 Java PoC 残留，不是 Python 契约。

### 10.2 方案

1. **后端契约**：
   - README 补全所有端点（status/stream/messages/interrupt/rename/memory）；
   - README 补全所有 SSE 事件（含 `reply_start`、`tool_call_end`、
     `tool_result_start`、`exceed_max_iters`、`replay_reset`、`stream_idle`、
     `queue_*`）；
   - `done` 事件可选增加 `finishedReason`（completed/interrupted/
     exceed_max_iters/error），便于前端不依赖 `reply_end` 也能判断终态；
   - 在 `yak-ops-openapi/README.md` 标注 `/agent/*` 为旧 PoC、不是 Python
     服务契约，避免功能侧误用；
   - 评估是否发布 FastAPI `/openapi.json` 作为 agent 服务契约；若要发布，
     加一个契约快照测试。
2. **前端适配（只声明，不在后端 PR 改 UI）**：
   - queue UI 不在本计划范围，后端 queue 接口保持 backend-only；
   - 补齐 `reply_start`/`tool_call_end`/`tool_result_start`/
     `exceed_max_iters` 的 union 或显式忽略；
   - `AgentSessionState` 增加 `"queued"`，`AgentSessionStatus` 增加 `queued`；
   - `reply_end`/`done` 的 error/exceed_max_iters 不标 complete；
   - 403 文案改为“当前工作空间权限”，不再引用 `YAK_OPS_PROJECT_CODE`。
3. **PR 声明**：按 `DISCIPLINE.md` 第 2 节写“前端适配”小节，列文件、契约、
   验收。

### 10.3 验收

- 后端 README 与实际路由/事件一致；
- 前端 typecheck 和 data-agent 契约测试通过；
- `reply_end.finishedReason=error` 不再显示为完成。

## 11. H10：删除竞态与持久化可观测性

### 11.1 现状

- `delete_session` 在 busy 检查后 `await memory.flush()`，这期间另一个
  `send_message` 可以启动新回合，随后删除文件/会话（`api/server.py:817-844`）；
- `persistence.persist` 吞掉所有异常（`service/persistence.py:71-72`）；
- PTC/workspace 工具装配失败被静默吞掉（`tools/builder.py:123-124`）。

### 11.2 方案

1. `Session` 增加 `deleting` 标志；`delete_session` 在任何 `await` 前设置，
   `send_message`/`confirm`/`interrupt` 看到后返回 409/404；
2. `persistence.persist` 返回成功/失败并记录 `warning`（含 sessionId、
   异常类型），不改变“持久化失败不打断回合”的语义；
3. `tools/builder.py` 的 PTC 装配异常记录 `warning`（含异常类型），避免
   工具静默消失；
4. 测试：并发 delete/send、持久化失败日志、PTC 装配失败日志。

### 11.3 验收

- 删除中的会话不会再接受新回合；
- 磁盘写失败时日志可定位，不静默；
- 现有测试通过，新增竞态测试稳定。

## 12. 完成定义

每个 H 项完成时至少满足：

- [ ] 改动只在 `yak-ops-agent/**`（跨边界项已在 PR/文档中声明并获得授权）；
- [ ] 后端 `unittest`、`ruff check`、`ruff format --check` 通过；
- [ ] 影响前端契约时，PR 描述有“前端适配”小节（文件、契约、验收）；
- [ ] 影响 Java/网关时，先说明原因与影响，取得用户明确授权；
- [ ] 新增/修改行为有对应测试；
- [ ] 更新 `PLAN.md` 状态和本文状态；
- [ ] 不主动创建未获授权的 PR；docs 仍只本地维护。

## 13. Dify 对照说明

按 `DISCIPLINE.md` 第 9 节：

- **H4（会话回收）**：沿用 PR C 已完成的 Dify retention 对照
  （`api/services/retention/conversation/messages_clean_service.py`、
  `messages_clean_policy.py`）；本项只增加进程内 LRU/空闲淘汰，不改变
  “按天/容量/跳过活跃会话”的清理语义，实施前复核一次行号即可。
- **H7（事件/契约）**：沿用 PR B 已完成的 Dify 事件生命周期对照
  （`api/core/app/apps/streaming_utils.py`、`task_entities.py`），不新增
  框架语义。
- H1/H2/H3/H5/H8/H9/H10 属于安全、CI、部署、异步 IO、测试和配置重构，
  不涉及新的 Dify 功能语义，不需要新增对照。
- 若实施中引入新的会话状态机/事件/队列语义，回到 `DISCIPLINE.md §9`
  补 `文件:行号` 与采纳/不采纳表。

## 14. 变更记录

- 2026-11-23：初版。基于 PR A/B/C 完成后的全量分析，新增 H1–H10；
  执行顺序以 `PLAN.md §2.2` 为准。
- 2026-11-23：H2 细化。新增 [../archive/python-ci-plan.md](../archive/python-ci-plan.md)，
  对照 Dify `d9622af` 与 DataHub `351ec41`，确定 `uv + lock + ruff +
  unittest + contract` 三 job 方案。
- 2026-11-23：H2 实施。新增 `.github/workflows/agent-ci.yml`、`uv.lock`；
  本地 Python 3.11/3.12 的 sync、252 tests、ruff、契约校验通过。PR #1900
  首跑全绿（含一次测试隔离修复），等待分支保护配置 required checks。
- 2026-11-23：范围收口，本文只保留开源版生产就绪项。