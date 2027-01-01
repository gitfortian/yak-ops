import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Input,
  PageHeader,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
  Table,
  toast,
  type TableColumns,
} from "@yak-ops/yak-ui";
import { RefreshCw } from "lucide-react";
import { useMemo, useState } from "react";
import { useSearchParams } from "react-router-dom";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import { deleteAsset, listAssets, reprocessAsset, type AssetVO } from "@/service/multimodal";
import {
  ASSET_STATUS_LABELS,
  MODALITY_LABELS,
  assetStatusLabel,
  formatFileSize,
  modalityLabel,
  statusTone,
} from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { AssetDetailDrawer } from "../components/asset-detail-drawer";
import { ConfirmModal } from "../components/confirm-modal";
import { useMultimodalDatasets } from "../use-multimodal-options";

const PAGE_SIZE = 20;
const STATUS_ITEMS = { ALL: "全部状态", ...ASSET_STATUS_LABELS };
const MODALITY_ITEMS = { ALL: "全部模态", ...MODALITY_LABELS };

export function MultimodalAssetsPage() {
  const queryClient = useQueryClient();
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [search, setSearch] = useSearchParams();
  const [deleteTarget, setDeleteTarget] = useState<AssetVO | null>(null);
  const pageNo = Math.max(1, Number(search.get("page")) || 1);
  const keyword = search.get("keyword") ?? "";
  const status = search.get("status") ?? "ALL";
  const modality = search.get("modality") ?? "ALL";
  const datasetFilter = search.get("datasetId") ?? "ALL";
  const assetIdValue = Number(search.get("assetId"));
  const assetId = Number.isSafeInteger(assetIdValue) && assetIdValue > 0 ? assetIdValue : undefined;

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
    queryKey: [
      "multimodal",
      scope,
      "assets",
      "catalog",
      keyword.trim(),
      status,
      modality,
      datasetFilter,
      pageNo,
    ],
    queryFn: ({ signal }) =>
      listAssets(
        {
          datasetId: datasetFilter === "ALL" ? undefined : Number(datasetFilter) || undefined,
          keyword: keyword.trim() || undefined,
          status: status === "ALL" ? undefined : status,
          modality: modality === "ALL" ? undefined : modality,
          pageNo,
          pageSize: PAGE_SIZE,
        },
        signal,
      ),
    enabled: Boolean(scope),
    refetchInterval: (queryResult) => {
      const assets = queryResult.state.data?.totalList ?? [];
      return assets.some((asset) => {
        const value = (asset.status ?? "").toUpperCase();
        return value === "PENDING" || value === "PROCESSING" || value === "INDEXING";
      })
        ? 4000
        : false;
    },
  });

  const reprocessMutation = useMutation({
    mutationFn: (asset: AssetVO) => reprocessAsset(asset.id),
    onSuccess: async () => {
      toast.success("已提交重新处理");
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const deleteMutation = useMutation({
    mutationFn: (asset: AssetVO) => deleteAsset(asset.id),
    onSuccess: async () => {
      toast.success("资产已删除");
      setDeleteTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });

  const columns: TableColumns<AssetVO> = [
    { key: "id", title: "ID", width: 72, render: (_value, record) => record.id },
    {
      key: "name",
      title: "名称",
      minWidth: 200,
      render: (_value, record) => (
        <button
          type="button"
          className="block max-w-full cursor-pointer truncate text-left text-sm font-medium text-[var(--yak-color-primary)] hover:underline"
          title={record.name}
          onClick={() => updateSearch({ assetId: record.id })}
        >
          {record.name}
        </button>
      ),
    },
    {
      key: "dataset",
      title: "数据集",
      minWidth: 150,
      render: (_value, record) => (
        <span className="block truncate">
          {datasetNames.get(record.datasetId) ?? `数据集 #${record.datasetId}`}
        </span>
      ),
    },
    {
      key: "modality",
      title: "模态",
      width: 78,
      render: (_value, record) => modalityLabel(record.modality),
    },
    {
      key: "status",
      title: "状态",
      width: 140,
      render: (_value, record) => (
        <div className="flex min-w-0 flex-col items-start gap-1">
          <Badge tone={statusTone(record.status)}>{assetStatusLabel(record.status)}</Badge>
          {record.lastError ? (
            <span className="max-w-full truncate text-[11px] text-red-600" title={record.lastError}>
              {record.lastError}
            </span>
          ) : null}
        </div>
      ),
    },
    {
      key: "version",
      title: "版本",
      width: 66,
      render: (_value, record) => (record.currentVersionNo ? `V${record.currentVersionNo}` : "-"),
    },
    {
      key: "size",
      title: "大小",
      width: 90,
      render: (_value, record) => formatFileSize(record.size),
    },
    {
      key: "source",
      title: "来源",
      minWidth: 140,
      ellipsis: true,
      render: (_value, record) => record.sourcePath || record.sourceType || "-",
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
      width: 210,
      fixed: "right",
      align: "center",
      render: (_value, record) => (
        <div className="flex items-center justify-center gap-0.5 whitespace-nowrap">
          <Button size="sm" variant="ghost" onClick={() => updateSearch({ assetId: record.id })}>
            详情
          </Button>
          <Button
            size="sm"
            variant="ghost"
            isPending={reprocessMutation.isPending && reprocessMutation.variables?.id === record.id}
            onClick={() => reprocessMutation.mutate(record)}
          >
            重新处理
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
      <PageHeader title="资产库" bordered className="px-6 max-md:px-4" />
      <div className="flex min-h-0 flex-1 flex-col gap-3 p-6 max-md:p-4">
        <div className="flex flex-wrap items-center gap-2">
          <div className="w-[240px] max-w-full">
            <Input
              size="small"
              variant="outlined"
              placeholder="搜索资产名称"
              value={keyword}
              onChange={(event) => updateSearch({ keyword: event.target.value, page: undefined })}
            />
          </div>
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
          <div className="w-32">
            <Select<string>
              size="small"
              items={STATUS_ITEMS}
              value={status}
              onValueChange={(value) =>
                updateSearch({
                  status: String(value) === "ALL" ? undefined : String(value),
                  page: undefined,
                })
              }
            >
              <SelectTrigger variant="outlined" aria-label="状态筛选">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {Object.entries(STATUS_ITEMS).map(([value, label]) => (
                  <SelectItem key={value} value={value}>
                    <SelectItemText>{label}</SelectItemText>
                    <SelectItemIndicator />
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
          <div className="w-32">
            <Select<string>
              size="small"
              items={MODALITY_ITEMS}
              value={modality}
              onValueChange={(value) =>
                updateSearch({
                  modality: String(value) === "ALL" ? undefined : String(value),
                  page: undefined,
                })
              }
            >
              <SelectTrigger variant="outlined" aria-label="模态筛选">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {Object.entries(MODALITY_ITEMS).map(([value, label]) => (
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
          <span className="ml-auto text-xs text-black/45">共 {query.data?.total ?? 0} 个资产</span>
        </div>
        {query.isError ? (
          <Alert>
            <span>资产加载失败：{query.error.message}</span>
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
          scroll={{ x: 1400 }}
          emptyText="暂无资产"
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
      <AssetDetailDrawer
        assetId={assetId}
        scope={scope}
        onClose={() => updateSearch({ assetId: undefined })}
      />
      <ConfirmModal
        open={Boolean(deleteTarget)}
        title="删除资产"
        description={`确认删除资产「${deleteTarget?.name ?? ""}」？`}
        pending={deleteMutation.isPending}
        onCancel={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget);
        }}
      />
    </div>
  );
}
