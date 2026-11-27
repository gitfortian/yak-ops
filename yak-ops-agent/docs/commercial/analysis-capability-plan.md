# 商业版预研：Agent 数据分析能力（Skill + 沙箱）

Status: 商业版预研（开源版不实施）

Scope: 只作为商业版平台级 Agent 能力的输入；开源版按当前数据同步 MVP 冻结，
本文不进入开源排期。

Last updated: 2026-11-23

> **边界**：开源版已有代码和实现足够，不再新增 Skill、recipe、分析工具、工具门禁
> 或上下文改造。本文只用于商业版预研；文中“开源版方案”章节已改为冻结说明。

本文回答两个问题：

1. 业界成熟 Agent 项目是怎么做 Skill、沙箱和大上下文控制的；
2. 如果未来做商业版，`yak-ops-agent` 的组件化和标准化应该怎么演进。

结论先行：

- **开源版**：冻结在数据同步分析 MVP；不新增任何分析能力。
- **商业版**：把 Skill 做成标准包（目录、manifest、版本、绑定、权限、审计），
  沙箱做成统一执行层，上下文做成预算/压缩/offload/子代理的组合，再按领域做
  domain pack。

---

## 1. 边界与原则

### 1.1 开源版基线（冻结）

- 开源版只验证数据同步分析，现有代码、测试、CI 保持不变；
- 现有 Skill、PTC、工具和 prompt 不因本文改动；
- 本文不排期任何开源新增项。

### 1.2 商业版目标

- 覆盖平台更多模块（数据同步、建模、工作流、数据源、告警等）；
- Skill 可复用、可版本化、可按工作空间/租户绑定；
- 沙箱、工具、上下文、记忆、权限、审计有统一契约；
- 能评估每个领域包的质量、成本、时延和安全性。

### 1.3 商业版预研原则

- **Skill 不授予权限**：Skill 只教“怎么做”，权限仍由工具、沙箱和 HITL 决定；
- **大结果不进 LLM**：脚本/工具负责处理全量数据，模型只看结论；
- **渐进披露**：先给名字和描述，再按需加载正文和资源；
- **工具面优先于提示词**：提示词是建议，工具可用性和门禁才是约束。

---

## 2. 外部项目对照

### 2.1 Dify：工作空间级 Skill 包 + 沙箱拉取

Dify 的 Skill 不是一段 prompt，而是可版本化的文件包：

- `.zip` / `.skill`，根目录必须有 `SKILL.md`；
- frontmatter 必须有 `name` + `description`，description 最多 1024 字符；
- 有草稿文件、发布版本、Agent 绑定和运行时快照。

依据：`api/services/agent/skill_package_service.py:1-6,175-198`；
`api/models/skill.py`；`api/services/skill_management_service.py:2446-2495`。

运行时只把 Skill 摘要放进 prompt：

- name、description、size、mime_type；
- 不直接把 SKILL.md 正文塞进 system prompt。

依据：`dify-agent/src/dify_agent/layers/config/configs.py:19-33,36-52`；
`api/core/app/apps/agent_app/runtime_request_builder.py:152-166`。

需要时通过 `read_config_skill_md(name)` 拉全文：

- 把整个 Skill 包拉到 `./.dify_conf/skills/<name>`；
- 返回 SKILL.md 正文，脚本和资源也一起落到沙箱；
- 被用户提到的 Skill 预拉取，其他按需拉取。

依据：`dify-agent/src/dify_agent/layers/config/layer.py:105-127,159-169,225-235,244-257`。

沙箱输出有硬边界：

- `shell_run/shell_wait/shell_input/shell_interrupt`；
- 模型可见输出只保留头尾各 4KB；
- 完整输出写文件，返回 `output_path`；
- 远端完整输出最大 1MB。

依据：`dify-agent/src/dify_agent/layers/shell/layer.py:48-50,653-673`；
`dify-agent/src/dify_agent/layers/shell/output_text.py:1-40`。

沙箱本身还有文件系统和网络策略，不是只靠代理环境变量：
`dify-agent/src/dify_agent/runtime_backend/openshell.py:20-27,196-240`。

**可借鉴**：Skill 包、摘要注入、按需拉全文、脚本落沙箱、输出头尾截断。
**开源版不引入**：工作空间级版本/绑定/DB、多租户快照。

### 2.2 Anthropic Agent Skills / Claude Code

Anthropic 的 Agent Skills 规范是“目录 + SKILL.md + 可选脚本/资源”：

- SKILL.md 必须有 `name` 和 `description`；
- 三层渐进披露：启动时只加载所有 Skill 的 name/description；命中后读完整 SKILL.md；
  需要时再读 `reference.md`、`forms.md`、脚本等；
