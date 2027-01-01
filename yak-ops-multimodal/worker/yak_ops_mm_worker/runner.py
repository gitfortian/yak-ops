import hashlib
import json
import logging
import os
import re
import threading
import time
from contextlib import contextmanager
from pathlib import Path
from tempfile import TemporaryDirectory
from typing import Any, Dict, Iterator, List, Optional

from .parsers import (
    DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS,
    ParseContext,
    ParseResult,
    normalize_extension,
    parse_file,
)

logger = logging.getLogger(__name__)

DEFAULT_POLL_INTERVAL = 2.0
DEFAULT_LEASE_SECONDS = 300.0
JOB_TYPE_EXTRACT = "EXTRACT"
ARTIFACT_TYPE_CONTENT_IR = "CONTENT_IR"
ARTIFACT_TYPE_AUDIO_WAV = "AUDIO_WAV"
CONTENT_IR_FILENAME = "content-ir.json"
AUDIO_WAV_FILENAME = "audio.wav"
ERROR_MESSAGE_LIMIT = 2000


def artifact_storage_key(artifact_prefix: str, filename: str) -> str:
    prefix = str(artifact_prefix or "").strip().rstrip("/")
    name = str(filename or "").strip().lstrip("/")
    if not prefix or not name:
        raise ValueError("非法的产物存储键")
    return "%s/%s" % (prefix, name)


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def encode_ir(ir: Dict[str, Any]) -> bytes:
    return json.dumps(ir, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def poll_interval_from_env() -> float:
    raw = os.environ.get("MULTIMODAL_POLL_INTERVAL")
    if raw is None or not str(raw).strip():
        return DEFAULT_POLL_INTERVAL
    try:
        value = float(raw)
    except (TypeError, ValueError):
        return DEFAULT_POLL_INTERVAL
    if value < 0:
        return DEFAULT_POLL_INTERVAL
    return value


def _error_message(exc: Exception) -> str:
    message = str(exc).strip() or exc.__class__.__name__
    return message[:ERROR_MESSAGE_LIMIT]


def _lease_seconds(job: Dict[str, Any]) -> float:
    try:
        value = float(job.get("leaseSeconds"))
    except (TypeError, ValueError):
        return DEFAULT_LEASE_SECONDS
    if value <= 0:
        return DEFAULT_LEASE_SECONDS
    return value


def _parse_bool(value: Any, default: bool = True) -> bool:
    if value is None:
        return default
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        return value.strip().lower() not in ("", "0", "false", "no", "off")
    return bool(value)


def _build_context(
    payload: Dict[str, Any],
    filename: str,
    extension: str,
    work_dir: Path,
) -> ParseContext:
    parser_config = payload.get("parser")
    if not isinstance(parser_config, dict):
        parser_config = {}
    ocr_enabled = _parse_bool(parser_config.get("ocrEnabled"), default=True)
    try:
        interval = int(parser_config.get("videoKeyframeIntervalSeconds"))
    except (TypeError, ValueError):
        interval = DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS
    if interval <= 0:
        interval = DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS
    return ParseContext(
        filename=filename,
        extension=extension,
        mime_type=str(payload.get("mimeType") or ""),
        modality=str(payload.get("modality") or ""),
        ocr_enabled=ocr_enabled,
        video_keyframe_interval_seconds=interval,
        work_dir=work_dir,
    )


@contextmanager
def _heartbeat(client: Any, job_id: Any, lease_seconds: float) -> Iterator[None]:
    stop_event = threading.Event()
    interval = max(lease_seconds / 3.0, 0.05)

    def loop() -> None:
        while not stop_event.wait(interval):
            try:
                client.heartbeat(job_id)
            except Exception as exc:
                logger.warning("任务 %s 心跳失败: %s", job_id, exc)

    thread = threading.Thread(
        target=loop,
        name="mm-worker-heartbeat-%s" % job_id,
        daemon=True,
    )
    thread.start()
    try:
        yield
    finally:
        stop_event.set()
        thread.join(timeout=1.0)


def _upload_artifacts(
    client: Any,
    artifact_prefix: str,
    parse_result: ParseResult,
) -> List[Dict[str, Any]]:
    metadata = dict(parse_result.metadata or {})
    ir_bytes = encode_ir(parse_result.ir)
    content_key = artifact_storage_key(artifact_prefix, CONTENT_IR_FILENAME)
    content_sha256 = sha256_hex(ir_bytes)
    content_size = len(ir_bytes)
    client.upload_blob(content_key, ir_bytes)
    artifacts: List[Dict[str, Any]] = [
        {
            "type": ARTIFACT_TYPE_CONTENT_IR,
            "storageKey": content_key,
            "format": "json",
            "sha256": content_sha256,
            "size": content_size,
            "processor": parse_result.processor,
            "processorVersion": parse_result.processor_version,
            "metadata": metadata,
        }
    ]
    audio = parse_result.audio
    if audio is not None:
        audio_bytes = Path(audio.path).read_bytes()
        audio_key = artifact_storage_key(artifact_prefix, AUDIO_WAV_FILENAME)
        audio_sha256 = sha256_hex(audio_bytes)
        audio_size = len(audio_bytes)
        client.upload_blob(audio_key, audio_bytes)
        artifacts.append(
            {
                "type": ARTIFACT_TYPE_AUDIO_WAV,
                "storageKey": audio_key,
                "format": audio.format or "wav",
                "sha256": audio_sha256,
                "size": audio_size,
                "processor": audio.processor or parse_result.processor,
                "processorVersion": audio.processor_version or parse_result.processor_version,
                "metadata": dict(audio.metadata or {}),
            }
        )
    return artifacts


def _process_job(client: Any, job_id: Any, payload: Dict[str, Any]) -> None:
    raw_blob_key = payload.get("rawBlobKey")
    if not raw_blob_key:
        raise ValueError("任务 payload 缺少 rawBlobKey")
    artifact_prefix = payload.get("artifactPrefix")
    if not artifact_prefix:
        raise ValueError("任务 payload 缺少 artifactPrefix")
    filename = str(payload.get("filename") or "").strip()
    extension = normalize_extension(payload.get("extension"))
    if not extension and filename:
        extension = normalize_extension(Path(filename).suffix)
    safe_extension = re.sub(r"[^a-z0-9]+", "", extension)
    raw_name = ("raw." + safe_extension) if safe_extension else "raw"
    with TemporaryDirectory(prefix="yak-ops-mm-worker-") as temp_dir_name:
        temp_dir = Path(temp_dir_name)
        raw_path = temp_dir / raw_name
        client.download_blob(str(raw_blob_key), raw_path)
        if not raw_path.is_file():
            raise RuntimeError("原始文件下载失败: %s" % raw_blob_key)
        context = _build_context(payload, filename, extension, temp_dir)
        parse_result = parse_file(raw_path, context)
        artifacts = _upload_artifacts(client, str(artifact_prefix), parse_result)
        complete_result = {
            "artifacts": artifacts,
            "metadata": dict(parse_result.metadata or {}),
        }
        try:
            client.complete_job(job_id, complete_result)
        except Exception as exc:
            raise RuntimeError("任务完成上报失败: %s" % exc) from exc


def _fail_job(client: Any, job_id: Any, message: str) -> None:
    try:
        client.fail_job(job_id, message)
    except Exception as exc:
        logger.error("任务 %s 上报失败状态失败: %s", job_id, exc)


def run_once(client: Any) -> bool:
    job = client.claim_job()
    if job is None:
        return False
    if not isinstance(job, dict):
        raise RuntimeError("claim 返回的任务格式不正确")
    if job.get("jobType") != JOB_TYPE_EXTRACT:
        logger.info(
            "跳过非 %s 任务: id=%s jobType=%s",
            JOB_TYPE_EXTRACT,
            job.get("id"),
            job.get("jobType"),
        )
        return False
    job_id = job.get("id")
    if job_id is None:
        logger.warning("跳过缺少 id 的任务")
        return False
    payload = job.get("payload")
    if not isinstance(payload, dict):
        payload = {}
    try:
        lease_seconds = _lease_seconds(job)
        with _heartbeat(client, job_id, lease_seconds):
            _process_job(client, job_id, payload)
    except Exception as exc:
        message = _error_message(exc)
        logger.warning("任务 %s 处理失败: %s", job_id, message)
        _fail_job(client, job_id, message)
    return True


def run_forever(
    client: Any,
    once: bool = False,
    poll_interval: Optional[float] = None,
    sleep: Any = time.sleep,
) -> int:
    interval = poll_interval if poll_interval is not None else poll_interval_from_env()
    while True:
        try:
            processed = run_once(client)
        except Exception as exc:
            logger.exception("Worker 循环异常: %s", exc)
            if once:
                return 1
            processed = False
        if once:
            return 0
        if not processed:
            sleep(interval)
