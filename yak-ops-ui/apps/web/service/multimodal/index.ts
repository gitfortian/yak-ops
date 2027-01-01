import { YAK_OPS_API_PREFIX } from "@/config/api";
import HttpUtils from "@/service/http/HttpUtils";
import type { PageInfo } from "@/service/http/page-info";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

import { buildMultimodalPath, buildQueryString } from "./format";
import type {
  AssetDetailVO,
  AssetVO,
  BatchAssetResult,
  DatasetStatsVO,
  DatasetRequest,
  DatasetVO,
  ImportRequest,
  JobVO,
  ProviderRequest,
  ProviderVO,
  RunVO,
  SearchRequest,
  SearchResponse,
  SourceImportResultVO,
  SourceRequest,
  SourceScanVO,
  SourceScheduleRequest,
  SourceVO,
  TestConnectionResult,
} from "./types";

export type * from "./types";

const apiUrl = (path: string) =>
  `${YAK_OPS_API_PREFIX}${buildMultimodalPath(requireActiveProjectCode(), path)}`;

const postFormData = <T>(url: string, formData: FormData): Promise<T> =>
  HttpUtils.postForm<T>(url, formData, { businessErrorMode: "reject" }).then(HttpUtils.unwrap);

export const listDatasets = (
  params: { keyword?: string; pageNo?: number; pageSize?: number } = {},
  signal?: AbortSignal,
): Promise<PageInfo<DatasetVO>> =>
  HttpUtils.getData<PageInfo<DatasetVO>>(
    apiUrl(
      `/datasets${buildQueryString({
        keyword: params.keyword,
        pageNo: params.pageNo,
        pageSize: params.pageSize,
      })}`,
    ),
    { signal },
  );

export const createDataset = (payload: DatasetRequest): Promise<DatasetVO> =>
  HttpUtils.postData<DatasetVO>(apiUrl("/datasets"), payload);

export const getDataset = (id: number, signal?: AbortSignal): Promise<DatasetVO> =>
  HttpUtils.getData<DatasetVO>(apiUrl(`/datasets/${id}`), { signal });

export const updateDataset = (id: number, payload: DatasetRequest): Promise<DatasetVO> =>
  HttpUtils.putData<DatasetVO>(apiUrl(`/datasets/${id}`), payload);

export const deleteDataset = (id: number): Promise<boolean> =>
  HttpUtils.deleteData<boolean>(apiUrl(`/datasets/${id}`));

export const rebuildDataset = (id: number): Promise<RunVO> =>
  HttpUtils.postData<RunVO>(apiUrl(`/datasets/${id}/rebuild`), {});

export const setDatasetEnabled = (id: number, enabled: boolean): Promise<DatasetVO> =>
  HttpUtils.putData<DatasetVO>(apiUrl(`/datasets/${id}/enabled?enabled=${enabled}`), {});

export const getDatasetStats = (id: number, signal?: AbortSignal): Promise<DatasetStatsVO> =>
  HttpUtils.getData<DatasetStatsVO>(apiUrl(`/datasets/${id}/stats`), { signal });

export const downloadAsset = (assetId: number, signal?: AbortSignal): Promise<Blob> =>
  HttpUtils.download(apiUrl(`/assets/${assetId}/download`), { signal });

export const searchDataset = (
  id: number,
  payload: SearchRequest,
  signal?: AbortSignal,
): Promise<SearchResponse> =>
  HttpUtils.postData<SearchResponse>(apiUrl(`/datasets/${id}/search`), payload, { signal });

export const listAssets = (
  params: {
    datasetId?: number;
    keyword?: string;
    status?: string;
    modality?: string;
    pageNo?: number;
    pageSize?: number;
  } = {},
  signal?: AbortSignal,
): Promise<PageInfo<AssetVO>> =>
  HttpUtils.getData<PageInfo<AssetVO>>(
    apiUrl(
      `/assets${buildQueryString({
        datasetId: params.datasetId,
        keyword: params.keyword,
        status: params.status,
        modality: params.modality,
        pageNo: params.pageNo,
        pageSize: params.pageSize,
      })}`,
    ),
    { signal },
  );

export const uploadAsset = (datasetId: number, file: File): Promise<AssetVO> => {
  const formData = new FormData();
  formData.append("file", file);
  return postFormData<AssetVO>(apiUrl(`/datasets/${datasetId}/assets`), formData);
};

export const getAsset = (assetId: number, signal?: AbortSignal): Promise<AssetDetailVO> =>
  HttpUtils.getData<AssetDetailVO>(apiUrl(`/assets/${assetId}`), { signal });