- 脚本可以作为工具执行，不需要把脚本或输入文件读进上下文；
- 官方建议只安装可信来源的 Skill，并审计脚本依赖和网络访问。

来源：Anthropic Engineering《Equipping agents for the real world with Agent Skills》
（`anthropic.com/engineering/equipping-agents-for-the-real-world-with-agent-skills`）。

**可借鉴**：Skill 目录约定、三层披露、脚本独立于正文、脚本执行不占上下文。
**商业版参考**：按这个约定组织 Skill；开源版不实施。

### 2.3 OpenHands：Skills + triggers/paths + AGENTS.md

OpenHands 已经把旧 microagents 统一成 Skills：

- 目录：`.agents/skills/<skill-name>/SKILL.md`；
- 三层：catalog（name/description）→ 完整 SKILL.md → `scripts/`、`references/`、`assets/`；
- 支持 `triggers`（关键词命中即注入）和 `paths`（读/写某路径时触发）；
- `AGENTS.md` 是始终在 system prompt 里的仓库级上下文；
- 作用域优先级：project > user > public；
- 文档明确：Skill 不授予权限、不安装依赖，执行能力取决于环境提供的文件、工具、
  secret 和网络。

来源：`docs.openhands.dev/usage/prompting/microagents-overview`。

**可借鉴**：Skill 目录、triggers/paths、AGENTS.md 与按需 Skill 的分工、作用域优先级。
**商业版再考虑**：public registry、路径触发、作用域合并；开源版不新增 Skill。

### 2.4 SWE-agent：沙箱 + ACI + HistoryProcessor

SWE-agent 的结构很清晰：

- `SWEEnv` 通过 SWE-ReX 启动 Docker/远端容器；
- ACI（Agent-Computer Interface）作为容器内 shell 的自定义工具；
- Agent 的 `forward()` 每轮把完整历史交给模型；
- HistoryProcessor 在每次调用前压缩历史，尽量利用上下文窗口。

来源：`swe-agent.com/latest/background/architecture/`。

**可借鉴**：沙箱是执行边界，工具是 ACI，上下文是独立的一层压缩/裁剪问题。
**开源版基线**：已有 PTC 沙箱和 AgentScope 的压缩/offload，不再自建 HistoryProcessor。
**商业版**：如果要支持更长调查，再评估历史压缩和摘要策略。

### 2.5 LangChain Deep Agents

Deep Agents 的卖点是“batteries-included agent harness”：

- Skills：可复用行为，按需加载；
- Sub-agents：把任务委托给独立上下文窗口的 agent；
- Filesystem：本地/沙箱/远程后端，支持读写搜索；
- Context management：总结长对话、把工具输出 offload 到磁盘；
- Shell、持久记忆、HITL、工具。

来源：`github.com/langchain-ai/deepagents`。

**可借鉴**：大调查可以用 subagent 隔离上下文；工具输出 offload 是标准能力。
**开源版基线**：单 agent + PTC 已足够；subagent 属商业版能力。

### 2.6 Letta：MemFS 与“只记耐久的，不记大块数据”

Letta 的 MemFS 是 git-backed 记忆文件系统：

- 只把“耐久事实/经验”写进记忆；
- 大块数据、归档、媒体、项目文件放外部；
- `/doctor` 会检查记忆的放置、重复和 system prompt token 占用；
- 上下文压缩时触发“dreaming” consolidation，合并重复、拆分大文件；
- 迁移流程要求先测量文件大小、把大文件移到外部、保留摘要和检索链接。

来源：`docs.letta.com/configuration/memory`。

**可借鉴**：记忆只放摘要和指针，不放原始大对象；token 占用要可审计。
**开源版基线**：ReMe 已承担跨会话记忆；不新建 MemFS。

### 2.7 ZCode / coding agent

ZCode 这类 coding agent 的可见模式：

- Skill 是目录 + `SKILL.md`，frontmatter 只有 name/description；
- 正文按需加载；Skill 可带 `scripts/`、`references/`、`assets/`；
- Skill 写的是“工作循环”，不是知识点：
  - `diagnosing-bugs` 先建可复现反馈回路，再分阶段定位；
  - `research` 起后台 agent 读资料，主流程继续；
  - `code-review` 两条线并行 subagent，各自独立上下文；
  - `implement-spec` 用 context pointer 和多个 implementer subagent 并行。
- 大探索用 subagent 隔离，主上下文只拿结论。

依据：`~/.agents/skills/diagnosing-bugs/SKILL.md:1-6`；
`~/.agents/skills/research/SKILL.md:1-8`；
`~/.agents/skills/code-review/SKILL.md:1-11`；
`~/.agents/skills/implement-spec/SKILL.md:13-31`；
`~/.agents/skills/diagnosing-bugs/scripts/hitl-loop.template.sh`。

