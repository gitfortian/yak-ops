import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Badge, Button, PageHeader, Table, toast, type TableColumns } from "@yak-ops/yak-ui";
import { Plus, RefreshCw } from "lucide-react";
import { useState } from "react";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import {
  createSource,
  deleteSource,
  listSources,
  testSource,
  updateSource,
  type SourceRequest,
  type SourceVO,
} from "@/service/multimodal";
import { scanStatusLabel, sourceTypeLabel } from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { ConfirmModal } from "../components/confirm-modal";
import { useMultimodalDatasets } from "../use-multimodal-options";
import { SourceEditorModal } from "./source-editor-modal";
import { SourceImportModal } from "./source-import-modal";
import { SourceScheduleModal } from "./source-schedule-modal";

export function MultimodalSourcesPage() {
  const queryClient = useQueryClient();
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [editorTarget, setEditorTarget] = useState<SourceVO | "new" | null>(null);
  const [importTarget, setImportTarget] = useState<SourceVO | null>(null);
  const [scheduleTarget, setScheduleTarget] = useState<SourceVO | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<SourceVO | null>(null);

  const query = useQuery({
    queryKey: ["multimodal", scope, "sources"],
    queryFn: ({ signal }) => listSources(signal),
    enabled: Boolean(scope),
  });
  const { datasets } = useMultimodalDatasets(scope);
  const editingSource = editorTarget && editorTarget !== "new" ? editorTarget : undefined;
  const saveMutation = useMutation({
    mutationFn: (payload: SourceRequest) =>
      editingSource ? updateSource(editingSource.id, payload) : createSource(payload),
    onSuccess: async () => {
      toast.success(editingSource ? "文件源已更新" : "文件源已创建");
      setEditorTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const deleteMutation = useMutation({
    mutationFn: (source: SourceVO) => deleteSource(source.id),
    onSuccess: async () => {
      toast.success("文件源已删除");
      setDeleteTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const testMutation = useMutation({
    mutationFn: (source: SourceVO) => testSource(source.id),
    onSuccess: (result) => {
      if (result.ok === false) {
        toast.error(result.message || "连接测试失败");
      } else {
        toast.success(result.message || "连接测试通过");
      }
    },
  });

  const columns: TableColumns<SourceVO> = [
    { key: "id", title: "ID", width: 72, render: (_value, record) => record.id },
    {
      key: "name",
      title: "名称 / 描述",
      minWidth: 190,
      render: (_value, record) => (
        <div className="min-w-0">
          <div className="truncate text-sm font-medium">{record.name}</div>
          {record.description ? (
            <div className="truncate text-xs text-black/45">{record.description}</div>
          ) : null}
        </div>
      ),
    },
    {
      key: "type",
      title: "类型",
      width: 76,
      render: (_value, record) => <Badge tone="info">{sourceTypeLabel(record.type)}</Badge>,
    },
    {
      key: "location",
      title: "Endpoint / Bucket / Prefix",
      minWidth: 220,
      render: (_value, record) => (
        <div className="min-w-0 text-xs">
          <div className="truncate">{record.endpoint || "-"}</div>
          <div className="truncate text-black/45">
            {[record.region, record.bucket, record.basePrefix].filter(Boolean).join(" · ") || "-"}
          </div>
        </div>
      ),
    },
    {
      key: "credentials",
      title: "AccessKey / SecretKey",
      minWidth: 190,
      render: (_value, record) => (
        <div className="min-w-0 font-mono text-[11px]">
          <div className="truncate">{record.accessKeyMasked || "-"}</div>
          <div className="truncate text-black/45">{record.secretKeyMasked || "-"}</div>
        </div>
      ),
    },
    {
      key: "schedule",
      title: "定时同步",
      minWidth: 210,
      render: (_value, record) => (
        <div className="min-w-0 space-y-0.5 text-xs">
          <div className="flex items-center gap-1.5">
            <Badge tone={record.scheduleEnabled ? "info" : "neutral"}>
              {record.scheduleEnabled ? "已启用" : "未启用"}
            </Badge>
            {record.scheduleEnabled && record.scheduleCron ? (
              <span className="truncate font-mono text-[11px]">{record.scheduleCron}</span>
            ) : null}
          </div>
          {record.scheduleEnabled && record.scheduleDatasetId ? (
            <div className="truncate text-black/45">
              数据集:{" "}
              {datasets.find((dataset) => dataset.id === record.scheduleDatasetId)?.name ??
                `#${record.scheduleDatasetId}`}
            </div>
          ) : null}
          {record.lastScanStatus ? (
            <div className="truncate" title={record.lastScanMessage ?? undefined}>
              <span className="text-black/45">上次: </span>
              {scanStatusLabel(record.lastScanStatus)}
              {record.lastScanTime ? (
                <span className="text-black/45"> · {formatApiTime(record.lastScanTime)}</span>
              ) : null}
            </div>
          ) : null}
          {record.scheduleEnabled && record.nextScanTime ? (
            <div className="truncate text-black/45">
              下次: {formatApiTime(record.nextScanTime)}
            </div>
          ) : null}
        </div>
      ),
    },
    {
      key: "owner",
      title: "负责人",
      width: 110,
      render: (_value, record) => record.owner || "-",
    },
    {
      key: "updateTime",
      title: "更新时间",
      width: 156,
      render: (_value, record) => formatApiTime(record.updateTime),
    },
    {
      key: "actions",
      title: "操作",
      width: 310,
      fixed: "right",
      align: "center",
      render: (_value, record) => (
        <div className="flex items-center justify-center gap-0.5 whitespace-nowrap">
          <Button
            size="sm"
            variant="ghost"
            isPending={testMutation.isPending && testMutation.variables?.id === record.id}
            onClick={() => testMutation.mutate(record)}
          >
            测试
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setScheduleTarget(record)}>
            定时
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setImportTarget(record)}>
            导入
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setEditorTarget(record)}>
            编辑
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setDeleteTarget(record)}>
            删除
          </Button>
        </div>
      ),
    },
  ];

  return (
    <div className="flex min-h-full flex-col bg-white">
      <PageHeader
        title="文件源"
        bordered
        className="px-6 max-md:px-4"
        extra={
          <Button size="sm" onClick={() => setEditorTarget("new")}>
            <Plus size={14} />
            新建文件源
          </Button>
        }
      />
      <div className="flex min-h-0 flex-1 flex-col gap-3 p-6 max-md:p-4">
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
          <span className="text-xs text-black/45">共 {query.data?.length ?? 0} 个文件源</span>
        </div>
        {query.isError ? (
          <Alert>
            <span>文件源加载失败：{query.error.message}</span>
            <Button size="sm" variant="ghost" onClick={() => void query.refetch()}>
              重试
            </Button>
          </Alert>
        ) : null}
        <Table
          columns={columns}
          dataSource={query.data ?? []}
          rowKey="id"
          loading={query.isPending}
          bordered
          scroll={{ x: 1460 }}
          emptyText="暂无文件源，点击右上角「新建文件源」开始"
          pagination={false}
        />
      </div>
      {editorTarget ? (
        <SourceEditorModal
          key={editingSource?.id ?? "new"}
          open
          source={editingSource}
          saving={saveMutation.isPending}
          onClose={() => setEditorTarget(null)}
          onSubmit={(payload) => saveMutation.mutate(payload)}
        />
      ) : null}
      {importTarget ? (
        <SourceImportModal
          key={importTarget.id}
          open
          source={importTarget}
          datasets={datasets}
          scope={scope}
          onClose={() => setImportTarget(null)}
        />
      ) : null}
      {scheduleTarget ? (
        <SourceScheduleModal
          key={scheduleTarget.id}
          open
          source={scheduleTarget}
          datasets={datasets}
          scope={scope}
          onClose={() => setScheduleTarget(null)}
        />
      ) : null}
      <ConfirmModal
        open={Boolean(deleteTarget)}
        title="删除文件源"
        description={`确认删除文件源「${deleteTarget?.name ?? ""}」？`}
        pending={deleteMutation.isPending}
        onCancel={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget);
        }}
      />
    </div>
  );
}
