import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Drawer,
  DrawerBody,
  DrawerContent,
  DrawerDescription,
  DrawerTitle,
  Spinner,
  Table,
  toast,
  type TableColumns,
} from "@yak-ops/yak-ui";

import {
  formatCounters,
  jobTypeLabel,
  runStatusLabel,
  statusTone,
  triggerTypeLabel,
} from "@/service/multimodal/format";
import { listRunJobs, retryRunFailedJobs, type JobVO, type RunVO } from "@/service/multimodal";
import { formatApiTime } from "@/utils/time";

const jobColumns: TableColumns<JobVO> = [
  { key: "id", title: "任务 ID", width: 82, render: (_value, record) => record.id },
  {
    key: "asset",
    title: "资产 / 版本",
    width: 120,
    render: (_value, record) => (
      <div className="text-xs">
        <div>资产 #{record.assetId ?? "-"}</div>
        <div className="text-black/45">版本 #{record.versionId ?? "-"}</div>
      </div>
    ),
  },
  {
    key: "jobType",
    title: "类型",
    width: 110,
    render: (_value, record) => jobTypeLabel(record.jobType),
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
    key: "attempts",
    title: "重试",
    width: 78,
    render: (_value, record) => `${record.attempts ?? 0}/${record.maxAttempts ?? "-"}`,
  },
  {
    key: "error",
    title: "错误",
    minWidth: 160,
    ellipsis: true,
    render: (_value, record) => record.error || "-",
  },
  {
    key: "startedAt",
    title: "开始 / 结束",
    width: 170,
    render: (_value, record) => (
      <div className="text-xs">
        <div>{formatApiTime(record.startedAt)}</div>
        <div className="text-black/45">{formatApiTime(record.finishedAt)}</div>
      </div>
    ),
  },
];

export function RunJobsDrawer({
  run,
  runId,
  scope,
  onClose,
}: {
  run?: RunVO;
  runId?: number;
  scope: string;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const activeRunId = runId ?? run?.id;
  const query = useQuery({
    queryKey: ["multimodal", scope, "run-jobs", activeRunId],
    queryFn: ({ signal }) => listRunJobs(activeRunId as number, signal),
    enabled: Boolean(scope && activeRunId),
    refetchInterval: (queryResult) => {
      const jobs = queryResult.state.data;
      if (!jobs?.length) return false;
      return jobs.some((job) => {
        const status = (job.status ?? "").toUpperCase();
        return status === "PENDING" || status === "RUNNING";
      })
        ? 3000
        : false;
    },
  });
  const jobs = query.data ?? [];
  const failedCount = jobs.filter(
    (job) => (job.status ?? "").toUpperCase() === "FAILED",
  ).length;
  const retryMutation = useMutation({
    mutationFn: () => retryRunFailedJobs(activeRunId as number),
    onSuccess: async (newRun) => {
      toast.success(`已创建重试运行 #${newRun.id}`);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
      onClose();
    },
  });

  return (
    <Drawer
      open={Boolean(activeRunId)}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
    >
      <DrawerContent width={780}>
        <div className="flex items-center justify-between border-b border-[var(--yak-components-panel-border)] px-5 py-4">
          <div className="min-w-0">
            <DrawerTitle className="flex items-center gap-2 text-sm font-semibold">
              运行 #{activeRunId ?? "-"}
              {run?.status ? (
                <Badge tone={statusTone(run.status)}>{runStatusLabel(run.status)}</Badge>
              ) : null}
            </DrawerTitle>
            <DrawerDescription className="mt-1 text-xs text-black/45">
              {run
                ? `数据集 #${run.datasetId} · ${triggerTypeLabel(run.triggerType)} · ${run.createdBy || "-"}`
                : "运行任务明细"}
            </DrawerDescription>
          </div>
          <div className="flex items-center gap-2">
            {failedCount > 0 ? (
              <Button
                size="sm"
                variant="secondary"
                isPending={retryMutation.isPending}
                onClick={() => retryMutation.mutate()}
              >
                重试失败任务 ({failedCount})
              </Button>
            ) : null}
            <Button size="sm" variant="ghost" onClick={onClose}>
              关闭
            </Button>
          </div>
        </div>
        <DrawerBody className="flex flex-col gap-4">
          {run ? (
            <div className="grid grid-cols-[84px_minmax(0,1fr)] gap-x-3 gap-y-2 text-xs">
              <span className="text-black/45">计数</span>
              <span className="break-all text-black/80">{formatCounters(run.counters)}</span>
              {run.error ? (
                <>
                  <span className="text-black/45">错误</span>
                  <span className="break-all text-red-600">{run.error}</span>
                </>
              ) : null}
              <span className="text-black/45">开始时间</span>
              <span>{formatApiTime(run.startedAt)}</span>
              <span className="text-black/45">结束时间</span>
              <span>{formatApiTime(run.finishedAt)}</span>
              <span className="text-black/45">创建时间</span>
              <span>{formatApiTime(run.createTime)}</span>
            </div>
          ) : null}
          {query.isError ? (
            <Alert className="flex-wrap justify-between">
              <span>任务列表加载失败：{query.error.message}</span>
              <Button size="sm" variant="ghost" onClick={() => void query.refetch()}>
                重试
              </Button>
            </Alert>
          ) : null}
          {query.isPending && activeRunId ? (
            <div className="flex justify-center py-10">
              <Spinner size="xlarge" label="加载任务列表" />
            </div>
          ) : (
            <Table
              columns={jobColumns}
              dataSource={jobs}
              rowKey="id"
              loading={query.isFetching && !query.data}
              bordered
              pagination={false}
              scroll={{ x: 800, y: 440 }}
              emptyText="暂无任务"
            />
          )}
        </DrawerBody>
      </DrawerContent>
    </Drawer>
  );
}
