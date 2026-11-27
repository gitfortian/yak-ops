# AgentScope 2.0.12 Plan（任务规划）

Last updated: 2026-11-19

Scope: `building-blocks/plan.md`（单页，无子页）+ `tool/_task/*`、
`state/_task.py`、运行时注入与权限引擎源码核对。

## 1. 范围

Planning 由 4 个内置工具 + `AgentState.tasks_context` 组成，用于把复杂请求拆成
可追踪的步骤。

**没有独立的 Plan Mode 实现**：`TaskCreate` 描述里提到 "Plan mode"，但 2.0.12
核心没有这个模式，纯属提示词引导。

## 2. 数据模型

`state/_task.py`：

```python
class Task(BaseModel):
    subject: str
    description: str
    metadata: dict[str, Any]          # 必填，无默认值
    created_at: str = <timestamp>
    state: Literal["pending", "in_progress", "completed"] = "pending"
    id: str = <generated id>          # 默认随机 id，不是数字
    owner: str | None = None
    blocks: list[str] = []            # 本任务阻塞谁
    blocked_by: list[str] = []        # 谁阻塞本任务
```

`AgentState.tasks_context.tasks` 持有列表，随 AgentState 序列化持久化；
任务不在对话 context 中，压缩不会丢任务。

与文档不一致：

1. 文档示例写 `metadata: dict[str, Any] = {}`，源码是**必填**；
2. 文档说 id 是单调数字符串；`TaskCreate` 生成 `max(已有数字 id)+1`，
   但 `Task` 默认 id 是随机值。程序化 seed 应使用数字字符串。

## 3. 四个工具

| 工具 | 作用 | 文档只读 | 实际权限 |
| --- | --- | --- | --- |
| `TaskCreate` | 追加任务，id 递增 | 否 | 永远 ALLOW |
| `TaskList` | 列出任务摘要 | 是 | 永远 ALLOW，但 `is_read_only=False` |
| `TaskGet` | 按 id 取完整任务 | 是 | 永远 ALLOW，但 `is_read_only=False` |
| `TaskUpdate` | 更新/删除任务、设置依赖 | 否 | 永远 ALLOW |

四个工具都是 `is_state_injected=True`，读写 `agent.state.tasks_context`；
`check_permissions()` 固定 ALLOW，因为只改内存状态。

### TaskCreate

- 参数：`subject`、`description`、`metadata`（可选）；
- 新任务状态固定 `pending`；
- 工具描述列出的使用场景：≥3 步的复杂任务、需要规划的任务、用户明确要 todo、
  一次给多个任务、收到新指令、开始/完成任务时；单步/琐碎/纯对话不建议；
- id 生成：只统计数字 id，`max+1`；
- 失败返回 `CreateTaskError`。

### TaskList

- 每行：`id [state] subject(owner)[blocked by ids]`；
- **按列表插入顺序输出，不排序**；
- `blocked_by` 只包含未完成的阻塞任务；
- 描述提到 "comments"，但 `Task` 没有 comments 字段。

### TaskGet

- 返回 subject、status、description、owner、blocked_by、blocks、metadata；
- 找不到返回 `TaskNotFoundError`；
- 描述同样提到不存在的 comments。

### TaskUpdate

支持 `subject`、`description`、`status`（pending/in_progress/completed/deleted）、
`owner`、`metadata`、`add_blocks`、`add_blocked_by`。

- `status="deleted"`：永久删除，并清理其他任务上的依赖边；
- `status="completed"`：从所有依赖方的 `blocked_by` 中移除本 id（解锁下游）；
- 依赖只支持新增，双向同步；**没有 remove 接口**，解除依赖只能删任务重建；
- `metadata` 合并，值为 null 删除 key；
- `subject` 用 truthy 判断，空字符串不更新；`description` 用 `is not None`，可清空；
- **状态流转不校验**，可任意跳转；
- 完成时追加提示让模型调用 `TaskList`。

## 4. 生命周期与依赖

```text
pending → in_progress → completed
   └── 任意状态 → deleted（硬删除）
```

