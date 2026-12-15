# Agent 程序化工具调用（PTC）——面向日志根因分析的安全沙箱脚本执行

Status: 已实施（cocoon 档位，2026-11-20），归档；安全硬化 H1 见生产就绪计划

Archived: 2026-12-15

Discussion: 已评审

Decision: 采用 cocoon 沙箱；DockerWorkspace 未实现

Implementation: 已实现；现状与偏差见 §0

Release: 已合入 `upstream/main`

Related: [生产就绪计划 H1](../optimization/production-readiness-plan.md)

Last updated: 2026-11-23

## 0. 实现现状与偏差（2026-11-23）

- 当前实现是 cocoon 沙箱；受限子进程档位需显式开启 `YAK_AGENT_PTC_ALLOW_UNSAFE`；
  DockerWorkspace 只是目标设计，尚未落地。
- 生成的 `yak_agent_sdk.py` 会落盘在会话 workspace，含 `_SESSION_ID`/`_TOKEN`；
  `read_workspace_file` 可以读取它。这是 H1 要修的安全问题。
- cocoon 默认挂载启动目录，且 `allow_network=True`；HTTP 代理是脚本环境变量，
  不是运行时网络策略。这是 H1 要修的边界问题。
- 因此下文“凭证从不写入脚本文件系统”“出口限制在 yak-ops API base”等描述是
  **目标态**，不是当前实现；以 H1 的验收结果为准。

## 动机

Agent 集成的一期已经闭环，并在形态 1 上完成验证：模型在 ReAct 循环里逐个调用 REST
工具，结果被截断后进入上下文，模型基于这些结果推理。验证记录是一轮数据同步域的真实
模型演练——只读问题 5/5、冷启动稳定性 10/10，以及完整写操作生命周期
（create → publish → unpublish → delete），每一次写操作都经过 HITL 确认暂停。

同一次演练也暴露了形态 1 的结构性上限。被问到“最近一次同步任务为什么失败”时，模型
只给出最外层异常——`org.apache.flink.runtime.JobException: Recovery is suppressed
by NoRestartBackoffTimeStrategy`——然后停止。这一行是 Flink 的包装异常，不是根因；
真正的根因在 `Caused by` 链更靠前的位置、日志更早的部分，而模型从未看到，因为每个
工具结果在进入上下文前被截断两次（客户端每次 16 KB，`ContextConfig.tool_result_limit`
再限制到约 1,000 tokens）。单个 Flink 任务日志经常达到数 MB，模型看到的只是最后一屏。
同一轮耗时 203 秒，主要消耗在膨胀上下文上的长答案生成，以及每次 ReAct 迭代重新
prefill 全部历史。

本提案的关键区分：读取状态或列实例不需要代码执行——数据小、答案直接。日志根因分析
是相反形态：大段自由文本、检索密集型调查（找第一个 `Caused by`、关联启动日志与运行
日志）、低密度结论（几千行里只有几行有用）。这正是程序化工具调用（PTC）适用的场景：
模型写脚本，脚本在沙箱里循环调用工具，数据留在脚本作用域内，只有结论回到上下文。

| 问题 | 形态 1（现状） | 使用 PTC 后 |
| --- | --- | --- |
| “实例 14 在运行吗？” | 直接调工具，足够 | 不必要 |
| “实例 14 为什么失败？” | 只看到约 1,000 tokens 的日志尾部，答最外层异常 | 脚本一次下载完整日志，grep `Caused by` 链，返回根因及其首次出现位置 |
| “比较全部 15 个实例的耗时” | 模型把每一页都拉进上下文手工计算 | 脚本聚合，模型只读一张表 |

AgentScope 已经提供了所需的沙箱层（`agentscope.workspace`，支持 Docker、Bubblewrap、
Daytona 与 AppleContainer 后端），因此本方案复用它，而不是自建脚本沙箱；此前
“手写 JS 沙箱”的想法据此撤回。

## 对外接口

### 新增 agent 工具

只向模型暴露一个新工具；平台 REST 面不变。

| 项 | 约定 |
| --- | --- |
| 工具 | `run_analysis_script(code: str, timeout_seconds: int = 60)` |
| 运行环境 | `DockerWorkspace` 容器内的 Python 3.11，每次执行一个容器 |
| 可调用面 | 生成的只读 SDK（`yak_agent_sdk`）注入脚本的 import 路径。函数镜像 allowlist 中的只读操作（list/get/preview/overview/instances/log，以及一次返回完整文件的日志下载端点），签名与形态 1 工具一致。凭证由 SDK 从服务端注入；脚本永远看不到 token 或密码。 |
| 返回 | `{stdout, stderr, result}`，`result` 是脚本最终表达式 `return`/`print` 的值，截断到 16 KB。脚本内部处理的数据不进入上下文。 |
| 边界 | 墙钟超时（默认 60 秒，硬上限 300 秒）、容器运行时提供的内存与 CPU 限制、出口网络限制在 yak-ops API base。 |
| 审计 | 每次执行追加到现有 JSONL 审计：脚本本身（截断）、退出状态、耗时，以及 SDK 代表脚本发起的工具调用。 |

