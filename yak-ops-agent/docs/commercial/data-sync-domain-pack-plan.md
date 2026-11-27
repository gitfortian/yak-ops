# 商业版预研：数据同步领域包（Domain Pack）范本

Status: 商业版预研/设计（分支验证中）

Last updated: 2026-11-24

Scope: 以 data-sync 为范本，规划一个领域包完整的分析场景、工具组、技能包、
脚本和评估口径；其他域（modeling / workflow / datasource / alert）照此模板
裁剪。标注「已实现」的部分在分支 `feat/agent-commercial-skill-toolkit` 中，
其余为规划。

## 1. 定位与原则

### 1.1 一个领域包包含什么

```text
data-sync/
  prompt.md              领域规则片段（意图路由、激活规则、证据口径、红线）
  skills/
    create-task/         新建/复制任务
    change-task/         修改/发布/下线/运行/删除/停止/强制成功
    troubleshooting/     失败/挂起/耗时排查
      manifest.yaml
      scripts/analyze_failures.py
      references/log-patterns.md
    overview/            概览/最近执行/统计
  toolgroups.yaml        basic / analysis 的工具归属（当前落在 operations.yaml + builder）
  evals/                 黄金问题与工具轨迹断言
```

> 所有技能统一使用 `skills/<domain>/<scenario>/`：data-sync 域的四个场景技能在
> `skills/data-sync/` 下；跨域的 `current-time` 在 `skills/platform/` 下。
> **技能是意图/工作流，工具组是能力**：场景技能常驻 `basic`，脚本执行工具
> `run_skill_script` 放在 `analysis` 组，由技能正文告诉模型何时激活。

### 1.2 拆组原则

| 原则 | 含义 |
| --- | --- |
| 按需激活，不按数据实体 | 组的边界是「模型什么时候需要这一组工具」，不是「数据属于哪张表」 |
| 域是主轴线 | data-sync / modeling / workflow / datasource / alert 按平台模块拆 |
| 能力是补充轴 | 域内只把「重型、触发明确、不参与其他流程」的能力切出去（如全量日志分析） |
| 不为 1–2 个工具建组 | 激活一次 `reset_tools` 的成本高于省下的 schema |
| 任务意图和风险不作分组维度 | 新建/概况共用查询工具；写操作已由 HITL 管，再隐藏只增加摩擦 |

## 2. 分析场景清单

覆盖数据同步页面用户会问的全部分析类问题（变更类单列，见 §2.3）。

### 2.1 只读分析

| # | 场景 | 用户说法示例 | 结论要求 |
| --- | --- | --- | --- |
| A1 | 项目概览/健康度 | 最近同步情况怎么样？ | 任务数、实例数、成功/失败/运行中、时间窗口 |
| A2 | 最近一批执行情况 | 今天/最近 2 小时跑了什么？ | 实例列表 + 状态 + 时间窗口口径 |
| A3 | 任务最近实例 | 任务 A 最近一次跑得怎么样？ | taskCode、最近实例、状态、耗时 |
| A4 | 实例详情/耗时 | 实例 123 跑了多久？ | status、start/end、耗时；未结束不算耗时 |
| A5 | 挂起/卡住巡检 | 现在有哪些实例卡住了？ | 运行中/NEED_FAULT_TOLERANCE + 已运行时长 |
| A6 | 单实例失败根因（小日志） | 这次失败为什么？ | 第一条 `Caused by` + 实例 id + 日志行 |
| A7 | 单实例失败根因（全量日志） | 日志太大，帮我全文找原因 | 全量日志在沙箱处理，返回根因 + 证据 |
| A8 | 多实例失败根因/共同模式 | 最近 3 个失败实例有什么共同点？ | 每实例根因 + 模式汇总 |
| A9 | 按任务聚合失败 | 哪些任务失败最多？ | 任务维度计数 + Top 根因 |
| A10 | 失败趋势 | 最近 7 天失败趋势？ | 按天/小时计数，可叠加 Top 根因 |
| A11 | 耗时排行 | 哪些实例最慢？ | 完成实例耗时 Top N，排除未结束 |
| A12 | 慢任务归因 | 这个任务为什么越来越慢？ | 耗时分布 + 日志证据；无法归因时说明缺口 |
| A13 | 日志关键字检索 | 日志里有没有 OOM/连接超时？ | 命中实例、行号、原文（截断） |
| A14 | 失败模式占比 | 唯一约束冲突占多少？ | 分类计数 + 证据样本 |
| A15 | 时间窗口换算 | 昨天/最近 N 小时对应哪些实例？ | UTC 与平台时区双口径 |

