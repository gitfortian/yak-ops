import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Empty,
  PageHeader,
  SectionCard,
  Spinner,
  Tabs,
  TabsList,
  TabsPanel,
  TabsTab,
  toast,
} from "@yak-ops/yak-ui";
import { ArrowLeft, RefreshCw, RotateCcw } from "lucide-react";
import { useMemo, type ReactNode } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import {
  getDataset,
  getDatasetStats,
  rebuildDataset,
  setDatasetEnabled,
} from "@/service/multimodal";
import {
  datasetStatusLabel,
  formatFileSize,
  runStatusLabel,
  statusTone,
  visibilityLabel,
} from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { useDorisDataSources, useMultimodalProviders } from "../../use-multimodal-options";
import { DatasetFilesTab } from "./files-tab";
import { DatasetRunsTab } from "./runs-tab";
import { DatasetSearchTab } from "./search-tab";

const TABS = ["files", "runs", "search"] as const;

export function MultimodalDatasetDetailPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [search, setSearch] = useSearchParams();
  const idValue = Number(search.get("id"));
  const datasetId = Number.isSafeInteger(idValue) && idValue > 0 ? idValue : undefined;
  const tabParam = search.get("tab");
  const tab = TABS.includes((tabParam ?? "") as (typeof TABS)[number])
    ? (tabParam as string)
    : "files";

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

  const datasetQuery = useQuery({
    queryKey: ["multimodal", scope, "dataset", datasetId],
    queryFn: ({ signal }) => getDataset(datasetId as number, signal),
    enabled: Boolean(scope && datasetId),
  });
  const statsQuery = useQuery({
    queryKey: ["multimodal", scope, "dataset-stats", datasetId],
    queryFn: ({ signal }) => getDatasetStats(datasetId as number, signal),
    enabled: Boolean(scope && datasetId),
    refetchInterval: (queryResult) => {
      const stats = queryResult.state.data;
      return stats && (stats.processingAssets ?? 0) > 0 ? 4000 : false;
    },
  });
  const { options: datasources } = useDorisDataSources(scope);
  const { providers } = useMultimodalProviders(scope);
  const datasourceNames = useMemo(
    () => new Map(datasources.map((item) => [item.id, item.name])),
    [datasources],
  );
  const providerNames = useMemo(
    () => new Map(providers.map((item) => [item.id, item.name])),
    [providers],
  );

  const toggleMutation = useMutation({
    mutationFn: (enabled: boolean) => setDatasetEnabled(datasetId as number, enabled),
    onSuccess: async (updated) => {
      toast.success(updated.status === "ACTIVE" ? "数据集已启用" : "数据集已停用");
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const rebuildMutation = useMutation({
    mutationFn: (id: number) => rebuildDataset(id),
    onSuccess: async (run) => {
      toast.success(`已创建重建任务 #${run.id}`);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });

  if (!datasetId) {
    return (
      <div className="flex min-h-full flex-col bg-white">
        <PageHeader title="数据集详情" bordered className="px-6 max-md:px-4" />
        <Empty
          className="flex-1"
          title="缺少数据集 ID"
          description="请从数据集列表进入详情页"
          action={
            <Button size="sm" variant="secondary" onClick={() => navigate("/multimodal/datasets")}>
              返回数据集列表
            </Button>
          }
        />
      </div>
    );
  }

  if (datasetQuery.isPending) {
    return (
      <div className="flex min-h-full flex-col bg-white">
        <PageHeader title="数据集详情" bordered className="px-6 max-md:px-4" />
        <div className="grid flex-1 place-items-center py-16">
          <Spinner size="xlarge" label="加载数据集" />
        </div>
      </div>
    );
  }

  if (datasetQuery.isError || !datasetQuery.data) {
    return (
      <div className="flex min-h-full flex-col bg-white">
        <PageHeader title="数据集详情" bordered className="px-6 max-md:px-4" />
        <div className="p-6">
          <Alert>
            <span>数据集加载失败：{datasetQuery.error?.message || "数据集不存在或无权访问"}</span>
            <Button size="sm" variant="ghost" onClick={() => void datasetQuery.refetch()}>
              重试
            </Button>
          </Alert>
          <Button
            className="mt-3"
            size="sm"
            variant="secondary"
            onClick={() => navigate("/multimodal/datasets")}
          >
            <ArrowLeft size={14} />
            返回数据集列表
          </Button>
        </div>
      </div>
    );
  }

  const dataset = datasetQuery.data;
  const embeddingName = dataset.embeddingProviderId
    ? (providerNames.get(dataset.embeddingProviderId) ?? `Provider #${dataset.embeddingProviderId}`)
    : "未配置";
  const asrName = dataset.asrProviderId
    ? (providerNames.get(dataset.asrProviderId) ?? `Provider #${dataset.asrProviderId}`)
    : "未配置";
  const datasourceName = dataset.indexDataSourceId
    ? (datasourceNames.get(dataset.indexDataSourceId) ?? `数据源 #${dataset.indexDataSourceId}`)
    : "-";

  return (
    <div className="flex min-h-full flex-col bg-white">
      <PageHeader
        title={
          <span className="flex flex-wrap items-center gap-2">
            {dataset.name}
            <Badge tone={statusTone(dataset.status)}>{datasetStatusLabel(dataset.status)}</Badge>
            <Badge tone={dataset.visibility === "PRIVATE" ? "warning" : "neutral"}>
              {visibilityLabel(dataset.visibility)}
            </Badge>
          </span>
        }
        description={dataset.description || `数据集 #${dataset.id}`}
        bordered
        className="px-6 max-md:px-4"
        extra={
          <>
            <Button size="sm" variant="secondary" onClick={() => navigate("/multimodal/datasets")}>
              <ArrowLeft size={14} />
              返回列表
            </Button>
            <Button
              size="sm"
              variant="secondary"
              isPending={datasetQuery.isFetching}
              onClick={() => void datasetQuery.refetch()}
            >
              <RefreshCw size={14} />
              刷新
            </Button>
            <Button
              size="sm"
              variant="secondary"
              isDisabled={dataset.status === "DELETING"}
              isPending={toggleMutation.isPending}
              onClick={() => toggleMutation.mutate(dataset.status !== "ACTIVE")}
            >
              {dataset.status === "ACTIVE" ? "停用" : "启用"}
            </Button>
            <Button
              size="sm"
              isDisabled={dataset.status !== "ACTIVE"}
              isPending={rebuildMutation.isPending}
              onClick={() => rebuildMutation.mutate(dataset.id)}
            >
              <RotateCcw size={14} />
              重建索引
            </Button>
          </>
        }
      />
      <div className="flex flex-col gap-4 p-6 max-md:p-4">
        <SectionCard title="数据集配置">
          <div className="grid grid-cols-1 gap-3 text-xs md:grid-cols-2">
            <InfoItem label="描述" value={dataset.description || "-"} />
            <InfoItem
              label="可见范围"
              value={
                <Badge tone={dataset.visibility === "PRIVATE" ? "warning" : "neutral"}>
                  {visibilityLabel(dataset.visibility)}
                </Badge>
              }
            />
            <InfoItem label="负责人" value={dataset.owner || "-"} />
            <InfoItem label="Doris 数据源" value={datasourceName} />
            <InfoItem label="Embedding Provider" value={embeddingName} />
            <InfoItem label="ASR Provider" value={asrName} />
            <InfoItem label="检索模式" value={dataset.retrievalMode === "LEXICAL" ? "关键词（LEXICAL）" : "混合（HYBRID）"} />
            <InfoItem label="分块最大字符数" value={dataset.chunkMaxChars ?? "-"} />
            <InfoItem label="分块重叠" value={dataset.chunkOverlap ?? "-"} />
            <InfoItem label="OCR" value={dataset.ocrEnabled ? "开启" : "关闭"} />
            <InfoItem
              label="视频抽帧间隔"
              value={
                dataset.videoKeyframeIntervalSeconds != null
                  ? `${dataset.videoKeyframeIntervalSeconds} 秒`
                  : "-"
              }
            />
            <InfoItem
              label="索引状态"
              value={
                <Badge tone={statusTone(dataset.status)}>
                  {datasetStatusLabel(dataset.status)}
                </Badge>
              }
            />
            <InfoItem label="索引代际" value={dataset.indexGeneration ?? "-"} />
            <InfoItem
              label="索引表"
              value={<span className="break-all font-mono">{dataset.indexTable || "未构建"}</span>}
            />
            <InfoItem label="创建时间" value={formatApiTime(dataset.createTime)} />
            <InfoItem label="更新时间" value={formatApiTime(dataset.updateTime)} />
          </div>
        </SectionCard>
        <SectionCard title="处理质量概览">
          {statsQuery.isPending ? (
            <div className="py-4">
              <Spinner label="加载质量概览" />
            </div>
          ) : statsQuery.isError ? (
            <Alert>
              <span>质量概览加载失败：{statsQuery.error.message}</span>
              <Button size="sm" variant="ghost" onClick={() => void statsQuery.refetch()}>
                重试
              </Button>
            </Alert>
          ) : statsQuery.data ? (
            <div className="flex flex-col gap-3">
              <div className="grid grid-cols-2 gap-3 text-xs md:grid-cols-4">
                <InfoItem label="文件总数" value={statsQuery.data.totalAssets ?? 0} />
                <InfoItem label="已就绪" value={statsQuery.data.readyAssets ?? 0} />
                <InfoItem label="处理中" value={statsQuery.data.processingAssets ?? 0} />
                <InfoItem label="失败" value={statsQuery.data.failedAssets ?? 0} />
                <InfoItem label="分块总数" value={statsQuery.data.totalChunks ?? 0} />
                <InfoItem label="存储大小" value={formatFileSize(statsQuery.data.totalSize)} />
                <InfoItem
                  label="最近运行"
                  value={
                    statsQuery.data.lastRunStatus ? (
                      <Badge tone={statusTone(statsQuery.data.lastRunStatus)}>
                        {runStatusLabel(statsQuery.data.lastRunStatus)}
                      </Badge>
                    ) : (
                      "-"
                    )
                  }
                />
                <InfoItem
                  label="模态分布"
                  value={
                    statsQuery.data.modalityCounts &&
                    Object.keys(statsQuery.data.modalityCounts).length > 0 ? (
                      <span className="flex flex-wrap gap-1">
                        {Object.entries(statsQuery.data.modalityCounts).map(([key, value]) => (
                          <Badge key={key} tone="neutral">
                            {key}: {value}
                          </Badge>
                        ))}
                      </span>
                    ) : (
                      "-"
                    )
                  }
                />
              </div>
              {statsQuery.data.topErrors && statsQuery.data.topErrors.length > 0 ? (
                <div className="text-xs">
                  <div className="mb-1 font-medium text-black/70">失败原因 Top</div>
                  <ul className="space-y-1">
                    {statsQuery.data.topErrors.map((item, index) => (
                      <li key={`${item.reason ?? "error"}-${index}`} className="flex gap-2">
                        <span className="text-black/45">{item.count ?? 0}x</span>
                        <span className="break-all text-black/70">{item.reason || "-"}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              ) : null}
            </div>
          ) : null}
        </SectionCard>
        <Tabs
          value={tab}
          onValueChange={(value) =>
            updateSearch({ tab: String(value) === "files" ? undefined : String(value) })
          }
        >
          <TabsList>
            <TabsTab value="files">文件</TabsTab>
            <TabsTab value="runs">运行记录</TabsTab>
            <TabsTab value="search">检索测试</TabsTab>
          </TabsList>
          <TabsPanel value="files" className="pt-4">
            <DatasetFilesTab dataset={dataset} scope={scope} />
          </TabsPanel>
          <TabsPanel value="runs" className="pt-4">
            <DatasetRunsTab datasetId={dataset.id} scope={scope} />
          </TabsPanel>
          <TabsPanel value="search" className="pt-4">
            <DatasetSearchTab datasetId={dataset.id} scope={scope} />
          </TabsPanel>
        </Tabs>
      </div>
    </div>
  );
}

function InfoItem({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="grid grid-cols-[130px_minmax(0,1fr)] gap-2 leading-5">
      <div className="text-black/45">{label}</div>
      <div className="min-w-0 break-words text-black/80">{value}</div>
    </div>
  );
}
