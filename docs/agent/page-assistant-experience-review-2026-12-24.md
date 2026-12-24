# Data Agent 页面助手 · 第 2 轮深度体验测试报告（真实业务剧本）

> 日期：2026-12-24
> 角色：Agent 产品体验官视角
> 环境：standalone 后端 `127.0.0.1:12345/yak-ops`（库 `yak_ops`）、Vite `127.0.0.1:5173`、Agent `127.0.0.1:8090`、可见 Edge 窗口（CDP 9335）
> 结论：**Agent 诊断、表单建议与"人工确认后落库"链路成立，并完成了一次真实"新建草稿 → 失败 → 修复 → 再失败 → 再修复 → 同步成功 99,441 行"的闭环；同时发现 1 个新建流程跳转缺陷、1 个 v2 主键配置运行期依赖缺失（阻断级）、若干安全预检与交互排版问题。**

---

## 一、真实业务剧本与实测结果

新建了一个可控测试任务，全程在可见浏览器中操作（除明确注明的 API 辅助动作）：

| 步骤 | 操作 | 结果 |
| --- | --- | --- |
| 1 | 数据同步列表 → 新建同步任务 → 离线 / MySQL → MySQL / 单表 / 名称「订单每日同步_失败修复演练」→ 下一步 | 进入新建任务草稿页 `/data-sync/new/single-table`；**草稿页无 Data Agent 入口**（悬浮按钮数量 0） |
| 2 | 来源数据源「电商业务库」/ 来源表 `orders`；去向数据源「业务备份库」；目标表改为 `orders_daily_lab_missing`（故意不存在）；预览 → 保存 | 预览通过（仅 YAML 参数校验，未提示目标表不存在），保存成功；**保存后 URL 跳到 `/data-sync?create=1` 并自动重新打开「新建同步任务」弹窗**（见 P1-1），关闭后列表出现任务 `193174948368928` |
| 3 | 列表点「上线」→「运行」 | 实例 `3315`（v1）运行 16s 后 **FAILURE**：读 99,441 / 写 0；日志 `SchemaEvolveException ... Failed to update JDBC table test.orders_daily_lab_missing`，底层 `CREATE TABLE ... order_id TEXT NOT NULL ... PRIMARY KEY` 报 `BLOB/TEXT column 'order_id' used in key specification without a key length` |
| 4 | 详情页打开页面助手问"为什么失败、怎么修" | Agent 调用任务/实例/日志工具，准确给出根因（目标表缺失 + 自动建表把 CHAR(32) 主键渲染成 TEXT）、影响（0 写入无脏数据）与 A/B/C 方案；未编造数据 |
| 5 | 进入编辑页要求"把目标表改为已有 `ds_orders_lab_ok` 并补 primary-keys=order_id" | 生成建议卡：`/tables/0/target` `orders_daily_lab_missing → ds_orders_lab_ok`、`/tables/0/primary-keys` `未设置 → order_id`，7 条注意事项含预览通过；因任务 ONLINE，**「应用到表单」禁用**并提示"任务已上线，请先下线后再应用修改" |
| 6 | 下线后刷新编辑页重开助手 → 待处理建议恢复、按钮恢复可用 → 应用到表单 | 目标表与主键字段变为 `ds_orders_lab_ok` / `order_id`，toast 提示已应用到草稿，页面底部 `未保存`（但被助手面板遮挡）；数据库仍为 revision=1/revision 不变——**未自动保存** |
| 7 | 点页面「保存」→ 点「发布」 | 保存 `revision=2/definitionVersion=2`；发布 `ONLINE / publishedVersion=2` |
| 8 | 详情页再次运行 | 实例 `3316`（v2）运行 3s 即 **FAILURE**：读 0；日志 `NoClassDefFoundError: org/apache/calcite/sql/validate/SqlConformance`（`PreTransformOperator.processProjectionTransform`），v2 因 `primary-keys` 生成了 `Transform:Schema / Transform:Data` 算子链，而运行环境缺 Calcite |
| 9 | 详情页问"这次为什么又失败" | Agent 对比 3315/3316 两次日志与 v1/v2 YAML，准确指出 Calcite 依赖缺失 + primary-keys 引入了不必要 transform；建议清除 primary-keys 并说明风险与无法验证项 |
| 10 | 编辑页要求"清空 primary-keys、保留 ds_orders_lab_ok" | 生成建议：`/tables/0/primary-keys` `order_id → ""`，预览确认不再渲染 transform 段；同样先下线 → 恢复建议 → 应用 → 保存（`revision=3/definitionVersion=3`）→ 发布（`publishedVersion=3`） |
| 11 | 再次运行 | 实例 `3317`（v3）运行 11s **SUCCESS**：进度 100%，读 99,441 / 写 99,441；MySQL 实测 `test.ds_orders_lab_ok` = **99,441 行**，与 `ecommerce_demo.orders` 一致 |
| 12 | 清理 | 下线并删除测试任务，删除 `test.ds_orders_lab_ok`；任务列表恢复 19 个（3 在线 / 16 下线） |

