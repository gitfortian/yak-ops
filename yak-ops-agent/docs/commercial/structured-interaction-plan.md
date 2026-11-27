# 商业版预研：Agent 结构化交互（Generative UI / 交互式卡片）

> **已由 [structured-interaction-v2-plan.md](structured-interaction-v2-plan.md) 细化并取代。**
> 本文保留为背景与业界对照；具体协议、状态机、block 契约和实现计划以 v2 为准。

Status: 商业版预研（开源版不实施）

Scope: 先解决“通过 Agent 创建数据同步任务”这类多决策表单；后续扩展到平台各模块。

Last updated: 2026-11-23

> **边界**：开源版只保留当前聊天式交互，不实现本文方案。本文作为商业版
> 结构化交互/Generative UI 的设计输入。

## 1. 问题与目标

### 1.1 现状

创建数据同步任务时，Agent 用一段自然语言列出 5 项决策：

- 任务名称；
- 源端数据源；
- 同步范围（单表/多表/整库）；
- 目标端；
- 运行模式（BATCH/STREAMING）。

用户只能再用自然语言回一句“mysql 到 mysql 单表 batch”，然后 Agent 再解析、
再追问。问题：

- 用户要读长文、自己总结，认知负担高；
- 模型要把自由文本解析成结构化参数，容易漏项/歧义；
- 选项（数据源 ID、表名、模板）靠模型复述，容易幻觉；
- 每一步都靠聊天轮次推进，任务创建轮次多、耗时长；
- 前端无法做校验、默认值、联动和预览。

### 1.2 目标

把交互升级为：

```text
Agent 发出 DecisionRequest（结构化表单/卡片）
  → 前端渲染选择器、输入框、表选择器
  → 用户点选/填写，提交结构化 values
  → Agent 收到结构化结果，继续预览/创建
```

要求：

- 选项来自平台真实数据，不由模型编造；
- 支持默认值、模板、联动、校验、高级选项折叠；
- 写操作仍然保留最终 HITL 确认；
- 交互可刷新恢复、可中断、可审计；
- 前端只渲染受控组件，不执行模型生成的任意 HTML/JS。

---

## 2. 业界规范与项目

### 2.1 MCP Elicitation：最简单的结构化请求

MCP 的 elicitation 是“服务端请求客户端向用户收集结构化输入”的标准：

- 请求：`elicitation/create`；
- 参数：`message` + `requestedSchema`；
- `requestedSchema` 是**受限 JSON Schema**：只允许顶层 primitive 属性，
  不支持嵌套对象/数组；
- 响应：`action: "accept" | "decline" | "cancel"`；
- `content` 只在 accept 时出现，值是 `string | number | boolean`。

依据：MCP schema `schema/2025-06-18/schema.ts:1456-1565`。

**适合**：文本、数字、布尔、单选枚举这类简单表单。  
**不适合**：多选表、可搜索表选择器、嵌套参数、复杂向导。

### 2.2 MCP Apps / MCP-UI：工具返回可交互 UI

MCP Apps 让工具声明一个 `ui://` 资源：

- 工具返回 `ui://` 资源，host 在 sandboxed iframe 中渲染；
- host 把工具结果通过通知传给 UI；
- UI 可以通过 host 调用其他工具，把用户动作送回 Agent；
- 使用 `postMessage` 作为底层通道；
- 支持 React/Vue/Svelte/vanilla 等模板。

依据：`github.com/modelcontextprotocol/ext-apps` README。

**适合**：复杂表格选择、图表、画布、富交互。  
**代价**：需要 iframe 沙箱、CSP、消息桥、前端组件治理；比表单重。

### 2.3 A2UI：Agent 只发声明式 UI，不生成代码

A2UI 是“agent-to-user interface”协议：

- Agent 发送声明式 JSON 消息（如 `createSurface`、`Card`、`Text`、`Button`）；
- 宿主只允许 Agent 使用**已注册的组件目录**（Card / ChoiceChip / DatePicker / Button 等）；
- 使用两向绑定，不发送可执行代码；
- 任意 HTML/JS 只能放在 sandboxed iframe；
- 提供 React/Lit/Angular/Flutter/SwiftUI/Compose 渲染器。

