# 归档文档

Last updated: 2026-12-15

本目录只存放**已完成**或**历史**方案，保留当时的决策、源码依据和验收记录，
不再随代码更新。当前计划与开放项见：

- [执行计划](../PLAN.md)
- [生产就绪与功能侧接入计划](../optimization/production-readiness-plan.md)
- [待优化清单](../optimization/backlog.md)

## 文档列表

| 文档 | 原位置 | 状态 |
| --- | --- | --- |
| [PR A：Offloader 与压缩方案](offload-and-compression-plan.md) | `context/` | 已实施（PR #1894） |
| [PR B：工具治理与事件契约](pr-b-tool-governance-plan.md) | `tool/` | 已合入 `upstream/main`（#1898） |
| [PR C：会话体验与运维收口](pr-c-session-ops-plan.md) | `service/` | 已合入 `upstream/main`（`24c6aa5`） |
| [会话生命周期方案](session-lifecycle.md) | `service/` | 已实施 |
| [代码结构评估](module-layout.md) | `architecture/` | 历史评估（拆分已完成） |
| [Python CI 方案](python-ci-plan.md) | `optimization/` | 已实施（PR #1900，CI 全绿） |
| [ReMe 长期记忆方案](agent-user-memory-reme.md) | `memory/` | 已实施（PR #1896） |
| [PTC 方案](agent-programmatic-tool-calling.md) | `ptc/` | 已实施（cocoon 档位）；H1 安全硬化见 production-readiness-plan |

## 约定

- 归档文档只做勘误，不再追加新方案；
- 需要继续演进时，在当前目录新建方案并链接归档原文；
- 归档文档中的源码行号和测试数量是当时快照，不保证与最新代码一致。