# AgentScope 2.0.12 权限系统

Last updated: 2026-11-19

Scope: `building-blocks/permission-system/` 四篇文档（overview / permission-mode /
permission-rule / tool-check）+ `permission`、`tool` 源码核对。

## 1. 解决什么问题

权限系统拦截**每一次工具调用**，给出三种裁决之一：

```text
ALLOW（直接执行） / DENY（拒绝） / ASK（暂停，等用户确认）
```

目标：只读操作快速放行、危险操作必须确认、无人值守时不阻塞。

## 2. 三个组件

| 组件 | 职责 |
| --- | --- |
| 权限规则 | 针对具体工具/调用的 allow / deny / ask，优先级最高，可持久化 |
| 权限模式 | 全局策略，决定哪些检查生效、无人裁决时的兜底 |
| 工具内置检查 | 工具按真实输入做动态判断（只读、危险路径、工作目录） |

## 3. 决策流程

固定顺序，第一个给出裁决的决策点生效：

```text
① deny 规则              → DENY（所有模式）
② ask 规则               → ASK（DONT_ASK 下转 DENY）
③ 只读快路径              → ALLOW（按单次调用判断，如 ls 只读、rm 不是）
④ tool.check_permissions → ALLOW / DENY / ASK / PASSTHROUGH
⑤ allow 规则              → ALLOW（EXPLORE 跳过）
⑥ 模式兜底                → DEFAULT / ACCEPT_EDITS: ASK
                            EXPLORE / DONT_ASK: DENY
                            BYPASS: ALLOW
```

要点：

- 只读快路径在第 ④ 步之前，只读工具不需要自己实现权限逻辑；
- `PASSTHROUGH` 表示交回引擎继续规则/模式评估；
- 安全 ASK（`bypass_immune=True`）不能被 allow 规则静默，普通 ASK 可以；
- `ACCEPT_EDITS` 的工作目录自动放行由工具在第 ④ 步实现。

## 4. 五种模式

| 模式 | 行为 | 适用 |
| --- | --- | --- |
| `DEFAULT` | 只读自动放行；其余默认 ASK；安全 ASK 不可被 allow 规则覆盖 | 交互式默认，最安全 |
| `ACCEPT_EDITS` | DEFAULT + 工作目录内编辑/文件系统命令自动放行 | 用户在场的开发 |
| `EXPLORE` | 只读放行，修改一律 DENY；不咨询 allow 规则与工具 `check_permissions` | 只读排查/规划 |
| `BYPASS` | 跳过工具安全 ASK，deny/ask 规则是唯一护栏 | 沙箱/完全可信，**不要用于交互式 agent** |
| `DONT_ASK` | 只读 + 工作目录编辑放行；所有 ASK 转 DENY | 无人值守/计划任务 |

- 模式在 `PermissionContext` 中设置，随 `AgentState` 持久化；
- 运行时可直接切换：`agent.state.permission_context.mode = PermissionMode.EXPLORE`；
- `EXPLORE` 下 `check_permissions` 不会被调用，安全 ASK 不适用；
- `BYPASS` 按设计忽略 `bypass_immune`，deny/ask 规则是唯一护栏。

## 5. 权限规则

```python
PermissionRule(
    tool_name="Bash",
    rule_content="npm run:*",       # 匹配模式
    behavior=PermissionBehavior.ALLOW,
    source="projectSettings",
)
```

匹配语义：

| 工具 | rule_content 语义 |
| --- | --- |
| `Bash` | `COMMAND_PREFIX:*`，如 `git commit:*` |
| `Read` / `Write` / `Edit` | 对 `file_path` 做 glob，如 `src/**` |
| 其他自定义工具 | **基类只支持 `None`（工具名级规则）**；参数级匹配必须覆盖 `match_rule` |

注意：文档写"其他工具对 JSON 序列化参数精确匹配"，但源码 `ToolBase.match_rule`
只在 `rule_content is None` 时返回 `True`。`FunctionTool` 没有覆盖该方法，所以
**我们的工具只能使用工具名级规则**，除非自定义 `ToolBase`。

建议规则：

- ASK 时引擎自动生成建议规则；
- `ConfirmResult.rules` 传回即可持久化到权限引擎；
- 基类 `generate_suggestions` 生成的是**工具名级 ALLOW**（"永远允许这个工具"）；
- Bash/文件工具有更细粒度的建议（命令前缀、父目录 glob）。

