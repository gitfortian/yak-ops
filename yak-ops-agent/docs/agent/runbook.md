# Agent 运维 Runbook

适用：`yak-ops-agent` 的日常巡检、报告交付和评估基线。

## 1. 前置条件

| 项 | 要求 |
| --- | --- |
| Python | 3.11+，已安装 `yak-ops-agent` 依赖 |
| 沙箱 | `cocoon` 可用（确定性巡检和技能脚本都依赖它） |
| 平台访问 | `YAK_OPS_BASE_URL` + `YAK_OPS_TOKEN`，或 `--session-id` |
| 模型 | 仅 `--inspect-ai` / 交互模式需要 `LLM_BASE_URL` / `LLM_API_KEY` / `LLM_MODEL`；确定性巡检不需要 |
| 审计 | 默认 `logs/audit/YYYY-MM-DD.jsonl`，`YAK_AGENT_AUDIT_DIR` 可改 |

快速自检：

```bash
cd yak-ops-agent
.venv/Scripts/python -c "from yak_agent.ptc import runner; print(runner.cocoon_available())"
```

## 2. 巡检

### 确定性模式（推荐用于 cron）

不经过模型，直接运行 `project-inspection/project_health.py`：

```bash
.venv/Scripts/python -m yak_agent.cli \
  --project-code 1 \
  --inspect --days 7 \
  --report-dir reports/inspection \
  --fail-on-high
```

- 退出码：`0` 正常；`1` 有新增/持续 high（`--fail-on-high`）；`2` 巡检执行失败（沙箱/令牌/接口/脚本）；
- 输出：Markdown 报告到 stdout，并写 `reports/inspection/`；
- 不需要 LLM 配置。

### 模型叙述模式

```bash
.venv/Scripts/python -m yak_agent.cli --project-code 1 --inspect-ai --days 7
```

使用 `general`（运维视图）profile，由模型组织结论；检测仍来自同一脚本。需要 LLM 配置。

### Linux cron 示例

```cron
0 8 * * * cd /opt/yak-ops-agent && \
  YAK_OPS_BASE_URL=https://yak-ops.example/yak-ops \
  YAK_OPS_TOKEN=*** \
  .venv/bin/python -m yak_agent.cli --project-code 1 --inspect --days 7 \
    --report-dir /var/lib/yak-ops-agent/reports/inspection --fail-on-high \
    >> /var/log/yak-ops-agent/inspection.log 2>&1
```

Windows 任务计划程序等价命令（cmd，参数按实际路径替换）：

```bat
schtasks /Create /SC DAILY /TN "YakOpsInspection" /ST 08:00 /TR "D:\yak-ops\yak-ops-agent\.venv\Scripts\python.exe -m yak_agent.cli --project-code 1 --inspect --days 7 --report-dir D:\yak-ops\reports\inspection --fail-on-high"
```

## 3. 报告与状态

| 文件 | 说明 |
| --- | --- |
| `inspection-<project>-<UTC>.json` | 原始检测结果 + 去重报告 |
| `inspection-<project>-<UTC>.md` | 确定性 Markdown 报告 |
| `state-<project>.json` | finding 的 firstSeen / lastSeen，按项目隔离 |

- 状态：`new` / `ongoing` / `resolved` / `unknown`；
- 只有对应域 `coverage.complete=true` 且 `itemsTruncated=false` 时才判 `resolved`，否则保留为 `unknown`；
- 报告保留最近 90 份，超出自动清理；
- `reports/` 已在 `.gitignore`，不要提交运行产物。

## 4. 失败处理

| 现象 | 处理 |
| --- | --- |
| 退出码 2，提示 cocoon | 安装/修复 cocoon 沙箱；确定性模式没有降级路径 |
| 退出码 2，HTTP 401/403 | 检查 `YAK_OPS_TOKEN` / `--session-id` 与项目权限 |
| `overlapRisk=true` | 同步扫描达到 500 上限，调度段可能仍含未排除的同步工作流；总计不是精确值，需缩小窗口或提高上限（后续项） |
| `itemsTruncated=true` | 异常条目超过上限；本次不判 `resolved`，需要缩小窗口 |
| `coverage.<domain>.complete=false` | 该域样本不完整，报告中的缺失项只是“未知”，不是“已恢复” |
| 报告没有 owner | 实例接口未返回负责人；当前不承诺 owner，需要时从定义接口补充（后续项） |

## 5. 评估基线

静态检查（无模型/后端，提交前必跑）：

```bash
.venv/Scripts/python smoke/golden_eval.py --static
```

真实轨迹（需要模型和 yak-ops 后端）：

```bash
.venv/Scripts/python smoke/golden_eval.py --live --project-code 1
# 只跑部分用例
.venv/Scripts/python smoke/golden_eval.py --live --project-code 1 --ids E1,E5,E7
```

- 运行前先做只读预检；凭据/后端不可用时退出 2，不把 401 轨迹计入结果；
- 指标：passRate、analysis 激活率、非 analysis 工具单次超 8KB 数、analysis 工具超 8KB 数、工具错误数；
- 默认 passRate < 90% 退出 1；结果写 `reports/evals/golden-<UTC>.json`；
- 断言的是工具轨迹，不是 LLM judge；回答质量仍需人工抽查。

## 6. 变更流程

1. 开发完成后先做深度 review（正确性/契约/测试/文档/影响面）；
2. 本地检查全绿：unittest、ruff、契约校验、`golden_eval --static`；
3. 商业分支只做本地提交，不推送；提交信息写清修复点和行为变化。