### 值得保留的亮点

- **Agent 诊断可信**：两次失败均由日志原文给出根因、证据位置与风险，第二次能识别"上次结论不再适用 / 新增依赖缺失"，并明确说出无法验证项；修复建议经过 `preview_sync_task`，不虚报已保存/已发布。
- **人工确认边界严格**：应用到表单只改前端草稿并置「未保存」，数据库 revision 在下一次保存前不变；ONLINE 任务禁用应用；页面会话按对象隔离、不能越权查询其他任务。
- **恢复能力**：刷新/关闭重开后建议卡与历史对话均恢复；建议状态 `applied` 正确落库。
- **安全脱敏**：Pipeline 预览中密码显示 `******`。

---

## 二、问题与优化建议（按优先级）

### P0 / P1（阻断或高风险，建议本迭代处理）

#### P1-1 新建任务保存后跳回列表并自动重开"新建任务"弹窗（已复现）
- 现象：新建草稿页点「保存」→ toast「同步任务已保存」，任务创建成功，但 URL 变成 `/data-sync?create=1`，页面回到列表并自动弹出空白的「新建同步任务」弹窗（截图 `exp2/09-draft-saved.png`）。
- 预期：应留在新任务的编辑页（或至少留在列表且不弹窗），并显示刚保存的任务/助手入口。
- 疑因：`useEditorSubmit.save` 中先 `clearNativeDraft` 再 `navigate("/data-sync/{id}/edit")`，新路由页面在重渲染竞态下命中 `DataSyncTaskEditorPage` 的 `if (!draft) return <Navigate replace to="/data-sync?create=1" />`。
- 建议：先导航到带 id 的编辑路由再清理草稿，或给 `DataSyncTaskEditorPage` 加"刚创建 id"保护；补一条"新建保存后 URL 与页面状态"自动化用例。

#### P1-2 v2 `primary-keys`（transform）配置预览/发布通过，但 Worker 运行必败：缺少 Calcite 依赖
- 证据：实例 `3316` 日志 `NoClassDefFoundError: org/apache/calcite/sql/validate/SqlConformance`（`logs/20261224/193174948379168/2/1184/3316.log`）；运行时 classpath 与 `standalone-server/libs` 均无 calcite（仅有 `flink-table-common-1.20.3.jar`）。
- 影响：页面表单允许 `/tables/0/primary-keys`，Agent 也按契约生成该字段，预览显示"通过"，发布成功，但**任何带该字段的 v2 任务在运行时必败**；本剧本中这是 Agent 的"推荐修复"引入的第二次失败，严重损伤信任。
- 建议（二选一，推荐同时做）：
  1. 补齐 Worker 运行时依赖（flink-table/calcite 相关）或在打包脚本/依赖检查中校验；
  2. 若本版本不支持 transform：在 `preview_sync_task`、发布校验与 `propose_form_patch` 契约层直接拦截并返回可读错误（"当前运行环境不支持 primary-keys，请勿生成"），并在表单字段上加提示/禁用；同步修正 `pages.yaml` 的 fields 列表，避免 Agent 推荐不支持字段。