export const reprocessAsset = (assetId: number): Promise<AssetVO> =>
  HttpUtils.postData<AssetVO>(apiUrl(`/assets/${assetId}/reprocess`), {});

export const deleteAsset = (assetId: number): Promise<boolean> =>
  HttpUtils.deleteData<boolean>(apiUrl(`/assets/${assetId}`));

export const listSources = (signal?: AbortSignal): Promise<SourceVO[]> =>
  HttpUtils.getData<SourceVO[]>(apiUrl("/sources"), { signal });

export const createSource = (payload: SourceRequest): Promise<SourceVO> =>
  HttpUtils.postData<SourceVO>(apiUrl("/sources"), payload);

export const updateSource = (id: number, payload: SourceRequest): Promise<SourceVO> =>
  HttpUtils.putData<SourceVO>(apiUrl(`/sources/${id}`), payload);

export const deleteSource = (id: number): Promise<boolean> =>
  HttpUtils.deleteData<boolean>(apiUrl(`/sources/${id}`));

export const updateSourceSchedule = (
  id: number,
  payload: SourceScheduleRequest,
): Promise<SourceVO> =>
  HttpUtils.putData<SourceVO>(apiUrl(`/sources/${id}/schedule`), payload);

export const testSource = (id: number): Promise<TestConnectionResult> =>
  HttpUtils.postData<TestConnectionResult>(apiUrl(`/sources/${id}/test`), {});

export const importSource = (id: number, payload: ImportRequest): Promise<SourceImportResultVO> =>
  HttpUtils.postData<SourceImportResultVO>(apiUrl(`/sources/${id}/import`), payload);

export const listSourceScans = (
  id: number,
  limit?: number,
  signal?: AbortSignal,
): Promise<SourceScanVO[]> =>
  HttpUtils.getData<SourceScanVO[]>(
    apiUrl(`/sources/${id}/scans${buildQueryString({ limit })}`),
    { signal },
  );

export const resumeSourceScan = (id: number, scanId: number): Promise<SourceImportResultVO> =>
  HttpUtils.postData<SourceImportResultVO>(apiUrl(`/sources/${id}/scans/${scanId}/resume`), {});

export const cancelSourceScan = (id: number, scanId: number): Promise<SourceScanVO> =>
  HttpUtils.postData<SourceScanVO>(apiUrl(`/sources/${id}/scans/${scanId}/cancel`), {});

export const listProviders = (signal?: AbortSignal): Promise<ProviderVO[]> =>
  HttpUtils.getData<ProviderVO[]>(apiUrl("/providers"), { signal });

export const createProvider = (payload: ProviderRequest): Promise<ProviderVO> =>
  HttpUtils.postData<ProviderVO>(apiUrl("/providers"), payload);

export const updateProvider = (id: number, payload: ProviderRequest): Promise<ProviderVO> =>
  HttpUtils.putData<ProviderVO>(apiUrl(`/providers/${id}`), payload);

export const deleteProvider = (id: number): Promise<boolean> =>
  HttpUtils.deleteData<boolean>(apiUrl(`/providers/${id}`));

export const testProvider = (id: number): Promise<TestConnectionResult> =>
  HttpUtils.postData<TestConnectionResult>(apiUrl(`/providers/${id}/test`), {});

export const listRuns = (
  params: { datasetId?: number; pageNo?: number; pageSize?: number } = {},
  signal?: AbortSignal,
): Promise<PageInfo<RunVO>> =>
  HttpUtils.getData<PageInfo<RunVO>>(
    apiUrl(
      `/runs${buildQueryString({
        datasetId: params.datasetId,
        pageNo: params.pageNo,
        pageSize: params.pageSize,
      })}`,
    ),
    { signal },
  );

export const listRunJobs = (runId: number, signal?: AbortSignal): Promise<JobVO[]> =>
  HttpUtils.getData<JobVO[]>(apiUrl(`/runs/${runId}/jobs`), { signal });

export const retryRunFailedJobs = (runId: number): Promise<RunVO> =>
  HttpUtils.postData<RunVO>(apiUrl(`/runs/${runId}/retry-failed`), {});

export const batchReprocessAssets = (assetIds: number[]): Promise<BatchAssetResult> =>
  HttpUtils.postData<BatchAssetResult>(apiUrl("/assets/batch-reprocess"), { assetIds });

export const batchDeleteAssets = (assetIds: number[]): Promise<BatchAssetResult> =>
  HttpUtils.postData<BatchAssetResult>(apiUrl("/assets/batch-delete"), { assetIds });
