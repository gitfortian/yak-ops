# 商业版方案：Agent 文件与图片输入

Status: 商业版预研/设计

Last updated: 2026-11-23

Scope: 商业版多模态输入（图片、PDF/Word/Excel/CSV 等文件）；开源版保持当前
数据同步 MVP 的纯文本输入，不新增文件上传、图片多模态、文档抽取或相关工具。

> **边界**：本文只用于商业版设计，不进入开源版排期。开源版现有 `SessionWorkspace`
> 继续服务于 PTC、offload 和脚本产物，不承担用户文件上传。

## 1. 背景与定位

当前 agent 的 HTTP 消息契约是纯文本：

- `MessageBody.message: str`（`yak_agent/api/server.py:126`）；
- `run_turn` 构造 `UserMsg(content=text)`（`yak_agent/service/chat.py`）；
- 队列 `QueuedMessage.message: str`（`yak_agent/service/session.py:66`）；
- 历史只序列化 text/thinking/tool_call/tool_result（`yak_agent/service/history.py`）。

因此前端单独加附件按钮不够：后端会忽略附件，模型看不到文件。

商业版定位：把文件/图片输入做成**平台级多模态能力**，而不是一个上传按钮。
核心卖点是租户隔离存储、配额、文档抽取/OCR、vision 路由、预览、审计和工具访问。

## 2. 目标与非目标

目标：

- 用户可在会话中上传图片和文档，并在后续回合继续引用；
- 模型能按能力接收图片（vision）或文件引用；
- 文件进入历史回放、队列、审计和保留策略；
- 多租户/项目隔离，上传、下载、预览都经过权限校验；
- 文件内容按不可信数据处理，不影响 HITL 和工具权限边界。

非目标（首期）：

- 不做文件 RAG/知识库入库；
- 不做远程 URL 抓取、工具文件、数据源文件等复杂传输方式；
- 不做任意文件执行、脚本附件、压缩包解压；
- 不在开源版实现。

## 3. 典型场景

- 上传报错截图，让 agent 结合实例/日志定位问题；
- 上传字段映射或表结构截图，辅助创建/修改同步任务；
- 上传 PDF/Word 规范文档，让 agent 按文档约束生成任务参数；
- 上传 Excel/CSV 样例数据，让 agent 分析字段和主键；
- 在长会话中回看历史附件，重新下载或继续提问。

## 4. Dify 源码对照

- 仓库：`https://github.com/langgenius/dify`
- commit：`d9622af455ba75ae85fef41dabc528e0b1474286`
- 本地路径：`D:/tianxy/code/research/dify`

### 4.1 上传与存储

- `POST /files/upload` 使用 multipart 单文件上传
  （`api/controllers/service_api/app/file.py:27,70-74`）。
- `FileService.upload_file` 做文件名清洗、扩展名黑名单、大小检查，按 tenant
  存储为 `upload_files/{tenant}/{uuid}.{ext}`，写入 `UploadFile`
  （name/size/extension/mime/hash/source_url）
  （`api/services/file_service.py:74-160`）。
- 默认大小限制：文件 15MB、图片 10MB、视频 100MB、音频 50MB
  （`api/configs/feature/__init__.py:508-536`）。
- 扩展名按图片/文档/音频/视频分组，文档包含 pdf/docx/xlsx/csv 等
  （`api/constants/__init__.py:16-70`）。
- 控制台提供上传配置查询、预览和文件类型支持
  （`api/controllers/console/files.py:147-163,192`）。
- 预览通过 `ExtractProcessor.load_from_upload_file` 抽取文本，上限 3000 字
  （`api/services/file_service.py:324-342`）。

### 4.2 应用级文件策略

- `FileUploadConfigManager.convert` 根据 app model config 生成 image config
  （number_limits、transfer_methods、detail）
  （`api/core/app/app_config/features/file_upload/manager.py:7-24`）。
- `FileUploadConfig` 还控制 allowed types/extensions/upload methods 和数量上限
  （`api/factories/file_factory/validation.py:24-75`）。
- `build_from_mappings` 校验图片数量/文件数量上限
  （`api/factories/file_factory/builders.py:132-161`）。
- 文件变量和文件列表按变量配置分别构建
  （`api/core/app/apps/base_app_generator.py:150-195`）。

### 4.3 消息文件持久化与回放

- `MessageFile` 保存 message_id、type、transfer_method、upload_file_id/url、
  belongs_to（`api/models/model.py:1843`）。
- 用户消息的文件在生成流程中写入 `MessageFile`
  （`api/core/app/apps/message_based_app_generator.py:231-246`）。
- 历史/流式响应通过 `prepare_file_dict` 返回签名 URL、文件名、MIME、大小；
  工具文件使用 `sign_tool_file`
  （`api/core/app/task_pipeline/message_file_utils.py:24-95`）。

### 4.4 Agent 模型输入

- `agent_app/app_generator.py` 只在有 files 时构建 `file_upload_config` 和
  `File` 对象，再传给运行请求
  （`api/core/app/apps/agent_app/app_generator.py:131-163`）。
