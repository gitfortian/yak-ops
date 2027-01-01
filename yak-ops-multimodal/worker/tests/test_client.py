import io
import json
import os
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

from yak_ops_mm_worker.client import (
    ClientError,
    MultimodalClient,
    blob_url,
)


class FakeResponse:
    def __init__(self, payload=b"", chunks=None, headers=None):
        self.payload = payload
        self.chunks = list(chunks) if chunks is not None else None
        self.headers = headers or {}

    def read(self, amount=-1):
        if self.chunks is not None:
            if self.chunks:
                return self.chunks.pop(0)
            return b""
        return self.payload

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, traceback):
        return False


def headers_lower(request):
    return {key.lower(): value for key, value in request.headers.items()}


class ClientConfigTest(unittest.TestCase):
    def test_defaults_and_environment(self):
        with mock.patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(ClientError):
                MultimodalClient()
        with mock.patch.dict(os.environ, {"MULTIMODAL_WORKER_TOKEN": "token-env"}, clear=True):
            client = MultimodalClient()
        self.assertEqual(client.base_url, "http://127.0.0.1:12345/yak-ops")
        self.assertEqual(client.token, "token-env")
        self.assertRegex(client.worker_id, r"^.+-\d+$")

        with mock.patch.dict(
            os.environ,
            {
                "MULTIMODAL_API_BASE": "http://example.test:8080/api/",
                "MULTIMODAL_WORKER_TOKEN": "secret-token",
                "MULTIMODAL_WORKER_ID": "worker-abc",
            },
            clear=True,
        ):
            configured = MultimodalClient()
        self.assertEqual(configured.base_url, "http://example.test:8080/api")
        self.assertEqual(configured.token, "secret-token")
        self.assertEqual(configured.worker_id, "worker-abc")

    def test_blob_url_encodes_key(self):
        url = blob_url("http://host/base/", "multimodal/1/a b+c.pdf")
        self.assertEqual(
            url,
            "http://host/base/internal/multimodal/blobs?key=multimodal%2F1%2Fa%20b%2Bc.pdf",
        )


