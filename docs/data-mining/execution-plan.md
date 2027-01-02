# Yak Ops 数据挖掘算法集成 实施计划

Status: Proposed（实施计划，待评审启动）
Last updated: 2027-01-01
Baseline: `commercial/2.1.0`（`17f306527b`）
Branch: `feature/data-mining`（自 `commercial/2.1.0` 新建，独立 worktree；不影响 `feature/data-permission-control` 的开发工作区）
方案依据：[功能规划方案](./implementation-plan.md)

---

## 0. 摘要

### 0.1 实施目标

按功能规划方案落地「数据挖掘 / 算法分析」V1：

- 预装 5 个经典算法：K-Means、Apriori、线性回归、决策树分类、孤立森林异常检测；
- 界面配置算法参数即可运行分析任务，无需编写代码；
- 插件化双层架构：算法描述符 + `MiningEngine` SPI；V1 预装 `PYTHON` 引擎（sklearn + pandas + mlxtend），M3 可选接入 `SPARK`（PySpark）；
- 复用平台工作流/隐藏工作流、Worker 任务插件、数据源插件、权限、审计、Agent 体系；
- I/O 在 Java 任务插件侧完成（连接、凭证、导出、写表），Python 子进程只处理临时文件与算法计算；
- 默认 `PYTHON` 引擎，按估算/历史执行能力提示切换 `SPARK`，不静默切换/采样/回落；超限、OOM、超时产出结构化错误码与可操作提示。

### 0.2 基线事实（`commercial/2.1.0` 实测）

| 项 | 现状 | 对实施的影响 |
| --- | --- | --- |
| Java / Spring | 根 `pom.xml`：`java.version=1.8`、Spring Boot `2.6.1`；部署镜像为 `eclipse-temurin:17-jdk-jammy` | 与对话确认的“项目 JDK 21”不一致，列为 P0 决策门（§1） |
| 数据权限模块 | `commercial/2.1.0` 不含 `yak-ops-data-permission`（在 `feature/data-permission-control`） | V1 按现有 `ProjectService` 做项目/数据源权限与审计；数据权限联动列为 M2/后续评审项 |
| Python 运行时 | `deploy/standalone/Dockerfile`、`deploy/production/Dockerfile` 已安装 `python3`（Ubuntu jammy = 3.10），compose 设置 `PYTHON_LAUNCHER=python`；未安装 sklearn/pandas/mlxtend | 需在镜像构建期创建独立 `mining-venv` 并锁定依赖 |
| 数据质量先例 | 隐藏工作流、`DATA_QUALITY` 任务插件、Worker→Master 报告 RPC、执行快照服务均已在基线中 | 数据挖掘直接复用该模式，不另造调度/上报机制 |
| 任务执行 | `TaskExecutionContextFactory.resolveTaskParams` 目前仅硬编码 `DATA_QUALITY` 快照分支 | 必须新增 `DATA_MINING` 分支或抽取通用快照解析 hook（M1-06） |
| 资源配额 | `TaskDefinition.memoryMax/cpuQuota` → `TaskExecutionContext` → `AbstractCommandExecutor` → `ShellInterceptorBuilder`；Linux 走 `sudo systemd-run --scope`，受 `task.resource.limit.state=true` 控制；容器无 systemd | 隐藏任务写入 `memoryMax`；容器环境以导出上限 + 子进程 RSS 监控 + 容器/WorkerGroup 隔离为主 |
| 前端工程 | `yak-ops-ui` npm workspace（React + React Router + TanStack Query + Yak UI）；CI 执行 `npm run build`、`npm run typecheck` | 新增 `app/data-mining`、`service/data-mining` 并接路由/导航 |
| Agent 工程 | `operations.yaml` + `agent-allowlist.yaml` + `pages.yaml` + OpenAPI 契约检查 | M2 接入；提交前运行 `check_agent_operations.py` |

### 0.3 范围与不做

- **M1（本轮交付）**：5 个算法预装 + 任务 CRUD/校验估算 + 隐藏工作流立即运行 + 执行记录/指标/日志 + 最小 UI + Python 环境预装与资源限制。
- **M2**：定时调度、`DATA_MINING` 工作流节点、输出表增强、审计/权限细化、Agent/OpenAPI、基准校准。
- **M3（按需）**：`engine-spark`（PySpark）、`AUTO` 引擎路由、更多算法、模型持久化/批量预测。
- **不做**：Notebook、在线模型服务、模型仓库、自动机器学习、用户自定义算法脚本。

---

## 1. 前置决策门（P0，开工前确认）

| ID | 事项 | 默认建议 | 阻塞 |
| --- | --- | --- | --- |
| P0-1 | Java 构建基线：目标 JDK 21 vs 当前 pom `1.8` / Spring Boot 2.6.1 / 镜像 JDK 17 | 若项目实际统一 JDK 21，先在本分支完成构建基线升级与验证（pom、镜像、依赖兼容），再写新代码；若暂不升级，新模块一律按 Java 8 兼容语法编写（不用 `var`/`record`/新 API），并记录升级为独立任务 | 新模块首个提交前需拍板 |
| P0-2 | 数据权限联动范围 | V1 仅项目/数据源归属校验 + 审计；`commercial/2.1.0` 无 data-permission 模块，待合并后再评估输入读取接入查询网关/策略层 | 不阻塞 M1 |
| P0-3 | 隐藏工作流可见性与调度方式（M2） | 先按数据质量先例命名 `data_mining_<taskCode>`；是否在工作流/调度中心隐藏、是否内置 Cron 于任务页，M2 前确认 | 不阻塞 M1 |
| P0-4 | 输出表建表范围 | V1 要求目标表已存在并校验列；自动建表放 M2（按方言能力复用数据同步实现） | 不阻塞 M1 |
| P0-5 | Python 依赖锁定与镜像构建方式 | 在引擎模块内维护 `requirements-mining.txt`（固定版本、兼容镜像 Python 3.10–3.12）；Docker 构建期创建 venv 并 `import` 自检；离线环境走预装镜像/wheelhouse | 不阻塞 M1 编码，阻塞镜像验收 |

