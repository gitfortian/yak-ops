import { YAK_OPS_API_PREFIX } from "@/config/api";
import HttpUtils from "@/service/http/HttpUtils";
import type { PageInfo } from "@/service/http/page-info";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

import type {
  MiningAlgorithm,
  MiningExecution,
  MiningTask,
  MiningTaskPayload,
  MiningValidateResult,
} from "./types";

export type * from "./types";

const qp = (params: Record<string, string | number | boolean | undefined | null>) => {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== "") {
      search.set(key, String(value));
    }
  }
  return search.toString();
};

const url = (path: string) =>
  YAK_OPS_API_PREFIX +
  "/projects/" +
  encodeURIComponent(requireActiveProjectCode()) +
  "/data-mining" +
  path;

export const listMiningAlgorithms = (signal?: AbortSignal): Promise<MiningAlgorithm[]> =>
  HttpUtils.getData<MiningAlgorithm[]>(url("/algorithms"), { signal });

export const listMiningTasks = (
  params: {
    keyword?: string;
    algorithmCode?: string;
    status?: string;
    pageNo?: number;
    pageSize?: number;
  },
  signal?: AbortSignal,
): Promise<PageInfo<MiningTask>> =>
  HttpUtils.getData<PageInfo<MiningTask>>(url("/tasks?" + qp(params)), { signal });

export const getMiningTask = (id: number, signal?: AbortSignal): Promise<MiningTask> =>
  HttpUtils.getData<MiningTask>(url("/tasks/" + encodeURIComponent(id)), { signal });

export const createMiningTask = (payload: MiningTaskPayload): Promise<MiningTask> =>
  HttpUtils.postData<MiningTask>(url("/tasks"), payload);

export const updateMiningTask = (id: number, payload: MiningTaskPayload): Promise<MiningTask> =>
  HttpUtils.putData<MiningTask>(url("/tasks/" + encodeURIComponent(id)), payload);

export const deleteMiningTask = (id: number): Promise<void> =>
  HttpUtils.deleteData<void>(url("/tasks/" + encodeURIComponent(id)));

export const validateMiningTask = (payload: MiningTaskPayload): Promise<MiningValidateResult> =>
  HttpUtils.postData<MiningValidateResult>(url("/tasks/validate"), payload);

export const runMiningTask = (id: number): Promise<MiningExecution> =>
  HttpUtils.postData<MiningExecution>(url("/tasks/" + encodeURIComponent(id) + "/run"), {});

export const listMiningExecutions = (
  params: {
    taskId?: number;
    algorithmCode?: string;
    status?: string;
    pageNo?: number;
    pageSize?: number;
  },
  signal?: AbortSignal,
): Promise<PageInfo<MiningExecution>> =>
  HttpUtils.getData<PageInfo<MiningExecution>>(url("/executions?" + qp(params)), { signal });

export const getMiningExecution = (
  executionNo: string,
  signal?: AbortSignal,
): Promise<MiningExecution> =>
  HttpUtils.getData<MiningExecution>(url("/executions/" + encodeURIComponent(executionNo)), {
    signal,
  });

export const cancelMiningExecution = (executionNo: string): Promise<void> =>
  HttpUtils.postData<void>(url("/executions/" + encodeURIComponent(executionNo) + "/cancel"), {});

export const rerunMiningExecution = (executionNo: string): Promise<MiningExecution> =>
  HttpUtils.postData<MiningExecution>(
    url("/executions/" + encodeURIComponent(executionNo) + "/rerun"),
    {},
  );
