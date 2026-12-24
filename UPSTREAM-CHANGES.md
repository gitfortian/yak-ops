# 商业版与上游差异追踪

本文件记录 `commercial/2.0.2` 商业分支相对上游 `weifuwan/yak-ops` 的**有意修改**。

用途：

- 同步上游前评估冲突和迁移成本；
- 判断某项改动应该回馈上游，还是只在商业版保留；
- 避免商业版和上游长期漂移、出现两份同类实现。

## 基线

| 项 | 值 |
| --- | --- |
| 上游仓库 | https://github.com/weifuwan/yak-ops |
| 上游分支 | `upstream/main` |
| 商业分支 | `commercial/2.0.2` |
| 基线提交 | `76bc580622`（2026-12-22） |
| 产品版本 | 2.0.2 |
| 目标产品显示名 | **Data Ops**（内部标识仍为 yak-ops） |

每次同步上游后更新基线提交；同步前先看本文件。

## 命名与边界约定

- 用户可见产品名：**Data Ops**；AI 模块仍叫 **Data Agent**，组合展示为 `Data Ops · Data Agent`。
- 内部标识保持 `yak-ops`，不做全量重命名：仓库/模块目录、Maven artifactId、Java 包 `io.yak.ops`、`@yak-ops/*` 包名、`YAK_*` 环境变量、`t_yak_ops_` 表前缀、NOTICE / UPSTREAM 中的项目法律名称。
- 品牌资产（logo、favicon、主题色）属于商业版差异，按下方清单记录。

## 差异清单

| ID | 日期 | 区域 | 变更摘要 | 动机 | 涉及路径 | 提交/PR | 上游状态 | 备注 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| UC-0001 | 2026-11-25 | 治理 | 新增本追踪文档 | 记录商业版与上游差异 | `UPSTREAM-CHANGES.md` | 本分支 | 商业版保留 | 首个条目 |
| UC-0002 | 2026-11-25 | UI / 品牌 | 产品显示名 `Yak Ops` → `Data Ops`（标题、界面文案、README） | 商业品牌统一 | `yak-ops-ui/apps/web/index.html`、`app/layout/TopBar.tsx`、`app/router/WorkspaceGate.tsx`、`app/login/LoginPanel.tsx`、`app/data-agent/**`、`app/management/tokens/page.tsx`、`README.md` | 本分支 | 商业版保留 | Agent 身份改名随 #1907 的 `AGENT.md` |
| UC-0003 | 2026-11-25 | UI / 品牌 | 联通数科专属 logo、favicon、apple-touch-icon | 替换自有品牌资产 | `yak-ops-ui/apps/web/public/brand/**`、`public/favicon.ico`、`public/apple-touch-icon.png`、`app/layout/TopBar.tsx`、`app/router/WorkspaceGate.tsx` | 本分支 | 商业版保留 | 位图源（无 SVG）；顶栏用单 logo 反白版，横版留给文档/登录 |
| UC-0004 | 2026-11-27 | 测试 / UI | 修正 shell 任务编辑器契约测试把 `{1000}` 等当成正则量词，以及派生指标测试的 CRLF 归一化 | 使本地（Windows / Node 24）与上游 CI 结果一致；上游 UI CI 在 `53c6ce4b2c` 已红 | `yak-ops-ui/tests/shell-task-editor-contract.test.mjs`、`yak-ops-ui/tests/derivative-indicator-form-contract.test.mjs` | 本分支 | 已失效 | 上游 `fc59527f19` 整体删除 `yak-ops-ui/tests/`，同步后改动不再存在 |
| UC-0005 | 2026-12-04 | 测试 / DataSync | 修复上游 main 的 data-sync 测试缺陷：JSON 字符串使用双反斜杠转义导致 testCompile 失败；recovery point 断言未按 STREAMING 模式执行 | 恢复商业分支测试可运行 | `FlinkRestDataSyncMetricsServiceTest.java`、`DataSyncExecutionCoordinatorTest.java` | 本分支 | 已合并上游 | 上游 data-sync 重构已修复，当前分支与上游无差异；JDK 21 下 Mockito 3.12.4 仍需临时覆盖 byte-buddy 版本 |
| UC-0006 | 2026-12-04 | 构建 / DataSync | 修复上游 `84135ccc59` 包结构重构的编译缺口；上游后续已修复 3 处，`DataSyncParametersTest` 的 `TableMapping` 导入仍缺失 | 使商业分支可编译 | `ExecutionCoordinator.java`、`JobRunner.java`、`PipelineBuilder.java`、`DataSyncParametersTest.java` | 本分支 | 待提交上游 | 上游 `43c6514160` 已修复 datasource id 调用，其余两处随后修复；测试导入仍未补 |
| UC-0007 | 2026-12-24 | 数据质量 | 新增数据质量 V1.1–V2.2 规则/监控/执行/概览/问题处理/对比数据集功能及迁移文档 | 商业化交付质量闭环 | `yak-ops-api`、`yak-ops-ui` 数据质量模块、`yak-ops-*/src/main/resources/sql`、`docs/data-quality/**` | 本分支 | 待提交上游 | 基于 DataWorks 调研的小步迭代实现 |
| UC-0008 | 2026-12-24 | Agent / 页面助手 | 实现数据同步页面助手前端（页面上下文、会话恢复、表单建议应用、详情→编辑诊断衔接）并修复任务列表页只读工具守卫 | 对齐上游 PR #1918 后端能力 | `yak-ops-ui/apps/web/app/data-agent/page-assistant/**`、`yak-ops-agent/yak_agent/tools/page_scope.py`、`pages.yaml`、页面提示词 | 本分支 | 待提交上游 | 上游 #1918 仅有后端；前端及列表页守卫为本分支补齐 |

