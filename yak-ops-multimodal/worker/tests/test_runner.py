import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from yak_ops_mm_worker import runner
from yak_ops_mm_worker.parsers import AudioArtifact, ParseResult


class FakeClient:
    def __init__(
        self,
        jobs=None,
        source_path=None,
        fail_complete=False,
        fail_download=False,
    ):
        self.jobs = list(jobs or [])
        self.source_path = source_path
        self.fail_complete = fail_complete
        self.fail_download = fail_download
        self.claims = []
        self.heartbeats = []
        self.downloads = []
        self.uploads = []
        self.completed = []
        self.failed = []

    def claim_job(self):
        job = self.jobs.pop(0) if self.jobs else None
        self.claims.append(job)
        return job

    def heartbeat(self, job_id):
        self.heartbeats.append(job_id)
        return True

    def download_blob(self, key, destination):
        destination_path = Path(destination)
        self.downloads.append((key, destination_path))
        if self.fail_download:
            raise RuntimeError("download failed")
        destination_path.write_bytes(self.source_path.read_bytes())
        return destination_path

    def upload_blob(self, key, data):
        payload = bytes(data)
        self.uploads.append((key, payload))
        return {
            "key": key,
            "sha256": hashlib.sha256(payload).hexdigest(),
            "size": len(payload),
        }

    def complete_job(self, job_id, result):
        if self.fail_complete:
            raise RuntimeError("complete failed")
        self.completed.append((job_id, result))
        return True

    def fail_job(self, job_id, error):
        self.failed.append((job_id, error))
        return True


def make_job(
    job_id=7,
    filename="note.txt",
    extension="txt",
    mime_type="text/plain",
    modality="DOCUMENT",
    job_type="EXTRACT",
    raw_key="multimodal/123/assets/45/v1/note.txt",
    prefix="multimodal/123/artifacts/45/v1/",
):
    return {
        "id": job_id,
        "projectCode": 123,
        "datasetId": 9,
        "runId": 3,
        "assetId": 45,
        "versionId": 8,
        "jobType": job_type,
        "leaseSeconds": 300,
        "payload": {
            "assetId": 45,
            "versionId": 8,
            "filename": filename,
            "extension": extension,
            "mimeType": mime_type,
            "modality": modality,
            "rawBlobKey": raw_key,
            "artifactPrefix": prefix,
            "parser": {
                "ocrEnabled": True,
                "videoKeyframeIntervalSeconds": 10,
            },
        },
    }


