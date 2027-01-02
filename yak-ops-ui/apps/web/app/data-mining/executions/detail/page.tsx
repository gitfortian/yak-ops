import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router-dom";
import { Badge, Button, toast } from "@yak-ops/yak-ui";

import {
  cancelMiningExecution,
  getMiningExecution,
  rerunMiningExecution,
} from "@/service/data-mining";
import { downloadTaskInstanceLog, getTaskInstanceLog } from "@/service/workflow/log";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

const ERROR_HINTS: Record<string, string> = {
  RESOURCE_MEMORY:
    "Python 进程内存超过预算：请减少数据量/特征列，或降低输入范围后重试（PySpark 引擎为后续版本能力）。",
  RESOURCE_ROWS_LIMIT:
    "输入行数超过 Python 引擎上限：请通过过滤条件缩小数据范围（PySpark 引擎为后续版本能力）。",
  RESOURCE_INPUT_BYTES:
    "导出输入数据超过字节上限：请减少输入列或缩小数据范围（PySpark 引擎为后续版本能力）。",
  RESOURCE_CARDINALITY:
    "Apriori 事务×项集规模过大：请提高最小支持度、减少事务/项，或切换后续版本的 PySpark 引擎。",
  TIMEOUT:
    "任务执行超过超时时间：请缩小数据范围或减少迭代/树数量（PySpark 引擎为后续版本能力）。",
  PYTHON_ENV_ERROR:
    "Worker Python 环境不可用：请检查 /opt/yak-ops/mining-venv 及 numpy/pandas/scikit-learn/mlxtend 依赖。",
  INPUT_EXPORT_FAILED: "导出输入数据失败：请检查输入数据源连接、表/列是否存在及过滤条件。",
  OUTPUT_WRITE_FAILED:
    "写入输出表失败：请检查输出数据源连接、目标表结构/权限及自动建表方言支持情况。",
  INVALID_PLAN: "执行计划无效：请重新校验并保存任务配置后重试。",
  CANCELED: "任务已取消，可直接点击重跑创建新的执行记录。",
  ALGORITHM_FAILED: "算法执行失败：请查看任务实例日志中的 Python 报错信息并调整参数或数据。",
  INTERNAL_ERROR: "内部错误：请查看任务实例日志并联系管理员。",
};

