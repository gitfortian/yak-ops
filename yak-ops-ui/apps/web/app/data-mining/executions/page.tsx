import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router-dom";

import { listMiningExecutions } from "@/service/data-mining";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

export function DataMiningExecutionListPage() {
  const projectCode = requireActiveProjectCode();
  const query = useQuery({
    queryKey: ["data-mining", projectCode, "executions"],
    queryFn: ({ signal }) => listMiningExecutions({ pageNo: 1, pageSize: 50 }, signal),
  });
  const executions = query.data?.totalList ?? [];

  return (
    <div className="flex h-full flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <h1 className="text-lg font-semibold">挖掘执行记录</h1>
        <Link
          className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs"
          to="/data-mining/tasks"
        >
          任务列表
        </Link>
      </div>
      {query.isLoading && <div className="text-sm">加载中...</div>}
      {query.isError && <div className="text-sm text-red-600">加载失败：{String(query.error)}</div>}
      {!query.isLoading && executions.length === 0 && (
        <div className="text-sm text-[var(--yak-components-muted-text)]">暂无执行记录</div>
      )}
      <div className="space-y-2">
        {executions.map((execution) => (
          <Link
            key={execution.executionNo}
            className="flex items-center justify-between rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-4 py-3 text-xs hover:border-[var(--yak-color-primary)]"
            to={`/data-mining/executions/${encodeURIComponent(execution.executionNo)}`}
          >
            <div>
              <div className="text-sm font-medium">{execution.taskName}</div>
              <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
                {execution.executionNo} · {execution.algorithmCode} · {execution.engineType}
                {execution.engineVersion ? ` ${execution.engineVersion}` : ""}
              </div>
            </div>
            <div className="text-right">
              <div>{execution.status}</div>
              <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
                {execution.durationMs ? `${execution.durationMs} ms` : "-"}
                {execution.errorCode ? ` · ${execution.errorCode}` : ""}
              </div>
            </div>
          </Link>
        ))}
      </div>
    </div>
  );
}