class RunnerTest(unittest.TestCase):
    def setUp(self):
        self._temp = tempfile.TemporaryDirectory()
        self.addCleanup(self._temp.cleanup)
        self.temp_dir = Path(self._temp.name)
        self.source_path = self.temp_dir / "input.txt"
        self.source_path.write_text("hello multimodal\ntext body", encoding="utf-8")

    def test_run_once_completes_txt_job(self):
        job = make_job()
        client = FakeClient([job], self.source_path)
        processed = runner.run_once(client)
        self.assertTrue(processed)
        self.assertEqual(len(client.claims), 1)
        self.assertEqual(len(client.downloads), 1)
        self.assertEqual(client.downloads[0][0], job["payload"]["rawBlobKey"])
        self.assertFalse(client.downloads[0][1].exists())
        self.assertEqual(client.failed, [])
        self.assertEqual(len(client.completed), 1)
        self.assertEqual(len(client.uploads), 1)

        job_id, result = client.completed[0]
        self.assertEqual(job_id, 7)
        self.assertEqual(set(result), {"artifacts", "metadata"})
        self.assertIsInstance(result["metadata"], dict)
        self.assertEqual(len(result["artifacts"]), 1)
        artifact = result["artifacts"][0]
        self.assertEqual(artifact["type"], "CONTENT_IR")
        self.assertEqual(
            artifact["storageKey"],
            "multimodal/123/artifacts/45/v1/content-ir.json",
        )
        self.assertEqual(artifact["format"], "json")
        self.assertTrue(artifact["processor"])
        self.assertTrue(artifact["processorVersion"])
        self.assertIsInstance(artifact["metadata"], dict)

        upload_key, uploaded_bytes = client.uploads[0]
        self.assertEqual(upload_key, artifact["storageKey"])
        self.assertEqual(artifact["sha256"], hashlib.sha256(uploaded_bytes).hexdigest())
        self.assertEqual(artifact["size"], len(uploaded_bytes))
        ir = json.loads(uploaded_bytes.decode("utf-8"))
        self.assertEqual(ir["schemaVersion"], 1)
        self.assertEqual(ir["modality"], "DOCUMENT")
        self.assertEqual(len(ir["segments"]), 1)
        self.assertEqual(ir["segments"][0]["type"], "TEXT")
        self.assertIn("hello multimodal", ir["segments"][0]["text"])
        self.assertEqual(result["metadata"]["charCount"], len(ir["segments"][0]["text"]))

    def test_run_once_without_job_returns_false(self):
        client = FakeClient([], self.source_path)
        self.assertFalse(runner.run_once(client))
        self.assertEqual(client.completed, [])
        self.assertEqual(client.failed, [])
        self.assertEqual(client.uploads, [])

    def test_run_once_skips_non_extract_job(self):
        job = make_job(job_id=11, job_type="ENRICH_INDEX")
        client = FakeClient([job], self.source_path)
        self.assertFalse(runner.run_once(client))
        self.assertEqual(client.downloads, [])
        self.assertEqual(client.completed, [])
        self.assertEqual(client.failed, [])

    def test_run_once_unsupported_format_fails_job(self):
        job = make_job(
            job_id=21,
            filename="data.bin",
            extension="bin",
            mime_type="application/octet-stream",
            modality="DOCUMENT",
            raw_key="multimodal/123/assets/45/v1/data.bin",
        )
        client = FakeClient([job], self.source_path)
        with self.assertLogs("yak_ops_mm_worker.runner", level="WARNING"):
            self.assertTrue(runner.run_once(client))
        self.assertEqual(client.completed, [])
        self.assertEqual(client.uploads, [])
        self.assertEqual(len(client.failed), 1)
        failed_job_id, error = client.failed[0]
        self.assertEqual(failed_job_id, 21)
        self.assertIn("bin", error)

    def test_run_once_complete_failure_attempts_fail(self):
        job = make_job(job_id=31)
        client = FakeClient([job], self.source_path, fail_complete=True)
        with self.assertLogs("yak_ops_mm_worker.runner", level="WARNING"):
            self.assertTrue(runner.run_once(client))
        self.assertEqual(client.completed, [])
        self.assertEqual(len(client.uploads), 1)
        self.assertEqual(len(client.failed), 1)
        failed_job_id, error = client.failed[0]
        self.assertEqual(failed_job_id, 31)
        self.assertIn("complete failed", error)

    def test_run_once_download_failure_fails_job(self):
        job = make_job(job_id=41)
        client = FakeClient([job], self.source_path, fail_download=True)
        with self.assertLogs("yak_ops_mm_worker.runner", level="WARNING"):
            self.assertTrue(runner.run_once(client))
        self.assertEqual(client.uploads, [])
        self.assertEqual(client.completed, [])
        self.assertEqual(len(client.failed), 1)
        self.assertIn("download failed", client.failed[0][1])

    def test_run_once_missing_raw_key_fails_job(self):
        job = make_job(job_id=51)
        del job["payload"]["rawBlobKey"]
        client = FakeClient([job], self.source_path)
        with self.assertLogs("yak_ops_mm_worker.runner", level="WARNING"):
            self.assertTrue(runner.run_once(client))
        self.assertEqual(client.completed, [])
        self.assertEqual(len(client.failed), 1)
        self.assertIn("rawBlobKey", client.failed[0][1])

    def test_run_forever_once_returns_zero_without_job(self):
        client = FakeClient([], self.source_path)
        self.assertEqual(runner.run_forever(client, once=True), 0)
        self.assertEqual(client.claims, [None])

    def test_upload_artifacts_includes_audio_wav(self):
        wav_path = self.temp_dir / "audio.wav"
        wav_path.write_bytes(b"RIFF-audio-bytes")
        ir = {
            "schemaVersion": 1,
            "modality": "AUDIO",
            "metadata": {"durationMs": 1000},
            "segments": [],
        }
        parse_result = ParseResult(
            ir=ir,
            processor="ffmpeg",
            processor_version="ffmpeg version 6.1",
            metadata={"durationMs": 1000},
            audio=AudioArtifact(
                path=wav_path,
                format="wav",
                processor="ffmpeg",
                processor_version="ffmpeg version 6.1",
                metadata={"durationMs": 1000},
            ),
        )
        client = FakeClient([], self.source_path)
        artifacts = runner._upload_artifacts(
            client,
            "multimodal/123/artifacts/45/v1/",
            parse_result,
        )
        self.assertEqual([artifact["type"] for artifact in artifacts], ["CONTENT_IR", "AUDIO_WAV"])
        audio_artifact = artifacts[1]
        self.assertEqual(
            audio_artifact["storageKey"],
            "multimodal/123/artifacts/45/v1/audio.wav",
        )
        self.assertEqual(audio_artifact["format"], "wav")
        self.assertEqual(
            audio_artifact["sha256"],
            hashlib.sha256(b"RIFF-audio-bytes").hexdigest(),
        )
        self.assertEqual(audio_artifact["size"], len(b"RIFF-audio-bytes"))
        self.assertEqual(client.uploads[1], (audio_artifact["storageKey"], b"RIFF-audio-bytes"))

    def test_artifact_storage_key(self):
        self.assertEqual(
            runner.artifact_storage_key("multimodal/1/artifacts/2/v1/", "content-ir.json"),
            "multimodal/1/artifacts/2/v1/content-ir.json",
        )
        self.assertEqual(
            runner.artifact_storage_key("multimodal/1/artifacts/2/v1", "/audio.wav"),
            "multimodal/1/artifacts/2/v1/audio.wav",
        )
        with self.assertRaises(ValueError):
            runner.artifact_storage_key("", "content-ir.json")


if __name__ == "__main__":
    unittest.main()
