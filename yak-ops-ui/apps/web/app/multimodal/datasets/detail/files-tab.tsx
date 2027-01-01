import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Input,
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
import { RefreshCw, Upload } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";

import {
  batchDeleteAssets,
  batchReprocessAssets,
  deleteAsset,
  listAssets,
  reprocessAsset,
  uploadAsset,
  type AssetVO,
  type DatasetVO,
} from "@/service/multimodal";
import {
  ASSET_ACCEPT,
  ASSET_STATUS_LABELS,
  MODALITY_LABELS,
  assetStatusLabel,
  formatFileSize,
  modalityLabel,
  statusTone,
} from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { AssetDetailDrawer } from "../../components/asset-detail-drawer";
import { ConfirmModal } from "../../components/confirm-modal";

const PAGE_SIZE = 20;
const STATUS_ITEMS = { ALL: "全部状态", ...ASSET_STATUS_LABELS };
const MODALITY_ITEMS = { ALL: "全部模态", ...MODALITY_LABELS };

export function DatasetFilesTab({ dataset, scope }: { dataset: DatasetVO; scope: string }) {
  const queryClient = useQueryClient();
  const effectiveScope = scope;
  const [search, setSearch] = useSearchParams();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [deleteTarget, setDeleteTarget] = useState<AssetVO | null>(null);
  const [batchDeleteOpen, setBatchDeleteOpen] = useState(false);
  const [selectedRowKeys, setSelectedRowKeys] = useState<number[]>([]);
  const pageNo = Math.max(1, Number(search.get("assetPage")) || 1);
  const keyword = search.get("assetKeyword") ?? "";
  const status = search.get("assetStatus") ?? "ALL";
  const modality = search.get("assetModality") ?? "ALL";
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

  const query = useQuery({
    queryKey: [
      "multimodal",
      effectiveScope,
      "assets",
      "dataset",
      dataset.id,
      keyword.trim(),
      status,
      modality,
      pageNo,
    ],
    queryFn: ({ signal }) =>
      listAssets(
        {
          datasetId: dataset.id,
          keyword: keyword.trim() || undefined,
          status: status === "ALL" ? undefined : status,
          modality: modality === "ALL" ? undefined : modality,
          pageNo,
          pageSize: PAGE_SIZE,
        },
        signal,
      ),
    enabled: Boolean(effectiveScope),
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

  useEffect(() => {
    setSelectedRowKeys([]);
  }, [dataset.id, keyword, status, modality, pageNo]);
  useEffect(() => {
    const visibleIds = new Set((query.data?.totalList ?? []).map((asset) => asset.id));
    setSelectedRowKeys((current) => current.filter((id) => visibleIds.has(id)));
  }, [query.data]);

  const uploadMutation = useMutation({
    mutationFn: async (files: File[]) => {
      let uploaded = 0;
      let failed = 0;
      let firstError: Error | undefined;
      for (const file of files) {
        try {
          await uploadAsset(dataset.id, file);
          uploaded += 1;
        } catch (error) {
          failed += 1;
          if (!firstError) {
            firstError = error instanceof Error ? error : new Error("上传失败");
          }
        }
      }
      return { uploaded, failed, firstError };
    },
    onSuccess: async ({ uploaded, failed, firstError }) => {
      if (uploaded > 0) toast.success(`已上传 ${uploaded} 个文件`);
      if (failed > 0) {
        toast.error(`${failed} 个文件上传失败${firstError ? `：${firstError.message}` : ""}`);
      }
      await queryClient.invalidateQueries({ queryKey: ["multimodal", effectiveScope] });
    },
  });
  const reprocessMutation = useMutation({
    mutationFn: (asset: AssetVO) => reprocessAsset(asset.id),
    onSuccess: async () => {
      toast.success("已提交重新处理");
      await queryClient.invalidateQueries({ queryKey: ["multimodal", effectiveScope] });
    },
  });
  const deleteMutation = useMutation({
    mutationFn: (asset: AssetVO) => deleteAsset(asset.id),
    onSuccess: async () => {
      toast.success("资产已删除");
      setDeleteTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", effectiveScope] });
    },
  });
  const batchReprocessMutation = useMutation({
    mutationFn: (assetIds: number[]) => batchReprocessAssets(assetIds),
    onSuccess: async (result) => {
      toast.success(`已提交 ${result.submitted} 个文件重新处理`);
      if (result.failed > 0) toast.error(`${result.failed} 个文件提交失败`);
      setSelectedRowKeys([]);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", effectiveScope] });
    },
  });
  const batchDeleteMutation = useMutation({
    mutationFn: (assetIds: number[]) => batchDeleteAssets(assetIds),
    onSuccess: async (result) => {
      toast.success(`已提交 ${result.submitted} 个文件删除`);
      if (result.failed > 0) toast.error(`${result.failed} 个文件提交失败`);
      setBatchDeleteOpen(false);
      setSelectedRowKeys([]);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", effectiveScope] });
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
      key: "size",
      title: "大小",
      width: 90,
      render: (_value, record) => formatFileSize(record.size),
    },
    {
      key: "version",
      title: "版本",
      width: 66,
      render: (_value, record) => (record.currentVersionNo ? `V${record.currentVersionNo}` : "-"),
    },
    {
      key: "source",
      title: "来源",
      minWidth: 140,
      ellipsis: true,
      render: (_value, record) => record.sourcePath || record.sourceType || "-",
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
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <div className="w-[240px] max-w-full">
          <Input
            size="small"
            variant="outlined"
            placeholder="搜索资产名称"
            value={keyword}
            onChange={(event) =>
              updateSearch({
                assetKeyword: event.target.value,
                assetPage: undefined,
              })
            }
          />
        </div>
        <div className="w-32">
          <Select<string>
            size="small"
            items={STATUS_ITEMS}
            value={status}
            onValueChange={(value) =>
              updateSearch({
                assetStatus: String(value) === "ALL" ? undefined : String(value),
                assetPage: undefined,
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
                assetModality: String(value) === "ALL" ? undefined : String(value),
                assetPage: undefined,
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
        {selectedRowKeys.length > 0 ? (
          <>
            <Button
              size="sm"
              variant="secondary"
              isDisabled={batchDeleteOpen}
              isPending={batchReprocessMutation.isPending}
              onClick={() => batchReprocessMutation.mutate(selectedRowKeys)}
            >
              批量重处理 ({selectedRowKeys.length})
            </Button>
            <Button
              size="sm"
              variant="secondary"
              isDisabled={batchDeleteOpen}
              isPending={batchDeleteMutation.isPending}
              onClick={() => setBatchDeleteOpen(true)}
            >
              批量删除 ({selectedRowKeys.length})
            </Button>
          </>
        ) : null}
        <span className="ml-auto text-xs text-black/45">共 {query.data?.total ?? 0} 个资产</span>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          accept={ASSET_ACCEPT}
          className="hidden"
          onChange={(event) => {
            const files = Array.from(event.target.files ?? []);
            event.target.value = "";
            if (files.length > 0) uploadMutation.mutate(files);
          }}
        />
        <Button
          size="sm"
          isPending={uploadMutation.isPending}
          onClick={() => fileInputRef.current?.click()}
        >
          <Upload size={14} />
          上传文件
        </Button>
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
        rowSelection={{
          selectedRowKeys,
          onChange: (keys) => setSelectedRowKeys(keys.map((key) => Number(key))),
          getCheckboxProps: (record) => ({
            disabled:
              (record.status ?? "").toUpperCase() === "DELETING" ||
              (record.status ?? "").toUpperCase() === "DELETED",
          }),
        }}
        bordered
        scroll={{ x: 1180 }}
        emptyText="暂无资产，点击右上角「上传文件」开始"
        pagination={
          query.data
            ? {
                current: query.data.currentPage,
                pageSize: query.data.pageSize,
                total: query.data.total,
                onChange: (page) => updateSearch({ assetPage: page > 1 ? page : undefined }),
              }
            : false
        }
      />
      <AssetDetailDrawer
        assetId={assetId}
        scope={effectiveScope}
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
      <ConfirmModal
        open={batchDeleteOpen}
        title="批量删除资产"
        description={`确认删除选中的 ${selectedRowKeys.length} 个资产？删除后其解析产物与索引将一并清理。`}
        pending={batchDeleteMutation.isPending}
        onCancel={() => setBatchDeleteOpen(false)}
        onConfirm={() => batchDeleteMutation.mutate(selectedRowKeys)}
      />
    </div>
  );
}