function statusTone(status: string) {
  if (status === "SUCCESS") return "success" as const;
  if (status === "FAILED") return "danger" as const;
  if (status === "RUNNING" || status === "PENDING") return "warning" as const;
  return "neutral" as const;
}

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
  const execution = query.data;
  const active = execution?.status === "PENDING" || execution?.status === "RUNNING";
  const taskInstanceId = execution?.taskInstanceId;
  const logQuery = useQuery({
    queryKey: ["data-mining", projectCode, "execution-log", taskInstanceId],
    queryFn: ({ signal }) => getTaskInstanceLog(taskInstanceId as number, 0, 500, signal),
    enabled: Boolean(taskInstanceId),
    refetchInterval: active && taskInstanceId ? 3000 : false,
    retry: false,
  });
  const cancelMutation = useMutation({
    mutationFn: () => cancelMiningExecution(executionNo),
    onSuccess: () => {
      toast.success("取消指令已提交");
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
    },
    onError: (error) => toast.error("取消执行失败", { description: String(error) }),
  });
  const rerunMutation = useMutation({
    mutationFn: () => rerunMiningExecution(executionNo),
    onSuccess: (next) => {
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
      if (next?.executionNo) {
        navigate(`/data-mining/executions/${encodeURIComponent(next.executionNo)}`);
      }
    },
    onError: (error) => toast.error("重跑失败", { description: String(error) }),
  });

  if (query.isLoading) {
    return <div className="p-6 text-sm">加载中...</div>;
  }
  if (query.isError || !execution) {
    return <div className="p-6 text-sm text-red-600">加载失败：{String(query.error)}</div>;
  }

  const handleDownloadLog = async () => {
    if (!taskInstanceId) return;
    try {
      const blob = await downloadTaskInstanceLog(taskInstanceId);
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = `task-instance-${taskInstanceId}.log`;
      anchor.click();
      URL.revokeObjectURL(url);
    } catch (error) {
      toast.error("下载日志失败", { description: String(error) });
    }
  };

  return (
    <div className="flex h-full min-h-0 flex-col overflow-auto p-6">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-lg font-semibold">{execution.taskName}</h1>
            <Badge tone={statusTone(execution.status)}>{execution.status}</Badge>
            {execution.triggerType ? <Badge tone="neutral">{execution.triggerType}</Badge> : null}
          </div>
          <div className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            {execution.executionNo} · {execution.algorithmCode} · {execution.engineType}
            {execution.engineVersion ? ` ${execution.engineVersion}` : ""}
            {execution.operatorName ? ` · ${execution.operatorName}` : ""}
          </div>
        </div>
        <div className="flex gap-2 text-xs">
          <Link to="/data-mining/executions">
            <Button size="sm" variant="secondary">
              返回列表
            </Button>
          </Link>
          {execution.taskId ? (
            <Link to={`/data-mining/tasks/${execution.taskId}/edit`}>
              <Button size="sm" variant="secondary">
                查看任务
              </Button>
            </Link>
          ) : null}
          {active && (
            <Button
              size="sm"
              variant="secondary"
              isDisabled={cancelMutation.isPending}
              onClick={() => cancelMutation.mutate()}
            >
              取消
            </Button>
          )}
          <Button
            size="sm"
            isDisabled={rerunMutation.isPending}
            onClick={() => rerunMutation.mutate()}
          >
            重跑
          </Button>
        </div>
      </div>

      <div className="mb-4 grid grid-cols-2 gap-3 text-xs md:grid-cols-4">
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          耗时：{execution.durationMs ?? "-"} ms
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          输入行数：{execution.inputRows ?? "-"} / 输出行数：{execution.outputRows ?? "-"}
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          峰值内存：{execution.peakMemoryMb ?? "-"} MB
        </div>
        <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
          任务实例：{execution.taskInstanceId ?? "-"} / 工作流实例：
          {execution.workflowInstanceId ?? "-"}
        </div>
      </div>

      {execution.errorCode && (
        <div className="mb-4 rounded-sm border border-red-300 p-3 text-xs text-red-600">
          <div className="font-medium">
            {execution.errorCode}：{execution.errorMessage ?? ""}
          </div>
          {ERROR_HINTS[execution.errorCode] ? (
            <div className="mt-1 text-[var(--yak-components-muted-text)]">
              建议：{ERROR_HINTS[execution.errorCode]}
            </div>
          ) : null}
        </div>
      )}

      {active && execution.errorCode === undefined ? (
        <div className="mb-4 rounded-sm border border-[var(--yak-components-panel-border)] p-3 text-xs text-[var(--yak-components-muted-text)]">
          执行进行中，页面每 3 秒自动刷新状态与日志。
        </div>
      ) : null}

      <div className="mb-4 rounded-sm border border-[var(--yak-components-panel-border)] p-3">
        <div className="mb-2 flex items-center justify-between">
          <div className="text-sm font-medium">任务实例日志</div>
          <div className="flex items-center gap-2">
            {taskInstanceId ? (
              <Button size="sm" variant="secondary" onClick={() => void handleDownloadLog()}>
                下载日志
              </Button>
            ) : null}
            {taskInstanceId ? (
              <Button
                size="sm"
                variant="ghost"
                isDisabled={logQuery.isFetching}
                onClick={() => void logQuery.refetch()}
              >
                刷新
              </Button>
            ) : null}
          </div>
        </div>
        {!taskInstanceId ? (
          <div className="text-xs text-[var(--yak-components-muted-text)]">
            尚未调度到任务实例，暂无任务日志。
          </div>
        ) : logQuery.isLoading ? (
          <div className="text-xs text-[var(--yak-components-muted-text)]">正在加载日志...</div>
        ) : logQuery.isError ? (
          <div className="text-xs text-red-600">日志加载失败：{String(logQuery.error)}</div>
        ) : (
          <pre className="max-h-[320px] overflow-auto whitespace-pre-wrap rounded-sm bg-black/5 p-2 text-[11px] leading-5">
            {logQuery.data?.message?.trim() || "（暂无日志内容）"}
          </pre>
        )}
      </div>

      <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
        <div className="mb-2 text-sm font-medium">结果摘要</div>
        <pre className="max-h-[480px] overflow-auto text-[11px] leading-5">
          {JSON.stringify(execution.resultSummary ?? {}, null, 2)}
        </pre>
      </div>
    </div>
  );
}
