# Yak Ops 数据挖掘算法集成 功能规划方案

Status: Proposed（方案评审稿）
日期：2027-01-01
范围：在 yak-ops 中新增「数据挖掘 / 算法分析」能力

---

## 1. 背景与目标

### 1.1 需求摘要

需求项要求系统提供基础数据挖掘算法集成能力：

- 预装不少于 5 种经典开源数据挖掘算法：聚类分析（K-Means）、关联规则挖掘（Apriori）、线性回归、决策树分类、孤立森林异常检测；
- 用户可通过界面配置算法参数，无需编写代码即可运行分析任务。

### 1.2 定位与边界

**V1 定位**：把 5 个经典算法封装为 yak-ops 的「算法任务（挖掘任务）」一等能力，复用平台现有的工作流调度、Worker 执行、数据源连接、权限、审计与 Agent 体系。

**核心对象只有三个**：

| 对象 | 说明 |
| --- | --- |
| 算法目录（内置） | 随版本预装的算法及其参数 schema、字段角色要求、输出契约；由代码/SPI 注册，不落数据库 |
| 挖掘任务（MiningTask） | 用户在界面配置的持久化定义：算法 + 输入（数据源/库/表/字段/过滤/采样）+ 参数 + 输出（数据源/库/表）+ 执行引擎 |
| 挖掘执行（MiningExecution） | 一次不可变参数快照的执行记录：状态、耗时、输入/输出行数、资源峰值、指标摘要、错误码、日志 |

**V1 不做**：

- Notebook / 交互式开发环境；
- 在线模型服务、模型仓库、自动机器学习；
- 分布式训练集群管理（属于 DataWorks PAI 能力范畴）；
- 用户自定义算法脚本（V1 只运行受控的固定算法脚本）。

如果后续需要「训练一次、对新数据批量预测」，作为 Phase 2 的能力评估，不进入 V1 范围。

### 1.3 设计原则

1. **复用平台能力**：调度复用工作流/隐藏工作流，执行复用 Worker 任务插件机制，数据源复用 datasource plugin，权限/审计/日志复用现有体系，不新建调度器或数据源连接体系。
2. **插件化双层 SPI**：算法语义（参数/字段/输出契约）与执行引擎解耦。V1 预装 `PYTHON` 引擎；后期分布式处理以可选插件接入 `SPARK`（PySpark）引擎，任务定义、UI、结果表结构不变。
3. **I/O 在 Java，计算在 Python**：Java 任务插件负责数据源连接、凭证、数据导出与结果写表；Python 进程只处理临时文件并返回结果，不接触数据库凭证、不维护多种数据库驱动。
4. **参数契约单一事实来源**：算法描述符由共享模块声明，API、UI、Agent、Worker 校验统一读取；Python 脚本只消费校验后的执行计划。
5. **默认 PYTHON，超限才引导 SPARK**：不静默切换引擎、不静默采样截断；超过能力上限时明确失败并提示可操作项。
6. **fail loud**：环境缺失、超限、OOM、超时都产出结构化错误码与可读信息，不伪装成空结果或成功。

---

## 2. 对标 DataWorks

DataWorks 的参考价值在于「算法即节点、输入输出都是表、参数配置化、纳入调度与运维」，而不是具体界面或重型 PAI 能力。

| DataWorks 能力 | yak-ops 对应设计 |
| --- | --- |
| 数据开发中的算法/机器学习类节点：配置输入表、字段、算法参数、输出表，纳入 DAG 依赖与调度运维 | 新增任务类型 `DATA_MINING`；支持界面一键运行（隐藏工作流）与拖入工作流 DAG 编排 |
| 算法参数表单化、模板化 | 算法目录下发参数 schema，前端动态渲染表单，服务端用同一份 schema 校验 |
| 结果落表，下游继续消费 | 结果写入用户指定数据源/表，可继续被数据服务、数据质量、建模、Agent 使用 |
| 运行实例、日志、重跑、调度 | 复用现有 Workflow / Scheduler / Worker / TaskInstance / 日志体系 |
| 重型建模/训练平台（PAI） | V1 不做；只提供 5 个经典批式算法的参数化任务 |

差异说明：DataWorks 算法节点运行在 MaxCompute 分布式引擎；yak-ops 是自托管 Worker + JDBC 数据源，因此单机引擎需要明确数据量边界与资源限制（见 §4.5、§4.6），分布式场景由后期 `SPARK` 引擎承担。

---

## 3. 总体架构

### 3.1 总体链路

```text
UI app/data-mining → service/data-mining
   │
   ▼
DataMiningController（yak-ops-api）
   ├── 算法目录 / 参数校验（读取共享描述符）
   ├── 挖掘任务 CRUD / 估算 / 立即运行 / 调度绑定
   └── 执行记录查询 / 取消 / 重跑
   │
   ├── Project 权限校验、@OperatorLog 审计
   ├── 隐藏工作流（taskType=DATA_MINING）→ Workflow / Scheduler
   └── Post / Read 业务数据库（t_yak_ops_mining_*）
                    │
                    ▼
Worker：yak-ops-task-mining（DataMiningTask）
   ├── 解析冻结参数快照、校验参数
   ├── 通过 Master 注入的数据源资源打开 JDBC 连接（输入/输出）
   ├── 按 engineType 选择 MiningEngine（ServiceLoader 注册）
   │      └── engine-python：导出输入 → 受控 Python runner → 读取结果 → 写输出表
   ├── 资源限制/超时/取消（子进程管理）
   └── 通过 RPC 上报 start/final 报告
                    │
                    ▼
Master：IDataMiningReportListener → yak-ops-service（执行记录持久化）
```

### 3.2 核心对象关系

```text
MiningTask（界面配置：算法 + 输入 + 参数 + 输出 + engineType）
   │ 运行时冻结
   ▼
MiningPlan（引擎无关的执行计划，存入 execution.params_json）
   │ 由引擎实现消费
   ▼
MiningEngine SPI
   ├── PYTHON（V1 预装：sklearn + pandas + mlxtend）
   ├── SPARK（后期可选：PySpark + MLlib）
   └── 其他扩展引擎（按需）
```

- **任务定义与执行快照分离**：修改任务不影响历史执行的可解释性；执行记录保存完整 `MiningPlan` 快照、引擎类型与版本。
- **算法目录由共享描述符驱动**：描述符同时提供 UI 表单 schema、API 校验规则、Agent 工具说明、引擎能力声明。

### 3.3 插件化双层 SPI

```text
yak-ops-mining-api（共享、轻量、无重依赖）
   - MiningAlgorithmDescriptor / MiningParamDefinition / MiningFieldRole / MiningOutputContract
   - MiningPlan / MiningInputSpec / MiningOutputSpec / MiningResult / MiningExecutionResult
   - MiningEngine SPI / EngineCapabilities / MiningErrorCode
        ▲                        ▲                         ▲
        │                        │                         │
  yak-ops-api            engine-python              engine-spark（后期可选）
 (目录/校验/任务)       (Java 适配器 + Python 脚本)   (PySpark 作业适配)
                                 ▲
                    yak-ops-task-mining（任务插件/引擎注册表/上报）
                                 ▲
                  yak-ops-task-all / worker / standalone
```

核心 SPI 契约（Java 8 兼容语法）：

```java
public interface MiningAlgorithmProvider {
    MiningAlgorithmDescriptor descriptor();
    void validate(MiningPlan plan); // 字段角色、参数范围等引擎无关校验
}

public interface MiningEngine {
    String type();                 // PYTHON / SPARK
    String version();
    boolean supports(String algorithmCode);
    EngineCapabilities capabilities(String algorithmCode);
    void validate(MiningPlan plan, MiningValidationContext context);
    MiningResult execute(MiningPlan plan, MiningExecutionContext context) throws Exception;
}
```

`MiningExecutionContext` 提供：按 datasourceId 获取运行期解析的连接参数（不写入数据库）、任务工作/暂存目录、取消检查、进度与日志回调、超时预算。Python 引擎用它在 Java 侧完成 JDBC 读写；Spark 引擎用它在提交作业时生成连接配置。

