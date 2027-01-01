export type QueryValue = string | number | boolean | undefined | null;
export type StatusTone = "neutral" | "info" | "success" | "warning" | "danger";

export const SUPPORTED_ASSET_EXTENSIONS = [
  "pdf",
  "docx",
  "pptx",
  "xlsx",
  "txt",
  "md",
  "markdown",
  "html",
  "htm",
  "csv",
  "json",
  "xml",
  "png",
  "jpg",
  "jpeg",
  "gif",
  "bmp",
  "tif",
  "tiff",
  "webp",
  "mp3",
  "wav",
  "m4a",
  "flac",
  "ogg",
  "aac",
  "mp4",
  "mov",
  "mkv",
  "webm",
  "avi",
] as const;

export const ASSET_ACCEPT = SUPPORTED_ASSET_EXTENSIONS.map((extension) => `.${extension}`).join(
  ",",
);

export const VISIBILITY_LABELS: Record<string, string> = {
  PROJECT: "项目可见",
  PRIVATE: "仅负责人可见",
};

export const MODALITY_LABELS: Record<string, string> = {
  DOCUMENT: "文档",
  IMAGE: "图片",
  AUDIO: "音频",
  VIDEO: "视频",
};

export const ASSET_STATUS_LABELS: Record<string, string> = {
  PENDING: "待处理",
  PROCESSING: "处理中",
  INDEXING: "索引中",
  INDEXED: "已索引",
  READY: "已就绪",
  FAILED: "失败",
  DELETING: "删除中",
  DELETED: "已删除",
};

export const DATASET_STATUS_LABELS: Record<string, string> = {
  ACTIVE: "可用",
  DISABLED: "已停用",
  DELETING: "删除中",
};

export const RUN_STATUS_LABELS: Record<string, string> = {
  PENDING: "等待中",
  RUNNING: "运行中",
  SUCCEEDED: "成功",
  FAILED: "失败",
  PARTIAL: "部分成功",
  SKIPPED: "已跳过",
};

export const SCAN_STATUS_LABELS: Record<string, string> = {
  RUNNING: "进行中",
  SUCCEEDED: "已完成",
  PARTIAL: "部分成功",
  FAILED: "失败",
  SKIPPED: "已跳过",
  CANCELLED: "已取消",
};

export const RUN_TRIGGER_LABELS: Record<string, string> = {
  UPLOAD: "文件上传",
  REPROCESS: "重新处理",
  REBUILD: "重建索引",
  IMPORT: "文件源导入",
  SCHEDULE: "定时扫描",
  DELETE: "删除",
  RETRY: "重试任务",
  CLEANUP: "清理",
};

export const JOB_TYPE_LABELS: Record<string, string> = {
  EXTRACT: "内容抽取",
  ENRICH_INDEX: "索引写入",
  CLEANUP: "清理",
};

export const PROVIDER_TYPE_LABELS: Record<string, string> = {
  EMBEDDING: "Embedding 向量",
  ASR: "ASR 语音识别",
  VISION: "VISION 视觉理解",
};

export const SOURCE_TYPE_LABELS: Record<string, string> = {
  S3: "S3",
  OSS: "OSS",
};

export const SEARCH_MODE_LABELS: Record<string, string> = {
  HYBRID: "混合检索",
  VECTOR: "向量检索",
  KEYWORD: "关键词检索",
};

export const COUNTER_LABELS: Record<string, string> = {
  total: "总任务",
  pending: "等待",
  running: "运行中",
  succeeded: "成功",
  failed: "失败",
  importFailed: "导入失败",
};

const STATUS_TONES: Record<string, StatusTone> = {
  ACTIVE: "success",
  READY: "success",
  INDEXED: "success",
  SUCCEEDED: "success",
  PENDING: "warning",
  PARTIAL: "warning",
  DELETING: "warning",
  RUNNING: "info",
  PROCESSING: "info",
  INDEXING: "info",
  FAILED: "danger",
  DELETED: "neutral",
};

export type AssetPreviewKind = "image" | "audio" | "video" | "pdf" | "text" | "none";

const IMAGE_EXTENSIONS = new Set(["png", "jpg", "jpeg", "gif", "bmp", "tif", "tiff", "webp"]);
const AUDIO_EXTENSIONS = new Set(["mp3", "wav", "m4a", "flac", "ogg", "aac"]);
const VIDEO_EXTENSIONS = new Set(["mp4", "mov", "mkv", "webm", "avi"]);
const TEXT_EXTENSIONS = new Set(["txt", "md", "markdown", "csv", "json", "xml", "html", "htm", "log"]);

export function assetPreviewKind(
  modality?: string | null,
  extension?: string | null,
  mimeType?: string | null,
): AssetPreviewKind {
  const mod = (modality ?? "").trim().toUpperCase();
  const ext = (extension ?? "").trim().toLowerCase();
  const mime = (mimeType ?? "").trim().toLowerCase();
  if (mod === "IMAGE" || mime.startsWith("image/") || IMAGE_EXTENSIONS.has(ext)) return "image";
  if (mod === "AUDIO" || mime.startsWith("audio/") || AUDIO_EXTENSIONS.has(ext)) return "audio";
  if (mod === "VIDEO" || mime.startsWith("video/") || VIDEO_EXTENSIONS.has(ext)) return "video";
  if (ext === "pdf" || mime === "application/pdf") return "pdf";
  if (
    TEXT_EXTENSIONS.has(ext) ||
    mime.startsWith("text/") ||
    mime === "application/json" ||
    mime === "application/xml"
  ) {
    return "text";
  }
  return "none";
}

