import json
import os
import shutil
import socket
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, Optional, Union

DEFAULT_API_BASE = "http://127.0.0.1:12345/yak-ops"
DEFAULT_WORKER_TOKEN = ""
TOKEN_HEADER = "X-Multimodal-Worker-Token"
JSON_CONTENT_TYPE = "application/json"
OCTET_STREAM_CONTENT_TYPE = "application/octet-stream"


class ClientError(Exception):
    pass


def default_worker_id() -> str:
    return "%s-%s" % (socket.gethostname(), os.getpid())


def blob_url(base_url: str, key: str) -> str:
    base = (base_url or DEFAULT_API_BASE).rstrip("/")
    encoded_key = urllib.parse.quote(str(key), safe="")
    return "%s/internal/multimodal/blobs?key=%s" % (base, encoded_key)


def _envelope_data(payload: Any, description: str) -> Any:
    if not isinstance(payload, dict):
        raise ClientError("%s 响应格式不正确" % description)
    code = payload.get("code")
    if code != 0:
        message = payload.get("msg") or payload.get("message") or ""
        suffix = (": %s" % message) if message else ""
        raise ClientError("%s 平台返回错误 code=%s%s" % (description, code, suffix))
    return payload.get("data")


def _http_error_message(error: urllib.error.HTTPError) -> str:
    body = ""
    try:
        body = error.read().decode("utf-8", errors="replace").strip()
    except Exception:
        body = ""
    if len(body) > 300:
        body = body[:300]
    suffix = (": %s" % body) if body else ""
    return "HTTP %s%s" % (error.code, suffix)


class MultimodalClient:
    def __init__(
        self,
        base_url: Optional[str] = None,
        token: Optional[str] = None,
        worker_id: Optional[str] = None,
        timeout: float = 120.0,
    ) -> None:
        resolved_base = base_url or os.environ.get("MULTIMODAL_API_BASE") or DEFAULT_API_BASE
        self.base_url = resolved_base.rstrip("/")
        self.token = (
            token
            or os.environ.get("MULTIMODAL_WORKER_TOKEN")
            or DEFAULT_WORKER_TOKEN
        )
        if not self.token:
            raise ClientError("MULTIMODAL_WORKER_TOKEN 未配置")
        resolved_worker_id = worker_id or os.environ.get("MULTIMODAL_WORKER_ID")
        self.worker_id = (
            resolved_worker_id.strip()
            if isinstance(resolved_worker_id, str) and resolved_worker_id.strip()
            else default_worker_id()
        )
        self.timeout = timeout

    def _headers(self, content_type: Optional[str] = None) -> Dict[str, str]:
        headers = {TOKEN_HEADER: self.token}
        if content_type:
            headers["Content-Type"] = content_type
        return headers

    def _request_json(self, method: str, path: str, body: Optional[Dict[str, Any]] = None) -> Any:
        url = self.base_url + path
        data = None
        headers = self._headers()
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = JSON_CONTENT_TYPE
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        description = "%s %s" % (method, path)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                raw = response.read()
        except urllib.error.HTTPError as exc:
            raise ClientError("%s 失败: %s" % (description, _http_error_message(exc))) from exc
        except urllib.error.URLError as exc:
            raise ClientError("%s 失败: %s" % (description, exc.reason)) from exc
        except OSError as exc:
            raise ClientError("%s 失败: %s" % (description, exc)) from exc
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError) as exc:
            raise ClientError("%s 响应不是合法 JSON" % description) from exc
        return _envelope_data(payload, description)

    def claim_job(self, worker_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
        data = self._request_json(
            "POST",
            "/internal/multimodal/jobs/claim",
            {"workerId": worker_id or self.worker_id},
        )
        if data is None:
            return None
        if not isinstance(data, dict):
            raise ClientError("POST /internal/multimodal/jobs/claim 响应 data 格式不正确")
        return data

    def heartbeat(self, job_id: Any, worker_id: Optional[str] = None) -> Any:
        return self._request_json(
            "POST",
            "/internal/multimodal/jobs/%s/heartbeat" % urllib.parse.quote(str(job_id), safe=""),
            {"workerId": worker_id or self.worker_id},
        )

    def complete_job(
        self,
        job_id: Any,
        result: Dict[str, Any],
        worker_id: Optional[str] = None,
    ) -> Any:
        return self._request_json(
            "POST",
            "/internal/multimodal/jobs/%s/complete" % urllib.parse.quote(str(job_id), safe=""),
            {"workerId": worker_id or self.worker_id, "result": result},
        )

    def fail_job(self, job_id: Any, error: str, worker_id: Optional[str] = None) -> Any:
        return self._request_json(
            "POST",
            "/internal/multimodal/jobs/%s/fail" % urllib.parse.quote(str(job_id), safe=""),
            {"workerId": worker_id or self.worker_id, "error": str(error)},
        )

    def download_blob(self, key: str, destination: Union[str, Path]) -> Path:
        url = blob_url(self.base_url, key)
        request = urllib.request.Request(
            url,
            headers=self._headers(),
            method="GET",
        )
        destination_path = Path(destination)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                content_type = ""
                if getattr(response, "headers", None) is not None:
                    content_type = response.headers.get("Content-Type", "") or ""
                if "json" in content_type.lower():
                    raw = response.read()
                    try:
                        payload = json.loads(raw.decode("utf-8"))
                    except (UnicodeDecodeError, ValueError) as exc:
                        raise ClientError("GET blob 响应不是合法 JSON") from exc
                    _envelope_data(payload, "GET blob")
                    raise ClientError("GET blob 未返回文件内容")
                with open(destination_path, "wb") as output:
                    shutil.copyfileobj(response, output, 1024 * 128)
        except urllib.error.HTTPError as exc:
            raise ClientError("GET blob 失败: %s" % _http_error_message(exc)) from exc
        except urllib.error.URLError as exc:
            raise ClientError("GET blob 失败: %s" % exc.reason) from exc
        except OSError as exc:
            raise ClientError("GET blob 失败: %s" % exc) from exc
        return destination_path

    def upload_blob(self, key: str, data: Union[bytes, bytearray, memoryview]) -> Dict[str, Any]:
        url = blob_url(self.base_url, key)
        request = urllib.request.Request(
            url,
            data=bytes(data),
            headers=self._headers(OCTET_STREAM_CONTENT_TYPE),
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                raw = response.read()
        except urllib.error.HTTPError as exc:
            raise ClientError("POST blob 失败: %s" % _http_error_message(exc)) from exc
        except urllib.error.URLError as exc:
            raise ClientError("POST blob 失败: %s" % exc.reason) from exc
        except OSError as exc:
            raise ClientError("POST blob 失败: %s" % exc) from exc
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError) as exc:
            raise ClientError("POST blob 响应不是合法 JSON") from exc
        data_payload = _envelope_data(payload, "POST blob")
        if not isinstance(data_payload, dict):
            raise ClientError("POST blob 响应 data 格式不正确")
        return data_payload
