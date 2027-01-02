# 数据挖掘（Data Mining）数据库迁移说明

## M1 表结构

M1 新增两张表，已追加到三套初始化基线：

- `yak-ops-dao/src/main/resources/sql/yak-ops_mysql.sql`
- `yak-ops-dao/src/main/resources/sql/yak-ops_postgresql.sql`
- `yak-ops-dao/src/main/resources/sql/yak-ops_h2.sql`

表清单：

- `t_yak_ops_mining_task`：挖掘任务定义。`input_config` / `params_json` / `output_config` 保存界面配置 JSON；`workflow_definition_code` 关联隐藏执行工作流；`worker_group` / `tenant_code` 为运行配置；`last_execution_*` 为任务列表投影字段。
- `t_yak_ops_mining_execution`：执行快照与结果。`execution_no` 唯一；`params_json` 保存冻结的 `MiningTaskParameters` 快照（`miningTaskId` + `MiningPlan`）；`result_summary_json` 保存指标、输出表、样本预览与资源观测；`error_code` / `error_message` 保存结构化失败信息。

索引：

- 任务：唯一 `(project_code, name)`，`(project_code, algorithm_code)`，`(workflow_definition_code)`；
- 执行：唯一 `(execution_no)`，`(project_code, task_id)`，`(project_code, create_time)`，`(project_code, status)`，`(project_code, task_instance_id)`。

## 配置与部署

- Worker 侧 Python 环境：部署镜像在 `/opt/yak-ops/mining-venv` 创建锁定依赖的 venv（`scikit-learn`、`pandas`、`numpy`、`mlxtend`，清单见 `yak-ops-mining/yak-ops-mining-engine-python/src/main/resources/mining-python/requirements-mining.txt`）。
- 默认配置写入 `yak-ops-api`、`yak-ops-master`、`yak-ops-worker`、`yak-ops-standalone-server` 的 `application.yaml`（`yak-ops.mining.*`）；非容器开发环境可覆盖 `yak-ops.mining.python.executable` 指向本地 venv 解释器。
- 系统属性/环境变量覆盖：`-Dyak-ops.mining.python.executable=...` 或 `YAK_OPS_MINING_PYTHON_EXECUTABLE`。

## 输出表自动建表（M2-03）

- 支持自动建表的方言：`MYSQL`、`MARIADB`、`DORIS`、`STARROCKS`、`OCEANBASE`、`H2`、`POSTGRESQL`、`ORACLE`、`DAMENG`、`SQLSERVER`、`AZURESQL`。Worker 在目标表不存在时根据 Python 结果 schema 生成 `CREATE TABLE`（类型映射见 `MiningSqlUtils.sqlTypeForColumn`）；其余方言要求预建表，否则返回 `OUTPUT_WRITE_FAILED` 并在 `validate` 阶段给出明确错误（若可连接输出数据源）。
- 目标表存在时校验结果列是否齐全，缺失列会列出结果所需列与类型；不会修改已有表结构。
- 保存/校验接口的 `validate` 会对输出表做存在性检查：不存在且方言支持自动建表时给出 warning，不支持时给出 error；无法连接输出数据源时给出 warning，不阻塞保存。

## 写入原子性与失败重跑语义

- **支持事务的方言（H2 / MySQL / MariaDB / PostgreSQL / Oracle / Dameng / SQLServer）**：`OVERWRITE` 在同一 JDBC 事务中执行 `DELETE FROM target` + 批量 `INSERT`；任意批次失败回滚，不留下半写入数据；`APPEND` 同样在事务内批量提交。失败重跑会重新计算并覆盖/追加。
- **Doris / StarRocks 等非事务 OLAP**：JDBC DML 非单事务语义，`OVERWRITE` 的 `DELETE + INSERT` 在中途失败时可能留下部分结果。M2 评估过 staging 表/交换表方案，但 `CREATE TABLE AS SELECT` 会丢失预建表的键/分桶/索引/属性，交换 DDL 在各版本语法差异大且缺乏事务保证，因此当前不默认启用；建议对 Doris/StarRocks 输出使用预建的 UNIQUE KEY 聚合模型表，并在失败后直接重跑任务以恢复一致结果（任务执行使用冻结快照，重跑生成新 `executionNo` 并写入相同目标表）。
- **自动建表后的首次写入**：建表与写入在同一连接中完成；事务方言下建表 DDL 自动提交，若随后写入失败，空表会保留，重跑时按正常 `OVERWRITE` 流程写入。
- 输出写入前不会修改源表；输入数据先导出到 Worker 临时目录，Python 结果写完后才打开输出连接，算法失败不会触碰输出表。

## 回滚

两张表均为新增表，不修改既有表结构；停用入口并删除任务/执行记录即可回滚业务数据。`yak-ops.mining.python.enabled=false` 可关闭 Python 引擎。