export const buildMultimodalPath = (projectCode: string | number, path = ""): string =>
  `/projects/${encodeURIComponent(String(projectCode))}/multimodal${path}`;

export const buildQueryString = (params: Record<string, QueryValue>): string => {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== "") {
      search.set(key, String(value));
    }
  }
  const query = search.toString();
  return query ? `?${query}` : "";
};

export const parseListInput = (value: string): string[] => [
  ...new Set(
    value
      .split(/[\s,，;；]+/)
      .map((item) => item.trim())
      .filter(Boolean),
  ),
];

export const parseExtensionList = (value: string): string[] => [
  ...new Set(parseListInput(value).map((item) => item.replace(/^\./, "").toLowerCase())),
];

export const parseIdList = (value: string): number[] =>
  parseListInput(value)
    .map((item) => Number(item))
    .filter((id) => Number.isSafeInteger(id) && id > 0);

const labelOf = (labels: Record<string, string>, value?: string | null, fallback = "-") => {
  if (!value) return fallback;
  const key = value.toUpperCase();
  return labels[key] ?? value;
};

export const visibilityLabel = (value?: string | null) =>
  labelOf(VISIBILITY_LABELS, value, "项目可见");
export const modalityLabel = (value?: string | null) => labelOf(MODALITY_LABELS, value);
export const datasetStatusLabel = (value?: string | null) => labelOf(DATASET_STATUS_LABELS, value);
export const assetStatusLabel = (value?: string | null) => labelOf(ASSET_STATUS_LABELS, value);
export const runStatusLabel = (value?: string | null) => labelOf(RUN_STATUS_LABELS, value);
export const scanStatusLabel = (value?: string | null) => labelOf(SCAN_STATUS_LABELS, value);
export const triggerTypeLabel = (value?: string | null) => labelOf(RUN_TRIGGER_LABELS, value);
export const jobTypeLabel = (value?: string | null) => labelOf(JOB_TYPE_LABELS, value);
export const providerTypeLabel = (value?: string | null) => labelOf(PROVIDER_TYPE_LABELS, value);
export const sourceTypeLabel = (value?: string | null) => labelOf(SOURCE_TYPE_LABELS, value);
export const searchModeLabel = (value?: string | null) => labelOf(SEARCH_MODE_LABELS, value);

export const statusTone = (status?: string | null): StatusTone =>
  STATUS_TONES[status?.toUpperCase() ?? ""] ?? "neutral";

export function formatFileSize(size?: number | null): string {
  if (size == null || !Number.isFinite(size) || size < 0) return "-";
  if (size < 1024) return `${Math.round(size)} B`;
  const units = ["KB", "MB", "GB", "TB"];
  let value = size / 1024;
  let index = 0;
  while (value >= 1024 && index < units.length - 1) {
    value /= 1024;
    index += 1;
  }
  const precision = value >= 100 ? 0 : value >= 10 ? 1 : 2;
  return `${Number(value.toFixed(precision))} ${units[index]}`;
}

export function formatTimestampMs(ms?: number | null): string {
  if (ms == null || !Number.isFinite(ms)) return "-";
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const pad = (value: number) => String(value).padStart(2, "0");
  return hours > 0
    ? `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`
    : `${pad(minutes)}:${pad(seconds)}`;
}

export function formatScore(score?: number | null): string {
  if (score == null || !Number.isFinite(score)) return "-";
  return score >= 1 ? score.toFixed(2) : score.toFixed(4);
}

const numberValue = (value: unknown): number | undefined => {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim() !== "" && Number.isFinite(Number(value))) {
    return Number(value);
  }
  return undefined;
};

export function formatLocator(locator?: Record<string, unknown> | null): string {
  if (!locator) return "-";
  const parts: string[] = [];
  const pageNo = numberValue(locator.pageNo);
  if (pageNo !== undefined) parts.push(`第 ${pageNo} 页`);
  const from = numberValue(locator.timeFromMs);
  const to = numberValue(locator.timeToMs);
  if (from !== undefined && to !== undefined) {
    parts.push(`${formatTimestampMs(from)}–${formatTimestampMs(to)}`);
  } else if (from !== undefined) {
    parts.push(formatTimestampMs(from));
  } else if (to !== undefined) {
    parts.push(formatTimestampMs(to));
  }
  const frameIndex = numberValue(locator.frameIndex);
  if (frameIndex !== undefined) parts.push(`帧 #${frameIndex}`);
  return parts.length ? parts.join(" · ") : "-";
}

export function formatCounters(counters?: Record<string, unknown> | null): string {
  if (!counters) return "-";
  const entries = Object.entries(counters).filter(
    ([, value]) => value !== null && value !== undefined && value !== "",
  );
  if (!entries.length) return "-";
  return entries
    .map(
      ([key, value]) =>
        `${COUNTER_LABELS[key] ?? key} ${typeof value === "object" ? JSON.stringify(value) : String(value)}`,
    )
    .join(" · ");
}

export const formatJsonPreview = (value?: Record<string, unknown> | null): string => {
  if (!value) return "-";
  const entries = Object.entries(value);
  if (!entries.length) return "-";
  return entries
    .map(
      ([key, item]) => `${key}=${typeof item === "object" ? JSON.stringify(item) : String(item)}`,
    )
    .join(" · ");
};
