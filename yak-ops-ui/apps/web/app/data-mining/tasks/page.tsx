import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router-dom";

import { requireActiveProjectCode } from "@/service/workspace/project-scope";
import {
  deleteMiningTask,
  listMiningTasks,
  runMiningTask,
  type MiningTask,
} from "@/service/data-mining";

export function DataMiningTaskListPage() {
  const projectCode = requireActiveProjectCode();
  const queryClient = useQueryClient();
  const query = useQuery({
    queryKey: ["data-mining", projectCode, "tasks"],
    queryFn: ({ signal }) => listMiningTasks({ pageNo: 1, pageSize: 50 }, signal),
  });
  const runMutation = useMutation({
    mutationFn: (task: MiningTask) => runMiningTask(task.id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["data-mining"] }),
  });
  const deleteMutation = useMutation({
    mutationFn: (task: MiningTask) => deleteMiningTask(task.id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["data-mining"] }),
  });

  const tasks = query.data?.totalList ?? [];

  return (
    <div className="flex h-full flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <h1 className="text-lg font-semibold">挖掘任务</h1>
        <div className="flex gap-2">
          <Link
            className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs"
            to="/data-mining/algorithms"
          >
            算法目录
          </Link>
          <Link
            className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs"
            to="/data-mining/executions"
          >
            执行记录
          </Link>
          <Link
            className="rounded-sm bg-[var(--yak-color-primary)] px-3 py-1.5 text-xs text-white"
            to="/data-mining/tasks/new"
          >
            新建任务
          </Link>
        </div>
      </div>
      {query.isLoading && <div className="text-sm">加载中...</div>}
      {query.isError && <div className="text-sm text-red-600">加载失败：{String(query.error)}</div>}
      {!query.isLoading && tasks.length === 0 && (
        <div className="text-sm text-[var(--yak-components-muted-text)]">暂无挖掘任务</div>
      )}
      <div className="space-y-2">
        {tasks.map((task) => (
          <div
            key={task.id}
            className="flex flex-wrap items-center justify-between gap-3 rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-4 py-3"
          >
            <div>
              <div className="text-sm font-medium">{task.name}</div>
              <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
                {task.algorithmName ?? task.algorithmCode} · {task.engineType} · {task.status}
                {task.lastExecutionStatus ? ` · 最近执行：${task.lastExecutionStatus}` : ""}
              </div>
            </div>
            <div className="flex items-center gap-2 text-xs">
              {task.lastExecutionNo && (
                <Link
                  className="text-[var(--yak-color-primary)]"
                  to={`/data-mining/executions/${encodeURIComponent(task.lastExecutionNo)}`}
                >
                  最近执行
                </Link>
              )}
              <Link
                className="rounded-sm border border-[var(--yak-components-control-border)] px-2 py-1"
                to={`/data-mining/tasks/${task.id}/edit`}
              >
                编辑
              </Link>
              <button
                className="rounded-sm border border-[var(--yak-components-control-border)] px-2 py-1 disabled:opacity-50"
                disabled={runMutation.isPending}
                type="button"
                onClick={() => runMutation.mutate(task)}
              >
                运行
              </button>
              <button
                className="rounded-sm border border-[var(--yak-components-control-border)] px-2 py-1 text-red-600 disabled:opacity-50"
                disabled={deleteMutation.isPending}
                type="button"
                onClick={() => {
                  if (window.confirm("确认删除该挖掘任务？")) {
                    deleteMutation.mutate(task);
                  }
                }}
              >
                删除
              </button>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
