import assert from "node:assert/strict";
import test from "node:test";

import {
  ASSET_ACCEPT,
  assetPreviewKind,
  assetStatusLabel,
  buildMultimodalPath,
  buildQueryString,
  datasetStatusLabel,
  formatCounters,
  formatFileSize,
  formatLocator,
  formatScore,
  formatTimestampMs,
  jobTypeLabel,
  modalityLabel,
  parseExtensionList,
  parseIdList,
  parseListInput,
  providerTypeLabel,
  runStatusLabel,
  scanStatusLabel,
  searchModeLabel,
  sourceTypeLabel,
  statusTone,
  triggerTypeLabel,
  visibilityLabel,
} from "../apps/web/service/multimodal/format.ts";

test("multimodal path and query builders scope by project and omit empty params", () => {
  assert.equal(buildMultimodalPath("42", "/datasets"), "/projects/42/multimodal/datasets");
  assert.equal(buildMultimodalPath("p 1", "/assets/7"), "/projects/p%201/multimodal/assets/7");
  assert.equal(
    buildQueryString({
      keyword: "合同 2024",
      pageNo: 2,
      pageSize: 20,
      status: undefined,
      modality: "",
      datasetId: null,
    }),
    "?keyword=%E5%90%88%E5%90%8C+2024&pageNo=2&pageSize=20",
  );
  assert.equal(buildQueryString({}), "");
});

test("multimodal labels and status tones stay user-facing", () => {
  assert.equal(visibilityLabel("PROJECT"), "项目可见");
  assert.equal(visibilityLabel("PRIVATE"), "仅负责人可见");
  assert.equal(modalityLabel("AUDIO"), "音频");
  assert.equal(modalityLabel("UNKNOWN"), "UNKNOWN");
  assert.equal(assetStatusLabel("READY"), "已就绪");
  assert.equal(datasetStatusLabel("ACTIVE"), "可用");
  assert.equal(datasetStatusLabel("DISABLED"), "已停用");
  assert.equal(runStatusLabel("PARTIAL"), "部分成功");
  assert.equal(triggerTypeLabel("IMPORT"), "文件源导入");
  assert.equal(triggerTypeLabel("SCHEDULE"), "定时扫描");
  assert.equal(triggerTypeLabel("DELETE"), "删除");
  assert.equal(triggerTypeLabel("RETRY"), "重试任务");
  assert.equal(runStatusLabel("SKIPPED"), "已跳过");
  assert.equal(scanStatusLabel("RUNNING"), "进行中");
  assert.equal(scanStatusLabel("SUCCEEDED"), "已完成");
  assert.equal(scanStatusLabel("FAILED"), "失败");
  assert.equal(scanStatusLabel("CANCELLED"), "已取消");
  assert.equal(scanStatusLabel("PARTIAL"), "部分成功");
  assert.equal(scanStatusLabel("SKIPPED"), "已跳过");
  assert.equal(jobTypeLabel("ENRICH_INDEX"), "索引写入");
  assert.equal(providerTypeLabel("EMBEDDING"), "Embedding 向量");
  assert.equal(sourceTypeLabel("OSS"), "OSS");
  assert.equal(searchModeLabel("HYBRID"), "混合检索");
  assert.equal(statusTone("ready"), "success");
  assert.equal(statusTone("RUNNING"), "info");
  assert.equal(statusTone("PENDING"), "warning");
  assert.equal(statusTone("FAILED"), "danger");
  assert.equal(statusTone(undefined), "neutral");
});

test("multimodal formatters render sizes, times, scores and locators", () => {
  assert.equal(formatFileSize(null), "-");
  assert.equal(formatFileSize(512), "512 B");
  assert.equal(formatFileSize(1536), "1.5 KB");
  assert.equal(formatFileSize(1048576), "1 MB");
  assert.equal(formatTimestampMs(65000), "01:05");
  assert.equal(formatTimestampMs(3661000), "01:01:01");
  assert.equal(formatTimestampMs(null), "-");
  assert.equal(formatScore(0.0161), "0.0161");
  assert.equal(formatScore(2), "2.00");
  assert.equal(formatScore(null), "-");
  assert.equal(formatLocator(null), "-");
  assert.equal(formatLocator({ pageNo: 3 }), "第 3 页");
  assert.equal(formatLocator({ timeFromMs: 1000, timeToMs: 65000 }), "00:01–01:05");
  assert.equal(
    formatLocator({ pageNo: 2, timeFromMs: 1000, timeToMs: 4000, frameIndex: 5 }),
    "第 2 页 · 00:01–00:04 · 帧 #5",
  );
  assert.equal(
    formatCounters({ total: 3, pending: 1, succeeded: 2 }),
    "总任务 3 · 等待 1 · 成功 2",
  );
  assert.equal(formatCounters(null), "-");
});

test("multimodal list inputs normalize extensions, ids and lists", () => {
  assert.deepEqual(parseListInput(" a, b，a\nc ; "), ["a", "b", "c"]);
  assert.deepEqual(parseExtensionList(".PDF, docx，pdf"), ["pdf", "docx"]);
  assert.deepEqual(parseIdList("1, 2, x, 0, 3"), [1, 2, 3]);
  assert.ok(ASSET_ACCEPT.includes(".pdf"));
  assert.ok(ASSET_ACCEPT.includes(".mp4"));
});

test("multimodal preview kind resolves media, documents and unsupported formats", () => {
  assert.equal(assetPreviewKind("IMAGE", "png", "image/png"), "image");
  assert.equal(assetPreviewKind("AUDIO", "mp3", "audio/mpeg"), "audio");
  assert.equal(assetPreviewKind("VIDEO", "mp4", "video/mp4"), "video");
  assert.equal(assetPreviewKind("DOCUMENT", "pdf", "application/pdf"), "pdf");
  assert.equal(assetPreviewKind("DOCUMENT", "md", "text/markdown"), "text");
  assert.equal(assetPreviewKind("DOCUMENT", "json", "application/json"), "text");
  assert.equal(
    assetPreviewKind(
      "DOCUMENT",
      "docx",
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ),
    "none",
  );
});
