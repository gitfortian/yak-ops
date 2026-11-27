# Python CI 方案（H2）

Status: 已实施（PR #1900，CI 全绿），归档

Archived: 2026-11-23

Scope: `yak-ops-agent`（AgentScope 2.0.12）

Last updated: 2026-11-23

本文是 [production-readiness-plan.md](../optimization/production-readiness-plan.md)
H2 的细化方案。
目标是用尽量小的改动，为 `yak-ops-agent` 建立与 DataHub / Dify 同类项目一致的
Python CI 门禁：依赖可复现、ruff 必过、后端测试必过、agent 契约必过。

参考项目：

- Dify：`langgenius/dify`，commit `d9622af455ba75ae85fef41dabc528e0b1474286`
  （本地 `D:/tianxy/code/research/dify`）；
- DataHub：`datahub-project/datahub`，commit
  `351ec41dd67add9599b1854c7c143d9695f724a9`（2026-11-22，GitHub master）。

## 1. 目标与非目标

### 1.1 目标

1. 每个改动 `yak-ops-agent/**` 的 PR 自动执行：
   - `ruff check` / `ruff format --check`；
   - 全量 `unittest`；
   - `yak-ops-openapi/scripts/check_agent_operations.py` 契约校验；
2. 依赖可复现：提交 `uv.lock`，CI 使用 `uv lock --check` + `uv sync --locked`；
3. 失败可定位：独立 job、`fail-fast: false`、覆盖率和测试日志作为 artifact；
4. 与现有仓库风格兼容：不引入 Docker、真实 LLM、Java 后端或前端依赖。

### 1.2 非目标

- 不做 pytest 迁移（现有 `unittest` 继续用）；
- 不做类型检查（pyrefly/mypy）、import-linter、自定义 AST guard；
- 不做测试分片、Depot runner、Codecov 强制门禁；
- 不做 Windows runner 矩阵（先 Ubuntu；发现路径问题再加）；
- 不做 Docker 构建/发布（属于 H3 部署项）；
- 不跑前端测试（由 `ui-tests.yml` 负责）；
- 不跑真实模型/真实 Java 后端（smoke 脚本保持手工）。

## 2. 参考项目的做法与取舍

### 2.1 Dify

| 做法 | 源码依据 | 我们的取舍 |
| --- | --- | --- |
| 独立 Python 包 CI：`workflow_call`、只读权限、并发取消 | `.github/workflows/dify-agent-tests.yml:6-14` | **采纳**：权限最小化、`cancel-in-progress` |
| uv 安装 + 缓存 + lock 检查 + sync | `.github/workflows/dify-agent-tests.yml:33-44` | **采纳**：`uv lock --check`、`uv sync --locked` |
| 测试直接 `uv run pytest` | `.github/workflows/dify-agent-tests.yml:46-47` | **部分采纳**：命令形态采纳，runner 仍用 `unittest` |
| ruff check/format、pyrefly、pytest 分目标 | `dify-agent/Makefile:25-36` | **采纳 ruff**；pyrefly 暂缓 |
| dev 依赖组、pytest/ruff 配置 | `dify-agent/pyproject.toml:54-82` | **采纳 dev 组**；不引入 pytest 配置 |
| 大仓库的分片、覆盖率、Codecov、类型检查 | `.github/workflows/api-tests.yml:65-172`、`.github/workflows/style.yml:76-152` | **不照搬**：当前只有 252 个测试、单包，分片/Codecov/类型基线成本大于收益 |

### 2.2 DataHub