**默认约定**：除非 P0 拍板改变，本实施计划按功能规划方案中的默认决策执行。

---

## 2. 里程碑与依赖总览

```text
P0 决策
  │
M1（可验收垂直切片）
  M1-01 数据模型/DAO/SQL ──┐
  M1-02 mining-api 描述符/SPI ──┼──> M1-04 engine-python 适配器 ──> M1-05 task-mining 插件
  M1-03 Python 脚本/依赖 ──────┘          │
  M1-06 Master/service 快照与报告链路 ────┤
  M1-07 API 层（CRUD/校验/运行/执行/取消/重跑）
  M1-08 UI（算法目录/任务/执行）
  M1-09 部署镜像 venv/配置/健康检查
  M1-10 验收 + 基准测试 + 阈值校准
  │
M2（平台化完善）：调度、工作流节点、输出增强、审计/权限、Agent/OpenAPI、阈值固化
  │
M3（按需）：engine-spark（PySpark）、AUTO 路由、扩展算法/模型持久化
```

| 里程碑 | 完成标志 | 参考工作量（人日，供排期参考，需按并行度校准） |
| --- | --- | --- |
| M1 | 界面配置 5 个算法跑通并落表，执行记录含指标/日志/错误码，镜像开箱可用 | 20–28 |
| M2 | 定时/工作流节点可编排，输出表自动建表，Agent 可只读诊断/引导，阈值按基准固化 | 10–16 |
| M3 | PySpark 引擎可选启用并声明能力矩阵，大任务可切换/路由 | 15–25 |

关键路径：`P0 → M1-01 → M1-02 → M1-04 → M1-05 → M1-06 → M1-07 → M1-08 → M1-10`。
可并行：M1-03（Python 脚本可基于 M1-02 的 `plan.json` 契约先行开发）；M1-09（镜像 venv 可与 M1-04 并行）；M1-08（UI 可在 M1-07 DTO 形态确定后并行）。

---

## 3. M1 工作包明细

### M1-01 数据模型、DAO 与三套 SQL

**依赖**：无（P0-1 决定代码风格）

**改动范围**：

- `yak-ops-dao/src/main/java/io/yak/ops/dao/entity/MiningTaskPO.java`
- `yak-ops-dao/src/main/java/io/yak/ops/dao/entity/MiningExecutionPO.java`
- `yak-ops-dao/src/main/java/io/yak/ops/dao/repository/mining/`（`MiningTaskDao`、`MiningExecutionDao` 接口）
- `yak-ops-dao/src/main/java/io/yak/ops/dao/repository/impl/mining/`（实现继承 `BaseDao`）
- `yak-ops-dao/src/main/java/io/yak/ops/dao/mapper/`（MyBatis-Plus `BaseMapper` 接口）+ `src/main/resources/io/yak/ops/dao/mapper/*.xml`
- `yak-ops-dao/src/main/resources/sql/yak-ops_mysql.sql`、`yak-ops_postgresql.sql`、`yak-ops_h2.sql`
- `docs/data-mining/migration.md`

**表字段（按方案 §6）**：

- `t_yak_ops_mining_task`：`id`、`project_code`、`name`（项目内唯一）、`algorithm_code`、`engine_type`、`input_config`、`params_json`、`output_config`、`workflow_definition_code`、`worker_group`、`tenant_code`、`status`、`revision`、`last_execution_no`、`last_execution_status`、`last_run_time`、`remark`、审计字段；
- `t_yak_ops_mining_execution`：`id`、`execution_no`（唯一）、`project_code`、`task_id`、`task_name`、`algorithm_code`、`engine_type`、`engine_version`、`plan_version`、`status`、`task_instance_id`、`workflow_instance_id`、`input_rows`、`output_rows`、`feature_count`、`peak_memory_mb`、`duration_ms`、`params_json`、`result_summary_json`、`error_code`、`error_message`、`operator`、`started_at`、`finished_at`、`create_time`；
- 索引：任务 `(project_code, algorithm_code)`、唯一 `(project_code, name)`、`(workflow_definition_code)`；执行 `UNIQUE (execution_no)`、`(project_code, task_id)`、`(project_code, create_time)`、`(project_code, status)`。

**测试/验收**：

- H2 DAO 集成测试：插入/查询/分页/乐观锁 `revision` 更新/按 `execution_no` 查询快照/按项目过滤；
- 三套 SQL 基线可重复初始化（H2 单测验证；MySQL/PG 语法人工核对或现有 schema 校验测试）；
- `docs/data-mining/migration.md` 记录两张表与增量语句。

---

### M1-02 `yak-ops-mining` 共享模块（描述符、模型、SPI、校验）

**依赖**：无（可先于 M1-01 定义接口）

**改动范围**：