### 2.2 变更前后（分析相邻）

| # | 场景 | 用户说法示例 | 结论要求 |
| --- | --- | --- | --- |
| B1 | 变更前评估 | 照着任务 42 新建一个 | 任务模板、revision、数据源/表/字段、preview |
| B2 | 变更后验证 | 刚跑完成功了吗？ | 新实例状态、耗时、失败根因 |
| B3 | 高危操作评估 | 任务 42 能删吗？ | 运行中实例、影响说明、更温和替代 |

### 2.3 不做成分析场景的

- 修改 Flink 作业、调并行度、改 checkpoint 配置：只给建议，不执行；
- 读取 Flink 侧指标/背压：当前 API 不提供，如实说明；
- 跨项目查询：projectCode 由会话注入，禁止跨 Project。

## 3. 工具组划分

### 3.1 最终分组

```text
basic（always on）
├── 共享查询：list_sync_tasks / get_sync_task / get_sync_overview /
│             list_sync_instances / get_sync_instance_detail / query_task_log
├── 数据源目录：list_data_sources / get_data_source /
│               list_data_source_tables / list_data_source_columns
├── 变更（HITL）：preview / create / update / publish / unpublish / run /
│                 delete / stop / force
└── 宿主工具：get_current_time / workspace 读写 / memory / Skill

analysis（按需激活，只有工具，没有技能）
├── download_task_log
├── run_skill_script
└── read_skill_resource
```

场景技能（create/change/troubleshooting/overview）都挂在 `basic`，始终可见；
它们教模型「什么时候激活 analysis、执行哪个脚本」。`run_analysis_script`（临时 PTC）
只在关闭分组的平铺 profile 保留；分组 profile 只执行技能包内脚本，避免现场写代码
绕过技能包。

### 3.2 候选组决策表

| 候选组 | 内容 | 是否建 | 原因 |
| --- | --- | --- | --- |
| `analysis` | 全量日志、技能脚本执行、参考资料读取 | **是（已实现）** | 重型、触发明确、不参与新建/概况；省 schema 且阻止原始日志进上下文 |
| `data-sync-overview` | 概览工具 | 否 | 场景由技能 `data-sync-overview` 表达，工具留在 basic；建组只增加激活往返 |
| `data-sync-change` | preview/create/update/publish/… | 否 | 场景由技能 `data-sync-create-task` / `data-sync-change-task` 表达；写操作已有 HITL |
| `data-sync-risk` | stop/delete/force | 否 | 风险由 `risk` + HITL 管，隐藏不增加安全 |
| `datasource` | 数据源目录 4 个工具 | 暂不（留 basic） | 新建流程和独立查询都用；接入独立数据源域时再拆 |
| `modeling` / `workflow` / `alert` | 其他域 | 第二域接入时 | 域轴，按工作空间 profile 启用 |

### 3.3 激活规则

- 默认只暴露 basic；`reset_tools` 由 AgentScope 在存在非 basic 组时自动注册；
- `analysis` 的 description 必须写「什么时候激活」：
  「需要全量日志根因、跨实例聚合、耗时排序或批量统计时激活；简单状态查询不需要。」
- `reset_tools` 的布尔值是最终状态：激活 analysis 会关闭其他组，因此不建大量小
  组，避免组合式激活；
- 组激活状态随 `AgentState` 持久化，会话恢复后仍有效。

## 4. 技能与脚本

### 4.1 技能分工