依据：`a2ui.org`。

**适合**：既要“Agent 动态组织界面”，又要保持设计系统/安全边界。  
**对我们的启示**：不要走“模型生成任意 HTML”的路线，走“受控组件目录 + 声明式 schema”。

### 2.4 AG-UI：Agent 与前端的交互协议

AG-UI 标准化 Agent 与用户界面的连接：

- 事件式、双向；
- 支持消息流、工具调用、共享状态 `state delta`、中断/恢复；
- Generative UI 分两类：
  - **static**：Agent 输出稳定类型的组件，由应用控制渲染；
  - **declarative**：Agent 提议 UI 树和约束，应用校验后再挂载；
- 支持前端工具调用、后端工具结果渲染、子 Agent。

依据：`docs.ag-ui.com`。

**对我们的启示**：事件名和状态可以借鉴 AG-UI，但不一定要引入完整协议；我们已有 SSE + EventLog，可以定义自己的事件子集。

### 2.5 LangChain Agent Inbox：结构化 HITL 的参考实现

Agent Inbox 用类型化 interrupt 做人工审批：

- `HumanInterrupt`：
  - `action_request: { action, args }`；
  - `config: { allow_ignore, allow_respond, allow_edit, allow_accept }`；
  - `description`；
- `HumanResponse`：
  - `type: "accept" | "ignore" | "response" | "edit"`；
  - `args`：`null | string | ActionRequest`；
- UI 渲染 action 名称、参数、markdown 描述；
- Agent 用 `interrupt()` 暂停，前端提交后从暂停点恢复。

依据：`github.com/langchain-ai/agent-inbox`。

**对我们的启示**：`accept/edit/respond/ignore` 是很好的通用动作集合；我们可以扩展成
`accept/decline/cancel/edit`，并把“编辑”映射为表单值修改。

### 2.6 Vercel AI SDK：工具结果映射成 React 组件

AI SDK 的 Generative UI 模式：

- 工具用 `createTool` 定义 `description`、`inputSchema`、`execute`；
- 服务端 `streamText`；
- 客户端 `useChat` 遍历 `parts`：
  - `text` → 文本；
  - `tool-xxx` → 根据 `state` 渲染组件；
- 工具返回值直接作为组件 props。

依据：`ai-sdk.dev/docs/ai-sdk-ui/generative-user-interfaces`。

**适合**：React/Next 前端快速实现“工具结果卡片”。  
**局限**：不是跨客户端协议；组件交互回传需要自己设计。

### 2.7 ZCode / Claude Code 的 AskUserQuestion

ZCode 这类 coding agent 内置了结构化提问工具，模式是：

- 一次最多 4 个问题；
- 每个问题 2–4 个选项；
- 支持 `multiSelect`；
- 支持 preview（例如两个方案并排对比）；
- 用户选择后以结构化结果返回，继续执行。

这证明：**Agent 侧只需要一个“提问工具 + 结构化返回”**，前端负责渲染。

### 2.8 Magentic-UI

Magentic-UI/MagenticLite 的公开说明强调：

- 关键动作前暂停，让用户批准；
- 用户可以 steer、approve、take over；
- 浏览器操作在 VM 沙箱里执行。

UX 上值得借鉴：**审批卡 + 可接管 + 沙箱边界**。

---

## 3. 对照表

| 方案 | 交互能力 | 安全边界 | 前端成本 | 适合场景 |
| --- | --- | --- | --- | --- |
| MCP Elicitation | 简单 form/单选/布尔/数字 | 受限 schema | 低 | 名称、单选、开关 |
| MCP Apps | 任意富 UI（iframe） | iframe 沙箱 + host 桥 | 高 | 表选择、复杂向导、图表 |
| A2UI | 受控组件目录 + 声明式 JSON | 只能使用注册组件 | 中 | 平台级 Generative UI |
| AG-UI | 事件/状态/中断 | 由应用控制 | 中 | 自建 Agent 前端协议 |
| Agent Inbox | accept/edit/respond/ignore | 结构化 interrupt | 中 | 审批/HITL |
| Vercel AI SDK | 工具结果 → React 组件 | 应用控制 | 低（React） | 产品内工具卡片 |
| AskUserQuestion | 选择题/多选/preview | 宿主控制 | 低 | 快速决策 |