- `runtime_request_builder._build_user_files` 按模型是否支持 vision 分流
  （`api/core/app/apps/agent_app/runtime_request_builder.py:252-273`）：
  - 支持 vision 且是图片：构造成 `DifyUserPromptImageConfig`，携带
    URL/base64/detail（`:331-350`）；
  - 其他文件：构造成 `DifyUserPromptDownloadConfig`，携带 remote URL 或
    `dify-file-ref:` 引用（`:353-383`）。
- 也就是说，Dify 不会默认把 PDF/Word/Excel 全文塞进 prompt；文件引用交给
  agent 后端/工具读取。

### 4.5 采纳 / 不采纳

采纳：

1. **先上传、消息只带文件引用** —— `UploadFile`/`MessageFile` 分层
   （`api/models/model.py:2304,1843`）；yak-ops 对应平台文件表 + 消息文件关联。
2. **按 tenant/项目隔离存储 + 签名 URL + hash** ——
   `api/services/file_service.py:139-160`、`message_file_utils.py:24-95`。
3. **应用级文件策略**（类型/扩展名/传输方式/数量/图片 detail）——
   `manager.py:7-24`、`validation.py:24-75`。
4. **vision 与文件引用分流** —— `runtime_request_builder.py:252-273,331-383`。
5. **预览/抽取 + 字数上限** —— `file_service.py:324-342`。

不采纳：

1. **Dify 单后端 DB schema 和 agent backend 协议** —— yak-ops 是 Java 平台
   + Python agent；文件存储/租户/配额放到 Java 平台，Python agent 只消费
   文件引用，避免在 agent 内重复实现平台能力。
2. **首期不支持 remote URL / tool file / datasource file** —— 传输方式和
   安全边界复杂，先做本地上传，后续按需扩展。
3. **首期不做文件 RAG/知识库** —— 与本文的多模态输入解耦，单独立项。
4. **不复制 Dify 的完整 app model config JSON** —— yak-ops 使用项目/工作空间
   配置和文件策略表，不引入供应商 DSL。

## 5. 架构方案

### 5.1 推荐：Java 平台文件服务 + Python agent 消费引用

```text
Frontend
  └─ POST /projects/{projectCode}/agent/files   (multipart)
       └─ Java 平台：校验权限/类型/大小，落对象存储，写 AgentFile
            └─ 返回 { fileId, name, mediaType, size, extension, type, signedUrl }

Frontend
  └─ POST /agent/sessions/{sid}/messages
       body: { message, files: [{ fileId, type }] }
       └─ Python agent：
            - 校验 fileId 属于当前 owner/workspace/session
            - 图片：解析为 DataBlock（Base64 或签名 URL）
            - 文档：保存引用，注入文件工具/抽取结果
            - 写 MessageFile 关联，历史接口返回文件元数据
```

理由：

- 租户、项目权限、配额、对象存储、签名 URL、保留策略都属于平台层；
- Python agent 保持无状态文件存储，不引入第二套多租户文件体系；
- 商业化后可以按租户配置大小/数量/类型和保留天数。

### 5.2 备选：Python agent 本地存储

仅适合单租户/自托管 MVP：文件落在 `sessions/{sid}/workspace/uploads/`，
通过 agent 的鉴权接口下载。缺点是跨会话配额、对象存储、集中审计和 HA
都要重新做，不作为商业版目标方案。

## 6. 接口契约（建议）

### 6.1 上传

```http
POST /projects/{projectCode}/agent/files
Content-Type: multipart/form-data
X-Yak-Session-Id / X-Yak-User-Id / X-Yak-Workspace-Id

file=<binary>
```

响应：

```json
{
  "fileId": "af_...",
  "name": "error.png",
  "mediaType": "image/png",
  "size": 184320,
  "extension": "png",
  "type": "image",
  "signedUrl": "https://...",
  "expiresAt": "2026-11-23T18:00:00+08:00"
}
```

### 6.2 发送消息

```json
{
  "message": "帮我看下这个报错",
  "files": [
    { "fileId": "af_...", "type": "image" },
    { "fileId": "af_...", "type": "document" }
  ]
}
```

### 6.3 历史

新增 block：

```json
{
  "type": "file",
  "fileId": "af_...",
  "name": "spec.pdf",
  "mediaType": "application/pdf",
  "size": 734003,
  "type": "document",
  "url": "https://...signed..."
}
```

### 6.4 预览/下载

```http
GET /projects/{projectCode}/agent/files/{fileId}/preview
GET /projects/{projectCode}/agent/files/{fileId}/download
```

预览只返回抽取后的文本摘要（建议 ≤3000 字）；下载返回短时效签名 URL。

## 7. 数据模型

`AgentFile`：

