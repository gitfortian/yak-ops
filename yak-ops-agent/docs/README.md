# yak-ops-agent 文档索引

Last updated: 2026-11-28

本目录存放 agent 模块的设计、调研与优化记录。商业分支已入库以防 stash/切分支丢失；
只做本地提交，不推送到远端。

## 状态说明

| 状态 | 含义 |
| --- | --- |
| 当前 | 随开发更新，需要按最新代码维护 |
| 参考 | AgentScope / Dify 行为记录或已实施能力的设计说明 |
| 归档 | 已完成或历史方案，只做勘误，不再追加新方案 |

## 目录结构

| 目录 | 内容 |
| --- | --- |
| `PLAN.md` | 当前执行计划、已完成项与下一阶段顺序（唯一排序来源） |
| `runbook.md` | 巡检/报告/评估的运维手册（cron、保留、失败处理） |
| `DISCIPLINE.md` | 长期工作纪律：只改 agent 后端，前端适配只在 PR 声明 |
| `DIFY-REFERENCE.md` | Dify 源码位置、commit、功能到文件映射与方案写法 |
| `context/` | AgentScope 2.0.12 上下文管理参考 |
| `tool/` | AgentScope 2.0.12 工具体系参考 |
| `plan/` | AgentScope 2.0.12 任务规划参考 |
| `permission/` | AgentScope 2.0.12 权限系统参考 |
| `workspace/` | AgentScope 2.0.12 工作区参考 |
| `memory/` | ReMe 长期记忆方案（已实施，保留设计） |
| `ptc/` | PTC 沙箱方案（已实施，安全硬化 H1 待做） |
| `optimization/` | 开源版生产就绪计划与待优化清单 |
| `archive/` | 已完成/历史方案，不再更新 |
| `commercial/` | 商业版预研/设计；独立维护，不进入开源排期 |

## 当前计划

> 开源版只保留数据同步 MVP 的生产就绪收口（安全、正确性、单机可运维、契约与
> 测试）。

- [执行计划](PLAN.md)
- [运维 Runbook](runbook.md)
- [生产就绪与功能侧接入计划](optimization/production-readiness-plan.md)
- [待优化清单](optimization/backlog.md)
- [开发纪律](DISCIPLINE.md)

## 参考文档

- [Dify 源码参考索引](DIFY-REFERENCE.md)
- [Context 管理](context/agentscope-context-management.md)
- [Tool 体系](tool/agentscope-tool-system.md)
- [Plan 任务规划](plan/agentscope-plan-system.md)
- [权限系统](permission/agentscope-permission-system.md)
- [Workspace 工作区](workspace/agentscope-workspace.md)
- [ReMe 长期记忆方案](memory/agent-user-memory-reme.md)（已实施）
- [PTC 方案](ptc/agent-programmatic-tool-calling.md)（已实施；安全硬化 H1 待做）

## 商业版文档

商业版预研/设计单独维护在 [commercial/](commercial/README.md)，不进入开源排期，
也不展开在本索引中。

## 归档

- [归档文档索引](archive/README.md)
- [PR A：Offloader 与压缩方案](archive/offload-and-compression-plan.md)
- [PR B：工具治理与事件契约](archive/pr-b-tool-governance-plan.md)
- [PR C：会话体验与运维收口](archive/pr-c-session-ops-plan.md)
- [会话生命周期方案](archive/session-lifecycle.md)
- [代码结构评估](archive/module-layout.md)
- [Python CI 方案](archive/python-ci-plan.md)

## 约定

- 当前计划只保留在 `PLAN.md`、`optimization/` 和 `DISCIPLINE.md`；
- 商业版文档只在 `commercial/` 维护，不进入开源版排期，也不在开源索引展开；
- 新增调研/方案按功能放入对应二级目录，没有合适目录时先建目录再补本文索引；
- 已完成或历史方案移入 `archive/`，保留原文并在文件头写 `Status` / `Archived`；
- 归档文档中的源码行号和测试数量是当时快照，不保证与最新代码一致；
- 大功能方案必须附 Dify 源码 `文件:行号` 对照与采纳/不采纳结论（见
  `DISCIPLINE.md` 第 9 节、`DIFY-REFERENCE.md`）；
- 文档引用源码时使用 `文件:行号`，便于后续版本对照。