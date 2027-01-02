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

## 回滚

两张表均为新增表，不修改既有表结构；停用入口并删除任务/执行记录即可回滚业务数据。`yak-ops.mining.python.enabled=false` 可关闭 Python 引擎。