- 新增父模块 `yak-ops-mining/pom.xml`，子模块 `yak-ops-mining/yak-ops-mining-api`；
- 根 `pom.xml`：`<modules>` 增加 `<module>yak-ops-mining</module>`；`dependencyManagement` 增加 `yak-ops-mining-api`、`yak-ops-mining-engine-python` 版本条目（对齐 `yak-ops-modeling`/`yak-ops-data-service-core` 注册方式）；
- 代码包：`io.yak.ops.mining.api.*`：
  - 描述符：`MiningAlgorithmDescriptor`、`MiningParamDefinition`（类型/必填/默认值/范围/枚举/说明）、`MiningFieldRole`（角色/标签/类型约束/是否多列）、`MiningOutputContract`（数据集名/列/默认表后缀）、`MiningAlgorithmCatalog`（内置 5 个算法：`KMEANS`、`APRIORI`、`LINEAR_REGRESSION`、`DECISION_TREE`、`ISOLATION_FOREST`）；
  - 执行模型：`MiningPlan`（`planVersion`、`executionNo`、`projectCode`、`algorithmCode`、`engineType`、params、字段角色映射、`MiningInputSpec`、`MiningOutputSpec`、`limits`）、`MiningResult` / `MiningExecutionResult`、`MiningErrorCode`；
  - SPI：`MiningEngine`（`type()`、`version()`、`supports(algorithmCode)`、`capabilities(algorithmCode)`、`validate(plan, context)`、`execute(plan, context)`）、`MiningExecutionContext`（按 datasourceId 取连接参数、工作目录、取消检查、进度/日志回调、超时预算）、`EngineCapabilities`；
  - 校验：`MiningPlanValidator`（参数字典/范围/字段角色/必填/输出数据集/限制检查，API 与 Worker 共用）。

**关键点**：

- 描述符是 UI 表单、API 校验、Agent 描述、引擎能力矩阵的唯一事实来源；
- `MiningPlan` 序列化 JSON 契约固定，`yak-ops-task-mining` 的参数类与 API 快照共用该结构，补契约测试防漂移；
- 不引入 Python/Spark 等重依赖，保持轻量（仅 common + Jackson/Jakarta 校验所需依赖）。

**测试/验收**：

- 算法目录测试：5 个 code 唯一、参数定义完整、默认值与约束合法；
- `MiningPlanValidator` 单测：必填、范围、字段角色、行级输出 `keyColumns`、Apriori 输入模式、多数据集输出；
- `MiningPlan` JSON 序列化/反序列化测试。

---

### M1-03 Python 算法脚本与依赖锁定

**依赖**：M1-02 的 `MiningPlan` / `result.json` 契约（可先用契约 fixture 并行开发）

**改动范围**：

- `yak-ops-mining/yak-ops-mining-engine-python/src/main/resources/mining-python/`：
  - `runner.py`（入口：`--plan plan.json`，输出 `result.json` + 结果数据文件）；
  - `mining_common/`：schema/CSV 读写、流式预检、进度输出（`[MINING_PROGRESS] {...}`）、结构化错误写出；
  - `algorithms/kmeans.py`、`apriori.py`、`linear_regression.py`、`decision_tree.py`、`isolation_forest.py`；
  - `requirements-mining.txt`（固定版本：`scikit-learn`、`pandas`、`numpy`、`mlxtend`，兼容 Python 3.10–3.12）。
- 测试：`src/test/python/`（pytest）或模块内 `tests/`，附样例 CSV/fixture。

**契约要点**：

- runner 不连数据库、不接收凭证；输入只有 `input.csv` + `schema.json`；
- 预检必须用标准库 `csv` 流式/分块统计（行数、缺失率、one-hot 维度、Apriori 事务数/item 数/平均项数），超限写 `RESOURCE_CARDINALITY` 结构化错误并退出，**不得先整表 pandas 加载**；
- 结果契约：`result.json` 含 `status`、`errorCode`、`errorMessage`、`summary`、`outputs[]`（数据集名/文件名/列定义/行数）、`samplePreview`（截断）；结果数据文件按数据集分文件（Apriori `RULES`、`ITEMSETS`；其余 `RESULT`）；
- 输出列：主键列回传 + 算法结果列（详见方案 §4.1 表）；
- 参数/边界/空值/类型错误均产出可读错误，不把异常堆栈裸露给用户（stderr 保留细节进日志）。

**测试/验收**：

- 固定样例覆盖 5 个算法成功路径与关键指标（簇中心/SSE、规则 support/confidence/lift、R²/RMSE、准确率/混淆矩阵、异常分数/比例）；
- 边界：小样本、空值、类别编码、one-hot、Apriori 无规则、超限预检；
- `python -m pytest` 全部通过。

---

### M1-04 `yak-ops-mining-engine-python` Java 适配器

**依赖**：M1-02；接口按 `MiningEngine` 实现

**改动范围**：