**结论**：

- 不要一上来做 MCP Apps 那种 iframe 富 UI；
- 先用 **受限 schema + 受控组件目录**（A2UI 思路 + MCP Elicitation 的简单性）；
- 事件/暂停/恢复复用我们现有 SSE/EventLog/HITL；
- 后续需要外部客户端时，再做 MCP Apps/AG-UI 适配。

---

## 4. 推荐架构

### 4.1 内部协议：DecisionRequest v1

不要让模型自由生成 HTML。定义一个受控结构：

```json
{
  "interactionId": "itx_123",
  "kind": "form",
  "title": "创建数据同步任务",
  "description": "先选择模板和同步范围，提交后生成预览。",
  "fields": [
    {
      "name": "name",
      "type": "text",
      "label": "任务名称",
      "required": true,
      "placeholder": "项目内唯一"
    },
    {
      "name": "templateId",
      "type": "select",
      "label": "创建模板",
      "optionsSource": "sync_templates",
      "default": "single_table_batch"
    },
    {
      "name": "sourceId",
      "type": "select",
      "label": "源端数据源",
      "optionsSource": "datasources",
      "required": true
    },
    {
      "name": "targetId",
      "type": "select",
      "label": "目标端数据源",
      "optionsSource": "datasources",
      "default": "3"
    },
    {
      "name": "tables",
      "type": "table_picker",
      "label": "同步表",
      "multiple": true,
      "optionsSource": "source_tables",
      "dependsOn": ["sourceId"]
    },
    {
      "name": "mode",
      "type": "radio",
      "label": "运行模式",
      "options": [
        {"value": "batch", "label": "离线全量 BATCH"},
        {"value": "streaming", "label": "实时增量 STREAMING"}
      ],
      "default": "batch"
    }
  ],
  "defaults": {
    "targetId": "3",
    "mode": "batch"
  },
  "submitLabel": "生成预览",
  "cancelLabel": "取消"
}
```

约束：

- `type` 只能来自受控组件目录；
- `optionsSource` 由后端 provider 填充，模型不能传任意选项；
- 校验用 JSON Schema（后端 + 前端各一遍）；
- 复杂/高级字段标记 `advanced: true`，默认折叠；
- 不允许模型生成 HTML/JS/样式。

### 4.2 组件目录

第一版建议只做 8 个：

- `text`
- `textarea`
- `number`
- `switch`
- `select`
- `radio`
- `multi_select`
- `table_picker`（可搜索、多选、显示库表/主键）
- `template_picker`
- `confirm`（最终写确认）

`table_picker` 先支持“后端分页/搜索”，不要一次拉全库表。

### 4.3 事件与接口

复用现有 SSE/EventLog：

```text
event: interaction_required
data: {
  "type": "interaction_required",
  "interactionId": "...",
  "kind": "form",
  "schema": { ... },
  "defaults": { ... }
}
```

用户提交：

```http
POST /agent/sessions/{sid}/interactions/{interactionId}
{
  "action": "accept",
  "values": { "name": "...", "sourceId": "1", "tables": ["db.t1"] }
}
```

结果事件：

```text
interaction_resolved  // action accept/decline/cancel
```

### 4.4 暂停与恢复

在现有 `confirm_future` 机制旁边增加：

- `pending_interaction`：interactionId、schema、future；
- `POST /interactions/{id}` 设置 future；
- 超时按 cancel/decline 处理；
- 用户 interrupt 时取消 interaction；
- `GET /sessions/{sid}` 返回 `pendingInteraction`，刷新可恢复；
- 失联超时后可重新发起。

Agent 侧新增工具：

```text
request_user_input(schema, title, defaults) -> values
```

它内部 await future，返回结构化 values；模型不会看到前端渲染细节。

