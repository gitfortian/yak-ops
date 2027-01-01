# Yak Ops Multimodal Extraction Worker

独立 CPU Python Worker，用于多模态数据接入的解析抽取阶段：领取平台 `EXTRACT` 任务，下载原始文件，解析为 Content IR 与可选音频产物，并上传到平台 Blob 存储。

## 目录结构

```text
worker/
├── pyproject.toml
├── README.md
├── yak_ops_mm_worker/
│   ├── __init__.py
│   ├── __main__.py      # CLI 入口：python -m yak_ops_mm_worker
│   ├── client.py        # 平台内部 API 客户端
│   ├── parsers.py       # 解析器注册表与 Content IR 构建
│   └── runner.py        # 任务循环、心跳、产物上传、完成/失败上报
└── tests/               # 标准库 unittest 测试
```

## 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `MULTIMODAL_API_BASE` | `http://127.0.0.1:12345/yak-ops` | 平台 API 基础地址 |
| `MULTIMODAL_WORKER_TOKEN` | `yak-ops-multimodal-worker` | 请求头 `X-Multimodal-Worker-Token` |
| `MULTIMODAL_WORKER_ID` | `<hostname>-<pid>` | Worker 标识 |
| `MULTIMODAL_POLL_INTERVAL` | `2.0` | 无任务时的轮询间隔（秒） |
| `MULTIMODAL_OCR_ENGINE` | `auto` | `auto` / `tesseract` / `rapidocr` |

## 运行

```bash
cd yak-ops-multimodal/worker
python -m yak_ops_mm_worker            # 常驻轮询
python -m yak_ops_mm_worker --once     # 至多处理一个任务后退出（即使没有任务也退出码 0）
```

核心运行只依赖 Python 3.9+ 标准库。各类解析器的可选依赖见 `pyproject.toml` 的 `parsers` extra：

```bash
pip install -e ".[parsers]"
```

- PDF：`PyMuPDF`（`fitz`），扫描页 OCR 额外需要 `Pillow` + `pytesseract`
- DOCX / PPTX / XLSX：`python-docx`、`python-pptx`、`openpyxl`
- 图片：`Pillow` + `pytesseract`（OCR 开启时），或 `Pillow` + `rapidocr`（CPU ONNX OCR，适合本机/无 Tesseract 环境，中英文识别效果更好）
- 音频/视频：系统需安装 `ffmpeg` 与 `ffprobe`，视频关键帧 OCR 需要 `Pillow` + OCR 引擎

缺失可选库或系统命令时，任务会以清晰错误信息失败。

OCR 引擎可通过 `MULTIMODAL_OCR_ENGINE` 控制：`auto`（默认，检测到 `rapidocr` 时优先使用，否则使用 Tesseract）、`tesseract`、`rapidocr`。本地安装 RapidOCR：

```bash
pip install -e ".[parsers,rapidocr]"
```

## 协议

- `POST {base}/internal/multimodal/jobs/claim`，请求体 `{"workerId": "..."}`；仅处理 `jobType == "EXTRACT"` 的任务。
- `POST {base}/internal/multimodal/jobs/{id}/heartbeat`，处理期间后台线程每 `leaseSeconds / 3` 秒发送一次。
- `GET {base}/internal/multimodal/blobs?key=<urlencoded>`，流式下载原始文件到临时文件。
- `POST {base}/internal/multimodal/blobs?key=<urlencoded>`，`application/octet-stream` 上传产物。
- `POST {base}/internal/multimodal/jobs/{id}/complete`，返回 `artifacts`（必须包含 `CONTENT_IR`，音视频附带 `AUDIO_WAV`）与 `metadata`。
- `POST {base}/internal/multimodal/jobs/{id}/fail`，任意处理异常（包括完成上报失败）都会上报错误信息。

以上接口均携带 `X-Multimodal-Worker-Token` 请求头，响应按 `{"code": 0, "data": ...}` envelope 校验。

## Content IR

```json
{
  "schemaVersion": 1,
  "modality": "DOCUMENT|IMAGE|AUDIO|VIDEO",
  "metadata": {},
  "segments": [
    {
      "type": "TEXT|TABLE|IMAGE|AUDIO|VIDEO_FRAME",
      "text": "...",
      "markdown": null,
      "locator": {
        "pageNo": 1,
        "timeFromMs": null,
        "timeToMs": null,
        "bbox": null,
        "frameIndex": null
      },
      "metadata": {}
    }
  ]
}
```

- 文档/图片解析结果写入 `CONTENT_IR` 产物 `<artifactPrefix>content-ir.json`。
- 音频/视频抽取的 16k 单声道 WAV 写入 `<artifactPrefix>audio.wav`（`AUDIO_WAV`），Content IR 中可保留空 `segments`，由 Java 控制面调用 ASR 后补齐转写。
- 视频按 `videoKeyframeIntervalSeconds` 抽帧并 OCR，输出 `VIDEO_FRAME` 段，携带 `timeFromMs`、`timeToMs`、`frameIndex`。
- 图片 OCR 启用但未识别到文本时会以 `OCR 未提取到文本` 明确失败；未启用 OCR 时生成 `IMAGE: <filename>` 占位文本。

## 测试

```bash
cd yak-ops-multimodal/worker
python -m unittest discover -s tests -q
```

测试仅依赖标准库；未安装的可选解析库会自动跳过对应用例。`tests/test_runner.py` 使用 Fake Client 与临时 txt 文件验证完成/失败上报流程。