- 新模块 `yak-ops-mining/yak-ops-mining-engine-python`（依赖 `yak-ops-mining-api`、`datasource-api`、`task-api`（进程执行/上下文工具，如适用）、`yak-ops-common`；测试依赖 H2、JUnit）；
- 核心类（包 `io.yak.ops.mining.engine.python`）：
  - `PythonMiningEngine implements MiningEngine`（`type() = "PYTHON"`；`supports` 5 算法；`capabilities` 返回限制）；
  - `PythonEnvironment`：解析 `yak-ops.mining.python.executable`、启动/执行前健康检查（`import sklearn, pandas, mlxtend`）、输出版本；
  - `MiningDataExporter`：JDBC 流式导出（fetchSize、标识符转义、`LIMIT maxRows+1` 早停、字节上限、只导出声明列、CSV 转义 + `schema.json`）；
  - `MiningResultWriter`：读取结果文件，校验目标表与列，JDBC 批量写入（`OVERWRITE`/`APPEND`；`OVERWRITE` 在事务内 Delete/Truncate + Insert，非事务库记录风险）；
  - `PythonProcessRunner`：解压内置脚本到任务工作目录、写 `plan.json`、以 `-u` 启动、采集 stdout/stderr 写入任务日志、解析进度行、超时/取消杀进程树、RSS 采样（Linux `/proc/<pid>`）与预算超限 kill、临时目录清理；
  - `MiningResultParser`：解析 `result.json`、样例预览截断、错误码映射（含 exit 137/SIGKILL → `RESOURCE_MEMORY`、`MemoryError` → `RESOURCE_MEMORY`、解释器/依赖失败 → `PYTHON_ENV_ERROR`）；
  - 引擎注册：`@AutoService(MiningEngine.class)` 或 `META-INF/services`（根 pom shade 已配置 `ServicesResourceTransformer`）。

**执行方式**：优先复用 `ShellCommandExecutor` / `ShellInterceptorBuilder` 的租户、sudo、CPU/内存配额、日志采集与 `ProcessUtils.kill`；注意 `AbstractCommandExecutor` 不暴露 `Process`/峰值内存，RSS 按 `taskRequest.getProcessId()` 采样 `/proc/<pid>`；若需更强控制（Windows/自定义 kill）再在模块内封装受控进程管理并保持租户/配额行为一致。

**测试/验收**：

- H2 集成测试：导出（列/过滤/行数上限/字节上限/类型）→ 调用 runner 或 stub → 写回输出表（覆盖/追加/列校验）；
- 进程生命周期测试：stub Python 脚本/模拟进程验证超时、取消、exit 137、MemoryError、进度日志解析、临时目录清理；
- 解析器/错误映射单测；
- 环境缺失时 `PYTHON_ENV_ERROR`（不触发 Worker 崩溃）。

---

### M1-05 `yak-ops-task-mining` 任务插件

**依赖**：M1-02、M1-04

**改动范围**：

- 新模块 `yak-ops-task-plugin/yak-ops-task-mining`（加入 `yak-ops-task-plugin/pom.xml`，依赖加入 `yak-ops-task-all/pom.xml`）；
- `TaskConstants` 增加 `TASK_TYPE_DATA_MINING = "DATA_MINING"`；
- 类（包 `io.yak.ops.plugin.task.mining`）：
  - `MiningTaskParameters extends AbstractParameters`：承载 `MiningPlan` 快照；支持引用骨架（仅 `miningTaskId`，`isReferenceOnly=true`、`checkParameters()` 返回 true、`getResources()` 返回空）；完整快照 `getResources()` 注册输入/输出数据源 id（`ResourceType.DATASOURCE`，同源去重）；`checkParameters()` 调 `MiningPlanValidator`；
  - `DataMiningTask extends AbstractTask`：`init()` 校验参数与引擎可用性；`handle()` 上报 start → 查找 `MiningEngineRegistry` 执行 → 上报 final；`cancel()` 传递取消并杀进程；
  - `MiningEngineRegistry`：ServiceLoader 加载 `MiningEngine`，惰性初始化（Master/API 解析参数不触发 Python 探测）；按 `engineType` 查找并校验 `supports(algorithmCode)`；
  - `MiningReportPublisher`：Worker→Master RPC 客户端（对齐 `DataQualityReportPublisher` 的重试/错误处理）；
  - `DataMiningTaskChannelFactory`（`@AutoService(TaskChannelFactory.class)`）、`DataMiningTaskChannel`。
- 打包：`task-mining` 依赖 `engine-python`（runtime/shade）或由 `task-all` 聚合携带；确认 shaded jar 包含脚本资源与 `META-INF/services` 合并。

**测试/验收**：

- 参数解析/校验/referenceOnly/getResources 单测；
- 注册测试：`TaskPluginManager` 能取到 `DATA_MINING` channel；
- `DataMiningTask` 用 fake engine / fake report sink 测试新增、执行、取消路径（参照 `DataQualityTaskTest` 的测试缝隙设计）；
- 确认 Master/API 启动解析参数不启动 Python 进程（惰性验证）。

---

### M1-06 Master / `yak-ops-service` 快照与报告链路

**依赖**：M1-01（DAO）、M1-02（Plan 模型）

**改动范围**：

- `yak-ops-service/src/main/java/io/yak/ops/service/mining/`：
  - `DataMiningExecutionService` / `Impl extends BaseServiceImpl`：`prepareManualExecution(projectCode, taskId, operator)`、`prepareWorkflowTaskExecution(projectCode, taskId, workflowDefinitionCode, taskCode, workflowInstanceId, taskInstanceId, scheduleTime, operatorName)`、`markWorkflowInstance`、`markTriggerFailed`、`queryTaskParamsSnapshotByExecutionNo(executionNo, projectCode)`；
  - `DataMiningExecutionReportService` / `Impl`：`acceptReport(DataMiningReportRequest)` 状态机校验（PENDING/RUNNING/SUCCESS/FAILED/CANCELED）、幂等、更新执行记录与任务投影字段（`last_execution_*`）；校验 execution 与 taskInstance/project 归属；
