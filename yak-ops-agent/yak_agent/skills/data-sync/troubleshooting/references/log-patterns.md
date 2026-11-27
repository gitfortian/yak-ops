# 常见根因模式

先取 `Caused by` 链的第一条，再按下面的模式分类；表层 `ERROR` 只作为补充证据。

| 模式 | 典型日志 | 含义 | 处置建议 |
| --- | --- | --- | --- |
| 唯一约束冲突 | `duplicate key value violates unique constraint` / `Duplicate entry ... for key` | 目标表主键/唯一键冲突 | 改用 upsert、去重或调整主键 |
| Flink CDC 作业失败 | `Flink CDC job execution failed` | 表层报错，必须继续看 `Caused by` | 按下游根因处理，不要停在这一层 |
| 连接失败/超时 | `Connection refused` / `Communications link failure` / `timeout` | 数据源不可达或账号失效 | 检查网络、白名单、账号与连接数 |
| checkpoint 失败 | `Checkpoint expired` / `checkpoint ... failed` | 状态后端或反压问题 | 看 Flink 侧日志，调 checkpoint 间隔/并行度 |
| 数据倾斜 | `skew` / 单 subtask 长时间不结束 | 分布不均 | 调整分片键或并行度 |

## 快速自查

- 根因行是否来自**第一条** `Caused by`，而不是最外层 `ERROR`；
- 证据是否带实例 id、任务名、时间；
- 是否已确认 `endTime` 为空（`NEED_FAULT_TOLERANCE` 属于挂起，不是失败）；
- 多实例是否命中同一模式，还是各自不同。