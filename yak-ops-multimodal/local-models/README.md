# 本地开源模型测试网关

用于在本地 CPU 环境验证 yak-ops 多模态链路，不依赖 GPU：

- Embedding：`BAAI/bge-small-zh-v1.5`（Sentence-Transformers，512 维）
- ASR：`openai/whisper-tiny`（Transformers Whisper，CPU）
- OCR：Worker 内置 Tesseract；本地无 Tesseract 时可选 `MULTIMODAL_OCR_ENGINE=rapidocr`，使用 RapidOCR（ONNX Runtime CPU，中英文）

> 仅用于本地开发/联调，不是生产推理服务。

## 依赖

```bash
pip install torch sentence-transformers transformers scipy soundfile fastapi uvicorn imageio-ffmpeg
# 可选：本地 OCR（不依赖 Tesseract 系统命令）
pip install rapidocr
```

## 模型下载

可先从 HuggingFace（或 `HF_ENDPOINT=https://hf-mirror.com`）下载到本地目录：

- `BAAI/bge-small-zh-v1.5`
- `openai/whisper-tiny`

## 启动网关

```bash
python yak-ops-multimodal/local-models/openai_gateway.py \
  --host 127.0.0.1 --port 19000 \
  --embedding-model /path/to/bge-small-zh-v1.5 \
  --asr-model /path/to/whisper-tiny
```

暴露接口：

- `POST /v1/embeddings`
- `POST /v1/audio/transcriptions`（支持 `json` / `verbose_json` / `text`）
- `GET /v1/models`
- `GET /health`

在 yak-ops 中创建 Provider 时：

- Embedding Provider：`baseUrl=http://127.0.0.1:19000/v1`，`model=bge-small-zh-v1.5`，`dimensions=512`
- ASR Provider：`baseUrl=http://127.0.0.1:19000/v1`，`model=whisper-tiny`

## 本地 Worker OCR（无 Tesseract）

```bash
pip install -e "./yak-ops-multimodal/worker[parsers,rapidocr]"
export MULTIMODAL_OCR_ENGINE=rapidocr
```

未显式设置时，Worker 默认 `auto`：检测到 `rapidocr` 优先使用，否则使用 `pytesseract`。
