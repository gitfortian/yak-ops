# yak-ops-agent 代码结构评估

Status: 历史评估（拆分已完成），归档

Archived: 2026-11-23

Last updated: 2026-11-19

> 本文记录 2026-11-19 的结构评估和拆分决策。`api/`、`service/`、`tools/`、
> `ptc/`、`agent/` 已按文中 Step 1–3 拆分完成；当前结构以
> [../README.md](../README.md) 和 `yak_agent/` 为准，本文不再描述最新行数。

Scope: `yak-ops-agent/yak_agent` 当前 10 个 Python 模块（约 2400 行），
对照 DataHub 的模块划分方式，回答两个问题：

1. 现在所有代码放在一个目录，是不是因为功能简单？
2. 需不需要调整？如果要，按什么顺序拆？

## 1. 结论

- **当前扁平结构是 MVP 阶段的合理形态，不是错误。** 单进程、单 agent、
  单业务域、无数据库，2400 行还没到“找不到代码”的程度。
- **不需要照搬 DataHub 的多模块仓库。** DataHub 的模块数量由“独立部署、
  独立发布、插件生态、多团队/多语言”驱动，不是由代码行数驱动。
- **但 `server.py` 已经是“神模块”**：556 行，同时承担路由、鉴权、会话缓存、
  持久化、SSE 翻译、HITL 回合控制。在实现 backlog 4.1-4.3（断线重放、
  中断、消息历史）之前，应该先把它拆开，否则会继续膨胀。
- **其余模块按触发条件再拆**：`tools.py` 等工具扩展到多业务域时拆，
  `executor.py` 等 PTC 增加第二种后端时拆。不要为了“看起来规范”提前拆。

## 2. 现状盘点

| 文件 | 行数 | 当前职责 | 变化原因 |
| --- | ---: | --- | --- |
| `server.py` | 556 | HTTP 路由、身份校验、会话缓存、状态持久化、SSE 事件翻译、HITL 回合控制 | 5 类，最容易变成神模块 |
| `executor.py` | 349 | PTC 后端选择、沙箱配置、脚本执行、结果格式化 | PTC 一个域，内聚度尚可 |
| `yak_client.py` | 316 | 平台 HTTP client、认证、截断、统计 | 2 类：传输 + 平台语义 |
| `tools.py` | 301 | 注册表加载、JSON Schema 生成、参数路由、执行、审计、工具装配 | 4 类，第二热点 |
| `app.py` | 206 | Agent 装配、system prompt、CLI、确认处理器 | 3 类：装配 + 提示词 + CLI |
| `sdk_gen.py` | 200 | 从注册表生成只读 SDK | 与 PTC 强相关 |
| `workspace.py` | 84 | 会话工作目录、offload、读写 | 单一职责 |
| `config.py` | 82 | 环境变量与 `.env` | 单一职责 |
| `audit.py` | 54 | JSONL 审计 | 单一职责 |
| `__init__.py` | 3 | 包声明 | — |

已经存在的好边界：

- `operations.yaml` + `agent-allowlist.yaml` 是声明式注册表，新增操作是数据不是代码；
- `yak_client.py` 把平台协议细节收在一处，工具层不直接拼 HTTP；
- `workspace.py` 把 PTC 的目录/offload 细节收在一处；
- 前端已经独立，不在这个仓库里。

## 3. 为什么现在还能接受扁平结构

1. **只有一个可部署单元**：没有独立发布、独立扩容的模块；
2. **只有一个业务域**：数据同步，工具数量 16 个左右；
3. **只有一个团队/一个主要维护者**：不存在多人同时改同一文件的协调成本；
4. **行数还小**：2400 行、10 个模块，IDE 全局搜索足够；
5. **提前拆的代价是真实的**：多一层包就多一层 import 跳转、多一层 mock、
   多一层“这个类到底放哪”的决策成本。AGENTS.md 也明确禁止过度设计。

判断是否需要拆，看的不是总行数，而是**变化轴**和**测试边界**：

- 一个文件是否因为不同原因被修改？
- 加一个路由/工具/后端，是否要同时改 3 个不相关的概念？
- 写单测时，是否必须 mock 掉不相关的层？

`server.py` 三个问题都中了，所以它是第一个该拆的；其他文件暂时只中一个或零个。

## 4. 拆分触发条件