- `yak-ops-extract/yak-ops-extract-master`：`IDataMiningReportListener`（`@RpcService`、`@RpcMethod`）、`DataMiningReportRequest`/`DataMiningReportAck`、结果项传输对象（协议版本）；
- `yak-ops-master/src/main/java/io/yak/ops/server/master/rpc/MiningReportListenerImpl.java`（`@Component` 实现 `@RpcService` 接口，由 `MasterRpcServer` 自动发现）；
- **`TaskExecutionContextFactory.resolveTaskParams`**：新增 `DATA_MINING` 分支（建议抽出通用快照解析接口/hook，避免继续堆任务类型 if/else）：
  - `prepareParams` 含 `miningExecutionNo` → 查询执行快照作为 effective taskParams；
  - 否则按 `miningTaskId` 调用 `prepareWorkflowTaskExecution` 创建执行/快照并注入 `miningExecutionNo`；
  - 快照准备时按 `project_code` 重新校验任务/数据源归属。

**测试/验收**：

- 执行快照服务单测：手动/工作流两条路径、referenceOnly 骨架、重复报告幂等、非法状态拒绝、跨项目拒绝；
- `TaskExecutionContextFactory` 测试：`miningExecutionNo` 存在/不存在两条路径、`prepareParams` 注入、`getResources()` 得到输入/输出数据源；
- RPC 监听器单测/Mock 集成。

---

### M1-07 API 层（Controller / Service / DTO / 审计）

**依赖**：M1-01、M1-02、M1-06

**改动范围**：

- `yak-ops-api/src/main/java/io/yak/ops/api/controller/DataMiningController.java`（`@RequestMapping("/projects/{projectCode}/data-mining")`，继承 `BaseController`，返回 `Result<T>`）；
- DTO/VO：`api/dto/mining/`（`DataMiningTaskRequest`、`DataMiningTaskValidateRequest`、`DataMiningTaskQueryRequest`（如需要）等）、`api/vo/mining/`（`DataMiningAlgorithmVO`、`DataMiningTaskVO`、`DataMiningTaskValidateVO`、`DataMiningExecutionVO`、估算与引擎推荐字段）；
- Service：`api/service/mining/DataMiningTaskService`、`DataMiningExecutionQueryService`（或合并/拆分按职责）及 Impl（继承 `BaseServiceImpl`）；
- 审计：`AuditType` 新增 `DATA_MINING_TASK_CREATE/UPDATE/DELETE/RUN/CANCEL/RERUN` 等及对应 `AuditOperator`；`AuditModelType` 增加 `DATA_MINING`；
- 接口清单（方案 §8）：算法目录/详情；任务分页/详情/创建/更新/删除；`POST /tasks/validate`（草稿校验+估算+引擎推荐）；`POST /tasks/{id}/run`；执行分页/详情/取消/重跑；可选 `/overview`。

**关键实现点**：

- 隐藏工作流生命周期照 `DataQualityMonitorServiceImpl`：创建任务时创建并 online 隐藏工作流（`data_mining_<taskCode>`）；更新只更新任务表+revision；删除先检查运行中执行，再下线/删除隐藏工作流；触发 `triggerWorkflowDefinition` 注入 `miningExecutionNo` 与 `workerGroup`/`tenantCode`；触发失败 `markTriggerFailed`；
- 校验/估算：描述符校验 + 数据源目录/元数据读取 + 有界探测（`LIMIT maxRows+1`，禁止全表 `COUNT(*)`，设置查询超时/取消）；估算不可得标记未知；返回 `errors/warnings/estimate/recommendedEngine/availableEngines` 及不可用原因；
- 权限：`ProjectService` 项目可见/写校验；数据源属于当前项目；无用户上下文的快照由 service 复核；
- 错误处理：领域/参数校验转换为现有 `ServiceException`/`Status`；报告/执行错误码透出但不泄露连接凭证；
- OpenAPI：新增接口补充 `@Operation`/`@Tag`，同步 `yak-ops-openapi/src/main/resources/openapi/yak-ops-3.1.json`（M1 至少登记接口以便后续 Agent 与检查脚本；若不在 M1 接 Agent，操作列表可先不加入 allowlist）。

**测试/验收**：

- Service 单测：CRUD + revision 冲突、隐藏工作流创建/触发/失败回滚、删除保护、估算分支（有界探测/未知）、权限拒绝、审计记录；
- Controller 契约测试/现有测试风格；分页参数 `pageNo/pageSize` + `checkPageParams`；
- 本地/standalone 启动 smoke：建任务→校验→运行→查执行记录。

---

### M1-08 前端页面（算法目录 / 任务 / 执行）

**依赖**：M1-07 接口形态（可先按 DTO 设计 mock 并行）

**改动范围**：

- `yak-ops-ui/apps/web/app/data-mining/`：
  - `algorithms/page.tsx`：5 个算法卡片（分类、说明、字段角色、参数说明、示例、新建任务入口）；
  - `tasks/page.tsx`：任务列表、状态、最近执行、操作（编辑/运行/查看执行/删除）；
  - `tasks/new/page.tsx`、`tasks/[id]/edit/page.tsx`：分步/分区表单（算法 → 输入数据源/库/表/字段角色（复用现有数据源目录接口）→ 动态参数表单 → 输出配置 → 引擎选择与估算提示 → 保存/立即运行）；
  - `executions/page.tsx`：执行列表（筛选：任务/状态/算法/时间范围）；
  - `executions/[executionNo]/page.tsx`：状态、耗时、指标摘要、输出表信息、错误码与建议、日志入口、取消/重跑/切换 PySpark 重跑（引擎可用时）；
  - `components/`：仅放本域复用组件（算法参数动态表单、数据源表/列选择器、估算提示）。