### 4.5 选项提供者

不要让模型生成数据源 ID、表名、模板。定义后端 provider：

- `datasources`：当前工作空间可用数据源；
- `source_tables`：按 sourceId 查库表；
- `target_schemas`：目标端 schema；
- `sync_templates`：单表离线/多表/整库/实时增量模板；
- `field_options`：主键/唯一键、chunk key 候选。

表单加载时由后端填充 `options`；模型只负责选择用哪个 provider。

### 4.6 数据同步创建任务的交互设计

按一张卡片/一个向导完成：

```text
[创建数据同步任务]
模板：单表离线 BATCH / 多表离线 / 整库离线 / 实时增量
任务名称：[__________]
源端：  [data_sync MySQL ▼]
目标端：[fdata_sync_bak JDBC ▼]
同步表：[搜索并选择表…]  （多选，显示主键）
运行模式：● 离线全量 BATCH   ○ 实时增量 STREAMING
高级选项：▸ 主键/唯一键、sink-table、replace-symbol、chunk key

[生成预览]  [取消]
```

流程：

1. 用户点“创建任务”；
2. Agent 调 `prepare_sync_task_form`，后端返回模板、数据源、目标端、字段候选；
3. Agent 发 `interaction_required`；
4. 用户选择/填写，提交；
5. Agent 调 `preview_sync_task`，把渲染出的 YAML 和校验结果以卡片展示；
6. 用户点“创建”，走现有写确认 HITL；
7. 创建成功后展示任务链接/下一步“发布”。

关键 UX：

- 默认值来自模板，用户只改必要的；
- “高级选项”折叠，避免一屏 10 个字段；
- 表选择器支持搜索、全选、显示主键/唯一键；
- 实时增量模式自动要求主键/chunk key，缺失时内联报错；
- 预览 YAML 可折叠/复制；
- 最终写确认不省略。

---

## 5. 安全与权限

- 组件目录白名单；模型不能生成 HTML/JS；
- 选项必须来自后端 provider，模型不能注入任意 value；
- 表单提交只是“用户输入”，不等于写授权；
- 写操作仍走 HITL 确认（create/publish/delete）；
- 后端对 values 做 JSON Schema + 业务校验；
- 审计记录 `interactionId`、字段名、动作、用户、会话；
- 如果未来用 MCP Apps iframe：CSP、sandbox、postMessage 白名单、host 桥权限；
- 不把密码/token 放在表单 schema 或选项里。

---

## 6. 商业化路线

| 阶段 | 内容 | 产出 |
| --- | --- | --- |
| S1 | `request_user_input` + form/select/confirm + 暂停恢复 | 数据同步创建任务单卡片 |
| S2 | table_picker + 模板 + 预览/diff + 高级选项 | 完整创建/编辑体验 |
| S3 | 多步骤向导、条件字段、跨模块复用 | 建模/工作流/告警表单 |
| S4 | A2UI/AG-UI 适配、MCP Apps（外部客户端） | 平台级 Generative UI |

建议第一版**不要**做：

- 任意 HTML/React 生成；
- iframe 富 UI；
- 多步骤复杂向导；
- 全平台通用表单引擎。

先把“数据同步创建任务”这一张卡片做到好用，再抽象。

---

## 7. 指标

- 创建任务平均轮次（目标从 5+ 降到 2–3）；
- 从打开到创建成功的耗时；
- 表单校验错误率；
- 放弃率；
- 创建成功率；
- 每轮 token 消耗；
- 用户对“默认值/模板”的采纳率。

---

## 8. 开源版边界

- 开源版不实现本文；
- 不改现有 `confirm_required` / `/confirm`；
- 不新增 `request_user_input` 工具；
- 不新增前端卡片；
- 现有聊天式交互保留，作为商业版上线前的过渡。

---

## 9. 变更记录

- 2026-11-23：初版。对照 MCP Elicitation、MCP Apps、A2UI、AG-UI、
  LangChain Agent Inbox、Vercel AI SDK、ZCode AskUserQuestion、Magentic-UI，
  给出商业版结构化交互方案。