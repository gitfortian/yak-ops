import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Input,
  PageHeader,
  Table,
  toast,
  type TableColumns,
} from "@yak-ops/yak-ui";
import { Plus, RefreshCw } from "lucide-react";
import { useMemo, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import {
  createDataset,
  deleteDataset,
  listDatasets,
  rebuildDataset,
  setDatasetEnabled,
  updateDataset,
  type DatasetRequest,
  type DatasetVO,
} from "@/service/multimodal";
import { datasetStatusLabel, statusTone, visibilityLabel } from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { ConfirmModal } from "../components/confirm-modal";
import { useDorisDataSources, useMultimodalProviders } from "../use-multimodal-options";
import { DatasetEditorModal } from "./dataset-editor-modal";

const PAGE_SIZE = 20;

export function MultimodalDatasetsPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [search, setSearch] = useSearchParams();
  const keyword = search.get("keyword") ?? "";
  const pageNo = Math.max(1, Number(search.get("page")) || 1);
  const [editorTarget, setEditorTarget] = useState<DatasetVO | "new" | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<DatasetVO | null>(null);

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
    queryKey: ["multimodal", scope, "datasets", keyword.trim(), pageNo],
    queryFn: ({ signal }) =>
      listDatasets({ keyword: keyword.trim() || undefined, pageNo, pageSize: PAGE_SIZE }, signal),
    enabled: Boolean(scope),
  });
  const { query: datasourcesQuery, options: datasources } = useDorisDataSources(scope);
  const { providers } = useMultimodalProviders(scope);
  const datasourceNames = useMemo(
    () => new Map(datasources.map((item) => [item.id, item.name])),
    [datasources],
  );
  const providerNames = useMemo(
    () => new Map(providers.map((item) => [item.id, item.name])),
    [providers],
  );

  const editingDataset = editorTarget && editorTarget !== "new" ? editorTarget : undefined;
  const saveMutation = useMutation({
    mutationFn: (payload: DatasetRequest) =>
      editingDataset ? updateDataset(editingDataset.id, payload) : createDataset(payload),
    onSuccess: async (dataset) => {
      toast.success(editingDataset ? "数据集已更新" : "数据集已创建");
      setEditorTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
      if (!editingDataset) {
        navigate(`/multimodal/datasets/detail?id=${dataset.id}`);
      }
    },
  });
  const rebuildMutation = useMutation({
    mutationFn: (dataset: DatasetVO) => rebuildDataset(dataset.id),
    onSuccess: async (run) => {
      toast.success(`已创建重建任务 #${run.id}`);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const toggleMutation = useMutation({
    mutationFn: (dataset: DatasetVO) => setDatasetEnabled(dataset.id, dataset.status !== "ACTIVE"),
    onSuccess: async (dataset) => {
      toast.success(dataset.status === "ACTIVE" ? "数据集已启用" : "数据集已停用");
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const deleteMutation = useMutation({
    mutationFn: (dataset: DatasetVO) => deleteDataset(dataset.id),
    onSuccess: async () => {
      toast.success("数据集已删除");
      setDeleteTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });

  const columns: TableColumns<DatasetVO> = [
    { key: "id", title: "ID", width: 72, render: (_value, record) => record.id },
    {
      key: "name",
      title: "名称 / 描述",
      minWidth: 220,
      render: (_value, record) => (
        <div className="min-w-0">
          <Link
            to={`/multimodal/datasets/detail?id=${record.id}`}
            className="block truncate text-sm font-medium text-[var(--yak-color-primary)] hover:underline"
          >
            {record.name}
          </Link>
          {record.description ? (
            <div className="truncate text-xs text-black/45">{record.description}</div>
          ) : null}
        </div>
      ),
    },
    {
      key: "status",
      title: "状态",
      width: 82,
      render: (_value, record) => (
        <Badge tone={statusTone(record.status)}>{datasetStatusLabel(record.status)}</Badge>
      ),
    },
    {
      key: "visibility",
      title: "可见范围",
      width: 120,
      render: (_value, record) => (
        <Badge tone={record.visibility === "PRIVATE" ? "warning" : "neutral"}>
          {visibilityLabel(record.visibility)}
        </Badge>
      ),
    },
    {
      key: "indexDataSource",
      title: "Doris 数据源",
      minWidth: 150,
      render: (_value, record) => {
        const id = record.indexDataSourceId;
        if (!id) return "-";
        return <span className="block truncate">{datasourceNames.get(id) ?? `数据源 #${id}`}</span>;
      },
    },
    {
      key: "embedding",
      title: "Embedding Provider",
      minWidth: 160,
      render: (_value, record) => {
        const id = record.embeddingProviderId;
        if (!id) return "-";
        return <span className="block truncate">{providerNames.get(id) ?? `Provider #${id}`}</span>;
      },
    },
    {
      key: "indexTable",
      title: "索引代际 / 表",
      minWidth: 170,
      render: (_value, record) => (
        <div className="min-w-0 text-xs">
          <div>代际 {record.indexGeneration ?? "-"}</div>
          <div className="truncate font-mono text-[11px] text-black/45">
            {record.indexTable || "未构建"}
          </div>
        </div>
      ),
    },
    {
      key: "owner",
      title: "负责人",
      width: 120,
      render: (_value, record) => record.owner || "-",
    },
    {
      key: "updateTime",
      title: "更新时间",
      width: 160,
      render: (_value, record) => formatApiTime(record.updateTime),
    },
    {
      key: "actions",
      title: "操作",
      width: 340,
      fixed: "right",
      align: "center",
      render: (_value, record) => (
        <div className="flex items-center justify-center gap-0.5 whitespace-nowrap">
          <Button
            size="sm"
            variant="ghost"
            onClick={() => navigate(`/multimodal/datasets/detail?id=${record.id}`)}
          >
            详情
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setEditorTarget(record)}>
            编辑
          </Button>
          <Button
            size="sm"
            variant="ghost"
            isDisabled={record.status === "DELETING"}
            isPending={toggleMutation.isPending && toggleMutation.variables?.id === record.id}
            onClick={() => toggleMutation.mutate(record)}
          >
            {record.status === "ACTIVE" ? "停用" : "启用"}
          </Button>
          <Button
            size="sm"
            variant="ghost"
            isDisabled={record.status !== "ACTIVE"}
            isPending={rebuildMutation.isPending && rebuildMutation.variables?.id === record.id}
            onClick={() => rebuildMutation.mutate(record)}
          >
            重建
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
        title="数据集"
        bordered
        className="px-6 max-md:px-4"
        extra={
          <Button size="sm" onClick={() => setEditorTarget("new")}>
            <Plus size={14} />
            新建数据集
          </Button>
        }
      />
      <div className="flex min-h-0 flex-1 flex-col gap-3 p-6 max-md:p-4">
        <div className="flex flex-wrap items-center gap-2">
          <div className="w-[280px] max-w-full">
            <Input
              size="small"
              variant="outlined"
              placeholder="搜索数据集名称"
              value={keyword}
              onChange={(event) => updateSearch({ keyword: event.target.value, page: undefined })}
            />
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
            共 {query.data?.total ?? 0} 个数据集
          </span>
        </div>
        {query.isError ? (
          <Alert>
            <span>数据集加载失败：{query.error.message}</span>
            <Button size="sm" variant="ghost" onClick={() => void query.refetch()}>
              重试
            </Button>
          </Alert>
        ) : null}
        <Table
          columns={columns}
          dataSource={query.data?.totalList ?? []}
          rowKey="id"
          loading={query.isPending}
          bordered
          scroll={{ x: 1440 }}
          emptyText="暂无数据集，点击右上角「新建数据集」开始"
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
      {editorTarget ? (
        <DatasetEditorModal
          key={editingDataset?.id ?? "new"}
          open
          dataset={editingDataset}
          datasources={datasources}
          datasourcesLoading={datasourcesQuery.isPending}
          providers={providers}
          saving={saveMutation.isPending}
          onClose={() => setEditorTarget(null)}
          onSubmit={(payload) => saveMutation.mutate(payload)}
        />
      ) : null}
      <ConfirmModal
        open={Boolean(deleteTarget)}
        title="删除数据集"
        description={`确认删除数据集「${deleteTarget?.name ?? ""}」？其资产与索引数据将一并清理。`}
        pending={deleteMutation.isPending}
        onCancel={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget);
        }}
      />
    </div>
  );
}