- `yak-ops-ui/apps/web/service/data-mining/`：`index.ts`、`types.ts`（端点适配，不依赖 App）；调用 `service/http`；
- 路由/导航：`app/router/AppRouter.tsx` 增加路由；`app/layout/navigation.ts` 增加产品导航入口（数据挖掘）；`app/layout/document-title.ts` 增加页面标题；
- 遵循 `FRONTEND_RULES.md`：TanStack Query（query key 带 project/user）、URL 保存筛选/分页、Yak UI 控件、表单/校验归页面、不重复后端描述符字段。

**测试/验收**：

- `npm run format:check`（本地）、`npm run typecheck`、`npm run lint`、`npm run build`（CI 门禁 build + typecheck）；
- 手动交互：算法选择→字段选择→参数填写→校验/估算提示→保存→运行→执行详情；错误态/空态/加载态；绿/黄/红引擎提示。

---

### M1-09 部署镜像、配置与健康检查

**依赖**：M1-04（脚本与依赖清单）、M1-05（插件打包进 `task-all`/standalone）

**改动范围**：

- `deploy/standalone/Dockerfile`、`deploy/production/Dockerfile`：
  - runtime 阶段创建 `/opt/yak-ops/mining-venv`：`python3 -m venv` + 安装锁定 `requirements-mining.txt`（固定版本、可走国内镜像/参数化 `PIP_INDEX_URL`），构建期执行 `import sklearn, pandas, mlxtend` 自检；
  - 复制/打包 `mining-python` 脚本资源（随 `yak-ops-task-all`/standalone libs）；确认 `PYTHON_LAUNCHER` 与 `yak-ops.mining.python.executable` 配置；
- 配置：`application.properties`/配置文件（master/worker/standalone 对应模块）增加 `yak-ops.mining.*` 默认值（见方案 §12：`default-engine`、`python.enabled/executable/max-rows/max-input-bytes/memory-budget-mb/default-timeout-seconds`、按算法覆盖项）；
- Worker 启动健康检查：探测解释器与依赖并记录版本/失败日志（不阻止启动，执行期快速失败为 `PYTHON_ENV_ERROR`）；
- `docs/data-mining/migration.md` 补充部署/配置说明；必要时更新 `README_CN.md`/部署文档提及数据挖掘镜像依赖。

**测试/验收**：

- 本地/CI 构建 standalone 镜像成功，容器内 `/opt/yak-ops/mining-venv/bin/python -c "import sklearn, pandas, mlxtend"` 通过；
- 启动后目录 API 返回 `PYTHON` 引擎；缺失 venv 时任务执行返回 `PYTHON_ENV_ERROR` 且 Worker 不崩；
- 离线环境说明（预装镜像或 wheelhouse）。

---

### M1-10 端到端验收与基准测试

**依赖**：M1-01 ～ M1-09

**内容**：

1. **功能验收**：在 standalone/本地环境用样例数据源建表，界面配置并运行 5 个算法任务：
   - 校验输出表行/列符合契约；
   - 执行记录状态、指标、样例预览、日志、耗时/内存字段正确；
   - Apriori 双表输出；
   - 权限/审计记录生效。
2. **错误路径验收**：超过 `maxRows`/`maxInputBytes`、输出表不存在/列不兼容、超时、取消、Python 缺失、模拟 OOM（exit 137/MemoryError）、非法参数/字段角色；确认错误码、错误信息、状态、清理行为与提示。
3. **基准测试**：目标 Worker 规格下，对 5 个算法分别跑 1k/10k/50k/100k 行样例，记录峰值 RSS、耗时、输出大小；据此校准每算法 `max-rows`/默认阈值并更新配置默认值；结果记录到 `docs/data-mining/benchmark.md`（或附在方案文档）。
4. **回归**：执行方案 §10 验证命令（见 §6）。

**验收标准（M1 Done）**：

- 5 个算法均可在界面配置参数、运行并写入指定输出表；
- 执行记录含指标、日志、资源观测、错误码；失败有可操作提示；
- 超过 Python 能力上限时能阻断或提示切换（M1 至少输出估算/阻断提示；Spark 引擎 M3）；
- Master/API 不探测 Python，Worker 健康检查与惰性引擎初始化生效；
- 三套 SQL、迁移文档、OpenAPI 接口声明、部署镜像与配置完成；
- 对应模块单测/集成测试、前端 build/typecheck、相关检查脚本通过。

---

## 4. M2 工作包（平台化完善）

