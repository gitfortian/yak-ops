import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Drawer,
  DrawerBody,
  DrawerContent,
  DrawerDescription,
  DrawerTitle,
  Empty,
  Spinner,
  Table,
  Tabs,
  TabsList,
  TabsPanel,
  TabsTab,
  toast,
  type TableColumns,
} from "@yak-ops/yak-ui";
import { useState, type ReactNode } from "react";

import {
  assetStatusLabel,
  formatFileSize,
  formatJsonPreview,
  formatLocator,
  modalityLabel,
  statusTone,
} from "@/service/multimodal/format";
import {
  downloadAsset,
  getAsset,
  type ArtifactVO,
  type AssetVersionVO,
  type ChunkVO,
  type LineageVO,
} from "@/service/multimodal";
import { formatApiTime } from "@/utils/time";

import { AssetPreviewPane } from "./asset-preview-pane";

const versionColumns: TableColumns<AssetVersionVO> = [
  {
    key: "versionNo",
    title: "版本",
    width: 70,
    render: (_value, record) => `V${record.versionNo}`,
  },
  {
    key: "status",
    title: "状态",
    width: 96,
    render: (_value, record) => (
      <Badge tone={statusTone(record.status)}>{assetStatusLabel(record.status)}</Badge>
    ),
  },
  {
    key: "size",
    title: "大小",
    width: 96,
    render: (_value, record) => formatFileSize(record.size),
  },
  {
    key: "sha256",
    title: "SHA-256",
    minWidth: 180,
    ellipsis: true,
    render: (_value, record) => (
      <span title={record.sha256 ?? undefined}>{record.sha256 || "-"}</span>
    ),
  },
  {
    key: "error",
    title: "错误",
    minWidth: 120,
    ellipsis: true,
    render: (_value, record) => record.error || "-",
  },
  {
    key: "createTime",
    title: "创建时间",
    width: 156,
    render: (_value, record) => formatApiTime(record.createTime),
  },
];

const artifactColumns: TableColumns<ArtifactVO> = [
  { key: "type", title: "类型", width: 130, render: (_value, record) => record.type || "-" },
  { key: "format", title: "格式", width: 90, render: (_value, record) => record.format || "-" },
  {
    key: "size",
    title: "大小",
    width: 96,
    render: (_value, record) => formatFileSize(record.size),
  },
  {
    key: "processor",
    title: "处理器",
    minWidth: 140,
    render: (_value, record) =>
      [record.processor, record.processorVersion].filter(Boolean).join(" ") || "-",
  },
  {
    key: "sha256",
    title: "SHA-256",
    minWidth: 160,
    ellipsis: true,
    render: (_value, record) => (
      <span title={record.sha256 ?? undefined}>{record.sha256 || "-"}</span>
    ),
  },
  {
    key: "createTime",
    title: "创建时间",
    width: 156,
    render: (_value, record) => formatApiTime(record.createTime),
  },
];

const chunkColumns: TableColumns<ChunkVO> = [
  { key: "chunkNo", title: "序号", width: 68, render: (_value, record) => record.chunkNo },
  {
    key: "modality",
    title: "模态",
    width: 78,
    render: (_value, record) => modalityLabel(record.modality),
  },
  {
    key: "charCount",
    title: "字符数",
    width: 78,
    render: (_value, record) => record.charCount ?? "-",
  },
  {
    key: "indexState",
    title: "索引状态",
    width: 96,
    render: (_value, record) => (
      <Badge tone={statusTone(record.indexState)}>{assetStatusLabel(record.indexState)}</Badge>
    ),
  },
  {
    key: "locator",
    title: "位置",
    width: 150,
    ellipsis: true,
    render: (_value, record) => (
      <span title={JSON.stringify(record.locator ?? {})}>{formatLocator(record.locator)}</span>
    ),
  },
  {
    key: "metadata",
    title: "元数据",
    minWidth: 180,
    ellipsis: true,
    render: (_value, record) => (
      <span title={JSON.stringify(record.metadata ?? {})}>
        {formatJsonPreview(record.metadata)}
      </span>
    ),
  },
];