- 同时建议**预览校验增加"运行期能力检查"**（如 transform/投影/主键是否被当前引擎支持），不能让"预览通过"与"运行必败"同时存在。

#### P1-3 新建任务的目标表默认与安全预检缺失（数据风险）
- 现象：选完来源表 `orders` 后，目标表自动填 `orders`（与源表同名，目标库已存在同名表）；改为不存在的 `orders_daily_lab_missing` 时页面无任何提示，预览通过、保存/发布均不拦截，直到真实运行 16s 后才失败。
- 风险：生产环境下默认同名可能覆盖已有目标表数据；目标表不存在/不可自动建表（如本次 string 主键生成 TEXT DDL）本可在发布前发现。
- 建议：
  - 目标表默认值不要直接用源表名，可提示 `orders_copy` / 前缀命名，或要求手工确认；
  - 增加**发布前预检**（可在预览弹窗或发布确认框）：目标表是否存在、是否会被覆盖/追加、字段与主键兼容性、字符串主键自动建表能力；存在则明确"覆盖已有表"确认，不存在且无法自动建表则阻断并给出建表 DDL 或"让 Agent 生成修复建议"；
  - 在目标表输入框下方用 inline 提示展示检查结果（当前为无反馈）。

#### P1-4 跨页面故障闭环断裂：详情页诊断不能带到编辑页修复
- 现象：详情页会话只有日志/实例只读工具（没有 `propose_form_patch`），编辑页会话没有日志/实例工具；两页是不同 session。用户在详情页得到诊断后，到编辑页需要重新口述错误或重新描述需求（本剧本中我们不得不把"实例 3315 / orders_daily_lab_missing 主键 DDL 失败"重新写进编辑页提问）。
- 建议：
  - 详情页的失败分析结果底部提供**「带着诊断去修复」**按钮：跳转编辑页并自动把摘要/失败证据带入编辑页助手（或在后端建立同一任务级 incident 会话，允许 detail/editor 共享上下文）；
  - 给编辑页助手开放"最近一次失败实例摘要 + 关键错误行"只读工具，让它无需用户复述即可提出有依据的修复；
  - 长答案里涉及"编辑页操作"的步骤可做成可点击跳转（如按钮"打开编辑页"）。

#### P1-5 页面助手浮层遮挡关键信息与建议卡片操作区
- 现象（1680×1050 实测）：
  - 浮层固定右下（宽 440px）**盖住右侧锚点导航、表单右列、页脚右侧**；应用建议后 DOM 中已有「未保存」，但截图 `exp2/20-edit-applied-dirty.png` 中该徽标被面板遮住，用户只能看到顶部 toast；
  - 建议卡（含 7 条注意事项时）位于 `max-h-72` 的内部滚动区，**「忽略 / 应用到表单」按钮及禁用原因掉到折叠区下方**，需在卡片区内部滚动才能发现（截图 `exp2/18-edit-fix-proposal.png`、`exp2/26-remove-pk-proposal.png`）；
  - 在线任务禁用原因位于卡片底部，同样需滚动才能看到。
- 建议：
  - 桌面端改为**可折叠的停靠侧栏（docked drawer）挤压内容区**而非覆盖（或提供"贴边/悬浮"切换）；打开时保证页脚「未保存」与锚点在可视范围内；
  - 建议卡片操作条固定在卡片底部（sticky footer），注意事项超过 N 条折叠为"展开全部"，卡片出现时自动滚动到可见；
  - 禁用原因上移到卡片标题下方/按钮旁，并提供「去下线」入口；
  - 应用成功后保留一张精简"已应用 · 待保存"回执并支持「撤销应用」。

