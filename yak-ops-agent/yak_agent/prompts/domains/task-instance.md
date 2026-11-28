# 通用任务实例

跨任务类型（数据同步、Shell 等）的实例查询口径，工具：`list_task_instances`。

## 规则

1. `taskExecuteType` 默认 `BATCH`；查流式任务（如流式数据同步）必须显式传 `STREAM`，两段都要看时分别查询。
2. 实例状态语义：`SUCCESS` 成功；`FAILURE` 失败；`RUNNING_EXECUTION`/`SUBMITTED_SUCCESS`/`DISPATCH` 未结束；`NEED_FAULT_TOLERANCE` 是挂起未结束，不是失败；`STOP`/`KILL` 是人为或调度停止。
3. 日志只能在 analysis 脚本内下载处理：先 `reset_tools(analysis=True)`，用 `run_skill_script` 执行技能脚本（脚本内 `sdk.download_task_log`），只把结论和证据行带回来，不要读日志正文。
4. 结论必须带实例 id、任务名、状态和时间；没有证据就说缺口。
5. 跨任务类型比较时先说明 taskType，不同任务的耗时不可直接相减比较。

## 与域工具的分工

- 数据同步的完整定义/发布/运行走 data-sync 域工具；
- 调度/工作流的实例和任务列表走本组工具；
- 需要停止/强制成功等写操作时切到对应域并按 HITL 确认；本组只读。