import { useQuery } from "@tanstack/react-query";
import { Alert, Badge, Button, Table, type TableColumns } from "@yak-ops/yak-ui";
import { RefreshCw } from "lucide-react";
import { useSearchParams } from "react-router-dom";

import {
  formatCounters,
  runStatusLabel,
  statusTone,
  triggerTypeLabel,
} from "@/service/multimodal/format";
import { listRuns, type RunVO } from "@/service/multimodal";
import { formatApiTime } from "@/utils/time";

import { RunJobsDrawer } from "../../components/run-jobs-drawer";

const PAGE_SIZE = 20;

export function DatasetRunsTab({ datasetId, scope }: { datasetId: number; scope: string }) {
  const [search, setSearch] = useSearchParams();
  const pageNo = Math.max(1, Number(search.get("runPage")) || 1);
  const runIdValue = Number(search.get("runId"));
  const selectedRunId = Number.isSafeInteger(runIdValue) && runIdValue > 0 ? runIdValue : undefined;

  const updateSearch = (changes: Record<string, string | number | undefined>) => {
    setSearch(
      (current) => {
        const next = new URLSearchParams(current);
        for (const [key, value] of Object.entries(changes)) {
          if (value === undefined || value === "") next.delete(key);
          else next.set(key, String(value));
        }
        return next;
      },
      { replace: true },
    );
  };

  const query = useQuery({
    queryKey: ["multimodal", scope, "runs", "dataset", datasetId, pageNo],
    queryFn: ({ signal }) => listRuns({ datasetId, pageNo, pageSize: PAGE_SIZE }, signal),
    enabled: Boolean(scope),
    refetchInterval: (queryResult) => {
      const runs = queryResult.state.data?.totalList ?? [];
      return runs.some((run) => {
        const value = (run.status ?? "").toUpperCase();
        return value === "PENDING" || value === "RUNNING";
      })
        ? 4000
        : false;
    },
  });
  const runs = query.data?.totalList ?? [];
  const selectedRun = selectedRunId ? runs.find((run) => run.id === selectedRunId) : undefined;

  const columns: TableColumns<RunVO> = [
    { key: "id", title: "ID", width: 72, render: (_value, record) => record.id },
    {
      key: "triggerType",
      title: "触发方式",
      width: 110,
      render: (_value, record) => triggerTypeLabel(record.triggerType),
    },
    {
      key: "status",
      title: "状态",
      width: 96,
      render: (_value, record) => (
        <Badge tone={statusTone(record.status)}>{runStatusLabel(record.status)}</Badge>
      ),
    },
    {
      key: "counters",
      title: "任务计数",
      minWidth: 200,
      render: (_value, record) => formatCounters(record.counters),
    },
    {
      key: "error",
      title: "错误",
      minWidth: 160,
      ellipsis: true,
      render: (_value, record) => (
        <span title={record.error ?? undefined}>{record.error || "-"}</span>
      ),
    },
    {
      key: "createdBy",
      title: "创建人",
      width: 110,
      render: (_value, record) => record.createdBy || "-",
    },
    {
      key: "time",
      title: "开始 / 结束",
      width: 170,
      render: (_value, record) => (
        <div className="text-xs">
          <div>{formatApiTime(record.startedAt)}</div>
          <div className="text-black/45">{formatApiTime(record.finishedAt)}</div>
        </div>
      ),
    },
    {
      key: "actions",
      title: "操作",
      width: 90,
      fixed: "right",
      align: "center",
      render: (_value, record) => (
        <Button size="sm" variant="ghost" onClick={() => updateSearch({ runId: record.id })}>
          任务
        </Button>
      ),
    },
  ];

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center justify-end gap-2">
        <Button
          size="sm"
          variant="secondary"
          isPending={query.isFetching}
          onClick={() => void query.refetch()}
        >
          <RefreshCw size={14} />
          刷新
        </Button>
      </div>
      {query.isError ? (
        <Alert>
          <span>运行记录加载失败：{query.error.message}</span>
          <Button size="sm" variant="ghost" onClick={() => void query.refetch()}>
            重试
          </Button>
        </Alert>
      ) : null}
      <Table
        columns={columns}
        dataSource={runs}
        rowKey="id"
        loading={query.isPending}
        bordered
        scroll={{ x: 1060 }}
        emptyText="暂无运行记录"
        pagination={
          query.data
            ? {
                current: query.data.currentPage,
                pageSize: query.data.pageSize,
                total: query.data.total,
                onChange: (page) => updateSearch({ runPage: page > 1 ? page : undefined }),
              }
            : false
        }
      />
      <RunJobsDrawer
        run={selectedRun}
        runId={selectedRunId}
        scope={scope}
        onClose={() => updateSearch({ runId: undefined })}
      />
    </div>
  );
}