## 6. 工具级检查

两个运行时接口：

- `check_read_only(tool_input)`：只读快路径，所有模式都会调用；可覆盖为输入相关判断
  （Bash 的 `ls` vs `rm`）；
- `check_permissions(tool_input, context)`：工具自己的安全分析，返回
  `PermissionDecision`。

`PermissionDecision` 支持：

| behavior | 含义 |
| --- | --- |
| `ALLOW` | 直接允许 |
| `DENY` | 直接拒绝 |
| `ASK` | 请求用户确认 |
| `PASSTHROUGH` | 交回引擎继续规则/模式评估 |

`bypass_immune` 只在 ASK 时有意义：

- DEFAULT / ACCEPT_EDITS：安全 ASK 被尊重，allow 规则不能覆盖；
- EXPLORE：不调用 `check_permissions`，不适用；
- BYPASS：**忽略**（设计如此）；
- DONT_ASK：安全 ASK 转 DENY。

内置工具的三类检查：

1. **只读判定**：复合命令（`&&`、`|`）要求每个子命令都只读；重定向 `>` 不算只读；
   带注入模式（`ls $(rm -rf /)`）不算只读；
2. **危险路径保护**：`.env`、`.ssh/`、`.gitconfig`、`~/.bashrc`、`.aws/` 等；
3. **工作目录自动放行**：ACCEPT_EDITS / DONT_ASK 下，写入类操作所有目标路径都在
   工作目录内才放行。

## 7. 与 HITL 的关系

- ASK 会附带建议规则呈现给用户；
- 用户同意 → 放行，可选持久化建议规则；之后同类调用不再询问；
- 用户拒绝 → 返回拒绝结果；
- `DONT_ASK` 下所有 ASK（含安全 ASK、ask 规则）转 DENY，适合无人值守；
- 我们的 `RequireUserConfirmEvent` 就是 ASK 在 agent 层的表现。

## 8. 对 yak-ops-agent 的结论

### 现状

- 未显式配置 `PermissionContext`，使用 **DEFAULT**；
- 只读工具 `is_read_only=True` → 第 ③ 步自动放行；
- 写/破坏性工具 `is_read_only=False`，`FunctionTool` 默认普通 ASK →
  `RequireUserConfirmEvent` → 我们的 HITL；
- `/confirm` 只回传 `approved`，没有回传 `rules`，目前不会积累 allow 规则。

### 建议

1. **给写/破坏性工具加 `bypass_immune=True`**：当前依赖普通 ASK，一旦以后引入
   allow 规则或切到 ACCEPT_EDITS，一条 allow 规则就可能静默放行写操作。
   `build_tools` 中给非只读工具传：

   ```python
   permission=PermissionDecision(
       behavior=PermissionBehavior.ASK,
       message="破坏性操作需要人工确认",
       bypass_immune=True,
   )
   ```

2. **保持 DEFAULT 模式**；`BYPASS` 永远不用；`DONT_ASK` 只适合未来的无人值守场景
   （写操作会被拒绝）。
3. **只读排查会话**可用 `EXPLORE`，但任务规划工具 `is_read_only=False`，
   在 EXPLORE 下会被拒绝。
4. **项目/租户策略**：可在创建会话时注入 deny 规则（如禁止某角色调用
   `delete_sync_task`），规则随 `AgentState` 持久化。
5. **不要给破坏性操作提供"永远允许"**；只读工具本来就走快路径，也不需要。
6. **参数级规则暂时不可用**：我们的工具是 `FunctionTool`，必须自定义
   `ToolBase.match_rule` 才能按参数 deny。
7. **审计**：现有 `session_confirm` 只记 approved；若支持规则，需要把 rule 来源
   一并记录。

## 9. 源码索引

- `agentscope/permission/_types.py` `PermissionMode` / `PermissionBehavior`
- `agentscope/permission/_context.py` `PermissionContext` / `AdditionalWorkingDirectory`
- `agentscope/permission/_rule.py` `PermissionRule`
- `agentscope/permission/_decision.py` `PermissionDecision`
- `agentscope/permission/_engine.py:77` 决策入口；`:122` DEFAULT 流程；`:219` EXPLORE
- `agentscope/tool/_base.py:266` `check_permissions`；`:298` `check_read_only`；
  `:335` `match_rule`；`:368` `generate_suggestions`
- `agentscope/tool/_adapters.py:120` `FunctionTool.check_permissions`（默认 ASK）