#### P1-6 编辑页锚点 Scrollspy 初始值错误，导致助手上下文 tab 与用户所在区域不一致
- 现象：新建草稿页内容未撑满视口时，`EditorAnchorStepper` 的 `isScrollRootAtBottom()` 立即为真，初始 active 被设为最后一项「去向字段映射」（截图 `exp2/03-new-task-editor.png` 蓝点/蓝字在最后一项）；已存在任务编辑页首次打开也曾直接发送 `tab:"transform"` 上下文（`visible-editor-open.js` 捕获 `POST /agent/sessions` body），而用户实际停留在顶部「数据源/来源表」。
- 影响：面板顶部显示"字段映射"、Agent 拿到错误的焦点 tab，回答聚焦错位。
- 建议：仅在用户真实滚动到底部时才触发"末项高亮"；用 `ResizeObserver`/首次布局完成后再计算 active，默认第一项；补「首屏未滚动时 tab 应为 basic」的用例。

### P2（体验打磨与业务完整性增强）

#### P2-1 失败态信息层级弱，容易误读进度
- 截图 `exp2/14-detail-failure.png`：执行详情没有显眼的"失败"文字/错误摘要；进度条显示绿色「结构迁移 100%」+ 红色「全量同步 99%」，整体看似完成；左侧记录仅靠三角图标区分。
- 建议：标题区增加状态横幅（失败原因一句话 + 失败阶段 + "查看日志/让 Agent 分析"按钮）；失败阶段进度不要用绿色成功语义；列表「执行概况」百分比旁补状态文字（成功/失败/运行中）；左侧记录项增加文字状态或 tooltip。

#### P2-2 触发重跑后主区域未自动定位新实例
- 现象：修复后点击「运行」，左侧已出现新实例 3317（成功），但主区域仍显示"工作流 #1185 · 已完成 / 尚未创建任务执行实例"的空态占位（截图 `exp2/24-detail-after-success.png`），需手动点左侧记录或刷新 URL `?executionId=3317` 才看到 100%/99,441 的明细。
- 建议：运行后自动选中新建实例并平滑跟随状态；对快速完成的实例避免先展示 workflow 占位空态；占位文案改为"正在创建执行实例…"。

#### P2-3 新建任务流程缺少"AI 生成/补全"
- 新建弹窗与 `/data-sync/new/*` 草稿页均无助手入口（按钮数量 0）；而新建阶段恰恰最需要配置校验、目标表建议、字段映射帮助。
- 建议：短期在草稿页提供"保存后可使用 AI 助手"提示与可点击示例；中期后端支持 `mode:create` 的表单契约，让新建草稿即可用助手（附件/建议生成后可一键填充）。

#### P2-4 应用后的变更可见性与可撤销性弱
- 建议落草稿后卡片直接消失，仅一次 toast；用户没有"改了哪两处、当前值 vs 原值"的持久记录，也不能一键撤销（只能手动改回或刷新重来）。
- 建议：建议卡保留为"已应用"折叠态并显示 diff 摘要；提供「撤销本次应用」；在表单被修改的字段旁加蓝色"AI 修改"徽标与 tooltip；页脚「未保存」旁增加"AI 已修改 2 项"提示。

#### P2-5 新建/编辑表单的基础体验
- 草稿空表单时页脚「保存/预览/发布」均为可点状态（截图 `exp2/03-new-task-editor.png`），建议按校验结果禁用或点击后定位到首个错误项并在顶部汇总；
- 右侧锚点导航只有文字点，建议增加当前区域进度与错误徽标（如目标表未通过预检时在该节标红）；
- 新建弹窗默认「实时同步 + 整库同步」对首次使用者偏重，建议记忆最近一次选择或首置「离线 / 单表」；"来源类型/去向类型"选项均仅 MySQL 时可直接带入数据源选择，减少两步；
- 预览弹窗（`exp2/08-preview-modal.png`）为纯文本 YAML，建议增加语法高亮、与上一版本的 diff、以及"校验提示区"（目标表不存在/主键类型风险等），复制按钮与关闭按钮在长内容下保持吸底。