**可借鉴**：Skill 写成流程；脚本随 Skill 走；大调查用 subagent。
**开源版基线**：单 agent + PTC；subagent、多线并行属商业版能力。

### 2.8 对照表

| 项目 | Skill 形态 | 加载方式 | 执行环境 | 大上下文控制 | 对 yak-ops-agent 的启示 |
| --- | --- | --- | --- | --- | --- |
| Dify | 工作空间包，有版本/绑定 | 摘要 + 按需拉全文 | shell 沙箱 | 头尾 4KB + 输出文件 | Skill 包 + 按需拉取 + 沙箱 |
| Anthropic Skills | 目录 + SKILL.md + 资源 | 三层渐进披露 | Bash/工具 | 脚本执行不占上下文 | 规范最值得照搬 |
| OpenHands | `.agents/skills` + triggers/paths | catalog → 全文 → 资源 | 环境提供 | AGENTS.md 精简，长内容按需 | triggers/路径触发可后续加 |
| SWE-agent | 无 Skill，ACI + 容器 | 每轮完整历史 + 压缩 | Docker/远端 | HistoryProcessor | 沙箱和上下文分层 |
| Deep Agents | 按需 Skill | 按需 | 文件系统/沙箱 | subagent + offload | 大调查用 subagent |
| Letta | MemFS 记忆 | 按需 | 外部 | 只记耐久摘要 | 记忆不放原始大对象 |
| ZCode | 本地 Skill 目录 | 按需 | shell/read | subagent + 输出限制 | Skill 写流程，脚本随行 |

---

## 3. 模式提炼

1. **Skill 是“工作手册”，不是知识库**：要写触发条件、步骤、反例、产出格式。
2. **渐进披露**：system prompt 只放 name/description；正文和资源按需加载。
3. **Skill 带脚本/资源**：脚本在沙箱执行，正文只解释何时用、怎么用。
4. **沙箱是执行边界**：大结果在沙箱里处理，输出只回头尾/摘要/文件路径。
5. **工具面是强制力**：把“直接拉大结果”的工具藏起来或降上限，比 prompt 更可靠。
6. **上下文隔离**：长调查用 subagent、历史压缩、offload、长期记忆摘要。
7. **标准化**：目录、frontmatter、manifest、版本、权限、审计是商业版的基础设施。

---

## 4. 当前 `yak-ops-agent` 的差距

以下差距只作为商业版设计输入，**开源版不修复、不排期**。

| 项 | 现状 | 影响 |
| --- | --- | --- |
| 工具描述 | `operations.yaml:109-110` 让模型用 `download_task_log` 拿全量 | 模型自然选直接工具，大结果进上下文 |
| 工具描述 | `operations.yaml:121-122` 说根因分析优先用 `download_task_log` | 与 `agent/prompt.py:13` 的 PTC 优先互相矛盾 |
| Skill | `skills/data-sync-troubleshooting/SKILL.md:28` 用 `query_task_log(limit=200)`；`:41` 说全量再排序，但没教怎么取 | Skill 本身也在引导直接工具 |
| Skill 能力 | AgentScope `SkillViewer` 只返回 SKILL.md 正文（`agentscope/tool/_builtin/_skill.py:127`） | Skill 不能带脚本/参考资料，只能写长正文 |
| 工具面 | `download_task_log` 是模型直接工具 | 没有“物理上只能走沙箱”的约束 |
| 安全 | PTC 凭证落盘、沙箱可读 `.env`、网络出口 | 提高 PTC 使用率前必须先硬化 PTC 沙箱与凭证边界 |

---

## 5. 开源版：冻结现状（不实施）

开源版按当前数据同步 MVP 冻结，不再新增分析能力。以下内容都不进入开源排期：

- 不新增 `large-data-analysis` Skill；
- 不收窄 `download_task_log` / `query_task_log`；
- 不新增 `analyze_task_failure` 等 recipe；
- 不新增工具门禁、结果转存策略或分析指标；
- 不修改现有 `data-sync-troubleshooting` Skill 的工具路由。

§4 的差距只作为商业版设计依据，开源版不为这些差距改代码。PTC 沙箱与凭证
边界属于独立的安全事项，是否单独处理由你决定，不在本文排期。

## 6. 商业版演进

### 6.1 组件化分层

```text
Agent Runtime
├── Skill Layer        catalog / load / version / scope
├── Orchestration      turn / HITL / subagents / planner
├── Tool Layer         direct tools / recipes / PTC / MCP
├── Sandbox Layer      per-run isolation / quotas / egress / artifacts
├── Context Layer      budget / compression / offload / history
├── Memory Layer       session state / workspace / MemFS / ReMe
└── Observability      audit / traces / metrics / eval
```

