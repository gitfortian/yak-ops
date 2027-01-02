# Yak Ops 数据挖掘算法集成 M2 实施计划

Status: Proposed（M2 规划稿）
Baseline: `feature/data-mining`（M1 提交 `307a9ab081`）
参考：[功能规划方案](./implementation-plan.md)、[实施计划](./execution-plan.md)、[迁移说明](./migration.md)

---

## 1. M1 交付回顾与 M2 起点

M1 已完成并验证：

- 5 个预装算法（KMEANS / APRIORI / LINEAR_REGRESSION / DECISION_TREE / ISOLATION_FOREST）+ PYTHON 引擎（sklearn/pandas/mlxtend 真实进程）
- 算法描述符/Plan/SPI/校验、DAO 与三套 SQL（MySQL/PostgreSQL/H2）、任务/执行服务、Worker 任务插件、Master 快照解析与报告 RPC
- API（算法目录、任务 CRUD/校验估算/运行、执行查询/取消/重跑）、审计、前端 data-mining 页面、SPA fallback、Docker venv、配置
- 测试：validator 7、task params 4、H2 DAO 2、Python 引擎 E2E 5 算法 1、service 9、controller 2、worker task 4；前端 typecheck/build/lint 通过；standalone 真实启动 + HTTP + 浏览器页面渲染验证
- 已修复：jsqlparser 与 flink-doris-connector 类冲突、H2 DDL 截断、Python 布尔/NaN/基数保护、连接错误映射、init 失败终态上报、SPA `/data-mining` fallback、前端 query key 项目隔离

## 2. M2 目标

把 M1 从“可运行”提升到“可编排、可治理、可被 Agent 使用、输出能力完善”：

1. 调度与工作流节点可编排
2. 输出表能力与 Apriori 多表编辑完善
3. 审计/权限与数据权限衔接
4. OpenAPI 契约 + Agent 数据挖掘域接入
5. 报告/取消/重跑健壮性与前端列表体验
6. 基准测试与阈值固化

---

## 3. 工作包

### M2-01 调度与隐藏工作流策略

依赖：M1-06/M1-07
范围：

- 任务页/API 支持定时调度配置（`GET/PUT /projects/{projectCode}/data-mining/tasks/{id}/schedule`，内部复用 `SchedulerService` 对隐藏工作流 `workflowDefinitionCode` 创建/更新/启停 Schedule）
- 隐藏工作流命名保持 `data_mining_<taskCode>`；确认是否在工作流/调度中心列表隐藏（决策：加 `hidden` 标记或产品确认展示策略）
- 删除任务时同步清理 Schedule
- 调度触发执行记录 `triggerType=WORKFLOW_TASK`（或新增 SCHEDULE 枚举）与 operator 标识

验收：

- 通过 Cron 定时触发任务产生执行记录并调度 Worker；关闭任务/删除任务后 Schedule 清理
- 单测覆盖 Schedule 创建/更新/删除；API 契约测试覆盖 schedule 接口

### M2-02 `DATA_MINING` 工作流节点与前端接线

依赖：M1-06、M2-01
范围：

- 后端：数据开发工作流节点 taskParams 仅保存 `{"miningTaskId": ...}` 骨架；`TaskExecutionContextFactory.resolveTaskParams` 已支持创建执行/冻结快照并注入 `miningExecutionNo`（补齐工作流节点路径集成测试）
- 前端：
  - `service/workflow/task-type.ts` 增加 `DATA_MINING: "数据挖掘"`
  - `task-editor.tsx` 增加 `DATA_MINING` 专用编辑器（选择已有挖掘任务/跳转创建）
  - workflow-store 参数规范化、节点徽标/图标、文档标题
- 节点校验：选择任务后显示任务摘要与算法；禁止引用不存在/已停用任务

验收：

- 工作流 DAG 中可配置 `DATA_MINING` 节点，随工作流调度执行并产生执行记录/结果
- 单测 + 前端 typecheck/build

### M2-03 输出能力增强与 Apriori 多表编辑

依赖：M1-04、M1-08
范围：

- 输出表自动建表：按输出数据源方言（MySQL/PG/H2/Doris/StarRocks 等）根据结果 schema 建表；不支持自动建表的方言要求预建表并给出明确提示
- Apriori 多数据集输出：任务编辑页从单表输入改为按算法 `outputs[]` 渲染每个数据集目标表（RULES/ITEMSETS），修复当前编辑 Apriori 任务时把首表名当基表导致再次拼后缀的缺陷
- 写入原子性：覆盖写 staging 表/交换表评估（针对 Doris/StarRocks 等非事务库），明确失败重跑语义
- 输出目标表存在性与列兼容校验（已有基础，补全错误信息）

验收：

- 新建/编辑 Apriori 任务可分别配置 RULES/ITEMSETS 目标表并正确保存/重跑
- 目标表不存在且方言支持时自动建表；不支持时保存/运行前给出明确错误
- 输出相关单测 + H2 集成测试

### M2-04 权限、审计与数据权限衔接

依赖：M1-07、P0-2
范围：