**能力矩阵**：同一算法可由多个引擎实现；目录 API 返回每个算法可用的引擎及其约束。引擎不支持某算法时不得暴露给任务选择，也不能静默降级。

---

## 4. 算法与引擎设计

### 4.1 预装算法清单（V1 全部使用 Python 实现）

| 算法 | code | Python 实现 | 字段角色 | 关键参数 | 输出 | 执行摘要指标 |
| --- | --- | --- | --- | --- | --- | --- |
| K-Means 聚类 | `KMEANS` | `sklearn.cluster.KMeans` | 数值特征列（可选主键列） | `k`、`maxIter`、`seed`、是否标准化、距离度量 | 主键列 + `cluster_id`（可选距离） | 迭代次数、SSE、各簇样本数、簇中心、可选轮廓系数 |
| Apriori 关联规则 | `APRIORI` | `mlxtend.frequent_patterns.apriori` + `association_rules` | 事务标识列 + 项列（或逗号分隔项集列） | `minSupport`、`minConfidence`、`maxItemsetLength` | 规则表（前项/后项/support/confidence/lift）+ 可选频繁项集表 | 频繁项集数、规则数、事务数、平均项数 |
| 线性回归 | `LINEAR_REGRESSION` | `sklearn.linear_model.LinearRegression` / `Ridge` | 特征列（数值/类别）+ 数值目标列 | 是否含截距、正则化（可选）、训练/评估比例、是否输出预测 | 主键列 + 预测值列（可选） | 系数、截距、R²、RMSE、MAE、训练/评估行数 |
| 决策树分类 | `DECISION_TREE` | `sklearn.tree.DecisionTreeClassifier` | 特征列（数值/类别）+ 类别目标列 | `maxDepth`、`minSamplesLeaf`、`criterion`、训练/评估比例 | 主键列 + 预测类别（可选概率） | 准确率、混淆矩阵、特征重要性、树深度/叶子数 |
| 孤立森林异常检测 | `ISOLATION_FOREST` | `sklearn.ensemble.IsolationForest` | 数值特征列（可选主键列） | `contamination`、`numTrees`、`sampleSize`、`seed`、是否标准化 | 主键列 + `anomaly_score` + `is_anomaly` | 异常数/比例、分数阈值、特征列 |

**通用参数与预处理约束**（写入描述符并由服务端校验）：

- `maxRows`：单次任务最大读取行数（受引擎能力与配置限制，默认 100,000）；
- 缺失值策略：`DROP`（默认，丢弃关键空值行）或 `IMPUTE`（均值/众数，按算法支持）；
- 类别编码：决策树支持自动 one-hot；线性回归默认 one-hot；距离类算法可选标准化；
- 仅支持标量字段（数值、字符串、日期时间、布尔）；二进制/复杂类型在保存与执行前拒绝；
- 输入过滤条件：可选 `whereClause`，复用现有只读 SQL 约束与标识符校验方式，仅作为附加过滤，不能改变表来源；
- 行级输出要求至少选择 1 个 `keyColumns`（主键/业务键），用于结果表回写与行对齐；没有可用键列时只能输出汇总结果或拒绝保存；
- Apriori 输入支持两种字段角色模式：长表 `{transactionId, item}` 或宽表 `{items}`（分隔符由输入配置声明并校验）；
- 多数据集输出：Apriori 声明 `RULES`、`ITEMSETS` 两个数据集，任务 `output_config` 按数据集映射表名（默认 `{table}_rules` / `{table}_itemsets`）；其余算法声明单个 `RESULT` 数据集；写表前校验目标表存在且列兼容（自动建表放 M2）；
- 不静默采样：超过 `maxRows` 明确失败；如后续需要采样，作为显式参数（默认关闭）。

### 4.2 Python 引擎执行模型

**核心决策：I/O 留在 Java，Python 只做计算。**

原因：

- yak-ops 支持多种数据源方言，凭证与连接管理已在 Java datasource plugin 中，Python 不需为每种数据库安装驱动；
- Python 进程不接触数据库账号密码；
- 输出表写入、类型转换、方言转义、事务与覆盖策略由 Java 统一实现，未来 SPARK 引擎共用同一结果契约；
- Python 为独立子进程，算法 OOM/崩溃不会拖垮 Worker JVM；取消/超时/资源监控由 Java 侧统一管理。

**执行步骤**：

1. `DataMiningTask.init()`：解析冻结的 `MiningTaskParameters`，校验必填项、算法 code、引擎类型、字段角色与参数范围；引擎不存在或不支持该算法时 `TaskException` fail fast。
2. `handle()` 起始上报 `start` 报告（Master 落执行状态 RUNNING）。
3. Java 打开输入数据源连接（通过 Master 注入的 `ResourceParametersHelper` + `DataSourceClientProvider`），生成只读 `SELECT <columns> FROM <table> [WHERE ...]`（标识符按方言转义、过滤条件复用现有只读校验），流式读取（fetchSize/游标）并导出：
   - 写入任务临时目录：`input.csv`（UTF-8，显式 null 标记与转义）+ `schema.json`（列名、类型、角色）；
   - 导出时统计行数，超过 `maxRows` 早停并结构化失败；超过 `maxInputBytes` 同样失败；
   - 只导出任务声明的列，不导出无关敏感列；日期时间按 ISO-8601、小数按十进制字符串写出并在 schema 标明类型。
4. 生成 `plan.json`（算法 code、参数、字段角色映射、输入文件路径与 schema、输出文件路径、限制与超时）。
5. 启动受控 Python runner：`<pythonExecutable> -u <extractedScriptDir>/runner.py --plan <workDir>/plan.json`（`-u` 或 `PYTHONUNBUFFERED=1` 确保日志/进度实时刷新）：
   - stdout/stderr 实时写入 task instance 日志；
   - 约定进度行（如 `[MINING_PROGRESS] {"stage":"load","percent":20}`）用于进度/心跳；
   - 进程环境变量清理，不传凭证；
   - 超时到达或用户取消时杀进程树并清理临时目录。
6. Python runner 执行：**先做轻量预检**（用标准库 `csv` 流式/分块扫描输入文件统计行数、字段缺失率、Apriori 事务/item 基数，避免在预检阶段整表读入内存；检查输入文件大小）→ 通过后才 `pandas` 加载 → 预处理 → 算法 → 写出结果数据文件（按数据集分文件）与 `result.json`（摘要指标、输出 schema、样本预览、错误码）。
7. Java 校验 `result.json` 与结果文件；用输出数据源连接写入目标表（V1 默认 `OVERWRITE`，也支持 `APPEND`），写表前检查目标表存在与列兼容；不支持自动建表的方言要求用户预建表并校验列（自动建表统一放 M2）。覆盖写尽量在单事务（Delete/Truncate + Batch Insert）内完成；对 Doris/StarRocks 等不支持事务的数据源要明确“可能部分写入”的风险与重跑语义。
8. 清理临时目录；合并执行摘要；上报 `final` 报告（状态、指标、错误码、实际行数、峰值内存、耗时）。
9. 取消：Java 侧取消信号 → 杀 Python 进程 → 清理 → 上报终态 CANCELED；重复上报幂等（由 Master 报告服务校验执行状态机）。

**进程执行复用说明**：可优先复用 `ShellCommandExecutor`/`ShellInterceptorBuilder` 的 tenant/sudo/CPU/内存配额与日志采集、以及 `ProcessUtils.kill`（通过 `taskRequest.setProcessId` 关联）取消能力；但 `AbstractCommandExecutor` 不暴露 `Process` 句柄和峰值内存，RSS 监控需按 `taskRequest.getProcessId()` 读取 `/proc/<pid>`（Linux）；如需更强进程控制（实时 Python 进度、自定义 kill、Windows Job Object），在 `engine-python` 内封装受控进程管理并自行设置租户/配额，V1 建议复用现有命令执行器 + `/proc` 采样，减少与既有调度/取消体系的偏差。

**结果契约**：