| 做法 | 源码依据 | 我们的取舍 |
| --- | --- | --- |
| PR/push 路径过滤 + 并发取消 | `.github/workflows/metadata-ingestion.yml:2-24` | **采纳**：只跑 agent 相关路径 |
| Python 版本矩阵 + `fail-fast: false` | `.github/workflows/metadata-ingestion.yml:73-132` | **采纳**：3.11 + 3.12 |
| uv 缓存 + lock 文件检查 | `.github/workflows/metadata-ingestion.yml:143-165` | **采纳**：uv cache + `uv lock --check` |
| pytest + JUnit + 结果上报 | `.github/workflows/metadata-ingestion.yml:189-259` | **部分采纳**：先上传 coverage.xml；JUnit 等后续需要再加 |
| 各模块 lint 独立执行、最后汇总 | `.github/workflows/lint-jobs.yml:327-414` | **采纳**：lint/test/contract 拆成独立 job |
| 严格的依赖 pinning 检查 | `.github/workflows/check-python-deps.yml:1-21,353-358` | **不照搬**：`uv.lock` 已提供可复现性；多包 dep-analyzer 过重 |
| Gradle 包装、选择性 connector 矩阵、Depot 缓存预热 | 上述 workflow 的 detect/matrix 部分 | **不采纳**：单包 Python 项目不需要 |

### 2.3 结论

采纳的是**门禁结构**和 **uv 工作流**，不是大型单体仓库的 CI 规模：

```text
agent-ci.yml
├── lint      ruff check + ruff format --check
├── test      Python 3.11 / 3.12 + unittest + coverage artifact
└── contract  allowlist/registry/OpenAPI 一致性 + registry 启动校验
```

## 3. 依赖管理：采用 uv

### 3.1 为什么

- Dify 和 DataHub 都用 uv + lock 文件；这是当前 Python 项目的主流做法；
- 现有 `pyproject.toml` 已能用 `uv lock`，不需要迁移到 Poetry/PDM；
- `uv.lock` 能锁住传递依赖，解决当前“只锁 agentscope/reme 两个包”的问题；
- `uv sync --locked` 在 CI 中失败快于“装完才发现版本漂移”。

### 3.2 实施步骤

1. 本地安装 uv（CI 固定 `0.13.6`，本地建议同版本）：
   - `python -m pip install 'uv==0.13.6'`
   - Windows `winget install astral-sh.uv`（安装后核对 `uv --version`）
   - 官方脚本（按团队规范选择）
2. 在 `yak-ops-agent/` 执行 `uv lock`，生成并提交 `uv.lock`；
3. 在 `pyproject.toml` 的 dev 可选依赖中补 `coverage>=7`（CI 生成覆盖率用）；
4. 本地验证：
   ```bash
   cd yak-ops-agent
   uv lock --check
   uv sync --locked --extra dev
   uv run python -m unittest discover -s tests -q
   uv run ruff check yak_agent tests smoke
   uv run ruff format --check yak_agent tests smoke
   ```
5. README 的安装段落保留 pip 方式，同时补一段 uv 方式，避免只服务 CI。

### 3.3 注意

- `uv.lock` 必须提交；只改 `pyproject.toml` 不同步 lock 时，CI 的
  `uv lock --check` 会失败；
- 不要为了 CI 在 workflow 里临时 `pip install` 绕过 lock；
- 如果 3.12 上 AgentScope/ReMe 安装失败，先保留 3.11 必过、3.12 标为
  `continue-on-error` 观察，确认后再转必过，不能直接删掉 3.12 不记录。

## 4. Workflow 设计

### 4.1 触发与并发

```yaml
on:
  pull_request:
    paths:
      - 'yak-ops-agent/**'
      - 'yak-ops-openapi/**'
      - '.github/workflows/agent-ci.yml'
  push:
    branches: [main, dev]
    paths:
      - 'yak-ops-agent/**'
      - 'yak-ops-openapi/**'
      - '.github/workflows/agent-ci.yml'
  workflow_dispatch:

permissions:
  contents: read

concurrency:
  group: agent-ci-${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true
```

说明：

- `paths` 参考 DataHub `metadata-ingestion.yml:2-17`，只跑相关改动；
- `permissions: contents: read` 参考 Dify
  `dify-agent-tests.yml:6`，CI 不需要写权限；
- `concurrency` 参考 Dify `dify-agent-tests.yml:9-11` 与 DataHub
  `metadata-ingestion.yml:22-24`，同一 ref 的新提交取消旧运行。

### 4.2 lint job

