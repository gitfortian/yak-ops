#!/usr/bin/env python3
"""Local CPU OpenAI-compatible gateway for multimodal smoke tests.

Exposes:
  POST /v1/embeddings
  POST /v1/audio/transcriptions
  GET  /v1/models
  GET  /health

Uses sentence-transformers for embeddings and transformers Whisper for ASR.
Designed for local development/testing only; not a production inference server.
"""
import argparse
import io
import json
import shutil
import subprocess
import tempfile
import threading
import time
from pathlib import Path
from typing import Any, Dict, List, Optional

import numpy as np
import soundfile as sf
import torch
import uvicorn
from fastapi import FastAPI, File, Form, UploadFile
from fastapi.responses import JSONResponse, PlainTextResponse
from scipy.signal import resample_poly
from sentence_transformers import SentenceTransformer
from transformers import WhisperForConditionalGeneration, WhisperProcessor

EMBEDDING_DIM_FALLBACK = 0
SAMPLE_RATE = 16000


def _load_audio(raw: bytes, filename: str) -> np.ndarray:
    suffix = Path(filename or "audio.wav").suffix or ".wav"
    try:
        audio, sample_rate = sf.read(io.BytesIO(raw), dtype="float32")
    except Exception:
        audio = None
        sample_rate = SAMPLE_RATE
        ffmpeg = None
        try:
            import imageio_ffmpeg

            ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        except Exception:
            ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            raise RuntimeError("无法解码音频，且未找到 ffmpeg")
        with tempfile.TemporaryDirectory(prefix="mm-asr-") as temp_dir:
            source = Path(temp_dir) / ("upload" + suffix)
            target = Path(temp_dir) / "converted.wav"
            source.write_bytes(raw)
            subprocess.run(
                [ffmpeg, "-y", "-i", str(source), "-ac", "1", "-ar", str(SAMPLE_RATE), str(target)],
                check=True,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                timeout=300,
            )
            audio, sample_rate = sf.read(str(target), dtype="float32")
    if audio is None:
        raise RuntimeError("音频解码失败")
    audio = np.asarray(audio, dtype=np.float32)
    if audio.ndim > 1:
        audio = audio.mean(axis=1)
    if sample_rate != SAMPLE_RATE:
        gcd = np.gcd(int(sample_rate), SAMPLE_RATE)
        audio = resample_poly(audio, SAMPLE_RATE // gcd, int(sample_rate) // gcd).astype(np.float32)
    return audio


class LocalModelRuntime:
    def __init__(self, embedding_model: str, asr_model: str, language: Optional[str] = None):
        self.language = language
        self.embedding = SentenceTransformer(embedding_model, device="cpu")
        self.embedding_lock = threading.Lock()
        self.whisper_processor = WhisperProcessor.from_pretrained(asr_model)
        self.whisper = WhisperForConditionalGeneration.from_pretrained(asr_model).to("cpu")
        self.whisper.eval()
        self.whisper_lock = threading.Lock()
        dimensions = getattr(self.embedding, "get_sentence_embedding_dimension", lambda: None)()
        self.embedding_dimensions = int(dimensions or 0)

    def embed(self, texts: List[str]) -> List[List[float]]:
        with self.embedding_lock:
            vectors = self.embedding.encode(
                texts,
                normalize_embeddings=True,
                batch_size=min(32, max(1, len(texts))),
                show_progress_bar=False,
            )
        if isinstance(vectors, np.ndarray):
            return vectors.astype(float).tolist()
        return [list(map(float, row)) for row in vectors]

    def transcribe(self, raw: bytes, filename: str) -> Dict[str, Any]:
        audio = _load_audio(raw, filename)
        duration = float(len(audio)) / float(SAMPLE_RATE)
        with self.whisper_lock:
            inputs = self.whisper_processor(audio, sampling_rate=SAMPLE_RATE, return_tensors="pt")
            generate_kwargs: Dict[str, Any] = {}
            if self.language:
                generate_kwargs["language"] = self.language
            with torch.no_grad():
                token_ids = self.whisper.generate(inputs.input_features, **generate_kwargs)
            text = self.whisper_processor.batch_decode(token_ids, skip_special_tokens=True)[0].strip()
        return {"text": text, "duration": duration, "language": self.language}


def create_app(runtime: LocalModelRuntime, embedding_name: str, asr_name: str) -> FastAPI:
    app = FastAPI(title="Yak Ops Local OpenAI-Compatible Gateway")

    @app.get("/health")
    def health() -> Dict[str, Any]:
        return {
            "status": "ok",
            "embeddingModel": embedding_name,
            "embeddingDimensions": runtime.embedding_dimensions,
            "asrModel": asr_name,
        }

    @app.get("/v1/models")
    def models() -> Dict[str, Any]:
        return {
            "object": "list",
            "data": [
                {"id": embedding_name, "object": "model", "owned_by": "local"},
                {"id": asr_name, "object": "model", "owned_by": "local"},
            ],
        }

    @app.post("/v1/embeddings")
    async def embeddings(payload: Dict[str, Any]) -> JSONResponse:
        raw_input = payload.get("input")
        if isinstance(raw_input, str):
            texts = [raw_input]
        elif isinstance(raw_input, list) and all(isinstance(item, str) for item in raw_input):
            texts = list(raw_input)
        else:
            return JSONResponse(
                status_code=400,
                content={"error": {"message": "input must be a string or string array", "type": "invalid_request_error"}},
            )
        if not texts:
            return JSONResponse(
                status_code=400,
                content={"error": {"message": "input must not be empty", "type": "invalid_request_error"}},
            )
        started = time.time()
        vectors = runtime.embed(texts)
        data = [
            {"object": "embedding", "index": index, "embedding": vector}
            for index, vector in enumerate(vectors)
        ]
        return JSONResponse(
            {
                "object": "list",
                "data": data,
                "model": str(payload.get("model") or embedding_name),
                "usage": {
                    "prompt_tokens": sum(max(1, len(text)) for text in texts),
                    "total_tokens": sum(max(1, len(text)) for text in texts),
                },
            }
        )

    @app.post("/v1/audio/transcriptions")
    async def transcriptions(
        file: UploadFile = File(...),
        model: str = Form(default=""),
        response_format: str = Form(default="json"),
        language: Optional[str] = Form(default=None),
    ):
        raw = await file.read()
        if not raw:
            return JSONResponse(
                status_code=400,
                content={"error": {"message": "audio file is empty", "type": "invalid_request_error"}},
            )
        runtime.language = language or runtime.language
        try:
            result = runtime.transcribe(raw, file.filename or "audio.wav")
        except Exception as exc:
            return JSONResponse(
                status_code=500,
                content={"error": {"message": str(exc), "type": "server_error"}},
            )
        if response_format == "text":
            return PlainTextResponse(result["text"])
        if response_format == "srt":
            return PlainTextResponse("1\n00:00:00,000 --> 00:00:00,000\n" + result["text"] + "\n")
        if response_format == "verbose_json":
            return JSONResponse(
                {
                    "task": "transcribe",
                    "language": result.get("language") or "unknown",
                    "duration": result["duration"],
                    "text": result["text"],
                    "segments": [
                        {
                            "id": 0,
                            "seek": 0,
                            "start": 0.0,
                            "end": result["duration"],
                            "text": result["text"],
                            "tokens": [],
                            "temperature": 0.0,
                            "avg_logprob": 0.0,
                            "compression_ratio": 1.0,
                            "no_speech_prob": 0.0,
                        }
                    ],
                }
            )
        return JSONResponse({"text": result["text"]})

    return app


def main() -> None:
    parser = argparse.ArgumentParser(description="Local OpenAI-compatible embedding/ASR gateway")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=19000)
    parser.add_argument("--embedding-model", required=True)
    parser.add_argument("--asr-model", required=True)
    parser.add_argument("--language", default=None, help="Optional fixed Whisper language, e.g. zh/en")
    args = parser.parse_args()

    runtime = LocalModelRuntime(args.embedding_model, args.asr_model, args.language)
    app = create_app(runtime, Path(args.embedding_model).name, Path(args.asr_model).name)
    uvicorn.run(app, host=args.host, port=args.port, log_level="info")


if __name__ == "__main__":
    main()
