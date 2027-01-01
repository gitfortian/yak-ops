import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  PageHeader,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
  Table,
  type TableColumns,
} from "@yak-ops/yak-ui";
import { RefreshCw } from "lucide-react";
import { useMemo } from "react";
import { useSearchParams } from "react-router-dom";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import {
  formatCounters,
  runStatusLabel,
  statusTone,
  triggerTypeLabel,
} from "@/service/multimodal/format";
import { listRuns, type RunVO } from "@/service/multimodal";
import { formatApiTime } from "@/utils/time";

import { RunJobsDrawer } from "../components/run-jobs-drawer";
import { useMultimodalDatasets } from "../use-multimodal-options";

const PAGE_SIZE = 20;

export function MultimodalRunsPage() {
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [search, setSearch] = useSearchParams();
  const pageNo = Math.max(1, Number(search.get("page")) || 1);
  const datasetFilter = search.get("datasetId") ?? "ALL";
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

  const { datasets } = useMultimodalDatasets(scope);
  const datasetNames = useMemo(
    () => new Map(datasets.map((dataset) => [dataset.id, dataset.name])),
    [datasets],
  );
  const datasetItems = {
    ALL: "全部数据集",
    ...Object.fromEntries(datasets.map((dataset) => [String(dataset.id), dataset.name])),
  };

  const query = useQuery({
    queryKey: ["multimodal", scope, "runs", "list", datasetFilter, pageNo],
    queryFn: ({ signal }) =>
      listRuns(
        {
          datasetId: datasetFilter === "ALL" ? undefined : Number(datasetFilter) || undefined,
          pageNo,
          pageSize: PAGE_SIZE,
        },
        signal,
      ),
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
      key: "dataset",
      title: "数据集",
      minWidth: 160,
      render: (_value, record) => (
        <span className="block truncate">
          {datasetNames.get(record.datasetId) ?? `数据集 #${record.datasetId}`}
        </span>
      ),
    },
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
      key: "createTime",
      title: "创建时间",
      width: 156,
      render: (_value, record) => formatApiTime(record.createTime),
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
    <div className="flex min-h-full flex-col bg-white">
      <PageHeader title="运行记录" bordered className="px-6 max-md:px-4" />
      <div className="flex min-h-0 flex-1 flex-col gap-3 p-6 max-md:p-4">
        <div className="flex flex-wrap items-center gap-2">
          <div className="w-48">
            <Select<string>
              size="small"
              items={datasetItems}
              value={datasetFilter}
              onValueChange={(value) =>
                updateSearch({
                  datasetId: String(value) === "ALL" ? undefined : String(value),
                  page: undefined,
                })
              }
            >
              <SelectTrigger variant="outlined" aria-label="数据集筛选">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {Object.entries(datasetItems).map(([value, label]) => (
                  <SelectItem key={value} value={value}>
                    <SelectItemText>{label}</SelectItemText>
                    <SelectItemIndicator />
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
          <Button
            size="sm"
            variant="secondary"
            isPending={query.isFetching}
            onClick={() => void query.refetch()}
          >
            <RefreshCw size={14} />
            刷新
          </Button>
          <span className="ml-auto text-xs text-black/45">
            共 {query.data?.total ?? 0} 条运行记录
          </span>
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
          scroll={{ x: 1320 }}
          emptyText="暂无运行记录"
          pagination={
            query.data
              ? {
                  current: query.data.currentPage,
                  pageSize: query.data.pageSize,
                  total: query.data.total,
                  onChange: (page) => updateSearch({ page: page > 1 ? page : undefined }),
                }
              : false
          }
        />
      </div>
      <RunJobsDrawer
        run={selectedRun}
        runId={selectedRunId}
        scope={scope}
        onClose={() => updateSearch({ runId: undefined })}
      />
    </div>
  );
}