- `blocks` / `blocked_by` 对称维护；完成一个任务会解锁下游；
- **依赖只是 advisory**：没有硬约束阻止执行被阻塞任务，也不会自动改状态；
- 删除任务会清理其他任务上的边；
- 没有强制"开始前必须 in_progress"的校验。

## 5. 运行时提醒

`_inject_runtime_state`（`agent/_agent.py:1450+`）会把任务状态纳入运行时注入：

- 统计 pending / in_progress 数量；
- 存在未完成任务且模型"不知道"时注入：
  ```text
  <tasks>You have X in-progress tasks and Y pending tasks.
  Use `TaskList` to view them if you don't know.</tasks>
  ```
- "知道"的判定：上下文出现过 TaskCreate / TaskGet / TaskList / TaskUpdate 调用，
  或出现过带 `<tasks>` 的注入；
- 压缩把任务工具调用压掉后，提醒会重新出现；
- 工具名可在 `InjectionConfig.task_tool_names` 配置。

即：**任务本身在 AgentState 里不会丢，但模型是否意识到任务靠注入恢复**。

## 6. 文档 vs 源码差异

| 项 | 文档 | 源码事实 |
| --- | --- | --- |
| `metadata` | 示例有默认 `{}` | 必填，无默认值 |
| TaskList/TaskGet 只读 | 标为只读 | `_TaskToolBase.is_read_only=False`；EXPLORE 模式下会被 DENY |
| Plan Mode | TaskCreate 描述提到 | 2.0.12 没有内置 plan mode |
| comments | 工具描述提到 | Task 无 comments 字段 |
| 依赖解除 | 未说明 | 只能新增，不能移除 |
| 状态校验 | 描述为线性流转 | 不校验，可任意跳转 |

EXPLORE 模式：权限引擎只走只读快路径，不调用 `check_permissions`；任务工具
`is_read_only=False`，所以 `TaskList`/`TaskGet` 也会被拒绝。**EXPLORE 模式下规划功能整体不可用。**

## 7. 对 yak-ops-agent 的结论

现状：没有注册四个任务工具，复杂流程靠 system prompt 的工作规范约束。

引入价值：

- 多步写流程（create → preview → publish → verify）和跨实例排障可显式跟踪进度；
- 任务状态在 AgentState 中，重启和压缩都不丢；
- AgentScope 自己的 Agent as Service 默认始终开启这四个工具
  （`app/_service/_toolkit.py:165`）。

成本与风险：

| 项 | 影响 |
| --- | --- |
| 工具 schema | 4 个工具，TaskCreate/TaskUpdate 描述很长，明显增加上下文 token |
| 无 SSE 事件 | 任务变化不会推给前端；展示进度需额外 API/事件 |
| 状态持久化 | tasks_context 进 AgentState；任务描述可能含业务信息 |
| 依赖 advisory | 不能当硬约束，写操作安全仍靠 HITL 和权限 |
| EXPLORE 模式 | 任务工具会被 DENY |
| 提示词引导 | 需要说明"≥3 步/多任务使用，简单查询不用" |

建议：

1. 若要引入，先小范围验证：注册四个工具 + system prompt 加使用规则，
   测量 schema token 增量；
2. 任务工具放 `basic` 组（跨领域通用）；
3. 前端若展示进度，新增 `GET /agent/sessions/{sid}/tasks` 或 SSE 事件；
4. 不要用 EXPLORE 模式搭配任务工具；
5. token 成本不可接受时，保持 system prompt 工作流即可。

## 8. 源码索引

- `agentscope/state/_task.py` Task 模型
- `agentscope/state/_state.py` `TaskContext` / `AgentState.tasks_context`
- `agentscope/tool/_task/_create_task.py`
- `agentscope/tool/_task/_list_task.py`
- `agentscope/tool/_task/_get_task.py`
- `agentscope/tool/_task/_update_task.py`
- `agentscope/tool/_task/_task_tool_base.py`
- `agentscope/agent/_agent.py:1450+` 任务提醒注入
- `agentscope/agent/_config.py:355` `task_tool_names`
- `agentscope/app/_service/_toolkit.py:165` 服务默认注册规划工具