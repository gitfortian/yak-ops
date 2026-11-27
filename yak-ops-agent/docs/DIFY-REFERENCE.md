# Dify 源码参考索引

Last updated: 2026-11-23

本文件是 [DISCIPLINE.md](DISCIPLINE.md) 第 9 节的配套索引：做 agent 大功能
方案前，先在这里找到 Dify 的对应实现，读源码、记行号，再写“采纳/不采纳”。

## 1. 源码位置与版本

- 仓库：`https://github.com/langgenius/dify`
- commit：`d9622af455ba75ae85fef41dabc528e0b1474286`（2026-11-20）
- 本地路径：`D:/tianxy/code/research/dify`
- 拉取方式：

```bash
git clone --depth 1 --filter=blob:none --sparse https://github.com/langgenius/dify.git
cd dify
git sparse-checkout set api/core/app/apps api/core/app/task_pipeline \
  api/core/app/entities api/services api/controllers/service_api api/models
```

更新源码：

```bash
git fetch --depth 1 origin main
git reset --hard origin/main
git rev-parse HEAD   # 把新 commit 写回本文件
```

## 2. 功能 → 源码映射

| 功能 | 主要源码 | 已核对的结论 |
| --- | --- | --- |
| chat / agent_chat 生成生命周期 | `api/core/app/apps/chat/app_generator.py:204,234-236`；`agent_chat/app_generator.py:216,235-247` | 先建 conversation/message，再启动独立线程；HTTP 侧只消费队列 |
| 队列与 listener | `api/core/app/apps/base_app_queue_manager.py:64-66,85-106` | `queue.Queue` + 每轮检查 stop + 每 10s ping |
| 停止标志与归属 | `base_app_queue_manager.py:61-62,189-204,217-239` | `generate_task_belong:{task_id}`（1800s）+ stop flag（600s），按 owner 校验 |
| stop API | `api/controllers/service_api/app/completion.py:489-536`；`api/services/app_task_service.py:403-429` | 按 task_id 调用，忽略返回值，始终 200 |
| 停止时保存部分答案 | `api/core/app/task_pipeline/easy_ui_based_generate_task_pipeline.py:325-373` | `_save_message` 后照常发 `message_end` |
| SSE 消费与 ping | `api/core/app/apps/streaming_utils.py:35,52-55` | 订阅开始先发 ping，之后按间隔续 ping |
| topic 订阅空闲超时 | `api/core/app/apps/message_based_app_generator.py:318-334` | `idle_timeout=300`，仅 advanced_chat/workflow 使用 |
| 初始会话标题 | `api/core/app/apps/message_based_app_generator.py:170` | `query[:20] + "…"`，生成前写入 |
| 异步会话标题 | `api/core/app/task_pipeline/message_cycle_manager.py:94-105`；`services/conversation_name_generator.py` | 首条消息后 `Timer(1, ...)` 后台线程调用模型 |
| 有界 join worker | `base_app_generator.py:36,93-114`；`advanced_chat/app_generator.py:668-674` 等 | 仅 advanced_chat/pipeline/workflow 包装；chat 路径没有 |
| Python CI / 依赖管理 | `.github/workflows/dify-agent-tests.yml:33-47`；`.github/workflows/api-tests.yml:90-172`；`dify-agent/Makefile:25-36` | uv + lock 检查 + ruff + pytest；只读权限、并发取消、覆盖率上报 |
| advanced_chat/workflow 订阅启动 | `api/services/app_generate_service.py:281-292,292,348` | 先订阅，再由 `on_subscribe` 入队执行 |
| workflow 快照重放 | `api/controllers/service_api/app/workflow_events.py:43` | `include_state_snapshot` 从持久化快照补偿 |
| Agent App 取消游标 | `api/core/app/apps/agent_app/app_runner.py:866-917` | `last_event_id` 作为后端取消游标，不是客户端重放 |
| 上下文 token 预算/裁剪 | `api/core/memory/token_buffer_memory.py:95-103,338-348` | 按 `max_token_limit` 从最旧消息开始 `pop(0)`；无摘要、无 offload |

尚未系统阅读、下次做对应功能前必须补读的目录：

- `api/core/app/apps/agent_app/**`（Agent 运行时、会话存储）
- `api/core/memory/**`、`api/core/rag/**`（记忆/检索，如果做 ReMe 类功能）
- `api/core/tools/**`、`api/core/workflow/**`（工具协议、工作流节点）
- `api/core/app/apps/workflow/command_channels.py`（暂停/恢复命令）

## 3. 方案里的标准写法

每个大功能方案固定加一节：

```markdown
## Dify 源码对照

- commit：<sha>
- 采纳：
  1. <结论> —— 源码 `path:line`；本项目落地位置 `<path>`
- 不采纳：
  1. <结论> —— 源码 `path:line`；原因：<栈/许可证/复杂度/单进程限制>
```

要求：

- 每条结论都有 `文件:行号`；
- 不采纳也必须给出原因，不能只写“不适用”；
- 代码片段只在必要处引用，禁止整段复制；
- 许可证按 DISCIPLINE 第 9.3 节处理。

## 4. 已完成的对照

- 会话生命周期（4.1/4.2/4.4/4.3/4.6）：
  [archive/session-lifecycle.md](archive/session-lifecycle.md) 第 16 节。

后续新增大功能时，把方案链接补到本节。