| ID | 工作包 | 内容与产物 | 依赖 | 验收 |
| --- | --- | --- | --- | --- |
| M2-01 | 调度集成与隐藏工作流策略 | 按 P0-3 决策实现：隐藏工作流通过 `SchedulerService` 创建/更新/启停 Schedule；可选 `GET/PUT /tasks/{id}/schedule`；任务删除清理调度；决定隐藏工作流是否在工作流/调度中心可见 | M1-07 | 定时触发产生执行记录；删除任务清理干净；文档说明可见性策略 |
| M2-02 | `DATA_MINING` 工作流节点与前端接线 | 后端节点引用 `miningTaskId` 走 M1-06 快照路径；前端 `service/workflow/task-type.ts`、task-editor 专用编辑器、workflow-store 参数规范化、任务类型图标/徽标、文档标题；节点校验/保存/发布测试 | M1-06、M1-07、M1-08 | 可在工作流 DAG 中配置 `DATA_MINING` 节点并随工作流调度运行 |
| M2-03 | 输出表能力增强 | 按方言自动建表（优先复用数据同步自动建表/DDL 能力）；写入模式完善与 staging/交换表评估（非事务库）；Apriori 多表写入原子性说明 | M1-04、M1-07 | 目标表不存在时可自动建表（支持的方言）；写入模式与失败语义测试 |
| M2-04 | 权限/审计细化与数据权限衔接 | 审计操作器完善；任务/执行权限矩阵评审；若 data-permission 合并，评估输入读取接入查询网关/策略层（否则明确 V1 边界文档） | P0-2、M1-07 | 权限/审计测试；评审结论写入文档 |
| M2-05 | Agent 与 OpenAPI 集成 | OpenAPI operationIds 补齐；`operations.yaml` 增加 data-mining 域（只读优先 + 写操作风险分级）；`agent-allowlist.yaml`；`pages.yaml` 页面助手；`skills/data-mining/*`（overview/create-task/troubleshooting）；运行 `check_agent_operations.py`、Agent 单测/黄金用例 | M1-07、M2-02 | 检查脚本通过；Agent 能查询算法/任务/执行并引导创建/排障（写操作走确认） |
| M2-06 | 取消/重跑/超时与报告健壮性 | 取消跨进程/Spark 预留；重跑/切换引擎重跑；报告重试/幂等/状态机边界；日志入口与错误展示优化 | M1-06、M1-07、M1-08 | 取消/超时/重跑 E2E 测试；重复/乱序报告测试 |
| M2-07 | 基准校准与阈值配置化 | 把 M1-10 基准结果固化到每算法能力配置/文档；验证估算/推荐规则在真实样例上的准确性并调整 | M1-10 | 阈值更新并回归通过；文档记录 |

---

## 5. M3 工作包（按需/分布式扩展）

| ID | 工作包 | 内容 | 前置 |
| --- | --- | --- | --- |
| M3-01 | `engine-spark` 可选插件 | 新模块 `yak-ops-mining-engine-spark`：`MiningEngine` 的 `SPARK` 实现；PySpark 作业 + `spark-submit` 提交/监控/取消/结果回收；`yak-ops.mining.spark.*` 配置；默认不打入发行包，未启用时目录不展示 SPARK | M1 完成、集群环境确认 |
| M3-02 | PySpark 算法实现与能力矩阵 | 按目标 Spark 版本实现/核对 KMeans、LinearRegression、DecisionTreeClassifier、IsolationForest；Apriori 需自实现（MLlib 仅 FPGrowth），未实现前 `supports()` 返回 false；能力矩阵与数据源可达性预检（集群不能直连时走同步/数据服务 staging） | M3-01 |
| M3-03 | `engine_type=AUTO` 路由 | 按估算 + 历史执行记录自动选择 PYTHON/SPARK；解析结果与原因写入执行记录；Spark 不可用不回落硬跑 | M1-10、M3-01/02 |
| M3-04 | 算法与模型扩展（评估后） | 更多算法（FP-Growth、DBSCAN、随机森林等，仅加描述符+引擎实现）；模型持久化与批量预测（若业务需要） | M2 稳定后 |

---

## 6. 验证与 CI 门禁

每个工作包合并前至少执行对应范围验证；M1/M2 完成时执行完整清单：

**后端（Java）**

```bash
# 新模块与改动模块单测/集成测试（按实际模块名调整）
./mvnw -pl yak-ops-mining/yak-ops-mining-api,yak-ops-mining/yak-ops-mining-engine-python,yak-ops-task-plugin/yak-ops-task-mining,yak-ops-dao,yak-ops-service,yak-ops-api,yak-ops-master -am test

# 代码格式（Spotless，根 pom 配置；提交前执行/检查）
./mvnw spotless:apply
./mvnw spotless:check
```

**Python 算法脚本**

```bash
cd yak-ops-mining/yak-ops-mining-engine-python
python -m pytest src/test/python -q   # 或模块约定的 pytest 路径
```

**架构/契约检查（AGENTS.md 要求）**

```bash
python3 yak-ops-openapi/scripts/check_sync_architecture.py
python3 yak-ops-openapi/scripts/check_agent_operations.py   # M2 接入 Agent 操作后必跑
```

**前端**

```bash
cd yak-ops-ui
npm ci
npm run format:check
npm run typecheck
npm run lint
npm run build
```

**Agent（M2 起）**

```bash
cd yak-ops-agent
uv run python -m unittest discover -s tests -q
uv run ruff check yak_agent tests smoke
uv run ruff format --check yak_agent tests smoke
```

**部署**

- 构建 standalone/production 镜像并验证容器内 `mining-venv` 导入与 5 算法 E2E；
- 验证 H2/MySQL/PostgreSQL 三套初始化 SQL 均可初始化新表。

---

## 7. 并行开发与提交建议

- **分支/工作区**：`feature/data-mining` 自 `commercial/2.1.0` 创建于独立 worktree，当前 data-permission 工作区（含未提交变更）不受影响；不要把 data-permission 的未提交文件带入本分支。
- **建议提交切分**（按工作包/可评审粒度）：
  1. `docs(data-mining): add design and execution plan`（本目录两文档）；
  2. `feat(mining): add shared algorithm descriptors and plan model`（M1-02）；
  3. `feat(mining): add data model, dao and sql baselines`（M1-01）；
  4. `feat(mining): add python mining engine and adapter`（M1-03/04）；
  5. `feat(mining): add DATA_MINING task plugin`（M1-05）；
  6. `feat(mining): add execution snapshot and report pipeline`（M1-06）；
  7. `feat(mining): add data mining api`（M1-07）；
  8. `feat(mining-ui): add data mining pages`（M1-08）；
  9. `build(mining): preinstall python runtime in images`（M1-09）；
  10. `test(mining): acceptance and benchmarks`（M1-10）；
  11. M2/M3 按工作包独立 PR。