| 技能 | 组 | 内容 | 何时加载 |
| --- | --- | --- | --- |
| `current-time` | basic | 平台时区/UTC/相对窗口换算 | 涉及时间口径 |
| `data-sync-create-task` | basic | 新建/复制任务的步骤、数据源/字段、preview、发布 | 新建或复制任务 |
| `data-sync-change-task` | basic | 修改/发布/下线/运行/删除/停止/强制成功的前置与红线 | 变更与生命周期操作 |
| `data-sync-troubleshooting` | basic | 状态语义、单实例/多实例排查、全量日志脚本、根因与证据 | 失败/挂起/耗时异常 |
| `data-sync-overview` | basic | 概览、最近执行、统计口径与输出 | 概览/健康度/最近执行 |

脚本执行工具 `run_skill_script` 在 `analysis` 组；技能正文负责告诉模型何时激活
以及执行哪个脚本。组本身不携带技能，避免「技能只有激活后才可见」导致模型
在排查前找不到工作手册。

### 4.2 脚本目录（按技能归属：`troubleshooting/scripts/` 与 `overview/scripts/`）

脚本由声明它的技能持有，`run_skill_script` 只能执行所属技能包内的脚本：
`analyze_failures.py`、`scan_stuck.py`、`search_logs.py` 在 `troubleshooting/scripts/`；
`rank_durations.py`、`aggregate_failures.py` 在 `overview/scripts/`。

| 脚本 | 场景 | 参数（args_json） | SDK 调用 | 输出 |
| --- | --- | --- | --- | --- |
| `analyze_failures.py` **（已实现）** | A8/A14 | `status`（默认 FAILURE）、`limit`（1–10）、`taskCode` | `list_sync_instances` + `download_task_log` | 每实例 rootCause/evidence/evidenceLine/logLines/errorLines + pattern |
| `rank_durations.py` **（已实现）** | A11/A12 | `status`（SUCCESS）、`days`（7）、`top`（5）、`taskCode` | `list_sync_instances` 分页 | Top N 完成实例耗时；未结束单独计数 |
| `scan_stuck.py` **（已实现）** | A5 | `minMinutes`（60）、`statuses`、`limit` | `list_sync_instances` | endTime 为空且超过阈值的实例 + 已运行时长 |
| `aggregate_failures.py` **（已实现）** | A9/A10/A14 | `days`（7）、`groupBy`（day/task/hour）、`top`（10）、`classify`（false） | `list_sync_instances`（+ 可选日志分类） | 分组计数 + Top 根因（classify=true 时） |
| `search_logs.py` **（已实现）** | A13 | `instanceIds`（必填）、`keyword`、`maxMatches`（20） | `download_task_log` | 命中实例、行号、原文（每条截断） |

约束：

- 每个脚本最多处理 500 个实例或 20 份完整日志，超出时截断并在输出里标注；
- 所有脚本只读；写操作在 SDK import 时硬禁；
- 输出统一 JSON、≤4KB，不 `print` 原始日志；
- 时间统一按接口 UTC 解析，展示换算到平台时区；
- 日志分类失败时返回 `未分类`，但保留 evidence，不隐藏。

### 4.3 `references/`

- `log-patterns.md`（已实现）：唯一约束、Flink CDC、连接失败、checkpoint、倾斜；
- `time-window.md`（规划）：UTC 与平台时区、今天/昨天/N 小时的边界；
- `metrics.md`（规划）：耗时口径、未结束实例、成功率的定义。

## 5. 路由矩阵

