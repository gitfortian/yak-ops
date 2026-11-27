# Agent 开发纪律

Last updated: 2026-11-23

Scope: `yak-ops-agent`。本文件是长期工作约定，优先级高于个人习惯；除非用户明确
要求例外，否则必须遵守。

## 1. 只改 Agent 后端代码

允许修改：

- `yak-ops-agent/yak_agent/**`：Agent 服务、工具、PTC、service、API；
- `yak-ops-agent/tests/**`、`yak-ops-agent/smoke/**`：后端测试与验收脚本；
- `yak-ops-agent/pyproject.toml`、`.env.example`、`README.md`：后端配置与
  代码相邻说明；
- `yak-ops-agent/docs/**`：本地设计文档，仍按“只本地、不提交”执行。

禁止修改：

- `yak-ops-ui/**` 下的任何文件，包括但不限于：
  - `apps/web/agent-proxy.ts`
  - `apps/web/service/data-agent/**`
  - `apps/web/app/data-agent/**`
  - `apps/web/hooks/useDataAgentConversation.ts`
  - `apps/web/service/http/**`
  - `yak-ops-ui/tests/**`
- `yak-ops-api/**`、`yak-ops-dao/**`、`yak-ops-common/**` 等 Java 模块，
  除非用户明确要求。

前端代码由前端同事维护。后端发现前端需要适配时，**只声明，不落地**。

## 2. 前端适配只在 PR 里声明

如果后端契约变化会影响前端（header、SSE 事件、错误码、成功响应结构、路由、
会话恢复等），在 PR 描述中新增固定小节：

```markdown
## 前端适配

- 文件：
- 改动：
- 契约：
- 原因：
- 验收：
```

要求：

1. **文件**写具体路径，不写“前端处理一下”；
2. **契约**写清楚 header 名、事件名、字段名、状态码、示例 payload；
3. **验收**写可执行的检查，例如“页面刷新后仍能收到 tool_result”；
4. 没有前端改动时写“无”。

示例：

```markdown
## 前端适配

- 文件：`yak-ops-ui/apps/web/agent-proxy.ts`
- 改动：转发 `X-Yak-Workspace-Id` 和 `X-Yak-User-Id`
- 契约：`/agent/sessions*` 缺少任一 header 返回 401 `{"detail":"..."}`
- 原因：后端按工作空间隔离会话，每个请求都需要当前 workspace
- 验收：登录后切换工作空间，Data Agent 请求不再 401
```

不要为了让页面跑通而在后端伪造缺失的 header、放宽鉴权或吞掉错误。

## 3. PR 与提交

- **不主动创建 PR**。只有用户明确说“提交 / 提 PR / 更新 PR”时才创建或更新；
  否则只做本地改动并报告状态。
- PR 只包含后端代码、后端测试和必要配置；不得混入前端代码。
- 设计文档（`docs/**`）只保留本地，不提交、不推送；README 属于代码相邻
  说明，可以随代码提交。
- 提交信息按 `fix(agent):`、`refactor(agent):`、`test(agent):` 等前缀。

## 4. 发现跨边界问题时的处理

| 情况 | 动作 |
| --- | --- |
| 后端 bug | 在 agent 后端范围内修复并补测试 |
| 前端 bug / 前端测试失败 | 报告文件、行号、复现条件；不修改前端 |
| 前端需要新 header / 事件 / 错误码 | 后端实现契约，PR 中写“前端适配” |
| 前端测试因环境失败（CRLF、Node 版本等） | 报告原因；不通过改产品代码绕过 |
| 需要改 Java 平台 | 先说明原因和影响，等用户明确授权 |

## 5. 验证纪律

- 后端改动必须跑：
  ```bash
  cd yak-ops-agent
  .venv/Scripts/python -m unittest discover -s tests -q
  .venv/Scripts/python -m ruff check yak_agent tests smoke
  .venv/Scripts/python -m ruff format --check yak_agent tests smoke
  ```