class ClientProtocolTest(unittest.TestCase):
    def make_client(self):
        return MultimodalClient(
            base_url="http://platform.test/yak-ops",
            token="token-1",
            worker_id="worker-1",
            timeout=5.0,
        )

    def test_claim_job_sends_token_and_worker_id(self):
        client = self.make_client()
        payload = json.dumps(
            {"code": 0, "data": {"id": 9, "jobType": "EXTRACT"}}
        ).encode("utf-8")
        captured = []

        def fake_urlopen(request, timeout=None):
            captured.append((request, timeout))
            return FakeResponse(payload)

        with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen):
            job = client.claim_job()
        self.assertEqual(job, {"id": 9, "jobType": "EXTRACT"})
        self.assertEqual(len(captured), 1)
        request, timeout = captured[0]
        self.assertEqual(request.full_url, "http://platform.test/yak-ops/internal/multimodal/jobs/claim")
        self.assertEqual(request.get_method(), "POST")
        self.assertEqual(
            headers_lower(request)["x-multimodal-worker-token"],
            "token-1",
        )
        self.assertEqual(
            json.loads(request.data.decode("utf-8")),
            {"workerId": "worker-1"},
        )
        self.assertEqual(timeout, 5.0)

    def test_claim_job_returns_none_for_null_data(self):
        client = self.make_client()
        with mock.patch(
            "urllib.request.urlopen",
            return_value=FakeResponse(b'{"code":0,"data":null}'),
        ):
            self.assertIsNone(client.claim_job())

    def test_envelope_error_raises_client_error(self):
        client = self.make_client()
        with mock.patch(
            "urllib.request.urlopen",
            return_value=FakeResponse(b'{"code":400,"msg":"bad request"}'),
        ):
            with self.assertRaises(ClientError) as context:
                client.claim_job()
        self.assertIn("400", str(context.exception))
        self.assertIn("bad request", str(context.exception))

    def test_http_error_raises_client_error(self):
        client = self.make_client()
        error = urllib.error.HTTPError(
            "http://platform.test/yak-ops/internal/multimodal/jobs/claim",
            401,
            "Unauthorized",
            hdrs={},
            fp=io.BytesIO(b"unauthorized"),
        )
        with mock.patch("urllib.request.urlopen", side_effect=error):
            with self.assertRaises(ClientError) as context:
                client.claim_job()
        self.assertIn("401", str(context.exception))
        error.close()

    def test_upload_blob_sends_raw_body(self):
        client = self.make_client()
        response_data = {
            "code": 0,
            "data": {"key": "multimodal/1/a.txt", "sha256": "abc", "size": 5},
        }
        captured = []

        def fake_urlopen(request, timeout=None):
            captured.append(request)
            return FakeResponse(json.dumps(response_data).encode("utf-8"))

        with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen):
            result = client.upload_blob("multimodal/1/a.txt", b"hello")
        self.assertEqual(result, response_data["data"])
        request = captured[0]
        self.assertEqual(request.get_method(), "POST")
        self.assertEqual(request.data, b"hello")
        self.assertEqual(
            request.full_url,
            "http://platform.test/yak-ops/internal/multimodal/blobs?key=multimodal%2F1%2Fa.txt",
        )
        headers = headers_lower(request)
        self.assertEqual(headers["x-multimodal-worker-token"], "token-1")
        self.assertEqual(headers["content-type"], "application/octet-stream")

    def test_download_blob_streams_to_file(self):
        client = self.make_client()
        captured = []

        def fake_urlopen(request, timeout=None):
            captured.append(request)
            return FakeResponse(chunks=[b"hello ", b"world"])

        with tempfile.TemporaryDirectory() as temp_dir:
            destination = Path(temp_dir) / "raw.bin"
            with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen):
                returned = client.download_blob("multimodal/1/a b.txt", destination)
            self.assertEqual(returned, destination)
            self.assertEqual(destination.read_bytes(), b"hello world")
        request = captured[0]
        self.assertEqual(request.get_method(), "GET")
        self.assertEqual(
            request.full_url,
            "http://platform.test/yak-ops/internal/multimodal/blobs?key=multimodal%2F1%2Fa%20b.txt",
        )
        self.assertEqual(headers_lower(request)["x-multimodal-worker-token"], "token-1")

    def test_download_blob_rejects_json_error_envelope(self):
        client = self.make_client()
        response = FakeResponse(
            b'{"code":1406001,"msg":"blob missing"}',
            headers={"Content-Type": "application/json;charset=UTF-8"},
        )
        with tempfile.TemporaryDirectory() as temp_dir:
            destination = Path(temp_dir) / "raw.txt"
            with mock.patch("urllib.request.urlopen", return_value=response):
                with self.assertRaises(ClientError) as context:
                    client.download_blob("multimodal/1/raw/a.txt", destination)
            self.assertIn("blob missing", str(context.exception))
            self.assertFalse(destination.exists())

    def test_heartbeat_complete_and_fail_payloads(self):
        client = self.make_client()
        captured = []

        def fake_urlopen(request, timeout=None):
            captured.append(request)
            return FakeResponse(b'{"code":0,"data":true}')

        with mock.patch("urllib.request.urlopen", side_effect=fake_urlopen):
            client.heartbeat(12)
            client.complete_job(12, {"artifacts": [], "metadata": {}})
            client.fail_job(12, "boom")

        heartbeat_request, complete_request, fail_request = captured
        self.assertEqual(
            heartbeat_request.full_url,
            "http://platform.test/yak-ops/internal/multimodal/jobs/12/heartbeat",
        )
        self.assertEqual(
            json.loads(heartbeat_request.data.decode("utf-8")),
            {"workerId": "worker-1"},
        )
        self.assertEqual(
            complete_request.full_url,
            "http://platform.test/yak-ops/internal/multimodal/jobs/12/complete",
        )
        self.assertEqual(
            json.loads(complete_request.data.decode("utf-8")),
            {
                "workerId": "worker-1",
                "result": {"artifacts": [], "metadata": {}},
            },
        )
        self.assertEqual(
            fail_request.full_url,
            "http://platform.test/yak-ops/internal/multimodal/jobs/12/fail",
        )
        self.assertEqual(
            json.loads(fail_request.data.decode("utf-8")),
            {"workerId": "worker-1", "error": "boom"},
        )


if __name__ == "__main__":
    unittest.main()
