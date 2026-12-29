---
name: data-sync-change-task
description: 数据同步任务修改与生命周期操作手册——修改定义、发布/下线、运行、删除、停止实例、强制成功的前置条件、乐观锁、影响说明与红线。用户要改任务、发布、下线、运行或删除任务时使用。
---

# 修改与生命周期操作

## 适用场景

修改任务定义、发布/下线、手动运行、删除任务、停止实例、强制成功。

## 通用前置

- `get_sync_task(task_code)` 取 `revision`、`definitionVersion`、`status`、`workflowCode`；
- 修改参数先 `preview_sync_task`；
- `update_sync_task` / `publish_sync_task` 必须带当前 `revision` 作为 `expectedRevision`；
- 所有写操作 HITL 确认；执行前说明影响。

## 变更前影响检查（S3 最小版）

删除、下线、停止前先检查运行态，避免影响正在执行的同步：

1. `list_sync_instances(status=RUNNING_EXECUTION, page_size=10)`，`total>0` 即视为有运行中实例；
2. 再分别查 `SUBMITTED_SUCCESS`、`DISPATCH`、`NEED_FAULT_TOLERANCE`（同样看 `total`）；
3. 有未结束实例时：
   - **删除**：不要删除，先说明实例 id/状态，建议等待结束或先停止；
   - **下线**：说明只停止新的调度，已在运行的实例不受影响；
4. 工作流依赖血缘当前未接入：用户问下游影响时，明确写「工作流依赖未接入，无法评估」，不要编造影响面。

## 操作

### 修改定义 `update_sync_task`

`get_sync_task` → 修改 `parameters` → `preview_sync_task` → `update_sync_task(task_code, parameters_json, expected_revision)`。

### 发布 `publish_sync_task`

确认 `status=OFFLINE`；`version` 用当前 `definitionVersion`，`expected_revision` 用当前 `revision`。发布前先 `preflight_sync_task`；若有 warnings，向用户展示目标表风险与警告码，确认后把 `acknowledged_warning_codes` 传入 `publish_sync_task`。

### 下线 `unpublish_sync_task`

先按「变更前影响检查」确认运行中实例；只停止新的调度执行，比删除温和；用户想「停用」时优先建议本操作。

### 手动运行 `run_sync_task`

确认 `status=ONLINE`、取 `workflowCode`、确认没有运行中的执行实例；有运行中实例时先停止。

### 删除 `delete_sync_task`

先按「变更前影响检查」确认没有未结束实例；不可恢复。再说明影响并建议 `unpublish_sync_task`；确认后再执行。

### 停止实例 `stop_task_instance`

先 `get_sync_instance_detail` 确认实例处于运行态；停止后说明数据可能不完整。

### 强制成功 `force_success_task_instance`

只在确认数据实际无误时使用（会把失败标成功）；不建议用来掩盖真实失败。

## 执行后验证（强制）

每个写操作成功后加载技能 `data-sync-verify-change`，按验证矩阵取当前状态：

- 发布 → `get_sync_task` 确认 `ONLINE`，`list_sync_instances(task_code)` 看是否有异常实例；
- 运行 / 重跑 → 看是否出现新实例、状态与耗时；
- 停止 / 强制成功 → `get_sync_instance_detail` 对比前后状态；强制成功必须提示数据正确性未验证；
- 删除 / 下线 → 确认任务不可见或离线，并说明影响。

## 输出

操作类型、taskCode / instanceId、操作前后状态、影响、验证结论
（通过 / 未通过 / 无法验证），以及下一步或回滚建议。

## 反例

- ❌ 不带 `revision` 或用过期 revision 提交；
- ❌ 删除前不检查运行中实例、不提示不可恢复；
- ❌ 对运行中实例直接删除任务；
- ❌ 用强制成功代替真正的修复。

## 红线

- 破坏性操作先说明影响，并建议较温和的替代（下线而非删除、停止而非删除）；
- 写操作被拒绝时不要重试同一操作。