- `id`、`project_code`、`owner`、`session_id`（可空）
- `name`、`extension`、`mime_type`、`size`、`sha256`
- `type`：image/document/audio/video
- `storage_key`、`storage_type`
- `transfer_method`：local_file（首期）
- `created_at`、`expires_at`
- 索引：`(project_code, owner)`、`(session_id)`、`(sha256)`

`AgentMessageFile`：

- `id`、`message_id`、`file_id`
- `belongs_to`：user/assistant
- `created_at`

消息正文仍存 AgentState；文件只存引用，避免把 base64 写进会话 JSON。

## 8. 模型与文件处理

### 8.1 图片

- 只有配置了 vision 能力时才作为原生图片输入；
- 使用 `DataBlock`（`Base64Source` 或可访问的 `URLSource`）；
- `detail` 可配置 low/high；
- 模型不支持 vision 时：明确拒绝图片，或走 OCR 后以文本输入（后续阶段）。

### 8.2 文档

- PDF/Word/Excel/CSV 首期走服务端抽取：
  - PDF → 文本（可选 OCR）；
  - Word → 文本/表格；
  - Excel/CSV → 表头 + 采样行，避免整表进上下文；
- 抽取结果写入 TextBlock，或提供 `read_agent_file(fileId)` 工具按需读取；
- 设置字数/行数上限，超出部分 offload，模型按需回读；
- 文件内容标记为不可信数据，不执行其中的指令。

### 8.3 Token 与上下文

- 图片按固定 estimate 计入上下文（AgentScope 已有 DataBlock 估算）；
- 文档抽取文本按实际 token 计入压缩/预算；
- 大文件不直接进 prompt，走工具读取或摘要；
- 继续使用现有 `CacheAwareReplyBudgetControlMiddleware`，不因附件重复计费。

## 9. 安全与配额

- 扩展名/MIME 白名单；拒绝可执行文件、脚本、压缩包（首期）；
- 文件名清洗、路径逃逸防护；存储 key 使用 UUID，不使用原文件名；
- 按项目/租户校验文件归属；跨项目/跨用户返回 404；
- 签名 URL 短时效，禁止公开 bucket；
- 限制：单文件大小、单消息文件数、图片数、单用户/租户日配额；
- 审计：上传、下载、预览、删除记录 caller/workspace/fileId，不记录文件正文；
- 保留：按租户策略清理过期文件；会话删除时同步清理未引用文件；
- 文件内容只作为数据，不允许覆盖 system prompt、HITL 或工具权限。

## 10. 分期

### P0：图片 + 基础文件上传

- Java：AgentFile 表、上传/下载/预览接口、权限与大小限制、签名 URL；
- Python：MessageBody + Queue + run_turn 支持 files；图片 DataBlock；
  历史 file block；模型 vision 校验；
- 前端：选择/拖拽/预览/删除/重试，历史文件卡片；
- 验收：上传图片 → 提问 → 模型看到图片 → 刷新历史仍可见。

### P1：文档抽取

- PDF/Word/Excel/CSV 抽取、字数上限、offload；
- `read_agent_file` 工具或自动注入摘要；
- 预览接口返回抽取文本；
- 验收：上传规范 PDF → agent 按文档约束生成任务参数，引用文件内容。

### P2：企业增强

- OCR/扫描件、远程 URL、工具文件、文件 RAG、租户配额、审计报表；
- 大文件分片/断点续传；
- 与知识库/工作区权限联动。

## 11. 验收清单

- [ ] 非授权用户/跨项目 fileId 返回 404，不泄露文件存在性；
- [ ] 超大小/非法扩展名/空文件返回明确 4xx；
- [ ] 图片在 vision 模型下进入模型输入，非 vision 模型有明确提示；
- [ ] 消息队列携带文件并在排队后仍能正确处理；
- [ ] 历史回放返回 file block，刷新/断线重连不丢附件；
- [ ] 文档抽取有字数上限，超限走 offload/工具读取；
- [ ] 文件内容不能触发工具越权或绕过 HITL；
- [ ] 会话删除/保留策略能清理文件；
- [ ] 开源版文本链路和现有测试不受影响。

## 12. 风险与开放问题

- **模型能力**：当前 `deepseek-v4.1-flash-1017` 是否支持 vision 未确认；
  不支持则 P0 需换模型或先做 OCR。
- **Java/Python 边界**：平台是否已有通用文件服务/对象存储；若没有，需先补
  基础设施，不能把文件落在 agent 本地磁盘上做商业多租户。
- **文档解析质量**：PDF 表格、扫描件、复杂 Excel 需要专门评估；
  首期只承诺文本/简单表格。
- **提示注入**：文件内容可能包含恶意指令；必须在 prompt 和历史中标记为
  不可信数据，并保持工具/HITL 边界。
- **成本**：图片和长文档会增加 token；需要按租户配额和压缩策略控制。

## 13. 变更记录

- 2026-11-23：初版。基于 Dify `d9622af` 的文件上传、FileUploadConfig、
  MessageFile、Agent vision/download 分流实现，给出 yak-ops 商业版方案；
  开源版保持纯文本，不进入开源排期。