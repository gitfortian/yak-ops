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

- 退出码：`0` 正常；`1` 有新增/持续 high（`--fail-on-high`）；`2` 巡检执行失败（沙箱/令牌/接口/脚本）；`3` 告警发送失败（报告已落盘）；
- 输出：Markdown 报告到 stdout，并写 `reports/inspection/`；
- 不需要 LLM 配置。

### 告警推送（可选）

```bash
YAK_AGENT_ALERT_WEBHOOK='https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=***' \
YAK_AGENT_ALERT_FORMAT=wecom \
.venv/Scripts/python -m yak_agent.cli --project-code 1 --inspect --days 7 \
  --report-dir reports/inspection --alert --fail-on-high
```

- `--alert` 只配合 `--inspect`；`--alert-dry-run` 打印告警文本但不发送；
- 格式：`generic`（默认，JSON `{"text","data"}`）、`wecom`、`dingtalk`；
- 级别：默认只发 `high`；`YAK_AGENT_ALERT_MIN_SEVERITY=medium` 可包含 watch；
- 去重：`new` 每次必发；`ongoing` 按 `YAK_AGENT_ALERT_COOLDOWN_MINUTES`（默认 1440）抑制；
- 发送成功后 state 写入 `lastAlertedAt`；发送失败不会回滚报告，也不会标记已告警；
- 负责人取工作流定义的 `userName`（定义负责人，不是值班人）；定义缺失时显示“负责人未提供”。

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
    --report-dir /var/lib/yak-ops-agent/reports/inspection --alert --fail-on-high \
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
| `state-<project>.json` | finding 的 firstSeen / lastSeen / lastAlertedAt，按项目隔离 |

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
| 报告 owner 为 `—` | 该任务/实例对应的 workflow 定义已不存在（孤儿），无法解析定义负责人 |
| 退出码 3 / 告警失败 | 检查 webhook 可达、机器人 key/签名、`--alert-format`；报告已落盘，可手动补发 |
| 有 high 但没有告警 | 检查 `YAK_AGENT_ALERT_MIN_SEVERITY`；ongoing 可能仍在冷却窗口内 |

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

### 巡检标注精度

`smoke/inspection_eval.py` 用人工标注核对确定性巡检的 precision：

```bash
# 以 docs/agent/inspection-labels.example.yaml 为模板填写
.venv/Scripts/python smoke/inspection_eval.py \
  --report reports/inspection/inspection-<project>-<UTC>.json \
  --labels /path/to/labels.yaml
```

- 标注值：`true_positive` / `false_positive` / `duplicate` / `ignore` / `needs_review`；
- precision = TP / (TP + FP + duplicate)；`ignore` / `needs_review` 不计入；
- 未标注项会列出，不影响分母；默认目标 0.8，未达标退出 1；
- 标注文件包含现场判断，放在运维自己的目录，不提交到仓库。

## 6. 变更流程

1. 开发完成后先做深度 review（正确性/契约/测试/文档/影响面）；
2. 本地检查全绿：unittest、ruff、契约校验、`golden_eval --static`；
3. 商业分支只做本地提交，不推送；提交信息写清修复点和行为变化。