- `result.json` 固定字段：`status`、`errorCode`、`errorMessage`、`summary`（指标/模型摘要）、`outputs[]`（数据集名、文件名、列定义、行数）、`samplePreview`（截断后的样本，受大小上限限制）；
- Apriori 输出 `RULES`、`ITEMSETS` 两个数据集，写入按表名规则派生或任务配置的多张输出表；
- 行级算法输出一个 `PREDICTION`/`RESULT` 数据集：主键列 + 算法结果列。

**受控脚本**：V1 只运行引擎模块内置的 `runner.py` 与算法脚本，不接受用户提交脚本；脚本随引擎插件版本发布，执行记录记录 `engine_version` 与依赖版本。

### 4.3 Python 运行环境与预装方案

当前部署镜像（`deploy/standalone/Dockerfile`、`deploy/production/Dockerfile`）已安装系统 `python3`（Ubuntu jammy = Python 3.10），并提供 `PYTHON_LAUNCHER`。挖掘引擎需要**独立受控 venv**，不污染系统 Python：

- 依赖清单锁定在 `yak-ops-mining-engine-python` 的 `requirements-mining.txt`：`scikit-learn`、`pandas`、`numpy`、`mlxtend`（版本写死，兼容镜像 Python 3.10~3.12；落地时验证 wheel 可用性并生成锁文件/哈希）；
- Docker 镜像构建阶段创建 `/opt/yak-ops/mining-venv`，复用仓库已有 `uv.toml` 的国内镜像配置；standalone 安装流程构建镜像时自动带上；
- 配置 `yak-ops.mining.python.executable` 指向 venv 解释器（默认 `/opt/yak-ops/mining-venv/bin/python`）；非容器开发环境通过配置指向本地 venv；
- **Worker 侧健康检查（不在 API 侧探测）**：API 进程与 Worker 可能不在同一节点/镜像，目录 API 不能探测本机 Python，也不能因 API 节点缺 Python 就隐藏引擎。目录返回基于共享描述符 + 配置开关的引擎元数据；Worker 启动时（或首次执行前）探测 `yak-ops.mining.python.executable` 是否可执行并 `import sklearn, pandas, mlxtend`，结果记日志/Worker 状态；缺失时任务执行快速失败为 `PYTHON_ENV_ERROR`，给出解释器路径与缺失包。多 Worker 节点各自独立检查（V1 不做跨节点能力上报，后续可选）；引擎插件/健康检查不得在类加载或 Master/API 参数解析路径触发 Python 进程；
- 离线环境：镜像预装 venv 或提供 wheelhouse；
- `engine_version` 记录：引擎插件版本 + Python 版本 + 关键包版本，写入执行记录摘要，便于结果复现与问题定位。

### 4.4 后期 PySpark 引擎（可选插件）

新增 `yak-ops-mining-engine-spark` 模块实现 `MiningEngine`，`engineType=SPARK`，默认不打包进默认发行包，通过部署配置启用：

- **执行方式**：推荐 Worker 以 `spark-submit` 提交 PySpark 作业（cluster/client 模式按集群能力配置）；作业读取 `MiningPlan` 与受限临时文件中的运行期连接配置，通过 Spark JDBC 读输入、MLlib 计算、JDBC 写结果，将结果摘要写入 staging 文件由 Worker 读取并走现有 `MiningReportPublisher` 上报；Worker 负责提交、监控、超时、取消与清理。
- **算法映射与能力矩阵**：
  - K-Means → `pyspark.ml.clustering.KMeans`；
  - 线性回归 → `pyspark.ml.regression.LinearRegression`；
  - 决策树分类 → `pyspark.ml.classification.DecisionTreeClassifier`；
  - 孤立森林 → 按目标 Spark 版本核对 MLlib 支持；不支持则该引擎 `supports()` 返回 false；
  - Apriori → Spark MLlib 只有 FPGrowth，没有 Apriori；需 PySpark 自实现分布式 Apriori，完成前不声明支持。
- **配置**：`yak-ops.mining.spark.*`（enabled、master、deploy-mode、app resource、queue、executor 资源、staging dir、超时）。未安装 jar 或未启用时，Worker 引擎注册表没有 `SPARK`，目录不展示该引擎。
- **前置条件**：Spark 集群必须能访问输入/输出数据源；不能直连时先通过现有数据同步/数据服务落数据到集群可达存储，或作为后续能力规划。引擎能力声明中明确此约束。
- **与 Python 关系**：保持语言统一（Python + PySpark），但算法 API（pandas/sklearn vs PySpark DataFrame/MLlib）不同，算法实现需按引擎分别实现，共享 `MiningPlan`、参数描述符与结果契约。

### 4.5 引擎选择与数据量判定

**默认永远先走 `PYTHON`**；只有在明确装不下或明显不划算时才提示/引导切换 `SPARK`。不做静默切换。

判定依据不是单一固定行数，而是：

```text
估算内存 ≈ 行数 × 有效特征列数 × 8 字节 × 放大系数(4~10)
```

放大系数来自 pandas/sklearn 拷贝、one-hot 展开、树/迭代内部结构；Apriori 独立评估事务数、不同 item 数、平均项数（候选项集爆炸风险）。

**判定矩阵（产品行为）**：

| 判定 | 行为 |
| --- | --- |
| 绿区：估算在 `PYTHON` 能力上限内 | 默认 PYTHON，不展示引擎选择/提示 |
| 黄区：接近上限（如预算 70%~100%），或历史同类执行接近超时/高内存，或生产调度且数据在集群侧、量级中上 | 默认 PYTHON，提示“建议 SPARK” + 一键切换（引擎可用时），不阻断 |
| 红区：估算超过 `PYTHON` 上限，或静态估算内存 > 预算 | 阻止用 PYTHON 保存/运行；SPARK 可用且支持算法时引导切换；不可用时阻断并给出缩小数据的具体操作（过滤/减列/显式采样） |
| SPARK 未启用 / 数据源集群不可达 / 算法不支持 | 不推荐 SPARK，明确展示原因 |
| 小数据手动选 SPARK | 允许，轻提示“数据量较小，PYTHON 通常更快” |

**怎么知道处于哪个区**：

1. **任务保存/编辑时**：服务端先读取数据源元数据/近似行数；拿不到时做**有界探测**（执行只读 `SELECT <columns> FROM ... WHERE ... LIMIT maxRows+1` 并只读取到上限，或抽样若干行估算；禁止在超大表执行全量 `COUNT(*)`），再按算法 profile 估算行数、内存、one-hot 维度、Apriori item 基数，与引擎能力声明比较，返回绿/黄/红及推荐引擎；接口为 `POST /tasks/validate`（草稿校验与估算，不落库），UI 展示估算与推荐原因；估算超时/不可得时标记“未知”，不阻断保存，但按最保守策略提示；
2. **Worker 执行时硬校验**：导出阶段实际计数（`LIMIT maxRows+1` 早停）、字节数与内存监控；超过即结构化失败并给出 `RESOURCE_*` 错误码，不依赖估算准确；
3. **历史校准**：执行记录保存实际 `input_rows`、`feature_count`、`peak_memory_mb`、`duration_ms`；运行一段时间后按算法校准阈值；后续可开启 `engine_type=AUTO` 自动路由，并把解析出的实际引擎与原因写入执行记录；Spark 不可用时绝不自动回落成 Python 硬跑超量数据。

**初始默认阈值（配置化，可被基准测试校准）**：

| 场景 | 初始默认 |
| --- | --- |
| PYTHON 舒适区 | ≤ 10 万行、有效特征 ≤ 50、估算内存 ≤ 512MB（可按 Worker 规格配置到 1GB） |
| 灰色区（需基准） | 10 万 ~ 100 万行，或估算内存 0.5~2GB；按 5 个算法分别跑基准后确定每算法上限 |
| 建议 SPARK | > 100 万行，或估算内存 > 2GB，或 one-hot 维度上千，或宽表列数 > 数百 |
| Apriori 的 PYTHON 上限 | 事务数 ~5 万、不同 item ~1 万、平均项数 ~20（按基准调整） |