```yaml
  lint:
    name: Lint
    runs-on: ubuntu-24.04
    timeout-minutes: 10
    defaults:
      run:
        working-directory: yak-ops-agent
    steps:
      - uses: actions/checkout@v4
        with:
          persist-credentials: false
      - uses: astral-sh/setup-uv@v10.4.0
        with:
          version: '0.13.6'
          python-version: '3.11'
          enable-cache: true
          cache-dependency-glob: yak-ops-agent/uv.lock
      - name: Check lockfile
        run: uv lock --check
      - name: Install dependencies
        run: uv sync --locked --extra dev
      - name: Ruff lint
        run: uv run ruff check --output-format=github yak_agent tests smoke
      - name: Ruff format
        run: uv run ruff format --check yak_agent tests smoke
```

### 4.3 test job

```yaml
  test:
    name: Test (${{ matrix.python-version }})
    runs-on: ubuntu-24.04
    timeout-minutes: 20
    defaults:
      run:
        working-directory: yak-ops-agent
    strategy:
      fail-fast: false
      matrix:
        python-version: ['3.11', '3.12']
    steps:
      - uses: actions/checkout@v4
        with:
          persist-credentials: false
      - uses: astral-sh/setup-uv@v10.4.0
        with:
          version: '0.13.6'
          python-version: ${{ matrix.python-version }}
          enable-cache: true
          cache-dependency-glob: yak-ops-agent/uv.lock
      - name: Check lockfile
        run: uv lock --check
      - name: Install dependencies
        run: uv sync --locked --extra dev
      - name: Run tests
        env:
          PYTHONUNBUFFERED: '1'
        run: uv run coverage run --source=yak_agent -m unittest discover -s tests -q
      - name: Coverage XML
        if: ${{ !cancelled() }}
        run: uv run coverage xml -o coverage.xml
      - name: Upload coverage
        if: ${{ !cancelled() }}
        uses: actions/upload-artifact@v4
        with:
          name: coverage-${{ matrix.python-version }}
          path: yak-ops-agent/coverage.xml
          retention-days: 7
          if-no-files-found: warn
```

说明：

- 使用 `ubuntu-24.04` 而不是 `ubuntu-latest`：`cocoon-sandbox 0.3.0` 的
  Linux wheel 是 `manylinux_2_39_x86_64`，对应 glibc 2.39（Ubuntu 24.04）；
  跟随 `latest` 可能在未来切到不同镜像，显式固定更稳；
- 3.11/3.12 矩阵参考 DataHub `metadata-ingestion.yml:73-77`；
  `fail-fast: false` 保证两个版本都出结果；
- 覆盖率只做 artifact，不设阈值、不接 Codecov；先积累基线；
- 暂不切换 pytest：`unittest` 已覆盖现有测试，pytest 迁移会引入额外配置
  和收集差异，收益不足。

### 4.4 contract job

```yaml
  contract:
    name: Agent Contract
    runs-on: ubuntu-24.04
    timeout-minutes: 10
    defaults:
      run:
        working-directory: yak-ops-agent
    steps:
      - uses: actions/checkout@v4
        with:
          persist-credentials: false
      - uses: astral-sh/setup-uv@v10.4.0
        with:
          version: '0.13.6'
          python-version: '3.11'
          enable-cache: true
          cache-dependency-glob: yak-ops-agent/uv.lock
      - name: Install dependencies
        run: uv sync --locked
      - name: Validate allowlist / registry / OpenAPI
        run: uv run python ../yak-ops-openapi/scripts/check_agent_operations.py
      - name: Validate registry names
        run: uv run python -c "from yak_agent.tools.validation import validate_registry; validate_registry()"
```

说明：

- `check_agent_operations.py` 需要 PyYAML，`uv sync --locked` 已安装运行依赖；
- 第二个步骤覆盖 `validate_registry()` 的重复 id/保留名检查，避免只校验
  契约、不校验运行时注册表；
- 如果后续新增 README 工具表校验，也放在这个 job。

### 4.5 action 版本

Dify/DataHub 都把 action 固定到 commit SHA。当前仓库其他 workflow 仍用
tag（如 `actions/checkout@v4`）。建议：

- 新 workflow 先按仓库现状用 tag，保证可读；`setup-uv` 使用当前稳定
  版本 `v10.4.0`（不要写不存在的 `@v10` major tag），并通过 `version`
  输入把 uv 固定为 `0.13.6`，与生成 `uv.lock` 的版本一致；