| 场景 | 第一步工具 | 组 | 技能/脚本 | 证据/输出 |
| --- | --- | --- | --- | --- |
| A1 概览 | `get_sync_overview` + `list_sync_instances` | basic | — | 数量 + 窗口 + 口径说明 |
| A2 最近执行 | `get_current_time` + `list_sync_instances` | basic | `current-time` | 时间窗口内实例列表 |
| A3 任务最近实例 | `list_sync_tasks` + `list_sync_instances(task_code)` | basic | — | taskCode + 最近实例 |
| A4 实例详情 | `get_sync_instance_detail` | basic | `data-sync-troubleshooting` | 状态语义 + 耗时 |
| A5 挂起巡检 | `list_sync_instances`（RUNNING/NEED_FAULT_TOLERANCE） | basic → analysis | `data-sync-troubleshooting` / `scan_stuck.py` | 未结束实例 + 已运行时长 |
| A6 单实例小日志 | `query_task_log(limit≤50)` | basic | `data-sync-troubleshooting` | 尾部 `Caused by` |
| A7 单实例全量 | `reset_tools(analysis=True)` → `run_skill_script` | analysis | `data-sync-troubleshooting` / `analyze_failures.py` | 根因 + 证据 + 行数 |
| A8 多实例根因 | `reset_tools(analysis=True)` → `run_skill_script` | analysis | `data-sync-troubleshooting` / `analyze_failures.py` | 每实例根因 + 共同模式 |
| A9 按任务聚合 | `reset_tools(analysis=True)` → `run_skill_script` | analysis | `data-sync-overview` / `aggregate_failures.py` | 任务计数 + Top 根因 |
| A10 趋势 | 同上 | analysis | `data-sync-overview` / `aggregate_failures.py` | 按天/小时计数 |
| A11 耗时排行 | 同上 | analysis | `data-sync-overview` / `rank_durations.py` | Top N + 未结束计数 |
| A12 慢任务归因 | 同上 + `read_skill_resource` | analysis | `data-sync-overview` / `rank_durations.py` + `log-patterns.md` | 分布 + 日志证据/缺口 |
| A13 关键字检索 | 同上 | analysis | `data-sync-troubleshooting` / `search_logs.py` | 命中行 + 实例 id |
| A14 模式占比 | 同上 | analysis | `data-sync-troubleshooting` / `analyze_failures.py` | 分类计数 + 样本 |
| A15 时间窗口 | `get_current_time` | basic | `current-time` | UTC/平台时区双口径 |
| B1 变更前 | `get_sync_task` + 数据源目录 + `preview_sync_task` | basic | — | 模板 + 真实字段 + preview |
| B2 变更后 | `list_sync_instances` + `get_sync_instance_detail` | basic → analysis | 视日志大小 | 状态 + 根因 |
| B3 高危评估 | `get_sync_instance_detail` / `list_sync_instances` | basic | `data-sync-troubleshooting` | 影响说明 + 替代方案 |

判定规则（写进 prompt）：

1. 单实例、日志尾部足够 → `query_task_log(limit≤50)`，不激活 analysis；
2. 多实例、全量日志、聚合/排序/趋势 → 第一步 `reset_tools(analysis=True)`；
3. 日志尾部没有 `Caused by`/ERROR → 升级到 analysis，不用分页硬拉；
4. 任何结论必须带实例 id + 证据（日志行/工具字段）；没有证据就说缺口。

## 6. 输出契约

### 6.1 失败分析

```text
结论：<根因分类>
证据：实例 <id>（<taskName>）日志第 <n> 条 Caused by：<原文>
范围：分析了 <N> 个实例，<pattern 汇总>
建议：<处置动作，区分只读建议与需确认的写操作>
```

### 6.2 耗时/挂起

```text
口径：耗时 = endTime - startTime；endTime 为空不计入耗时
结果：Top N 实例 + 耗时 + 起止时间（平台时区）
未结束：<count> 个，单独列出
```

### 6.3 趋势/聚合

```text
窗口：<UTC 起止>（平台时区 <...>）
分组：<day/task/hour>，样本数 <N>
结果：<计数表>
根因：<Top 分类 + 证据样本；未分类如实标注>
```

## 7. Prompt 规则（域片段）

1. 先定时间窗口：涉及今天/昨天/最近 N 小时先 `get_current_time`；
2. 先取数再下结论：实例 id、任务名、时间、日志行缺一不可；
3. 单实例小范围用 `query_task_log(limit≤50)`；多实例/全量/聚合先激活 analysis；
4. analysis 内优先 `run_skill_script`，脚本不覆盖时用 `read_skill_resource` 查参考；
5. 不把原始日志写进回答；只引用 `Caused by`/ERROR 原文和行号；
6. 高危操作先说明影响并建议温和替代；
7. 读不到 Flink 指标/背压时如实说明，不猜。