### 4.6 资源限制、失败识别与隔离

Python 进程自身不会限制内存；必须由平台分层设限，避免 Python 吃爆容器/宿主机导致 Worker JVM 被 OOM killer 一起杀掉。

| 层 | 措施 |
| --- | --- |
| 导出闸门（最前置） | Java 导出输入时 `LIMIT maxRows+1` 计数、统计字节数，超 `maxRows` / `maxInputBytes` 直接拒绝，不启动 Python |
| Python 预检 | 读入后、进入重计算前检查特征矩阵 cell 数、one-hot 维度、Apriori 事务/item 基数；超限写结构化错误退出 |
| 运行中监控（Java 侧） | 采样子进程 RSS（Linux `/proc/<pid>/status` VmRSS/VmHWM 或 cgroup `memory.peak`；Windows Job Object），连续超 `memoryBudget` 杀进程；记录 `peak_memory_mb` |
| OS 硬上限（兜底） | Linux 优先 cgroup v2 `memory.max` 或容器内存限制；Windows 使用 Job Object 内存上限；不使用 `ulimit -v/RLIMIT_AS`（numpy/OpenBLAS 预留虚拟地址空间，易误杀） |
| 超时/心跳 | `timeoutSeconds` + Python 进度心跳；无进度且超时杀进程 |
| 平台既有任务配额 | 复用 `TaskDefinition.memoryMax` / `cpuQuota` → `TaskInstance` → `TaskExecutionContext` → `ShellInterceptorBuilder`：Linux 实现为 `sudo systemd-run --scope -p MemoryLimit=<M>M -p CPUQuota=<n>%`，受平台属性 `task.resource.limit.state=true` 控制且要求宿主有 systemd/sudo；**容器部署（standalone/production Docker）通常无 systemd，不能假定该路径可用**。隐藏工作流任务定义仍应写入 `memoryMax`（预算）以在支持的部署上生效，容器环境回落到 RSS 监控 + 容器内存限制 + 独立 WorkerGroup |
| 隔离建议 | 挖掘任务放独立 WorkerGroup；保证容器/主机内存 ≥ JVM heap + Python 预算 + 余量；条件允许时每次执行套 cgroup/受限容器，使 OOM 只发生在子进程 |

开发/Windows 说明：Windows 无 `/proc` 与 systemd，Job Object/RSS 监控需要 native（JNA/JNI）或进程查询轮询，属尽力而为；生产以 Linux 为准。Windows 至少保证导出上限、子进程超时 kill 与临时目录清理生效。

**失败信号与错误码**：

| 现象 | 识别 | 错误码 |
| --- | --- | --- |
| 导出阶段行数/字节超限 | Java 导出计数 | `RESOURCE_ROWS_LIMIT` / `RESOURCE_INPUT_BYTES` |
| Python `MemoryError` | 非零退出码 + stderr 含 MemoryError | `RESOURCE_MEMORY` |
| 被 SIGKILL / 退出码 137 / 容器 OOMKilled | exit code 137 / signal 9 / 平台 OOM 标记 | `RESOURCE_MEMORY`（标记 OOM kill） |
| RSS 超预算被 Java kill | 监控线程 | `RESOURCE_MEMORY` |
| 特征矩阵/Apriori 基数预检超限 | `result.json` 结构化错误 | `RESOURCE_CARDINALITY` |
| 超时/进度停滞 | 超时计时 + 心跳 | `TIMEOUT` |
| Python 解释器/包缺失 | 启动健康检查或 runner 启动失败 | `PYTHON_ENV_ERROR` |
| 算法内部异常 | runner `result.json` / stderr | `ALGORITHM_FAILED` |
| 输出写表失败 | JDBC 异常 | `OUTPUT_WRITE_FAILED` |

错误信息必须包含实际值 vs 上限，并提示可操作项（切换 PySpark / 加过滤条件 / 减少特征列 / 显式采样）；执行详情页可提供「用 PySpark 重跑」按钮（引擎可用时）。

---

## 5. 模块与代码结构

| 模块/位置 | 职责 |
| --- | --- |
| `yak-ops-mining/yak-ops-mining-api`（新，轻量） | 算法描述符、ParamDefinition、FieldRole、Plan/Result 模型、`MiningEngine` SPI、引擎能力声明、`MiningErrorCode`、通用校验 |
| `yak-ops-mining/yak-ops-mining-engine-python`（新，V1 预装） | `MiningEngine` 的 `PYTHON` 适配器：Java 侧输入导出/结果写表、runner 进程管理、资源监控、结果解析；内置 `python/runner.py`、算法脚本与锁定依赖清单 |
| `yak-ops-mining/yak-ops-mining-engine-spark`（后期可选） | `MiningEngine` 的 `SPARK` 实现 + PySpark 作业与提交适配；默认不打入发行包 |
| `yak-ops-task-plugin/yak-ops-task-mining`（新） | `DataMiningTask extends AbstractTask`、`DataMiningTaskChannelFactory`、`MiningTaskParameters` 冻结快照、引擎注册表（ServiceLoader）、`MiningReportPublisher`；加入 `yak-ops-task-all` 与 standalone |
| `yak-ops-dao` | `entity/MiningTaskPO`、`entity/MiningExecutionPO`；`repository/mining/` 接口与实现、Mapper XML |
| `yak-ops-api` | `controller/DataMiningController`、`dto/mining`、`vo/mining`、`service/mining` 接口与实现（项目权限、任务生命周期、估算/校验、运行触发、执行查询） |
| `yak-ops-service` | `service/mining`：执行快照准备（`prepareManualExecution` / `prepareWorkflowTaskExecution` / `markWorkflowInstance` / `markTriggerFailed`，对齐 `DataQualityMonitorExecutionService`）、按 `executionNo` 查询任务参数快照、Worker 报告持久化（Master 监听器委托） |
| `yak-ops-extract-master` / `yak-ops-master` | `IDataMiningReportListener` + `DataMiningReportRequest/Ack` 及 `MiningReportListenerImpl`（`@RpcService` 接口 + Spring Bean，`MasterRpcServer` 自动发现，无需手工注册表）；**改造 `TaskExecutionContextFactory.resolveTaskParams`**：增加 `DATA_MINING` 分支（建议抽象通用任务快照解析 hook，避免像 `DATA_QUALITY` 一样硬编码堆积），按 `miningExecutionNo` 读取执行快照，或按 `miningTaskId` 创建执行/快照并注入 `miningExecutionNo` 到 `prepareParams` |
| `yak-ops-ui`（M2 工作流节点接线） | 除数据挖掘页面外，`DATA_MINING` 作为工作流节点需要：`service/workflow/task-type.ts` 标签、`task-editor.tsx` 专用编辑器（选择已有挖掘任务/跳转配置）、workflow-store 参数规范化、任务类型图标/徽标、文档标题；M1 仅隐藏工作流运行，不需要节点编辑器 |
| `yak-ops-common` / task-api | 任务类型常量 `TASK_TYPE_DATA_MINING = "DATA_MINING"`、状态与错误码枚举、审计类型等 |
| `yak-ops-dao/src/main/resources/sql` | 三套初始化 SQL 同步新增表：`yak-ops_mysql.sql`、`yak-ops_postgresql.sql`、`yak-ops_h2.sql` |
| `yak-ops-ui` | `apps/web/app/data-mining/`、`apps/web/service/data-mining/`、路由与导航、文档标题 |
| `yak-ops-agent` | `operations.yaml`、`agent-allowlist.yaml`、`pages.yaml`、`skills/data-mining/*` |
| `yak-ops-openapi` | OpenAPI 契约补充 operationId，供 Agent allowlist 校验；提交前运行 `check_agent_operations.py` |

模块依赖方向：`yak-ops-api → yak-ops-mining-api`；`yak-ops-task-mining → yak-ops-mining-api + yak-ops-mining-engine-python（runtime/shade）+ datasource-api + extract-master`；`yak-ops-service → yak-ops-dao`。API 代码只依赖 `yak-ops-mining-api`（描述符/校验/模型），不得引用 engine-python 执行类，也不得在 API 进程初始化引擎或探测 Python。

