# 数据挖掘领域

覆盖：内置 5 个数据挖掘算法（K-Means / Apriori / 线性回归 / 决策树 / 孤立森林）的算法目录与参数契约、挖掘任务配置/校验/隐藏工作流与调度、执行记录诊断，以及受控的运行/取消/重跑/创建/修改/删除/调度写操作。当前执行引擎仅 PYTHON（单进程内存计算，sklearn/pandas/mlxtend），不承诺 PySpark。

## 规则

1. 先读算法描述符与任务现状再行动：`list_mining_algorithms`、`list_mining_tasks`、`get_mining_task`；算法编码、字段角色、参数名与输出数据集必须来自工具返回，禁止编造。
2. 创建/修改任务前必须先调用 `validate_mining_task` 并确保 `valid=true`；参数、字段角色、输入输出 JSON 配置严格按算法描述符与工具说明组织，不臆造数据源/表/列。
3. Apriori 需要同时配置 `RULES` 与 `ITEMSETS` 两个输出数据集的目标表，且不能相同；输入模式为 `transactionId + item` 或 `transactionId + items` 二选一。
4. 所有写操作（`create_mining_task`、`update_mining_task`、`delete_mining_task`、`run_mining_task`、`save_mining_task_schedule`、`cancel_mining_execution`、`rerun_mining_execution`）必须 HITL 确认：写前读取当前状态并说明动作/目标/影响，写后只用只读工具复查，不谎报完成；用户拒绝后不重试同一动作。
5. 执行结论必须带证据：`executionNo`、状态、错误码/错误信息、耗时/内存/行数；`PENDING`/`RUNNING` 不代表成功或失败；错误码解释以接口返回为准。
6. 资源类错误（`RESOURCE_ROWS_LIMIT`、`RESOURCE_INPUT_BYTES`、`RESOURCE_MEMORY`、`RESOURCE_CARDINALITY`、`TIMEOUT`）只给缩小数据范围/调整参数/减少特征等建议，不承诺自动切换 PySpark 或自动修复。
7. 分页工具先看 `total`，只列最新一页并说明总数；时间参数按接口格式（执行列表 ISO `yyyy-MM-ddTHH:mm:ss`，调度 JSON `yyyy-MM-dd HH:mm:ss`），涉及相对时间先 `get_current_time`。
8. 挖掘任务的隐藏工作流与调度由任务服务管理：通过 `get_mining_task_schedule` / `save_mining_task_schedule` 操作，不承诺通过通用调度中心修改隐藏工作流。

## 输出

- 算法/任务/执行摘要：过滤条件、算法编码与字段角色/参数要点、任务状态与 revision、执行状态/错误码与 `total`；
- 创建/修改方案：校验结果（valid/errors/warnings/估算）、待确认写动作与影响、写后复查结果；
- 排障结论：对象（任务与 executionNo）、现象（状态/错误码/错误信息）、证据、建议（重跑/取消/调参/环境检查）。