- 或者在实施时同时把 `checkout`/`setup-uv`/`upload-artifact` 固定到 SHA，
  并在 README 记录版本；
- 不要只在这个 workflow 里固定、其他 workflow 混用，避免维护两套规则。

## 5. 实施步骤

| 步骤 | 内容 | 验收 |
| --- | --- | --- |
| 1 | 安装 uv，`uv lock`，提交 `uv.lock` | 本地 `uv lock --check` 通过 |
| 2 | `pyproject.toml` dev 依赖补 `coverage>=7` | `uv sync --locked --extra dev` 可装 |
| 3 | 新增 `.github/workflows/agent-ci.yml`（第 4 节三 job） | PR 自动触发，三 job 都出现 |
| 4 | 在 GitHub 分支保护中把 `Lint`、`Test (3.11)`、`Test (3.12)`、`Agent Contract` 设为 required checks | 缺失检查不能合并 |
| 5 | 用临时 PR 验证失败传播：故意改坏格式/测试/allowlist，分别确认变红后还原 | 三种失败都能阻断 |
| 6 | 更新 README 的本地开发命令（pip 与 uv 并存） | 新同事按 README 能跑通 |
| 7 | 更新 `production-readiness-plan.md` H2 状态与 `PLAN.md` | 状态一致 |

### 5.1 跨边界说明

`.github/workflows/**` 不属于 `yak-ops-agent/**`。按 `DISCIPLINE.md` 第 1 节，
添加 workflow 前需要用户确认；本方案只做规划，未创建 workflow。第 4 步的
分支保护是 GitHub 仓库设置，不是代码改动，也需要管理员权限。

## 6. 验收

- 修改 `yak-ops-agent/**` 的 PR 自动触发 `agent-ci.yml`；
- 只改 `yak-ops-ui/**` 不触发；
- `uv.lock` 与 `pyproject.toml` 不一致时 lint/test 直接失败；
- ruff 错误、格式错误、单测失败、契约不一致四类问题分别能阻断；
- 两个 Python 版本都完成，结果可区分；
- CI 不依赖 `.env`、真实 LLM、Java 后端、网络写操作；
- 单个 job 超时不超过 20 分钟，正常 PR 总时长在 5 分钟内。

## 7. 风险与回滚

| 风险 | 处理 |
| --- | --- |
| uv 对 3.11/3.12 的依赖解析失败 | 先本地 `uv lock` 验证；3.12 失败则保留 3.11 必过并记录原因 |
| `uv.lock` 平台差异 | uv 生成跨平台 lock；本地 Windows 与 CI Ubuntu 各跑一次 |
| 覆盖率收集影响测试耗时 | 只收集 `--source=yak_agent`；不做阈值；超时设 20 分钟 |
| action 版本漂移 | 使用稳定 tag；后续统一固定 SHA |
| workflow 跨边界 | 先取得用户确认；不主动创建 PR |
| CI 误触发 UI/Java 测试 | 严格 paths 过滤；不设置 `workflow_call` 给其他 workflow 复用 |

回滚：

- 删除 `agent-ci.yml` 即可停止门禁；`uv.lock` 和 `coverage` dev 依赖可保留，
  不影响 pip 安装；
- 分支保护 required checks 可在仓库设置中移除。

## 8. 变更记录

- 2026-11-23：初版。基于 Dify `d9622af` 与 DataHub `351ec41` 的 CI 结构，
  确定 `uv + lock + ruff + unittest + contract` 三 job 方案。
- 2026-11-23：实施。新增 `.github/workflows/agent-ci.yml`；提交 `uv.lock`
  （147 packages）；`coverage>=7` 加入 dev 依赖；README 补 uv 命令。
  本地用 Python 3.11 / 3.12 执行 `uv sync --locked --extra dev`，252 tests、
  ruff check/format、契约校验全部通过。GitHub 首跑发现
  `test_deleting_busy_session_returns_409` 对本地 `.env` 有隐式依赖，已补
  `_get_settings` patch；重跑 `Lint`、`Test (3.11)`、`Test (3.12)`、
  `Agent Contract` 全部通过。PR #1900。