#!/usr/bin/env python3
"""Local multimodal smoke test: OCR -> audio extraction -> ASR -> embedding.

Prerequisites:
  - Worker optional parser dependencies (Pillow, RapidOCR or Tesseract, ffmpeg/ffprobe)
  - Local model gateway running (openai_gateway.py)
"""
import argparse
import json
import sys
from pathlib import Path

import numpy as np
import requests

REPO_WORKER = Path(__file__).resolve().parents[1] / "worker"
if str(REPO_WORKER) not in sys.path:
    sys.path.insert(0, str(REPO_WORKER))

from yak_ops_mm_worker.parsers import ParseContext, parse_file  # noqa: E402


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--gateway-url", default="http://127.0.0.1:19000")
    parser.add_argument("--image", required=True)
    parser.add_argument("--audio", required=True)
    parser.add_argument("--work-dir", default="D:/tianxy/mm_test_assets/smoke_work")
    args = parser.parse_args()
    gateway = args.gateway_url.rstrip("/")
    work_dir = Path(args.work_dir)
    work_dir.mkdir(parents=True, exist_ok=True)

    image_path = Path(args.image)
    image_result = parse_file(
        image_path,
        ParseContext(
            filename=image_path.name,
            extension=image_path.suffix.lstrip("."),
            modality="IMAGE",
            ocr_enabled=True,
            work_dir=work_dir,
        ),
    )
    ocr_text = "\n".join(
        segment.get("text", "") for segment in image_result.ir.get("segments", [])
    ).strip()
    assert ocr_text, "OCR extracted no text"
    print("[1/3] OCR:", image_result.processor)
    print(ocr_text)

    audio_path = Path(args.audio)
    audio_result = parse_file(
        audio_path,
        ParseContext(
            filename=audio_path.name,
            extension=audio_path.suffix.lstrip("."),
            modality="AUDIO",
            work_dir=work_dir,
        ),
    )
    assert audio_result.audio is not None and audio_result.audio.path.is_file(), "audio extraction failed"
    print("[2/3] Audio extracted:", audio_result.audio.path, audio_result.audio.path.stat().st_size, "bytes")
    with audio_result.audio.path.open("rb") as handle:
        response = requests.post(
            gateway + "/v1/audio/transcriptions",
            files={"file": ("audio.wav", handle, "audio/wav")},
            data={"model": "whisper-tiny", "response_format": "verbose_json"},
            timeout=180,
        )
    response.raise_for_status()
    asr = response.json()
    asr_text = str(asr.get("text") or "").strip()
    assert asr_text, "ASR returned empty text"
    print("ASR:", asr_text)
    print("ASR duration:", asr.get("duration"), "segments:", len(asr.get("segments") or []))

    texts = [ocr_text.replace("\n", " "), asr_text, "完全无关的一条测试文本"]
    embed_response = requests.post(
        gateway + "/v1/embeddings",
        json={"model": "bge-small-zh-v1.5", "input": texts},
        timeout=60,
    )
    embed_response.raise_for_status()
    payload = embed_response.json()
    vectors = np.asarray([item["embedding"] for item in payload["data"]], dtype=float)
    assert vectors.shape[0] == len(texts), "embedding count mismatch"
    print("[3/3] Embedding shape:", vectors.shape)
    print("Similarity matrix:")
    print(np.round(vectors @ vectors.T, 4))
    print(json.dumps({
        "ocrProcessor": image_result.processor,
        "ocrChars": len(ocr_text),
        "asrChars": len(asr_text),
        "embeddingDimensions": int(vectors.shape[1]),
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