每层只通过契约交互：

- Skill 只声明“需要哪些工具/资源”，不直接授权；
- Tool 只声明 risk、surface、输入输出、结果预算；
- Sandbox 只接收脚本/输入，返回 stdout/artifact；
- Context 负责 token 预算、offload、压缩；
- Memory 只存摘要和指针，不存原始大对象。

### 6.2 Skill 标准

建议 manifest 字段：

- `name`、`display_name`、`description`；
- `version`、`compatibility`；
- `triggers`、`paths`（可选）；
- `required_tools`、`required_permissions`；
- `outputs`（结论/证据/artifact 契约）；
- `eval`（黄金问题、通过标准）。

目录：

```text
skills/<domain>/<skill>/
  SKILL.md
  scripts/
  references/
  assets/
  evals/
```

### 6.3 领域包

按平台模块拆 domain pack：

- data-sync：排障、日志根因、实例聚合；
- modeling：维度/指标/标准查询与变更；
- workflow：定义、实例、排障；
- datasource：连接、元数据、采集；
- alert：规则、发送状态、告警排障。

每个 domain pack 包含：工具白名单、ToolGroup、Skill、recipe、prompt 片段、黄金问题。

### 6.4 沙箱标准

- 每次运行独立身份，凭证由宿主代理注入，不落脚本文件；
- 文件系统只挂载必要目录；
- 网络出口白名单；
- CPU/内存/时间/输出配额；
- 完整输出写 artifact，模型只看摘要/头尾；
- 所有脚本执行进审计（hash、参数、退出码、耗时、产物）。

### 6.5 上下文与记忆

- Skill catalog 只放 name/description；
- 完整 Skill 按需加载；
- 工具结果预算 + offload；
- 长调查用 subagent 隔离；
- 记忆只存耐久摘要和检索指针（参考 Letta MemFS）；
- 定期审计 system prompt/token 占用。

### 6.6 权限与审计

- Skill 不授予权限；
- 工具 risk + HITL + 沙箱策略三层；
- Skill 安装/启用/变更进审计；
- 每次脚本执行记录 skill/version/tool/artifact；
- 租户/工作空间隔离测试。

### 6.7 评估体系

- 每个 domain pack 有黄金问题集；
- 断言工具轨迹（该用沙箱时必须用）；
- 统计通过率、成本、p95 时延、上下文溢出率；
- Skill 变更跑回归，不让 prompt 漂移。

### 6.8 多 Agent（按需）

- Planner：拆任务；
- Analyst：跑沙箱/写脚本；
- Verifier：核对证据；
- 各自独立上下文，只交换结论/指针。

---

## 7. 路线图

| 阶段 | 内容 | 产出 |
| --- | --- | --- |
| 开源 | 冻结当前 MVP | 不排期；现有代码、测试、CI 保持 |
| 商业 S1 | Skill 标准 + 沙箱标准 | manifest、目录、执行契约 |
| 商业 S2 | 领域包 | data-sync/modeling/workflow/... |
| 商业 S3 | 平台化 | 多租户、评估、多 agent、全平台接入 |

---

## 8. 验收指标

### 8.1 开源版（基线，不新增验收）

- 保持现有 252 tests 和 agent CI；
- 不新增分析能力指标；以下指标仅用于商业版验收。

### 8.2 商业版

- 每个 domain pack 黄金问题通过率；
- 单任务成本、p95 时延；
- 上下文溢出率；
- Skill 激活率/加载耗时；
- 审计完整性、租户隔离测试；
- 回归集不退化。

---

## 9. 风险与不做

- **商业版先硬化 PTC 沙箱与凭证边界**：不修就扩大沙箱使用，风险会放大。
- **Skill 不等同于强制力**：只写 Skill 不改工具面，模型仍会选直接工具。
- **不要在开源版重启分析能力改造**：本文已明确冻结，避免又变成新增排期。
- **模型写脚本不稳定**：商业版用 recipe 兜底，固定脚本比现写可靠。
- **大结果 offload 后又全读回来**：禁止；offload 只用于人工排查，模型应走沙箱。
- **通用 shell**：商业版也不要轻易开放；保持只读/受限工具面。

---

## 10. 变更记录

- 2026-11-23：初版。对照 Dify、Anthropic Agent Skills、OpenHands、SWE-agent、
  LangChain Deep Agents、Letta、ZCode/coding agent，整理 Skill + 沙箱 + 上下文方案。
- 2026-11-23：边界调整。开源版冻结在当前数据同步 MVP；本文改为商业版预研，
  不再包含开源版实施计划。