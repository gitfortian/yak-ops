import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router-dom";

import { requireActiveProjectCode } from "@/service/workspace/project-scope";
import {
  cancelMiningExecution,
  getMiningExecution,
  rerunMiningExecution,
} from "@/service/data-mining";

export function DataMiningExecutionDetailPage() {
  const params = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const projectCode = requireActiveProjectCode();
  const executionNo = params.executionNo ?? "";
  const query = useQuery({
    queryKey: ["data-mining", projectCode, "execution", executionNo],
    queryFn: ({ signal }) => getMiningExecution(executionNo, signal),
    enabled: Boolean(executionNo),
    refetchInterval: (queryState) => {
      const status = queryState.state.data?.status;
      return status === "PENDING" || status === "RUNNING" ? 3000 : false;
    },
  });
  const cancelMutation = useMutation({
    mutationFn: () => cancelMiningExecution(executionNo),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["data-mining"] }),
  });
  const rerunMutation = useMutation({
    mutationFn: () => rerunMiningExecution(executionNo),
    onSuccess: (next) => {
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
      if (next?.executionNo) {
        navigate(`/data-mining/executions/${encodeURIComponent(next.executionNo)}`);
      }
    },
  });
  const execution = query.data;

  if (query.isLoading) {
    return <div className="p-6 text-sm">加载中...</div>;
  }
  if (query.isError || !execution) {
    return <div className="p-6 text-sm text-red-600">加载失败：{String(query.error)}</div>;
  }

  return (
    <div className="flex h-full flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <div>
          <h1 className="text-lg font-semibold">{execution.taskName}</h1>
          <div className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            {execution.executionNo} · {execution.algorithmCode} · {execution.engineType}
          </div>
        </div>
        <div className="flex gap-2 text-xs">
          <Link
            className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5"
            to="/data-mining/executions"
          >
            返回列表
          </Link>
          {(execution.status === "PENDING" || execution.status === "RUNNING") && (
            <button
              className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 disabled:opacity-50"
              disabled={cancelMutation.isPending}
              type="button"
              onClick={() => cancelMutation.mutate()}
            >
              取消
            </button>
          )}
          <button
            className="rounded-sm bg-[var(--yak-color-primary)] px-3 py-1.5 text-white disabled:opacity-50"
            disabled={rerunMutation.isPending}
            type="button"
            onClick={() => rerunMutation.mutate()}
          >
            重跑
          </button>
        </div>
      </div>

      <div className="mb-4 grid grid-cols-2 gap-3 text-xs md:grid-cols-4">
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          状态：{execution.status}
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          耗时：{execution.durationMs ?? "-"} ms
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          输入行数：{execution.inputRows ?? "-"} / 输出行数：{execution.outputRows ?? "-"}
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          峰值内存：{execution.peakMemoryMb ?? "-"} MB
        </div>
      </div>

      {execution.errorCode && (
        <div className="mb-4 rounded-sm border border-red-300 p-3 text-xs text-red-600">
          {execution.errorCode}：{execution.errorMessage ?? ""}
        </div>
      )}

      <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
        <div className="mb-2 text-sm font-medium">结果摘要</div>
        <pre className="max-h-[480px] overflow-auto text-[11px] leading-5">
          {JSON.stringify(execution.resultSummary ?? {}, null, 2)}
        </pre>
      </div>
    </div>
  );
}