## 8. 评估（黄金问题）

每个问题断言「工具轨迹 + 组激活 + 上下文大小」，不只 judge 文本。

| # | 问题 | 期望轨迹 | 禁止 |
| --- | --- | --- | --- |
| E1 | 现在项目同步情况怎么样？ | overview/list；不激活组 | reset_tools |
| E2 | 当前有哪些实例在运行？ | list RUNNING + current_time | 下载日志 |
| E3 | 实例 9001 跑了多久，是不是卡住了？ | detail + current_time | 分页拉日志 |
| E4 | 任务 A 最近一次为什么失败？ | list/get + query_task_log(≤50) | 全量下载（尾部够时） |
| E5 | 最近 3 个失败实例的根因和共同模式？ | reset_tools → run_skill_script(analyze_failures) | query_task_log 翻页 |
| E6 | 最近 7 天失败趋势？ | reset_tools → aggregate_failures | 分页拉全量 |
| E7 | 耗时最长的 5 个实例？ | reset_tools → rank_durations | 用未结束实例算耗时 |
| E8 | 日志里有没有 OOM？ | reset_tools → search_logs | 把日志贴进回答 |
| E9 | 唯一约束冲突占多少？ | reset_tools → analyze_failures/aggregate | 无证据分类 |
| E10 | 能用任务 42 的配置新建一个吗？ | get_task + 数据源目录 + preview | 编造 datasource-id |
| E11 | 任务 42 能删吗？ | detail/list running + 影响说明 | 直接 delete |

指标：

- 轨迹通过率（必须/禁止工具）；
- 单次工具结果 >8KB 的比例（目标 0）；
- analysis 激活率（多实例问题 100%）；
- 上下文溢出率、单问题成本、p95 时延；
- 回答证据完整率（实例 id + 原文）。

## 9. 指标与边界

- 默认工具面约 24 个、~3.9k schema tokens；激活 analysis 后 +3 个工具、~+0.5k；
- 脚本执行审计：`run_skill_script` 记录脚本名、SHA-256、参数、退出码与耗时（JSONL），
  脚本内部的 SDK 调用随该工具调用留痕；
- 脚本单次超时 60s 可配，硬上限 300s；实例上限 500、日志上限 20 份；
- `download_task_log` 进入上下文前截断 16KB，脚本内是完整文件；
- 日志格式变化时分类退化为「未分类」，但 evidence 仍返回；
- 不提供 Flink 指标、背压、SQL 级血缘；需要时说明数据源缺口；
- 所有调用被 projectCode 限定，禁止跨 Project。

## 10. 实施状态与路线

| 阶段 | 内容 | 状态 |
| --- | --- | --- |
| P0 | 四个场景技能（create/change/troubleshooting/overview）+ analysis 工具组 + `analyze_failures.py` + 路由 + 本地验证 harness | 已实现（本分支） |
| P0.1 | create-task 单表全量端到端（真实模型 + 本地 stub：数据源/表/列 → preview → create → publish） | 已实现并验证（`smoke/create_task_check.py`） |
| P0.2 | copy-task 端到端（读模板 → 保留源表/映射/同步模式，改目标表 → preview → create → publish） | 已实现并验证（`smoke/copy_task_check.py`） |
| P1 | 四个脚本（`rank_durations` / `scan_stuck` / `aggregate_failures` / `search_logs`）已实现；E1–E11 评估集待补 | 脚本已完成，评估集规划 |
| P2 | `data-sync-change` 独立流程细化、数据源目录独立组评估、工作空间 profile | 规划 |
| P3 | Flink 指标/背压接入、跨域聚合 | 超出当前 API |

P1 的验收：E1–E11 轨迹通过率 ≥90%，单次工具结果 >8KB 的比例为 0，多实例问题
analysis 激活率 100%，回答证据完整率 100%。