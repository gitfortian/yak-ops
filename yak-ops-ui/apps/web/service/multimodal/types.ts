export type MultimodalVisibility = "PROJECT" | "PRIVATE";
export type MultimodalProviderType = "EMBEDDING" | "ASR" | "VISION";
export type MultimodalSourceType = "S3" | "OSS";
export type MultimodalSearchMode = "HYBRID" | "VECTOR" | "KEYWORD";

export interface DatasetRequest {
  name: string;
  description?: string | null;
  visibility: MultimodalVisibility | string;
  embeddingProviderId?: number | null;
  asrProviderId?: number | null;
  indexDataSourceId: number;
  chunkMaxChars?: number | null;
  chunkOverlap?: number | null;
  ocrEnabled?: boolean | null;
  videoKeyframeIntervalSeconds?: number | null;
}

export interface DatasetVO {
  id: number;
  projectCode: number;
  name: string;
  description?: string | null;
  visibility?: MultimodalVisibility | string | null;
  owner?: string | null;
  embeddingProviderId?: number | null;
  asrProviderId?: number | null;
  indexDataSourceId?: number | null;
  chunkMaxChars?: number | null;
  chunkOverlap?: number | null;
  ocrEnabled?: boolean | null;
  videoKeyframeIntervalSeconds?: number | null;
  indexGeneration?: number | null;
  indexTable?: string | null;
  status?: string | null;
  retrievalMode?: string | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface AssetVO {
  id: number;
  projectCode: number;
  datasetId: number;
  name: string;
  modality?: string | null;
  mimeType?: string | null;
  extension?: string | null;
  sourceType?: string | null;
  sourceId?: number | null;
  sourcePath?: string | null;
  status?: string | null;
  sensitivity?: string | null;
  tags?: string[];
  owner?: string | null;
  currentVersionId?: number | null;
  currentVersionNo?: number | null;
  size?: number | null;
  sha256?: string | null;
  lastError?: string | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface AssetVersionVO {
  id: number;
  versionNo: number;
  sha256?: string | null;
  size?: number | null;
  status?: string | null;
  error?: string | null;
  sourceEtag?: string | null;
  sourceMtime?: string | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface ArtifactVO {
  id: number;
  versionId: number;
  type?: string | null;
  format?: string | null;
  sha256?: string | null;
  size?: number | null;
  processor?: string | null;
  processorVersion?: string | null;
  createTime?: string | null;
}

export interface ChunkVO {
  id: number;
  versionId: number;
  chunkNo: number;
  modality?: string | null;
  charCount?: number | null;
  indexState?: string | null;
  locator?: Record<string, unknown> | null;
  metadata?: Record<string, unknown> | null;
}

export interface LineageVO {
  id: number;
  fromType?: string | null;
  fromId?: number | null;
  toType?: string | null;
  toId?: number | null;
  relation?: string | null;
  transform?: string | null;
  createTime?: string | null;
}

export interface AssetDetailVO {
  asset: AssetVO;
  versions: AssetVersionVO[];
  artifacts: ArtifactVO[];
  chunks: ChunkVO[];
  lineage: LineageVO[];
}

export interface SourceRequest {
  name: string;
  type: MultimodalSourceType | string;
  endpoint?: string | null;
  region?: string | null;
  bucket: string;
  basePrefix?: string | null;
  accessKey: string;
  secretKey?: string | null;
  description?: string | null;
}

export interface SourceScheduleRequest {
  enabled: boolean;
  cron?: string | null;
  datasetId?: number | null;
  prefix?: string | null;
  includeExtensions?: string[] | null;
  excludeExtensions?: string[] | null;
  maxObjects?: number | null;
  deleteMissing?: boolean | null;
}

export interface SourceVO {
  id: number;
  projectCode: number;
  name: string;
  type?: string | null;
  endpoint?: string | null;
  region?: string | null;
  bucket?: string | null;
  basePrefix?: string | null;
  accessKeyMasked?: string | null;
  secretKeyMasked?: string | null;
  description?: string | null;
  owner?: string | null;
  scheduleEnabled?: boolean | null;
  scheduleCron?: string | null;
  scheduleDatasetId?: number | null;
  schedulePrefix?: string | null;
  scheduleIncludeExtensions?: string[] | null;
  scheduleExcludeExtensions?: string[] | null;
  scheduleMaxObjects?: number | null;
  scheduleDeleteMissing?: boolean | null;
  lastScanTime?: string | null;
  nextScanTime?: string | null;
  lastScanStatus?: string | null;
  lastScanMessage?: string | null;
  lastScanRunId?: number | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface ProviderRequest {
  name: string;
  type: MultimodalProviderType | string;
  baseUrl: string;
  model: string;
  apiKey?: string | null;
  dimensions?: number | null;
  description?: string | null;
}

export interface ProviderVO {
  id: number;
  projectCode: number;
  name: string;
  type?: string | null;
  protocol?: string | null;
  baseUrl?: string | null;
  model?: string | null;
  apiKeyMasked?: string | null;
  dimensions?: number | null;
  description?: string | null;
  owner?: string | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface ImportRequest {
  datasetId: number;
  prefix?: string | null;
  includeExtensions?: string[] | null;
  excludeExtensions?: string[] | null;
  maxObjects?: number | null;
  deleteMissing?: boolean | null;
}

export interface SourceScanVO {
  id: number;
  projectCode: number;
  sourceId: number;
  datasetId: number;
  triggerType?: string | null;
  status?: string | null;
  prefix?: string | null;
  includeExtensions?: string[] | null;
  excludeExtensions?: string[] | null;
  maxObjects?: number | null;
  deleteMissing?: boolean | null;
  pages?: number | null;
  hasMore?: boolean | null;
  counters?: Record<string, unknown> | null;
  lastRunId?: number | null;
  error?: string | null;
  createdBy?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  createTime?: string | null;
  updateTime?: string | null;
}

export interface SourceImportResultVO {
  scan: SourceScanVO;
  run?: RunVO | null;
}

export interface BatchAssetResult {
  submitted: number;
  skipped: number;
  failed: number;
  errors?: Array<{ assetId?: number | null; error?: string | null }> | null;
}

export interface RunVO {
  id: number;
  datasetId: number;
  triggerType?: string | null;
  status?: string | null;
  counters?: Record<string, unknown> | null;
  error?: string | null;
  createdBy?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  createTime?: string | null;
}

export interface JobVO {
  id: number;
  runId: number;
  datasetId: number;
  assetId?: number | null;
  versionId?: number | null;
  jobType?: string | null;
  status?: string | null;
  attempts?: number | null;
  maxAttempts?: number | null;
  error?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  createTime?: string | null;
}

export interface SearchRequest {
  query: string;
  mode?: MultimodalSearchMode | string;
  topK?: number;
  assetIds?: number[];
  modality?: string;
  scoreThreshold?: number | null;
  tags?: string[] | null;
  timeFromMs?: number | null;
  timeToMs?: number | null;
}

export interface SearchHit {
  chunkId: string;
  assetId?: number | null;
  assetName?: string | null;
  versionId?: number | null;
  modality?: string | null;
  text?: string | null;
  highlight?: string | null;
  score?: number | null;
  locator?: Record<string, unknown> | null;
  metadata?: Record<string, unknown> | null;
}

export interface SearchResponse {
  mode: string;
  total: number;
  hits: SearchHit[];
}

export interface DatasetStatsVO {
  datasetId: number;
  status?: string | null;
  retrievalMode?: string | null;
  indexGeneration?: number | null;
  indexTable?: string | null;
  totalAssets?: number | null;
  readyAssets?: number | null;
  processingAssets?: number | null;
  failedAssets?: number | null;
  deletingAssets?: number | null;
  totalSize?: number | null;
  totalChunks?: number | null;
  modalityCounts?: Record<string, number> | null;
  statusCounts?: Record<string, number> | null;
  topErrors?: Array<{ reason?: string | null; count?: number | null }> | null;
  lastRunStatus?: string | null;
}

export interface TestConnectionResult {
  ok?: boolean;
  message?: string;
  dimensions?: number;
  textLength?: number;
  [key: string]: unknown;
}