满足任意一条再拆，不要凭感觉：

| 触发条件 | 对应动作 |
| --- | --- |
| `server.py` 超过 500 行，且还要加断线重放/中断/历史/排队 | 拆 `api/` + `service/` |
| 新增一个路由需要同时改会话、SSE、确认三处 | 同上 |
| 两个人频繁改同一个文件 | 按变化轴拆 |
| 单测必须 mock 整个 server 才能测一个参数校验 | 把纯逻辑下沉到 `service/` |
| 工具扩展到 workflow / datasource / alert 等多个域 | `tools/` 拆包 + 按域分组 |
| PTC 增加第二种执行后端（Docker / 远程） | `ptc/` 拆包 + backend 边界 |
| 需要复用 CLI 与 HTTP 的装配逻辑 | `agent/builder.py` 独立 |

## 5. DataHub 的参考价值

DataHub 顶层（节选，2026-11 实际结构）：

```text
datahub/
├── metadata-service/        # API + 领域服务 + DAO
├── metadata-ingestion/      # 采集框架与连接器
├── metadata-ingestion-modules/
├── metadata-models/         # 元数据模型
├── metadata-io/             # 存储抽象
├── metadata-dao-impl/       # DAO 实现
├── metadata-auth/           # 认证
├── datahub-graphql-core/    # GraphQL 协议层
├── datahub-frontend/        # 前端服务
├── datahub-web-react/       # React 前端
├── datahub-actions/         # 事件动作
├── entity-registry/         # 实体注册
└── docs/
```

`metadata-ingestion/src/datahub/ingestion/` 内部按插件族划分：

```text
ingestion/
├── source/          # 数据源连接器
├── sink/            # 输出端
├── transformer/     # 转换器
├── api/             # 对外 API
├── auth/            # 认证
├── reporting/       # 报表
└── recording/       # 录制/回放
```

值得借的：

1. **按“变化原因”划分，不按技术名词划分**：`source` / `sink` / `transformer`
   各自独立演进，新增连接器不用改框架；
2. **插件注册表**：每个插件族有统一接口 + 注册机制，和我们的
   `operations.yaml` / `agent-allowlist.yaml` 是同一思路；
3. **传输层与领域层分开**：GraphQL 协议层不等于领域服务；
4. **包级公共 API**：通过 `__init__.py` 明确导出，外部不 import 内部模块；
5. **测试跟着模块走**：每个模块有独立可测的边界。

不值得借的：

- 多仓库/多语言/多团队的组织方式；
- `domain/`、`repository/`、`usecase/` 全套 DDD 分层——我们是薄适配服务，
  没有复杂领域模型；
- 一个类一个文件的粒度；
- DataHub 的 entity/aspect 模型，与当前问题无关。

## 6. 推荐目标结构（只在需要时落地）

```text
yak_agent/
├── __init__.py
├── config.py                 # 保持不变
├── audit.py                  # 保持不变
├── workspace.py              # 保持不变（等接 Offloader 再评估）
├── yak_client.py             # 保持不变（叶子模块）
├── server.py                 # 启动入口：python -m yak_agent.server
├── cli.py                    # CLI 入口：python -m yak_agent.cli
├── agent/
│   ├── __init__.py
│   ├── builder.py            # build_agent（原 app.py）
│   └── prompt.py             # SYSTEM_PROMPT
├── api/
│   ├── __init__.py
│   ├── server.py             # FastAPI app factory + 路由
│   ├── sse.py                # AgentEvent -> 前端 SSE 契约
│   ├── deps.py               # 身份/工作空间校验依赖
│   ├── errors.py             # 领域异常 -> HTTP 状态的唯一映射
│   └── messages.py           # 用户可见的中文错误文案
├── service/
│   ├── __init__.py
│   ├── session.py            # Session 数据类 + 会话注册表
│   ├── chat.py               # 回合循环、确认、中断
│   ├── errors.py             # 会话领域异常（不依赖 FastAPI）
│   └── persistence.py        # state/meta 读写与原子落盘
├── tools/
│   ├── __init__.py
│   ├── registry.py           # operations.yaml / allowlist 加载
│   ├── schema.py             # JSON Schema 生成
│   ├── runtime.py            # 参数路由、执行、审计
│   ├── builder.py            # build_tools
│   └── workspace_tools.py    # read/list workspace 文件
└── ptc/
    ├── __init__.py
    ├── runner.py             # run_analysis（原 executor.py）
    └── sdk_gen.py            # 只读 SDK 生成
```