const lineageColumns: TableColumns<LineageVO> = [
  {
    key: "from",
    title: "来源",
    width: 150,
    render: (_value, record) => `${record.fromType || "-"} #${record.fromId ?? "-"}`,
  },
  {
    key: "to",
    title: "目标",
    width: 150,
    render: (_value, record) => `${record.toType || "-"} #${record.toId ?? "-"}`,
  },
  {
    key: "relation",
    title: "关系",
    width: 110,
    render: (_value, record) => record.relation || "-",
  },
  {
    key: "transform",
    title: "转换",
    minWidth: 120,
    render: (_value, record) => record.transform || "-",
  },
  {
    key: "createTime",
    title: "时间",
    width: 156,
    render: (_value, record) => formatApiTime(record.createTime),
  },
];

export function AssetDetailDrawer({
  assetId,
  scope,
  onClose,
}: {
  assetId?: number;
  scope: string;
  onClose: () => void;
}) {
  const [tab, setTab] = useState("versions");
  const query = useQuery({
    queryKey: ["multimodal", scope, "asset", assetId],
    queryFn: ({ signal }) => getAsset(assetId as number, signal),
    enabled: Boolean(scope && assetId),
    refetchInterval: (queryResult) => {
      const status = (queryResult.state.data?.asset.status ?? "").toUpperCase();
      return status === "PENDING" || status === "PROCESSING" || status === "INDEXING"
        ? 4000
        : false;
    },
  });
  const detail = query.data;
  const asset = detail?.asset;
  const handleDownload = async () => {
    if (!assetId) return;
    try {
      const blob = await downloadAsset(assetId);
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = asset?.name || `asset-${assetId}`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (error) {
      toast.error(error instanceof Error ? error.message : "下载失败");
    }
  };

  return (
    <Drawer
      open={Boolean(assetId)}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
    >
      <DrawerContent width={780}>
        <div className="flex items-center justify-between gap-3 border-b border-[var(--yak-components-panel-border)] px-5 py-4">
          <div className="min-w-0">
            <DrawerTitle className="flex min-w-0 items-center gap-2 text-sm font-semibold">
              <span className="truncate">{asset?.name || `资产 #${assetId ?? "-"}`}</span>
              {asset?.status ? (
                <Badge tone={statusTone(asset.status)}>{assetStatusLabel(asset.status)}</Badge>
              ) : null}
            </DrawerTitle>
            <DrawerDescription className="mt-1 text-xs text-black/45">
              {asset ? `资产 #${asset.id} · 数据集 #${asset.datasetId}` : "资产详情"}
            </DrawerDescription>
          </div>
          <div className="flex items-center gap-2">
            {asset ? (
              <Button size="sm" variant="secondary" onClick={() => void handleDownload()}>
                下载原文件
              </Button>
            ) : null}
            <Button size="sm" variant="ghost" onClick={onClose}>
              关闭
            </Button>
          </div>
        </div>
        <DrawerBody className="flex flex-col gap-4">
          {query.isPending && assetId ? (
            <div className="flex justify-center py-12">
              <Spinner size="xlarge" label="加载资产详情" />
            </div>
          ) : query.isError ? (
            <Empty
              title="资产详情加载失败"
              description={query.error.message}
              action={
                <Button size="sm" variant="secondary" onClick={() => void query.refetch()}>
                  重新加载
                </Button>
              }
            />
          ) : asset && detail ? (
            <>
              {asset.lastError ? <Alert>{asset.lastError}</Alert> : null}
              <div className="grid grid-cols-1 gap-x-6 gap-y-2 text-xs sm:grid-cols-2">
                <InfoRow label="模态" value={modalityLabel(asset.modality)} />
                <InfoRow label="MIME" value={asset.mimeType || "-"} />
                <InfoRow label="大小" value={formatFileSize(asset.size)} />
                <InfoRow
                  label="当前版本"
                  value={asset.currentVersionNo ? `V${asset.currentVersionNo}` : "-"}
                />
                <InfoRow label="负责人" value={asset.owner || "-"} />
                <InfoRow label="敏感级别" value={asset.sensitivity || "-"} />
                <InfoRow
                  label="来源"
                  value={
                    asset.sourceType
                      ? [asset.sourceType, asset.sourcePath].filter(Boolean).join(" · ")
                      : "-"
                  }
                />
                <InfoRow
                  label="标签"
                  value={
                    asset.tags?.length ? (
                      <span className="flex flex-wrap gap-1">
                        {asset.tags.map((tag) => (
                          <Badge key={tag} tone="neutral">
                            {tag}
                          </Badge>
                        ))}
                      </span>
                    ) : (
                      "-"
                    )
                  }
                />
                <InfoRow
                  label="SHA-256"
                  value={<span className="break-all font-mono">{asset.sha256 || "-"}</span>}
                  wide
                />
                <InfoRow label="创建时间" value={formatApiTime(asset.createTime)} />
                <InfoRow label="更新时间" value={formatApiTime(asset.updateTime)} />
              </div>
              <Tabs value={tab} onValueChange={(value) => setTab(String(value))}>
                <TabsList>
                  <TabsTab value="preview">预览</TabsTab>
                  <TabsTab value="versions">版本 ({detail.versions.length})</TabsTab>
                  <TabsTab value="artifacts">产物 ({detail.artifacts.length})</TabsTab>
                  <TabsTab value="chunks">分块 ({detail.chunks.length})</TabsTab>
                  <TabsTab value="lineage">血缘 ({detail.lineage.length})</TabsTab>
                </TabsList>
                <TabsPanel value="preview" className="pt-3">
                  <AssetPreviewPane asset={asset} scope={scope} enabled={tab === "preview"} />
                </TabsPanel>
                <TabsPanel value="versions" className="pt-3">
                  <Table
                    columns={versionColumns}
                    dataSource={detail.versions}
                    rowKey="id"
                    bordered
                    pagination={false}
                    scroll={{ x: 760 }}
                    emptyText="暂无版本"
                  />
                </TabsPanel>
                <TabsPanel value="artifacts" className="pt-3">
                  <Table
                    columns={artifactColumns}
                    dataSource={detail.artifacts}
                    rowKey="id"
                    bordered
                    pagination={false}
                    scroll={{ x: 760 }}
                    emptyText="暂无产物"
                  />
                </TabsPanel>
                <TabsPanel value="chunks" className="pt-3">
                  <Table
                    columns={chunkColumns}
                    dataSource={detail.chunks}
                    rowKey="id"
                    bordered
                    pagination={false}
                    scroll={{ x: 780, y: 360 }}
                    emptyText="暂无分块"
                  />
                </TabsPanel>
                <TabsPanel value="lineage" className="pt-3">
                  <Table
                    columns={lineageColumns}
                    dataSource={detail.lineage}
                    rowKey="id"
                    bordered
                    pagination={false}
                    scroll={{ x: 720 }}
                    emptyText="暂无血缘关系"
                  />
                </TabsPanel>
              </Tabs>
            </>
          ) : null}
        </DrawerBody>
      </DrawerContent>
    </Drawer>
  );
}

function InfoRow({
  label,
  value,
  wide = false,
}: {
  label: string;
  value: ReactNode;
  wide?: boolean;
}) {
  return (
    <div
      className={
        wide
          ? "grid grid-cols-[84px_minmax(0,1fr)] gap-2 sm:col-span-2"
          : "grid grid-cols-[84px_minmax(0,1fr)] gap-2"
      }
    >
      <span className="text-black/45">{label}</span>
      <span className="min-w-0 break-all text-black/80">{value}</span>
    </div>
  );
}