### SDK 生成

SDK 由 `yak_agent/operations.yaml` 生成——与物化形态 1 工具的是同一个注册表——因此
两种形态不会漂移：

- 每个 `readonly` 操作生成一个 Python 函数
  （`list_sync_instances(status=None, task_code=None, page_no=1, page_size=20)`），
  返回解析后的 `data` 字典，而不是字符串；
- `write` 与 `destructive` 操作在本版本**不导出**到 SDK（见 Proposed Changes 5）；
- 分页显式化：SDK 返回分页结果并提供 `page_all()` 辅助函数，由脚本决定拉取多少，
  每次执行硬上限 10,000 条。

### 会话与审计扩展

- `run_analysis_script` 每次执行都记录到现有 JSONL 审计（脚本体、退出状态、耗时、
  SDK 调用次数）；
- SSE 增加一个事件类型 `script_result`，前端可以展示沙箱产出，而不必把脚本倒进对话。

## 方案变更

### 1. 沙箱是可插拔后端：生产用 Docker，本地用受限子进程

执行环境是一个统一接口后的后端，有两种隔离级别：

- **DockerWorkspace**（AgentScope 内置，生产形态）：持久化的 `python:3.11-slim`
  容器作为模型脚本的执行环境——独立文件系统、Docker 强制的 CPU/内存/超时边界、
  出口限制在 yak-ops API base。容器跨轮保留，中间文件在后续回合仍然存在。
- **LocalRestrictedExecutor**（开发 / 无 Docker 主机）：脚本作为服务端子进程在专用
  工作目录运行，带墙钟超时、stdout 截断、生成的 SDK 作为唯一 I/O 面，并产生同样的
  审计记录。它**不提供操作系统级网络或文件系统隔离**；信任模型是“脚本由我们自己的
  模型生成，且每次运行都有审计”——它防错误，不防恶意。该档位用于验证和内网开发机；
  生产部署使用 Docker 后端。

两者接收相同的注入面：生成的只读 SDK（`yak_agent_sdk`，每个请求钉在配置的 API base）
以及 httpx，通过 `extra_pip`（Docker）或服务端自身环境（本地）提供。如果两种后端都
不可用，`run_analysis_script` 不注册，agent 保持形态 1——它是增强项，不是依赖
（见 Compatibility）。

### 2. SDK 从操作注册表生成

`operations.yaml` 已经携带每个操作的 method、path、参数路由与 risk。生成器在构建期
从 `readonly` 子集生成 `yak_agent_sdk/functions.py`。手写 SDK 代码仅限凭证注入 shim
和分页辅助函数。重新生成与契约再生成属于同一工作流，allowlist 变更可以用一条命令
同步到两种工具形态。

### 3. 数据留在脚本里，只有结论进入上下文

脚本的 stdout 是唯一回传通道。本方案不把中间工具结果流进对话：模型写脚本、读结论、
作答。这就是全部意义——203 秒的一轮会缩短，因为几千 token 的日志不再变成几千 token
的上下文片段；后续回答也会变短，因为模型基于结论推理，而不是一屏原始文本。

### 4. 本版本只读；写操作留在形态 1；不安全档位只做计算且默认关闭

三条加固规则，均已验证：

- `cocoon-sandbox` 是**默认依赖**——普通安装即带沙箱档位，无隔离子进程档位不会被
  静默选中；
- 子进程档位**默认禁用**，只有 `YAK_AGENT_PTC_ALLOW_UNSAFE=true` 时开启；开启后
  只做计算：SDK 不生成到工作目录，agent 包不在脚本 import 路径上，子进程环境剥离
  所有带凭证的变量（`YAK_*`、`LLM_*`）——已验证 `YAK_OPS_PASSWORD` /
  `LLM_API_KEY` 不在脚本环境中，且 `Settings.load()` 无法通过 import 路径读到宿主
  `.env`；
- **沙箱档位内部**脚本仍可见凭证（SDK 在内部完成认证）——这是 PTC 的固有属性，
  由沙箱（不可写宿主、无自由出口）和审计共同约束；每次审计和工具结果都会记录所用
  档位。

SDK 只导出 `readonly` 操作。写与破坏性操作仍是 HITL 确认后的形态 1 工具。把写操作
混进沙箱脚本需要代码级确认方案（对脚本做静态分析，对照操作注册表，在执行前展示它
将发起的写调用）——有价值，但属于独立决策，本提案刻意不包含。形态 1 的写路径已经
端到端验证，仍是唯一能改数据的方式。

### 5. 网络与资源边界由运行时强制，不靠提示词

