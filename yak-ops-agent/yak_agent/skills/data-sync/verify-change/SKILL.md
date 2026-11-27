---
name: data-sync-verify-change
description: 数据同步变更后验证手册——新建/修改/发布/下线/运行/停止/删除后的状态、新实例、前后对比与回滚建议；接口无法验证的数据结果必须明确标注。写操作执行成功后使用。
---

# 数据同步变更后验证

## 适用场景

刚执行完 create / update / publish / unpublish / run / stop / force / delete 之一，
需要回答「生效了吗、有没有新实例、成功了吗、要不要回滚」。

## 通用步骤

1. 记录变更前状态；动作前没有取到就明确说「未取到变更前状态」，不要补猜。
2. 变更后用只读工具取当前状态。
3. 按动作的判定标准给「通过 / 未通过 / 无法验证」。
4. 输出：结论 → 前后对比 → 证据（对象 id + 字段）→ 下一步/回滚建议。

## 验证矩阵

| 动作 | 检查 | 通过标准 | 未通过 / 无法验证时 |
| --- | --- | --- | --- |
| 新建 `create_sync_task` | `get_sync_task` + `list_sync_instances(task_code)` | 任务可读、状态 OFFLINE、参数与预期一致；有新实例且成功 | 没有实例说明「尚未运行」，不等于失败 |
| 修改 `update_sync_task` | `get_sync_task` | revision 增加，参数与预期一致 | revision 未变说明写入未生效 |
| 发布 `publish_sync_task` | `get_sync_task` + `list_sync_instances(task_code)` | `status=ONLINE`；没有异常运行中实例 | 仍 OFFLINE 说明发布失败；有失败实例转 troubleshooting |
| 下线 `unpublish_sync_task` | `get_sync_task` + `list_sync_instances` | `status=OFFLINE`；运行中实例的情况要说清 | 仍有运行中实例时提示那是下线前已触发的执行 |
| 运行 `run_sync_task` | `list_sync_instances(task_code)` 最新一条 | 出现新实例且状态正常推进；结束则给耗时 | 没有新实例说明触发失败；失败实例转 troubleshooting |
| 停止 `stop_task_instance` | `get_sync_instance_detail` | 状态 STOP / KILL，`endTime` 有值 | 仍 RUNNING 说明停止未生效 |
| 强制成功 `force_success_task_instance` | `get_sync_instance_detail` | 状态 SUCCESS | **必须提示：状态被改写，数据正确性未验证**，需人工核对目标表 |
| 删除 `delete_sync_task` | `list_sync_tasks` / `get_sync_task` | 任务不再出现 | 删除不可恢复；仍在说明未生效 |
| 补数 / 重跑 | 新实例状态 + 目标表数据 | 实例成功；目标表行数/分区可核对 | 当前 API 读不到目标表：明确「无法验证」并给人工对账步骤 |

## 异步动作

运行、停止、重跑依赖调度器，状态可能不会立刻变化：

1. 第一次验证没变化时，说明「操作已提交，状态待刷新」，并给出建议重查时间；
2. 不要因为一次没变就判失败，更不要重复提交同一个写操作；
3. 超过合理时间（约 1–2 分钟）仍未变化，再按未通过处理，给人工检查步骤。

## 输出格式

```text
结论：通过 / 未通过 / 无法验证（一句话）
前后对比：<对象 id> <字段> 变更前 → 变更后
证据：任务 status / 实例 id / 状态 / 耗时 / 日志行（如引用）
下一步：运行 / 重跑 / 回滚 / 人工核对（写操作标注「需确认」）
```

## 反例

- ❌ 只看任务状态，不看是否产生实例；
- ❌ 把 `force_success_task_instance` 的 SUCCESS 当作数据正确；
- ❌ 没有新实例就宣称「运行成功」；
- ❌ 目标表数据读不到时编造行数或跳过验证；
- ❌ 删除后不说明不可恢复。

## 边界

- 失败根因分析 → `data-sync-troubleshooting`；
- 概览 / 统计 → `data-sync-overview`；
- 验证只读；需要重跑、停止时回到 `data-sync-change-task`，走 HITL 确认。