**Master 参数解析与 classpath**：`TaskExecutionContextFactory` 通过 `TaskPluginManager.getTaskChannel(taskType).parseParameters(taskParams)` 解析任务参数并调用 `getResources()`；`yak-ops-master`、`yak-ops-worker`、`yak-ops-api`、`yak-ops-standalone-server` 已依赖 `yak-ops-task-all`，把 `yak-ops-task-mining` 加入 `task-all` 后 Master/Worker 即可解析 `DATA_MINING` 参数（与 `DATA_QUALITY` 相同机制）。`task-mining` 含 `engine-python` 依赖时，必须保证引擎注册/健康检查是惰性的，仅 Worker 真正执行任务时触发，Master/API 启动与参数解析不启动 Python 进程。隐藏工作流任务参数只保存引用骨架（`miningTaskId`），`MiningTaskParameters` 需支持 `isReferenceOnly()`（骨架 `checkParameters()` 返回 true、`getResources()` 返回空；完整快照才返回输入/输出 datasource 资源；同一数据源只注册一次）。

打包注意：根 pom 已配置 shade 的 `ServicesResourceTransformer`，ServiceLoader 注册引擎插件可正确合并；`yak-ops-task-all` 与 standalone 打包内置 `yak-ops-task-mining` 及 `engine-python`，实现“预装”。

---

## 6. 数据模型设计

表名前缀统一 `t_yak_ops_`，Project 字段 `project_code`，实体放 `yak-ops-dao` 的 `entity` 包，读写走 DAO/Mapper。

### 6.1 挖掘任务表 `t_yak_ops_mining_task`

| 字段 | 类型/说明 |
| --- | --- |
| `id` | 主键 |
| `project_code` | 项目编码（所有查询强制带） |
| `name` | 任务名称（项目内唯一，服务端校验；建议唯一索引 `(project_code, name)`，对齐数据质量监控校验方式） |
| `algorithm_code` | 算法编码：`KMEANS`/`APRIORI`/`LINEAR_REGRESSION`/`DECISION_TREE`/`ISOLATION_FOREST` |
| `engine_type` | 执行引擎：`PYTHON`（默认）/`SPARK`（后期）/`AUTO`（后续） |
| `input_config` | JSON：数据源 ID、库/模式、表、字段角色（含 `keyColumns`、Apriori 输入模式）、可选过滤条件、采样/限制 |
| `params_json` | JSON：算法参数（按算法描述符校验） |
| `output_config` | JSON：输出数据源 ID、库/模式、数据集→表名映射（Apriori 的 `RULES`/`ITEMSETS`，其余 `RESULT`）、写入模式（默认 `OVERWRITE`） |
| `workflow_definition_code` | 隐藏工作流定义 code（用于触发/调度，0 表示未绑定） |
| `worker_group`、`tenant_code` | 执行任务的 Worker 组与租户（写入隐藏工作流任务定义，参照 `QualityMonitorPO`） |
| `status` | `ENABLED`/`DISABLED`（或草稿状态按现有任务模型约定） |
| `revision` | 乐观锁版本，更新时校验 |
| `last_execution_no`、`last_execution_status`、`last_run_time` | 任务列表展示用投影字段（由报告/触发流程回写；也可用关联查询，二选一并保持一致） |
| `remark`、`create_by`、`create_time`、`update_by`、`update_time` | 审计字段 |

索引：`(project_code, algorithm_code)`、`(project_code, name)`、`(workflow_definition_code)`。

### 6.2 挖掘执行表 `t_yak_ops_mining_execution`

| 字段 | 类型/说明 |
| --- | --- |
| `id` | 主键 |
| `execution_no` | 执行编号，唯一键（业务幂等/报告关联） |
| `project_code` | 项目编码 |
| `task_id` | 任务 ID（保留历史；任务删除后执行记录仍可查） |
| `task_name`、`algorithm_code` | 快照冗余，便于列表查询 |
| `engine_type`、`engine_version`、`plan_version` | 实际执行的引擎与版本、计划版本 |
| `status` | `PENDING`/`RUNNING`/`SUCCESS`/`FAILED`/`CANCELED` |
| `task_instance_id`、`workflow_instance_id` | 关联 Workflow/TaskInstance 日志 |
| `input_rows`、`output_rows`、`feature_count`、`peak_memory_mb`、`duration_ms` | 执行观测数据 |
| `params_json` | 冻结的 `MiningPlan` 快照（输出配置中的敏感信息仅存 datasourceId） |
| `result_summary_json` | 指标摘要、输出表信息、样本预览（截断）、Python 包版本等 |
| `error_code`、`error_message` | 结构化错误码与可读信息 |
| `operator`、`started_at`、`finished_at`、`create_time` | 操作人与时间 |

索引：`UNIQUE (execution_no)`、`(project_code, task_id)`、`(project_code, create_time)`、`(project_code, status)`。

### 6.3 SQL 维护

- 新表及索引同步追加到 `yak-ops-dao/src/main/resources/sql/yak-ops_mysql.sql`、`yak-ops_postgresql.sql`、`yak-ops_h2.sql`；
- 增量迁移说明记录到 `docs/data-mining/migration.md`（可参考 `docs/data-permission/migration.md` 的形式）；
- 主键、非空、唯一约束与查询索引按上述定义创建，不引入无意义索引。

---

## 7. 执行链路与调度

复用数据质量的成熟先例（`DataQualityMonitorServiceImpl` 的隐藏工作流、`DataQualityTask`、`IDataQualityReportListener`、`DataQualityExecutionReportServiceImpl`）：

1. **手动立即运行**（对齐 `DataQualityMonitorServiceImpl.runMonitor` 模式）：
   - 校验项目/任务权限与数据源归属；`MiningExecutionService.prepareManualExecution` 生成 `executionNo`，按当前任务定义冻结 `MiningPlan` 快照写入 `t_yak_ops_mining_execution.params_json`，状态 PENDING；
   - 触发隐藏工作流：`WorkflowTriggerRequest.startParamList` 注入 `miningExecutionNo=<executionNo>`；隐藏工作流任务定义的 `taskParams` 只保存引用骨架（`miningTaskId`），不作为参数事实来源；
   - 回写 `workflowInstanceId`；触发失败调用 `markTriggerFailed` 标记 FAILED 并记录原因；
   - Master 在 `TaskExecutionContextFactory.resolveTaskParams` 中处理 `DATA_MINING`（对应现有 `DATA_QUALITY` 分支；建议抽取通用快照解析 hook，避免继续叠加任务类型 if/else）：`prepareParams` 含 `miningExecutionNo` 时按 executionNo 查询执行快照作为 effective taskParams；否则按 `miningTaskId` 调用 `prepareWorkflowTaskExecution` 创建新执行与快照，并把 `miningExecutionNo` 写入 `prepareParams`；
   - Worker 执行后通过 `MiningReportPublisher` 上报 start/final（协议版本、executionNo、taskInstanceId、状态、指标、错误码、资源峰值）；Master `IDataMiningReportListener`（`@RpcService` + `MiningReportListenerImpl` Bean，由 `MasterRpcServer` 自动发现）委托 `yak-ops-service` 持久化；报告按执行状态机幂等校验并校验 execution 与 taskInstance/project 归属。