上游状态取值：

- `商业版保留`：只服务商业版，不计划回馈；
- `待提交上游`：通用改进，后续抽 PR；
- `已提交上游`：已开 PR，等待合并；
- `已合并上游`：上游已包含，下次同步时删除商业版对应实现；
- `已失效`：上游已删除对应代码，商业版改动不再存在。

## 尚未合入商业分支的候选

| 来源 | 内容 | 状态 | 说明 |
| --- | --- | --- | --- |
| PR #1906 | Agent 会话上下文容量与缓存命中率接口 | 已合并上游 | 2026-11-27 随 `upstream/main` 同步进入商业分支 |
| PR #1907 | 平台提示词包、技能分层、`data-sync-create` | 已合并上游 | 同上；`AGENT.md` 的 Data Ops 身份已生效 |
| PR #1909 | Agent 记忆常驻 Profile（称呼 / 偏好） | 已合并上游 | 同上 |

## 上游同步记录

| 日期 | 上游提交 | 操作 | 冲突/处理 | 执行人 |
| --- | --- | --- | --- | --- |
| 2026-11-25 | `5f13584ced` | 创建商业分支基线 | 无 | — |
| 2026-11-27 | `d8b42787b9` | 合并 `upstream/main`（486 commits，含 #1906 / #1907 / #1909） | 无冲突；品牌差异 21 个文件保留 | — |
| 2026-11-27 | `c62348866b` | 合并 `upstream/main`（273 commits） | 3 个 UI 测试文件 modify/delete 冲突：上游 `fc59527f19` 整体删除 `yak-ops-ui/tests/`，接受上游删除（UC-0004 随之失效） | — |
| 2026-12-03 | `5adfae4a41` | 合并 `upstream/main`（371 commits，上游版本已升至 2.0.0） | 4 处冲突均保留商业版品牌：`index.html`、`TopBar.tsx`、`WorkspaceGate.tsx` 的 Data Ops 标题/logo；`.gitignore` 同时保留 `/reports/` 与上游新增的 `/deploy/standalone/data/` | — |
| 2026-12-04 | `4ef1ba6683` | 合并 `upstream/main`（60 commits，含 Doris Data Sync sink 接入），并新建 `commercial/2.0.0` 承接 2.0.0；`commercial/1.4.0` 恢复到 1.4.0 最后提交 `f933da33f8` | 2 处冲突：`README.md` 采用上游完整内容并保留 Data Ops 品牌；data-sync 技能沿用本地 `create-task` 目录名，描述更新为支持 Doris Sink | — |
| 2026-12-04 | `84135ccc59` | 合并 `upstream/main`（1 commit，DataSync 任务模块包结构重构） | 1 处冲突：协调器测试同时适配 `ExecutionCoordinator` 重命名与 STREAMING 恢复点断言；另修复上游重构遗漏的 4 处编译问题 | — |
| 2026-12-04 | `0a2c249cdd` | 合并 `upstream/main`（14 commits，DataSync 执行生命周期与 Flink 指标采集重构） | 2 处冲突均接受上游版本：`JobRunner` 格式化、协调器测试改用 `ExecutionMetricsCollector` + `ExecutionMode.STREAMING`；上游已修复 UC-0005 和 UC-0006 的 3 处问题，仅保留 `DataSyncParametersTest` 的 `TableMapping` 导入 | — |
| 2026-12-24 | `76bc580622` | 合并 `feat/data-quality-management` 与 `feat/agent-page-context-frontend`（两者已包含 `upstream/main` 最新版本 2.0.2），并新建 `commercial/2.0.2` 承接 2.0.2；`commercial/2.0.0` 冻结 | 合并冲突：保留商业分支 skill 包与 profile/tool-group 体系，`data-sync-create-task` 升级为 v2 `scope + intent`；为 `get_sync_connector_options` 补 `surface` 与 allowlist；`tools/builder.py` 保留商业版；运维工作流页适配新 `durationText` 会话时区签名 | — |

## 维护规则

1. 任何只进入商业分支、不回馈上游的 PR，必须在「差异清单」新增一行，并在同一个 PR 内更新本文件。
2. 通用缺陷/能力优先走 `main` 并回馈上游；只有商业定制才记为差异。
3. 同步上游前先看清单；以下命令的结果与本表不一致时，以 diff 为准并补齐记录：

   ```bash
   git fetch upstream
   git log --oneline upstream/main..commercial/2.0.2
   git diff --stat upstream/main...commercial/2.0.2
   ```

4. 上游已合并同类改动时，把状态改为 `已合并上游`，同步时删除商业版对应实现，避免双份逻辑。
5. 商业版差异不修改内部标识（见「命名与边界约定」），如需重命名请单独立项做全量迁移。
6. 上游 `pom.xml` 版本发生变化时，必须从当前商业分支新建 `commercial/<上游版本>` 分支承接新版本，禁止继续在旧版本分支合并；旧分支保持原版本冻结，并同步更新本文件的「商业分支」「基线提交」「产品版本」。