容器出口限制在 yak-ops API base；SDK 持有唯一凭证，且凭证从不写入脚本文件系统；
超时、内存和 CPU 限制来自 Docker 运行时。模型无法承诺安全，因此不依赖模型做承诺。

### 6. 形态 1 工具保持不变

`run_analysis_script` 是增量能力。14 个形态 1 工具保持原有 schema、权限和审计记录；
从不调用新工具的会话行为与今天完全一致。agent 按问题选择形态；system prompt 写明
启发式规则（小查询 → 直接工具；日志分析、跨实例聚合 → 脚本）。

### 7. 实现不得增加的东西

- 脚本不得拥有通用文件系统访问（SDK 是唯一 I/O 面）；
- SDK 不得包含写或破坏性操作；
- 不得有不受限出口；
- 不得有第二套审计格式；
- 不得改变平台 REST 面或 `yak-ops-openapi`。

## 兼容性、弃用与迁移

- 纯增量：不改变现有端点、工具 schema、审计字段或会话状态。
- `operations.yaml` 本身不新增内容；SDK 生成器按现状读取。新增的
  `ptc: readonly-only` 标记只是文档，不是 schema 变更。
- 后端按可用性选择：有 Docker 时用 DockerWorkspace，否则用 LocalRestrictedExecutor
  （明确记录为低隔离档位）。两者都不可用时，`run_analysis_script` 不注册，agent
  行为与今天一致。
- 回滚方式是删除工具注册。

## 测试计划

验收标准就是促成本提案的真实事故：

1. **根因深度（金标准）**：对数据同步实例 14，一轮 PTC 必须给出 `Caused by` 链的
   根因——不能停在 `Recovery is suppressed by NoRestartBackoffTimeStrategy`——并
   报告它首次出现的位置。**已达成（2026-11-18）**：根因定位为 MySQL error 1170
   （BLOB/TEXT 主键未指定长度），位于日志第 957 行；该轮耗时 150.2 秒，对比形态 1
   基线 203.2 秒。
2. **全量分页正确性**：下载完整日志的脚本看到的行数必须与磁盘文件一致
   （已验证：实例 14 为 969 行 / 70 KB），且分页 SDK 调用的 10,000 条上限必须生效。
3. **边界**：`while True` 脚本触发墙钟超时并返回超时结果；尝试访问非 yak-ops 主机的
   脚本在网络层失败。
4. **审计**：每次执行恰好产生一条审计记录，包含 SDK 调用列表；`parameters_json`
   类脱敏仍然生效。
5. **无回归**：现有只读 smoke（5 个问题、10 次稳定性）在新工具注册后保持不变并通过。
6. **性能**：同一个“最近一次任务为什么失败”问题，墙钟耗时短于 203 秒的形态 1 基线，
   且上下文增长更小。

## 待解决问题

1. **日志来源覆盖**：`/log/detail` 只分页单个任务实例日志。Flink 的完整失败链可能
   分布在 JobManager/TaskManager 日志中。这些日志能否通过现有端点获取，决定日志
   分析的上限；实现前需要验证（它们在节点文件系统上可见，路径形如
   `logs/<date>/<jobId>/...`，但目前没有 API 暴露该路径）。
2. **Docker 可用性**：目标内网部署（Windows 开发机 vs Linux 服务器）决定 PTC 是
   默认开启还是放在开关后。
3. ~~目标模型的代码能力~~ **已回答（2026-11-18）**：deepseek-flash 写了一个 6 轮
   自我纠正的分析脚本（自行修复响应结构和分页 bug，隔离出掩盖尾部的 250 行 DDL
   输出），并在日志第 957 行定位到真正根因——DDL 中的 MySQL error 1170
   （BLOB/TEXT 列作为主键未指定长度）。Proposed Changes 6 中的启发式规则在本域可信。

## 被否决的替代方案

1. **在平台 Controller 中增加日志分析端点**——把 agent 专用的文本处理塞进上游继承的
   Java 代码；合并面成本与当初把契约文本移入 `yak-ops-openapi` 相同。否决。
2. **固定服务端“日志摘要”API**——一种预置分析（grep ERROR、取尾部）把策略写死，
   模型无法调整，每新增一种分析需求都要加一个端点。否决，改为通用脚本面。
3. **在形态 1 工具里做客户端智能日志过滤**（保留 ERROR/`Caused by` 行，丢弃其余）——
   作为**过渡改进**保留，与本提案独立，但不作为终态：它仍是启发式截断，模型不能
   选择自己的检索策略。
4. **自建脚本沙箱（JS/Nashorn 或手写 Python jail）**——`agentscope.workspace` 已经
   提供加固的容器后端，再建第四个没有收益。否决。
5. **什么都不做**——形态 1 仍受结构性上限约束：模型对多 MB 日志的视野只有最后一屏，
   根因问题继续只答最外层异常。否决，因为一期演练已经在类生产使用中产生了深度不足
   的答案。