2. **任务编辑与删除**：更新任务只更新 `t_yak_ops_mining_task`（不重写隐藏工作流参数或旧快照）；每次运行由服务按最新任务配置准备新快照，历史执行快照不可变。删除任务时若存在运行中的执行记录则拒绝（对齐数据质量）；先下线并删除隐藏工作流，再删除任务配置。
3. **调度运行**：隐藏工作流是普通工作流定义（命名 `data_mining_<taskCode>`），调度复用现有 `SchedulerService`（按 `workflowDefinitionCode` 创建/更新/启停 Schedule），不新建调度器。M1 不提供界面定时配置；M2 若在挖掘任务页内置 Cron，则由任务服务代理创建/更新 Schedule 并保存调度状态。注意隐藏工作流会出现在数据开发/调度中心列表中，是否增加“隐藏/系统生成”标记或过滤是待确认产品项。
4. **工作流节点方式（M2）**：`DATA_MINING` 任务类型可作为普通任务节点被拖入数据开发 DAG，与 SQL、数据同步、数据质量任务编排；节点 `taskParams` 仅引用 `miningTaskId`，执行开始时由上述 `resolveTaskParams` 逻辑创建执行、冻结快照并注入 `miningExecutionNo`。除后端外还需前端接线：`service/workflow/task-type.ts` 标签、task-editor 专用编辑器、workflow-store 参数规范化、任务类型徽标/图标。
5. **取消**：API 触发取消 → 复用现有任务取消链路 → Worker 任务取消钩子杀 Python 子进程/取消 Spark 作业 → 清理临时目录 → 上报 CANCELED。
6. **重跑**：基于执行记录对应的任务当前配置重新生成快照并创建新 `executionNo`；历史执行记录保留；支持指定引擎重跑（如 PYTHON 失败后“用 PySpark 重跑”，需目标引擎可用且支持该算法）。
7. **日志**：直接关联 task instance 日志；执行详情展示任务日志入口。

---

## 8. API 设计

