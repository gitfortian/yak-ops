# 数据同步领域

覆盖：同步任务定义查询/创建/修改/发布/下线/删除，执行实例查询/停止/强制成功，日志分页与全量下载，同步概览统计。

## 规则

1. 新建或修改任务前，先加载技能 `data-sync-create-task`，按其中的 `scope + intent(version=2)` 骨架构造参数；项目内没有现成任务可复制时也使用该骨架，禁止猜字段层级。发布/下线/运行/删除/停止/强制成功先加载 `data-sync-change-task`。
2. 创建/修改前必须先用 `preview_sync_task` 校验，并调用 `preflight_sync_task` 检查目标表风险，把渲染结果与预检摘要给用户看；预览不通过不要提交。当前运行环境不支持字段映射与 transform 配置（columns、projection、filter、primary-keys）。
3. 数据源 id 必须来自 `list_data_sources`，禁止从任务定义推断或猜测；database、表名和字段必须来自数据源目录工具（`list_data_sources` / `get_data_source` / `list_data_source_tables` / `list_data_source_columns`），禁止编造。同步实例状态没有 `STOP`/`READY_STOP`，被终止的实例是 `KILL`；不要把工作流状态套到同步实例上。
4. 新建任务默认离线（OFFLINE），需要发布（`publish_sync_task`）后才可被执行。
5. 修改/发布必须带任务当前 revision 作为 `expectedRevision`（乐观锁）；发布版本取 `definitionVersion`。发布前先 `preflight_sync_task`，存在 warnings 时必须向用户说明风险和警告码，用户确认后再把确认的警告码传给 `publish_sync_task`。
6. 运行任务前先 `get_sync_task` 确认 `status=ONLINE` 并取 `workflowCode`，再确认没有运行中的实例，最后调用 `run_sync_task`。
7. 删除任务、停止实例、强制成功属于破坏性操作：先说明影响，并建议更温和的替代（如下线而非删除、停止而非删除）。删除/下线前先用 `list_sync_instances` 检查 `RUNNING_EXECUTION`、`SUBMITTED_SUCCESS`、`DISPATCH`、`NEED_FAULT_TOLERANCE`；有未结束实例时不得删除，先建议等待或停止。工作流依赖血缘未接入，影响面要标注「无法评估」。
8. 排障类问题（失败原因、挂起、耗时异常）先加载技能 `data-sync-troubleshooting`；日志统一由分析脚本下载完整文件后找第一条根因，不要直接读日志正文。概览/成功率/最近执行先加载 `data-sync-overview`。
9. 任何写操作（创建/修改/发布/下线/运行/删除/停止/强制成功）成功后，必须加载 `data-sync-verify-change` 做变更后验证：给出前后状态、是否产生实例、验证结论（通过/未通过/无法验证）与下一步；强制成功必须提示数据正确性未验证，接口无法验证的数据结果不许编造。
10. 列表工具单页默认 5、最多 10：用户问“有哪些”时先看 `total`，只列最新一页并说明总数；查特定状态先传 `status` 过滤（如 RUNNING_EXECUTION/FAILURE），再翻页；不要连续翻页枚举全量，跨实例统计/趋势用 analysis 脚本。

## 全量日志与分析工具组

`run_skill_script`、`read_skill_resource` 在 `analysis` 组，默认不可见。模型侧没有日志查询工具：
日志正文只允许在分析脚本内下载和处理。

1. 单实例也要走脚本：先 `reset_tools(analysis=True)`，按 `data-sync-troubleshooting` 执行
   `analyze_failures.py`（脚本内通过 `sdk.download_task_log` 下载完整日志）；
2. 多实例、全量日志、聚合/排序/趋势：同样先激活 analysis，再按技能正文执行对应脚本；
3. 不要试图把日志正文读进上下文，也不要把原始日志贴进回答；只输出结论、证据行和实例 id；
4. 结论必须带实例 id 和证据（日志行/工具字段）；没有证据就说明缺口，不要猜。