只有 5 个二级包，不是 15 个。`config` / `audit` / `workspace` / `yak_client`
留在顶层，因为它们是横切或叶子能力，拆进去只会增加 import 跳转。
`server.py` 是顶层启动入口，只做 `python -m yak_agent.server` 的转发，
业务路由仍在 `api/server.py`。

## 7. 迁移顺序（行为不变，分步提交）

### Step 0：先修仓库卫生

- `pyproject.toml` 的 `[tool.setuptools] packages = ["yak_agent"]` 只包含顶层包；
  新增子包后必须改成：

  ```toml
  [tool.setuptools.packages.find]
  include = ["yak_agent*"]
  ```

  否则 `pip install .` 后子包不会被打包。
- `.gitignore` 当前整目录忽略 `smoke/`，导致 `smoke_test.py`、`write_drill.py`
  根本没进 git。应改为只忽略产物（如 `smoke/artifacts/`），或者把脚本移到
  `tests/smoke/` 并跟踪。
- `sessions/`、`logs/` 继续忽略，没问题。

### Step 1：拆叶子模块（低风险）

先拆没有内部依赖或只依赖公共模块的：

1. `sdk_gen.py` + `executor.py` → `ptc/`；
2. `tools.py` → `tools/`；
3. 更新 import，跑 `ruff` 与 smoke。

这一步不改变任何行为，只是移动文件。建议先给 `tools` 的注册表加载、
schema 生成、参数路由补几个单测（当前没有），再移动，防止“移动 + 改逻辑”
混在一个提交里。

### Step 2：拆 `app.py`

- `build_agent` → `agent/builder.py`；
- `SYSTEM_PROMPT` → `agent/prompt.py`；
- `cli_confirm` / `deny_confirm` / `main` → `cli.py`。

### Step 3：拆 `server.py`（与 backlog 4.1-4.3 一起做）

这一步不要单独做，因为 4.1-4.3 本来就要改 `server.py`：

- 路由与 FastAPI 装配 → `api/server.py`；
- `_forward` → `api/sse.py`；
- `_request_identity` / `_fetch_user` / `_user_key` / `_verify_workspace`
  → `api/deps.py`；
- `Session`、`_sessions`、`_persist`、`_load_session`、`_read_meta`
  → `service/session.py` + `service/persistence.py`；
- `_run_turn`、确认、中断 → `service/chat.py`。

拆完后再加断线缓冲、重放、中断、历史接口，改动面会小很多。

## 8. 不建议做的事

- 不建 `domain/`、`repository/`、`usecases/` 全套 DDD 分层；
- 不为每个类建一个文件；
- 不引入依赖注入框架或 ORM（在 4.14 触发前）；
- 不把 `operations.yaml` 拆成多个文件（它现在就是单一事实源）；
- 不在没有第二个 PTC 后端前抽象 backend 接口；
- 不保留“为了兼容旧 import”的 re-export 薄包装——内部模块直接改 import，
  避免长期维护两套路径。

## 9. 优先级

| 优先级 | 动作 | 时机 |
| --- | --- | --- |
| P1 | 修 `pyproject` 子包发现 + `smoke/` 忽略规则 | 现在 |
| P1 | 拆 `server.py` | 与 4.1-4.3 同一批 |
| P2 | 拆 `tools/` | 工具扩展到第二个业务域时 |
| P2 | 拆 `ptc/` | 增加 Docker/远程后端时 |
| P3 | 拆 `app.py` | 有复用 CLI 装配的需求时 |

## 10. 一句话

**扁平不是问题，`server.py` 才是问题。** 现在不用重构成 DataHub，
但要在做断线重放/中断/历史之前，把 `server.py` 按“路由 / 会话 / SSE /
持久化”拆开；其余模块等触发条件到了再拆。

## 11. 参考

- DataHub 仓库：<https://github.com/datahub-project/datahub>
- DataHub `metadata-ingestion` 插件结构：
  <https://github.com/datahub-project/datahub/tree/master/metadata-ingestion/src/datahub/ingestion>
- Ousterhout, *A Philosophy of Software Design*：深模块（小接口、隐藏实现）。