#### P2-6 助手回答可读性与操作转化
- 长回答（多次超过 3-4 屏）在 440px 面板内以大表格/长段呈现，扫读成本高；建议"结论 → 证据 → 建议"结构化卡片、默认折叠细节、支持"展开为宽屏/全屏"、一键复制诊断、实体（任务编码/实例号/数据源）可点击跳转。
- 失败诊断里的可执行动作建议直接给按钮（如"去编辑页修改目标表"、"重新运行实例 3315"），减少用户来回切换。
- 「Thought for <1s」等思考态可折叠；工具调用失败（如跨任务）可展示为一行"已拦截：页面作用域限制"而不是让用户从长文里找。

### 其他观察
- 列表页"新建同步任务"后保存任务的 toast 与重开的弹窗同时出现，视觉焦点冲突（属于 P1-1 的表象）。
- 应用建议成功后，修改后的字段值本身清晰可见（目标表、主键），这部分正向反馈良好。
- 第二次修复后，原成功实例 3317 的左侧记录、主区域在手动选中后展示正常（100% / 99,441 / 99,441）。

---

## 三、建议落地顺序

1. **立即**：修 P1-1 新建保存跳转 bug；补 P1-2 依赖或校验拦截（避免"预览通过→运行必败"）。
2. **本迭代**：P1-3 目标表预检/覆盖确认；P1-4 详情→编辑诊断衔接；P1-5 助手停靠布局 + 建议卡操作条吸底；P1-6 锚点初始值。
3. **下迭代**：P2-1 失败态信息；P2-2 重跑自动定位；P2-3 新建流程 AI 化；P2-4 应用回执/撤销；P2-5/P2-6 表单与回答可读性打磨。

---

## 四、证据文件

均位于 `.tmp/agent-e2e/exp2/`（本地，未入库）：
- 新建流程：`01-new-dialog.png`、`03-new-task-editor.png`、`04-draft-source-ds.png`、`06-source-table-selected.png`、`07-draft-filled.png`、`08-preview-modal.png`、`09-draft-saved.png`、`10-after-publish-click.png`
- 首次失败：`14-detail-failure.png`、`16-detail-failure-diagnosis.png`、`16-detail-failure-diagnosis.txt`
- 第一次修复建议：`17-edit-online.png`、`18-edit-fix-proposal.png`、`18-edit-fix-proposal.txt`、`19-edit-after-offline-restored.png`、`20-edit-applied-dirty.png`、`20-edit-applied-dirty.txt`、`21-edit-saved.png`、`22-edit-published.txt`
- 二次失败与诊断：`23-detail-before-rerun.png`、`24-detail-after-success.png`、`25-second-fail-diagnosis.png`、`25-second-fail-diagnosis.txt`、`instances-after-fix.json`
- 去主键再修复：`26-remove-pk-proposal.png`、`26-remove-pk-proposal.txt`、`27-remove-pk-applied-dirty.png`、`28-remove-pk-saved.png`、`29-remove-pk-published.png`
- 最终成功：`30-success-detail.png`、`30-success-detail.txt`
- 运行日志：`D:\tianxy\code\yak-ops\logs\20261224\193174948379168\1\1183\3315.log`、`...\2\1184\3316.log`（3317 成功日志同目录 `\3\1185\3317.log`）
- 测试数据已清理：任务 `193174948368928` 已删除、`test.ds_orders_lab_ok` 已 DROP，任务列表恢复 19（3 在线 / 16 下线）；相关页面会话仍留在本地会话目录作为测试记录。