- **并行方式**：M1-02 完成后，M1-03（脚本）与 M1-04（适配器）可并行；UI（M1-08）在 M1-07 DTO 约定后可用 mock 先行；镜像（M1-09）可与 M1-04 并行准备。
- **代码规范**：遵循仓库 `AGENTS.md`（Controller 继承 `BaseController`、`Result<T>`、`PageInfo` + `pageNo/pageSize`、Service 接口+Impl 继承公共 `BaseServiceImpl`、DAO 接口+Impl 继承 `BaseDao`、实体放 `yak-ops-dao` `entity` 包、三套 SQL 同步维护、审计与 Project 隔离、Spotless 格式）；前端遵循 `yak-ops-ui/FRONTEND_RULES.md`。

---

## 8. 风险与回滚

| 风险 | 影响 | 应对/回滚 |
| --- | --- | --- |
| P0-1 构建基线不一致（Java 8 vs 目标 JDK 21） | 依赖版本/语法受限，可能阻塞镜像升级 | 开工前决策：先升级基线并验证全量构建，或新代码严格 Java 8 兼容；作为首个门禁 |
| Python 依赖/镜像构建失败或体积过大 | 镜像构建失败/离线不可用 | 锁定版本 + 构建期 import 自检；提供镜像参数/镜像源；离线用预打包 venv/wheelhouse；模块可用配置 `python.enabled=false` 禁用回滚 |
| 容器无 systemd 导致 `memoryMax` 不生效 | Python 可能吃爆容器影响 Worker | 导出上限 + 流式预检 + RSS 监控 kill 兜底 + 独立 WorkerGroup + 容器内存余量；M2 评估 cgroup/受限容器 |
| `TaskExecutionContextFactory` 改造影响既有任务类型 | DATA_QUALITY/data-sync 等回归风险 | 优先抽通用 hook + 保留原 DATA_QUALITY 测试；新增 DATA_MINING 分支测试覆盖两条路径 |
| 输出表跨方言/非事务写入差异 | 写表失败/部分写入 | V1 要求预建表并校验列；事务库用事务，非事务库明确提示与重跑；自动建表 M2 按方言逐步补齐 |
| Python 脚本与 Java 描述符漂移 | 参数/结果不一致 | 契约测试（描述符 code/参数/输出 vs runner 声明）；固定 fixture 回归 |
| 隐藏工作流与调度可见性/清理问题 | 用户困惑、残留工作流 | M2 前确认可见性策略；删除任务/失败创建时清理工作流（对齐数据质量 cleanup 逻辑） |
| 不影响当前 data-permission 工作 | 分支/worktree 串扰 | 本分支独立 worktree 自 `commercial/2.1.0` 创建；data-permission 变更不进入本分支，后续按需合并/评审数据权限联动 |
| 数据量较大任务在 Python 引擎失败 | 用户体验/重复失败 | 有界估算与红黄绿提示；错误码明确建议切换 PySpark/缩小范围；M3 提供 SPARK 引擎后再自动/手动重跑 |

**回滚策略**：表结构为新增（不修改既有表），可通过配置停用任务/隐藏工作流并下线入口；Python 引擎可通过 `yak-ops.mining.python.enabled=false` 关闭；`engine-spark` 为独立可选插件，不进入默认发行包。

---

## 9. 待办清单（可勾选）

**M1**

- [ ] P0-1 Java 构建基线拍板并记录
- [ ] M1-01 数据表/实体/DAO/Mapper/三套 SQL/迁移文档
- [ ] M1-02 `yak-ops-mining-api` 描述符/Plan/SPI/校验 + 单测
- [ ] M1-03 Python runner + 5 算法 + 流式预检 + pytest
- [ ] M1-04 `engine-python` 适配器（导入导出/进程/监控/结果解析）+ 测试
- [ ] M1-05 `task-mining` 插件（参数/referenceOnly/getResources/任务/注册/上报）+ 测试
- [ ] M1-06 `service/mining` 快照与报告服务 + RPC 监听 + `resolveTaskParams` 分支 + 测试
- [ ] M1-07 `DataMiningController` + service + DTO/VO + 审计 + OpenAPI 声明 + 测试
- [ ] M1-08 前端 `app/data-mining` + `service/data-mining` + 路由/导航 + build/typecheck
- [ ] M1-09 镜像 venv + 配置默认值 + Worker 健康检查 + 部署验证
- [ ] M1-10 端到端验收 + 错误路径 + 基准测试与阈值校准 + 文档

**M2**

- [ ] M2-01 调度与隐藏工作流策略
- [ ] M2-02 `DATA_MINING` 工作流节点与 UI 接线
- [ ] M2-03 输出表自动建表/写入增强
- [ ] M2-04 权限/审计与数据权限衔接评审
- [ ] M2-05 Agent/OpenAPI 接入与检查脚本
- [ ] M2-06 取消/重跑/报告健壮性
- [ ] M2-07 基准阈值固化

**M3（按需）**

- [ ] M3-01 `engine-spark` 可选插件
- [ ] M3-02 PySpark 算法能力矩阵与实现
- [ ] M3-03 `AUTO` 引擎路由
- [ ] M3-04 扩展算法/模型持久化评估