遵循 AGENTS.md：Controller 继承 `BaseController`，返回 `Result<T>`，分页用 `pageNo`/`pageSize` + `PageInfo<T>` + `checkPageParams`，复杂请求用 DTO，写操作加 `@OperatorLog`，路径统一 `/projects/{projectCode}/data-mining/...`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/projects/{projectCode}/data-mining/algorithms` | 算法目录：描述符、参数 schema、字段角色、可用引擎与能力/不可用原因 |
| GET | `/projects/{projectCode}/data-mining/algorithms/{code}` | 单算法详情（含示例与输出说明） |
| GET | `/tasks` | 挖掘任务分页列表（keyword、algorithmCode、status、pageNo、pageSize） |
| POST | `/tasks` | 新建任务（DTO：name、algorithmCode、engineType、input、params、output、remark；保存前按描述符校验） |
| GET | `/tasks/{id}` | 任务详情（含 revision、隐藏工作流信息、引擎可用性） |
| PUT | `/tasks/{id}` | 修改任务（校验 revision 乐观锁） |
| DELETE | `/tasks/{id}` | 删除任务（下线/清理隐藏工作流，按现有任务生命周期约定） |
| POST | `/tasks/validate` | 配置校验 + 有界数据量估算 + 引擎推荐（草稿，不落库；返回 errors/warnings/estimate/recommendedEngine/availableEngines 及不可用原因） |
| POST | `/tasks/{id}/run` | 立即运行（返回 executionNo / workflowInstanceId） |
| GET | `/executions` | 执行记录分页列表（taskId、status、algorithmCode、时间范围、pageNo/pageSize） |
| GET | `/executions/{executionNo}` | 执行详情（状态、指标、输出表、错误码、日志关联、实际资源数据） |
| POST | `/executions/{executionNo}/cancel` | 取消运行中的执行 |
| POST | `/executions/{executionNo}/rerun` | 重跑（可选指定 engineType） |
| GET | `/overview`（可选） | 概览统计（任务数、执行成功率、近 7 天执行等，复用现有聚合查询模式） |

调度（M2，可选）：若任务页需要内置定时配置，新增 `GET/PUT /tasks/{id}/schedule`，内部复用 `SchedulerService` 对隐藏工作流 `workflowDefinitionCode` 创建/更新/启停 Schedule；V1 不暴露该接口，调度统一由现有调度中心维护。

审计：新增 `AuditType`（`DATA_MINING_TASK_CREATE/UPDATE/DELETE/RUN/CANCEL/RERUN` 等）与 `AuditModelType.DATA_MINING`；执行运行与配置变更均记录操作日志，日志不包含数据源密码/凭证。

---

## 9. 前端设计

遵循 `yak-ops-ui/FRONTEND_RULES.md`：`app/data-mining` 拥有页面与交互状态，`service/data-mining` 拥有端点适配与类型，TanStack Query 管理服务端数据，Yak UI 公共控件，URL 保存可分享筛选/分页/选中状态。

| 路由 | 页面 | 内容 |
| --- | --- | --- |
| `/data-mining` | 概览（可选） | 任务数、最近执行、成功率、失败入口 |
| `/data-mining/algorithms` | 算法目录 | 5 张算法卡片：分类、说明、必选字段角色、参数说明、示例；一键“新建任务” |
| `/data-mining/tasks` | 任务列表 | 列表、状态、最近执行、操作（编辑/运行/删除/查看执行） |
| `/data-mining/tasks/new`、`/tasks/:id/edit` | 任务编辑 | 选择算法 → 数据源/库/表/字段角色选择（复用数据源目录接口）→ 动态参数表单 → 输出配置 → 引擎选择与估算提示 → 保存/立即运行 |
| `/data-mining/executions` | 执行列表 | 状态、算法、耗时、开始时间、操作人、筛选 |
| `/data-mining/executions/:executionNo` | 执行详情 | 状态与耗时、指标摘要、输出表信息、错误码与可操作建议、日志入口、取消/重跑/切换 PySpark 重跑 |

任务编辑页关键交互：

- 组件按算法描述符动态渲染参数表单（数值/布尔/枚举/文本/列选择等类型，带必填、默认值、范围提示）；
- 展示数据量估算与推荐引擎（绿区不展示引擎选择；黄区展示“建议 SPARK”提示与切换；红区阻断并展示原因与缩小数据建议）；
- 表单字段错误由描述符校验结果在前端就地展示；服务端保存/校验再次执行相同规则；
- 加载、空、错状态靠近使用它的数据消费者；不把失败伪装成空结果。

---

## 10. 权限、审计与数据权限

- 所有接口路径包含 `projectCode`，使用 `ProjectService` 校验项目可见/写权限；查询与写入 DAO 强制带 `project_code`，禁止跨 Project 访问数据源与任务/执行记录；
- 输入/输出数据源必须属于当前 Project（复用现有数据源归属校验）；
- 不返回数据源密码、连接凭证；`plan.json`/`params_json` 只存 datasourceId，连接信息在 Worker 运行期通过 Master 注入的资源解析；
- 所有库/表/列标识符按数据源方言转义，过滤条件复用现有只读约束；
- 写操作审计记录操作人、任务、时间与变更摘要（不记录敏感值）；
- 无 API 用户上下文的运行（定时触发、工作流节点）：`prepareWorkflowTaskExecution` 必须按任务所属 `project_code` 重新校验输入/输出数据源归属与任务状态，不能只信任历史任务定义；执行记录记录触发来源（manual/workflow/schedule）与操作人/系统身份；
- **数据权限衔接（需确认）**：V1 Worker 通过数据源连接直接读取原始表，不经过 API 查询层的数据权限列脱敏/行过滤（当前分支正在建设 data-permission）。V1 默认要求创建/运行任务的用户具备项目写权限和数据源使用权限并留审计；若产品要求挖掘读取也受数据权限策略约束，需要后续将输入读取接入统一查询网关/策略层，列为待确认事项。

---

## 11. Agent 集成

复用 `yak-ops-agent` 声明式工具注册：

- OpenAPI 契约（`yak-ops-openapi/src/main/resources/openapi/yak-ops-3.1.json`）补充所有新增接口 operationId；
- `yak-ops-agent/yak_agent/operations.yaml` 增加 data-mining 域操作（只读优先：`list_mining_algorithms`、`list_mining_tasks`、`get_mining_task`、`validate_mining_task`（校验+估算）、`list_mining_executions`、`get_mining_execution`；写操作如 `create_mining_task`、`update_mining_task`、`run_mining_task`、`cancel_mining_execution` 按现有风险分级与用户确认机制处理）；
- `agent-allowlist.yaml` 同步操作授权；`pages.yaml` 增加 `data-mining.*` 页面助手（算法目录/任务编辑/执行详情只读诊断）；`skills/data-mining/*` 补充 overview/create-task/troubleshooting 技能与 manifest；
- 提交前运行 `python3 yak-ops-openapi/scripts/check_agent_operations.py`（及现有架构检查脚本），确保 allowlist、工具注册表与 OpenAPI 三方一致。

Agent 典型场景：根据项目表结构推荐算法与参数、生成任务草稿（经用户确认后保存）、触发运行、解读 R²/混淆矩阵/异常比例/关联规则结果、解释失败错误码（如超限建议切换 PySpark）。

---

## 12. 配置项清单

| 配置键 | 默认值 | 说明 |
| --- | --- | --- |
| `yak-ops.mining.default-engine` | `PYTHON` | 默认执行引擎 |
| `yak-ops.mining.python.enabled` | `true` | 是否启用预装 Python 引擎 |
| `yak-ops.mining.python.executable` | `/opt/yak-ops/mining-venv/bin/python` | 受控 venv 解释器路径（非容器环境可覆盖） |
| `yak-ops.mining.python.max-rows` | `100000` | 单任务最大导出/读取行数默认上限 |
| `yak-ops.mining.python.max-input-bytes` | `268435456`（256MB） | 导出临时数据字节上限 |
| `yak-ops.mining.python.memory-budget-mb` | `512` | Python 子进程内存预算（监控告警/杀进程阈值） |
| `yak-ops.mining.python.default-timeout-seconds` | `600` | 默认执行超时 |
| `yak-ops.mining.python.algorithms.<code>.max-rows` 等 | 继承默认 | 按算法覆盖能力上限（如 Apriori 事务/item 基数） |
| `yak-ops.mining.spark.enabled` | `false` | 后期 Spark 引擎开关（未启用时目录不提供 SPARK） |
| `yak-ops.mining.spark.master` / `deploy-mode` / `app-resource` / `queue` / `executor` 资源 / `staging-dir` | — | 后期 PySpark 引擎配置 |

启动时校验（Worker 侧）：Worker 启动时检查解释器与依赖（`import sklearn, pandas, mlxtend`），不可用则记录明确日志并在该 Worker 标记引擎不可用（执行任务时快速失败为 `PYTHON_ENV_ERROR`），不阻止 Worker/API 启动。目录 API 不探测 Python；其引擎展示基于共享描述符与 `enabled` 配置，`yak-ops.mining.python.executable` 是 Worker 侧配置，API 节点不需要 Python 环境。

平台既有属性：`task.resource.limit.state=true` 时，隐藏工作流任务定义的 `memoryMax`/`cpuQuota` 会经 `AbstractCommandExecutor` → `ShellInterceptorBuilder` 生效（Linux 下使用 `sudo systemd-run --scope`）；容器部署需验证该路径是否可用，不可用则依赖 Python 子进程 RSS 监控、容器限制与独立 WorkerGroup 隔离。

---

## 13. 分期实施计划与验收

### M1：可验收的 V1 基础能力

- 新模块 `yak-ops-mining`（`mining-api` + `mining-engine-python`）、任务插件 `yak-ops-task-mining`、表结构与三套 SQL；
- 5 个算法描述符 + Python 实现（含预处理、指标、输出契约）+ 契约测试（描述符 vs Python 参数）；
- 任务 CRUD、参数校验、用量估算 API/UI、隐藏工作流立即运行、Worker 执行与 start/final 上报、执行记录、最小 UI（算法目录、任务编辑、执行详情）；
- Python venv 镜像构建、启动健康检查、导出/写表、资源硬限制与结构化错误码。

**验收标准**：界面配置参数可运行 5 种算法任务，结果正确写入输出表；执行记录包含指标与日志；超过 `maxRows`/内存/超时产生明确错误码与提示；镜像/standalone 部署开箱可用。

### M2：平台化完善

- 调度（定时触发）与 `DATA_MINING` 工作流节点编排；
- 输出表自动建表/写入模式完善、取消/重跑/用其他引擎重跑；
- 审计与权限细化、数据权限衔接方案确认；
- Agent operations、页面助手与技能、OpenAPI 契约与检查脚本；
- 基准测试：5 个算法在目标 Worker 规格下的行数/内存/耗时基准，固化每算法阈值。

### M3：分布式与扩展（按需）

- `yak-ops-mining-engine-spark` 可选插件（PySpark 作业、spark-submit、能力矩阵、配置与预检）；
- 分布式 PySpark 实现/补齐算法支持（特别是 Apriori 与孤立森林的版本核对）；
- `engine_type=AUTO` 自动路由策略；
- 更多算法扩展（只加描述符 + 引擎实现，不改任务模型/UI 结构）；
- 模型持久化与批量预测（如业务需要）。

### 测试计划

- Java 单测：描述符校验、参数边界、`MiningTaskParameters.checkParameters`（含 referenceOnly 骨架）、`getResources()` 输入/输出数据源注册、估算规则、错误码映射、报告状态机幂等；
- 集成测试：H2/测试数据源上的导出与输出写表、报告持久化、隐藏工作流触发与 `TaskExecutionContextFactory.resolveTaskParams` 快照解析（手动 `miningExecutionNo` 与工作流 `miningTaskId` 两条路径）、取消/超时/模拟 OOM（137/MemoryError）错误归类；
- 估算测试：大数据集使用有界探测（不执行全表 `COUNT(*)`）、统计不可得时降级为“未知”；
- Python 测试（pytest）：5 个算法在固定样例数据上的结果、边界参数、空值/类型错误、流式预检超限、输出文件与 `result.json` 契约；
- 契约测试：Java 算法描述符的 code/参数名与 Python runner 声明一致，防止漂移；
- 前端：TypeScript/构建检查与手动交互验证（表单、估算提示、错误展示与 PySpark 切换引导）。

---

## 14. 风险与待确认事项

| 事项 | 说明与建议 |
| --- | --- |
| 构建基线 | 对话确认项目目标环境为 JDK 21；当前仓库根 `pom.xml` 仍声明 Java 8 / Spring Boot 2.6.1（部署镜像为 JDK 17 / Python 3.10）。实施前先对齐分支构建基线；Python venv 依赖按镜像实际 Python 版本（3.10~3.12）锁定 |
| 数据权限联动 | Worker 直连数据源读取可能绕过 API 层行/列数据权限（当前分支 feature/data-permission-control）。V1 以项目/数据源权限 + 审计约束；是否要求挖掘读取接入数据权限策略需评审确认 |
| Python 环境一致性 | 非容器开发/离线部署需要可配置解释器与 wheelhouse；镜像构建需锁定包版本并在 CI 验证 `import sklearn, pandas, mlxtend` |
| 内存隔离能力 | 仅靠 Java 监控 RSS 为软限制；平台既有 `memoryMax`/`cpuQuota` 走 `sudo systemd-run --scope` 且受 `task.resource.limit.state` 控制，容器镜像默认无 systemd，不能假定可用；需要部署侧支持 cgroup/容器或专用 WorkerGroup 隔离，避免 Python OOM 影响 Worker JVM；落地前在目标部署形态验证 |
| 快照解析集成点 | 现 `TaskExecutionContextFactory.resolveTaskParams` 硬编码 `DATA_QUALITY`；若不新增 `DATA_MINING` 分支，则只有手动触发路径可通过 startParam 注入 executionNo，工作流节点/定时路径无法生成执行与快照。建议抽象通用任务快照解析 hook，或至少对齐数据质量分支并补集成测试 |
| 隐藏工作流可见性与调度 | 隐藏工作流是普通 workflow definition，会出现在数据开发/调度中心；M2 内置 Cron 需代理 `SchedulerService` 管理 Schedule；需确认是否加隐藏标记/过滤以及任务删除时调度清理顺序 |
| 输出写入原子性 | 覆盖写依赖目标库事务；Doris/StarRocks 等非事务数据源及 Apriori 双表输出可能出现部分写入；V1 需明确行为与重跑语义，M2 可评估 staging 表/交换表方案 |
| Windows 开发环境 | 无 `/proc`、systemd，Job Object/RSS 监控需 native 或轮询，属尽力而为；仅保证导出上限、超时 kill、清理逻辑可用，生产验证以 Linux 容器/主机为准 |
| 数据交换开销 | CSV/JSONL 临时文件在 10 万行内可接受；列类型/空值/日期小数需显式 schema；超大数据或宽表换 Parquet 或走 Spark 引擎 |
| 结果表 DDL | 不同数据源自动建表能力差异大；V1 可先要求预建表并校验列，不支持自动建表的方言明确提示，后续按方言补 DDL 编译器（可复用数据同步自动建表能力） |
| 算法覆盖（Spark） | PySpark MLlib 缺少 Apriori（仅 FPGrowth），IsolationForest 支持随 Spark 版本变化；能力矩阵必须如实声明，未实现前不对外推荐/不允许选择 |
| Python 进程安全 | 只运行内置受控脚本；临时目录权限收紧、结束后清理；不传凭证；后续如有“自定义算法”需求需单独做沙箱/代码执行安全评审 |
| 依赖与许可 | scikit-learn / pandas / numpy / mlxtend 均为 BSD 系许可，落地前核对锁定版本 LICENSE 与安全扫描；镜像体积增加约 200~300MB 需在发布文档说明 |

---

## 15. 关键决策摘要

1. **范围**：V1 只做 5 个经典算法的参数化任务（算法目录 + 挖掘任务 + 执行记录），不做 PAI/Notebook/模型平台。
2. **插件化**：算法描述符与 `MiningEngine` SPI 分离；V1 预装 `PYTHON` 引擎，后期以可选插件接入 `SPARK`（PySpark）。
3. **I/O 与计算分离**：Java 任务插件负责数据源连接/导出/结果写表；Python 子进程只处理临时文件，接收校验后的 `plan.json`。
4. **执行模型**：复用工作流/隐藏工作流 + `DATA_MINING` 任务插件 + Worker→Master RPC 上报，照数据质量先例；隐藏工作流任务参数只存 `miningTaskId` 骨架，每次执行由 `prepareManualExecution`/`prepareWorkflowTaskExecution` 冻结快照，`TaskExecutionContextFactory.resolveTaskParams` 按 `miningExecutionNo` 或 `miningTaskId` 解析 effective taskParams，并注入 `miningExecutionNo` 到 start/prepare params。
5. **引擎选择**：默认 `PYTHON`；按估算与历史执行能力判定绿/黄/红区，超限阻断或引导用户显式切换 `SPARK`；不静默切换、不静默采样、Spark 不可用不回落。
6. **资源安全**：导出上限 + Python 预检（流式）+ RSS 监控/超时 + 平台既有 `memoryMax`/cgroup/Job Object 兜底（容器环境验证可用性）+ 独立 WorkerGroup 隔离；失败产出结构化错误码与可操作提示。
7. **环境预装**：镜像构建期创建固定 venv 并锁定依赖；Worker 侧启动健康检查（API 不探测 Python）；非容器环境通过配置指定解释器；引擎初始化惰性，Master/API 参数解析不启动 Python。
8. **待确认**：构建基线对齐（JDK 21 vs 当前 pom Java 8）、数据权限是否作用于挖掘读取、内存隔离的部署形态、结果表自动建表范围、隐藏工作流是否需要在工作流/调度中心隐藏及内置 Cron 方式。

---

## 16. 深度审核修订记录（对照现有代码）

本轮审核对照了现有数据质量、任务执行、任务插件、调度与部署代码，发现并修订以下问题：

| 问题 | 代码依据 | 修订 |
| --- | --- | --- |
| 目录 API 探测 Python 位置错误 | API 与 Worker 进程/节点分离；`yak-ops-api` 虽因 `task-all` 带入插件类，但 API 进程不应执行 Python | §4.3/§12 改为 Worker 侧健康检查；目录基于共享描述符 + 配置；引擎初始化惰性，Master/API 不启动 Python |
| 遗漏任务快照解析集成点 | `TaskExecutionContextFactory.resolveTaskParams` 目前仅硬编码 `DATA_QUALITY` 分支（按 `qualityExecutionNo` 读快照，或按 `monitorId` 调 `prepareWorkflowTaskExecution` 注入 executionNo）；`TaskPluginManager.parseTaskParameters`/`getResources()` 依赖插件注册 | §5/§7 补 `DATA_MINING` 快照解析分支、`MiningTaskParameters` referenceOnly 骨架、`miningExecutionNo` 注入；建议抽通用 hook；§13 增加集成测试 |
| 隐藏工作流参数/编辑/删除语义不清 | 数据质量隐藏工作流只存骨架，实际参数每次由服务准备快照；更新监控不重写隐藏工作流；删除有运行中执行保护 | §7 明确骨架+执行快照生命周期、任务编辑/删除保护 |
| `memoryMax`/资源配额机制未说明 | `TaskDefinition.memoryMax`/`cpuQuota` → `TaskInstance` → `TaskExecutionContext` → `AbstractCommandExecutor` → `BaseLinuxShellInterceptorBuilder`；后者依赖 `sudo systemd-run --scope -p MemoryLimit/CPUQuota` 且受 `task.resource.limit.state` 开关控制；`TaskDefinitionLog` 继承支持该字段；容器镜像无 systemd | §4.6/§12 补充复用方式和限制，隐藏任务写入 `memoryMax`；容器环境回落 RSS 监控/容器限制/独立 WorkerGroup；标注 Windows 限制 |
| 预检/估算可能自身 OOM 或全表扫描 | runner 若先 pandas 读全量会先 OOM；估算若全量 `COUNT(*)` 扫描大表 | §4.2 改为流式 `csv` 预检后加载；§4.5 改为元数据 + 有界探测（`LIMIT maxRows+1`），禁止全表 count |
| 输出多数据集/行级输出缺少键列约束 | Apriori 需要规则/频繁项集两张表；行级结果需主键/业务键回写；输出表 DDL 跨方言风险大 | §4.1/§6.1 明确多数据集映射和 `keyColumns` 必选；V1 要求目标表存在并校验列，自动建表移到 M2；§14 增加非事务库部分写入风险 |
| 任务表缺运行配置/列表投影字段 | `QualityMonitorPO` 有 `workerGroup`/`tenantCode`，任务列表依赖最近执行信息 | §6.1 增加 `worker_group`、`tenant_code`、`last_execution_no/status/run_time`；名称项目内唯一 |
| 调度与工作流节点实现细节缺失 | 数据质量未内置 Schedule，隐藏工作流是普通 workflow definition，可由 `SchedulerService` 按 workflowDefinitionCode 管理；工作流节点需要 UI task editor 接线（`task-type.ts`、`task-editor.tsx`、workflow-store、badge icon） | §7/§8/§14 补充调度代理方式、隐藏工作流可见性待确认、M2 前端接线清单 |
| 进程执行与监控能力假设过强 | `AbstractCommandExecutor` 有 tenant/sudo/内存配额/日志/取消，但不暴露 Process 句柄/峰值内存；`ProcessUtils.kill` 依赖 `taskContext.processId` | §4.2 增加进程复用说明；RSS 通过 processId 读取 `/proc` 或自管 ProcessBuilder；明确取舍 |
| 无用户上下文的运行缺少数据源归属复核 | 工作流/定时触发时无 API 用户；`getResourceParameters` 按 taskParams 中 datasourceId 直接由 `processService.findDataSourceById` 组装 | §10 要求快照准备阶段按 `project_code` 重新校验任务/数据源归属，执行记录记录触发来源 |
| 接口命名不一致 | §4.5 写“估算接口”，§8 为 `/tasks/validate` | 统一为 `POST /tasks/validate`（草稿校验 + 有界估算 + 引擎推荐 + 不可用原因） |
| RPC 监听注册方式未确认 | `MasterRpcServer` 通过 `SpringServerMethodInvokerDiscovery` 自动发现实现 `@RpcService` 接口的 Bean | §5 说明新增 `@RpcService` 接口 + Master Bean 即可，无需手工注册表 |