- 前端测试只用于诊断，不为了“让测试变绿”去改前端。
- 如果前端失败是环境问题（如 Windows CRLF），在报告中说明，不把它当成后端
  回归，也不擅自改前端断言。

## 6. 例外

- 用户明确要求修改前端或 Java 平台时，可以例外；在 PR 中注明这是用户授权的
  跨边界改动。
- 不确定是否属于前端范围时，先问，不要先改。

## 7. 完成定义

一次后端任务完成，至少满足：

- [ ] 改动只在 agent 后端范围内；
- [ ] 后端测试通过；
- [ ] ruff check / format 通过；
- [ ] 如果影响前端，PR 描述里有“前端适配”小节；
- [ ] 大功能方案附 Dify 源码 `文件:行号` 对照与采纳/不采纳结论；
- [ ] 没有主动创建未获授权的 PR；
- [ ] 设计文档仍只保留本地。

## 8. 任务完成汇报

每个需求处理完，用一段简洁的话收尾，固定回答四件事：

1. **这次做了什么**：改了哪些文件、加了什么校验/接口/测试；
2. **达到什么效果**：行为或契约上发生了什么变化；
3. **解决了什么问题**：对应哪个风险、缺陷或联调阻塞；
4. **不做会有什么问题**：不修时的具体后果（数据错误、会话卡死、
   前端无法恢复等）。

要求：

- 一段话，不分点罗列成小作文；必要时再加测试结果；
- 只讲本轮真实改动，不重复历史已完成项；
- 没有实际验证过的结论不写，测试失败要如实说明。

## 9. 大功能方案必须先对照 Dify 源码

任何“大功能”方案（会话生命周期、SSE/事件流、中断与 HITL、消息历史、
记忆、工具与工作区、多副本/队列、任务管线等），必须先读 Dify 的对应
源码，再写方案。**禁止只查官方文档、博客或凭记忆下结论。**

### 9.1 强制流程

1. 在本地 Dify 源码里定位对应功能（路径见
   [DIFY-REFERENCE.md](DIFY-REFERENCE.md)）；
2. 读实现与调用链，记录 `文件:行号` 证据；
3. 方案里写“采纳 / 不采纳”表，并说明原因（栈不匹配、许可证、
   复杂度、单进程限制等）；
4. 能直接复用的成熟实现优先复用；不能直接复用的，借鉴其结构、
   状态机、接口形状和失败处理；
5. 在 PR/方案里注明 Dify 的 commit SHA，保证可复查。

### 9.2 证据要求

- 每条“Dify 是这么做的”结论必须附源码 `文件:行号`；
- 不能只贴文档链接或仓库首页；
- 二手结论（博客、总结文）只能用于找线索，不能作为方案依据；
- 源码更新后，证据行号会漂移：每次大功能开始前重新拉取并核对。

### 9.3 复用与许可证

- 设计思路、状态机、接口形状可以自由借鉴；
- 直接复制代码前必须确认许可证与依赖可移植性；Dify 采用
  Apache-2.0 **附加条款**（多租户 SaaS、品牌标识等有限制），
  不能整段搬运，也不能把 Dify 的依赖带进来；
- 如果确实复制了片段，必须保留来源、commit 与许可证说明，
  并在 PR 中单独声明。

### 9.4 禁止事项

- 不读源码就写“参考 Dify”；
- 把“Dify 应该会……”当成事实；
- 只写“借鉴 Dify”却没有具体文件、行号、采纳/不采纳结论；
- 为了显得“成熟”硬套 Dify 的 Redis/DB/Celery 架构到单进程 agent。

### 9.5 参考索引

- 源码位置、commit、功能到文件的映射：
  [DIFY-REFERENCE.md](DIFY-REFERENCE.md)
- 已完成示例：`archive/session-lifecycle.md` 第 16 节