- 审计：`cancel` / `rerun` 增加 `@OperatorLog` 与 AuditType；审计操作器覆盖执行编号/任务；操作日志不含敏感参数
- 数据权限：确认 `commercial/2.1.0` 无 data-permission 模块；若后续合并，评估 Worker 输入读取接入查询网关/行过滤/列脱敏策略（至少明确边界文档与配置开关）
- 任务运行触发来源记录完整（manual/workflow/schedule），无用户上下文路径复核项目/数据源归属（已有基础，补测试）

验收：

- 审计记录覆盖任务创建/更新/删除/运行/取消/重跑
- 权限/跨项目访问拒绝单测；数据权限结论写入方案文档

### M2-05 OpenAPI 契约与 Agent 数据挖掘域

依赖：M1-07、M2-02
范围：

- 更新 `yak-ops-openapi/src/main/resources/openapi/yak-ops-3.1.json`：补充 data-mining 端点 operationId、参数与 schema（至少与 Agent allowlist 需要的操作一致）
- `yak-ops-agent/yak_agent/operations.yaml` 增加 data-mining 域操作（只读优先：`list_mining_algorithms`、`list_mining_tasks`、`get_mining_task`、`validate_mining_task`、`list_mining_executions`、`get_mining_execution`；写操作按风险分级与确认机制：`create_mining_task`、`update_mining_task`、`run_mining_task`、`cancel_mining_execution`）
- `agent-allowlist.yaml` 同步授权；`pages.yaml` 增加 data-mining 页面助手（算法目录/任务编辑/执行详情只读）；`skills/data-mining/*`（overview/create-task/troubleshooting）
- 运行 `python3 yak-ops-openapi/scripts/check_agent_operations.py`、Agent 单测与黄金用例

验收：

- 契约检查通过；Agent 可查询算法/任务/执行并解释失败错误码（超限/OOM/超时建议）
- 写操作仍需用户确认（沿用现有 HITL 机制）

### M2-06 报告/取消/重跑健壮性与前端体验

依赖：M1-06、M1-08
范围：

- 取消/重跑：验证运行中任务取消（taskInstance stop / workflow stop 两条路径）、重跑生成新 `executionNo`、指定引擎重跑预留
- 报告：补充乱序/重复/失败重试测试；结果摘要大小上限；执行记录列表/详情字段一致
- 前端：
  - 任务列表/执行列表增加筛选（关键字/算法/状态/时间）与分页，筛选/分页写入 URL
  - 执行详情增加日志入口（task instance 日志）与错误码操作提示（切换 PySpark 占位）
  - 统一表单控件为 Yak UI 组件，完善空/错/加载状态；补充 `SpaFallbackFilter` 单元测试
  - 任务编辑页保存后可直接运行并跳转执行详情

验收：

- 前端 typecheck/lint/build；手动/自动化验证筛选分页 URL 状态、取消/重跑、错误提示

### M2-07 基准测试与阈值校准

依赖：M1-10
范围：

- 在目标 Worker 规格上对 5 个算法跑 1k/10k/50k/100k 行基准，记录峰值 RSS、耗时、输出大小
- 固化每算法 `max-rows`/`memory-budget-mb`/`timeout-seconds` 默认值（配置与文档）
- 验证估算/推荐引擎规则；记录到 `docs/data-mining/benchmark.md`

验收：

- 基准数据与阈值配置更新；回归测试通过

---

## 4. 依赖与建议顺序

```text
M2-01（调度/Schedule） ──┐
M2-02（工作流节点） ─────┼──> M2-05（OpenAPI + Agent）
M2-03（输出增强/多表编辑）│
M2-04（审计/权限/数据权限）│
M2-06（健壮性 + 前端体验）┘
M2-07（基准阈值，可并行后段）
```

建议先做 M2-03（修复 Apriori 编辑缺陷、输出能力）与 M2-01/M2-02（编排），再做 M2-05 Agent 接入；M2-07 在功能稳定后做。

## 5. M2 完成标准

- 任务支持定时调度与工作流 DAG 节点编排，可稳定取消/重跑
- Apriori 多表输出配置与自动建表（支持的方言）可用
- OpenAPI 与 Agent data-mining 域通过检查脚本与测试，只读诊断可用、写操作有确认
- 基准阈值固化、文档更新、前端/后端测试通过

## 6. 现有已知问题清单（M2 处理）

| 问题 | 位置 | 处理工作包 |
| --- | --- | --- |
| 编辑 Apriori 任务时表单用首个输出表名作基表，保存会重复拼接后缀 | 前端任务编辑页 | M2-03 |
| `cancel`/`rerun` 接口尚未加审计注解 | `DataMiningController` | M2-04 |
| OpenAPI 契约未登记 data-mining 接口，Agent 未接入 | `yak-ops-openapi` / `yak-ops-agent` | M2-05 |
| 任务/执行列表无筛选分页 URL 状态、日志入口 | 前端 data-mining 页面 | M2-06 |
| 无每算法基准数据校准阈值 | 配置/文档 | M2-07 |
| standalone 深链 fallback 已修复但缺专项单测 | `SpaFallbackFilter` | M2-06 |
