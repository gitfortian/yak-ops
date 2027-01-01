import { useMutation } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  Empty,
  Input,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
  Spinner,
} from "@yak-ops/yak-ui";
import { Play, RotateCcw } from "lucide-react";
import { useState } from "react";

import {
  MODALITY_LABELS,
  SEARCH_MODE_LABELS,
  formatLocator,
  formatScore,
  modalityLabel,
  parseListInput,
  searchModeLabel,
} from "@/service/multimodal/format";
import { searchDataset, type SearchRequest } from "@/service/multimodal";

import { AssetDetailDrawer } from "../../components/asset-detail-drawer";
import { FormRow } from "../../components/form-row";

const MODE_ITEMS = { ...SEARCH_MODE_LABELS };
const MODALITY_ITEMS = { ALL: "全部模态", ...MODALITY_LABELS };

export function DatasetSearchTab({ datasetId, scope }: { datasetId: number; scope: string }) {
  const [query, setQuery] = useState("");
  const [detailAssetId, setDetailAssetId] = useState<number>();
  const [mode, setMode] = useState("HYBRID");
  const [topK, setTopK] = useState("10");
  const [modality, setModality] = useState("ALL");
  const [assetIdsInput, setAssetIdsInput] = useState("");
  const [tagsInput, setTagsInput] = useState("");
  const [scoreThresholdInput, setScoreThresholdInput] = useState("");
  const [timeFromInput, setTimeFromInput] = useState("");
  const [timeToInput, setTimeToInput] = useState("");
  const [formError, setFormError] = useState<string | null>(null);
  const searchMutation = useMutation({
    mutationFn: (payload: SearchRequest) => searchDataset(datasetId, payload),
  });
  const response = searchMutation.data;

  const submit = () => {
    const trimmed = query.trim();
    if (!trimmed) {
      setFormError("请输入检索内容");
      return;
    }
    const topKValue = Number(topK);
    if (!Number.isInteger(topKValue) || topKValue < 1 || topKValue > 100) {
      setFormError("topK 需为 1-100 的整数");
      return;
    }
    const tokens = parseListInput(assetIdsInput);
    const assetIds = tokens.map((token) => Number(token));
    if (
      tokens.some((token, index) => !Number.isSafeInteger(assetIds[index]) || assetIds[index] <= 0)
    ) {
      setFormError("资产 ID 需为正整数");
      return;
    }
    const tags = parseListInput(tagsInput);
    let scoreThreshold: number | undefined;
    if (scoreThresholdInput.trim()) {
      scoreThreshold = Number(scoreThresholdInput);
      if (!Number.isFinite(scoreThreshold) || scoreThreshold < 0) {
        setFormError("分数阈值需为非负数字");
        return;
      }
    }
    let timeFromMs: number | undefined;
    let timeToMs: number | undefined;
    if (timeFromInput.trim()) {
      const value = Number(timeFromInput);
      if (!Number.isFinite(value) || value < 0) {
        setFormError("开始时间需为非负秒数");
        return;
      }
      timeFromMs = Math.round(value * 1000);
    }
    if (timeToInput.trim()) {
      const value = Number(timeToInput);
      if (!Number.isFinite(value) || value < 0) {
        setFormError("结束时间需为非负秒数");
        return;
      }
      timeToMs = Math.round(value * 1000);
    }
    if (timeFromMs != null && timeToMs != null && timeToMs < timeFromMs) {
      setFormError("结束时间不能小于开始时间");
      return;
    }
    setFormError(null);
    searchMutation.mutate({
      query: trimmed,
      mode,
      topK: topKValue,
      modality: modality === "ALL" ? undefined : modality,
      assetIds: assetIds.length > 0 ? assetIds : undefined,
      tags: tags.length > 0 ? tags : undefined,
      scoreThreshold,
      timeFromMs,
      timeToMs,
    });
  };

  return (
    <div className="flex flex-col gap-4">
      <form
        className="max-w-2xl space-y-3"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <FormRow label="检索内容" required>
          <Input
            size="small"
            variant="outlined"
            placeholder="输入问题或关键词"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </FormRow>
        <FormRow label="检索模式">
          <Select<string>
            size="small"
            items={MODE_ITEMS}
            value={mode}
            onValueChange={(value) => {
              if (value) setMode(String(value));
            }}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(MODE_ITEMS).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="Top K">
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={1}
            max={100}
            value={topK}
            onChange={(event) => setTopK(event.target.value)}
          />
        </FormRow>
        <FormRow label="模态">
          <Select<string>
            size="small"
            items={MODALITY_ITEMS}
            value={modality}
            onValueChange={(value) => setModality(String(value ?? "ALL"))}
          >
            <SelectTrigger variant="outlined">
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
        </FormRow>
        <FormRow label="资产 ID">
          <Input
            size="small"
            variant="outlined"
            placeholder="可选，多个用逗号分隔"
            value={assetIdsInput}
            onChange={(event) => setAssetIdsInput(event.target.value)}
          />
        </FormRow>
        <FormRow label="资产标签">
          <Input
            size="small"
            variant="outlined"
            placeholder="可选，多个用逗号分隔，需全部匹配"
            value={tagsInput}
            onChange={(event) => setTagsInput(event.target.value)}
          />
        </FormRow>
        <FormRow label="分数阈值">
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={0}
            step="0.001"
            placeholder="可选，过滤低于该分数的结果"
            value={scoreThresholdInput}
            onChange={(event) => setScoreThresholdInput(event.target.value)}
          />
        </FormRow>
        <FormRow label="时间范围（秒）">
          <div className="flex items-center gap-2">
            <Input
              size="small"
              variant="outlined"
              type="number"
              min={0}
              placeholder="开始"
              value={timeFromInput}
              onChange={(event) => setTimeFromInput(event.target.value)}
            />
            <span className="text-xs text-black/45">-</span>
            <Input
              size="small"
              variant="outlined"
              type="number"
              min={0}
              placeholder="结束"
              value={timeToInput}
              onChange={(event) => setTimeToInput(event.target.value)}
            />
          </div>
        </FormRow>
        {formError ? <Alert>{formError}</Alert> : null}
        <div className="grid grid-cols-[104px_minmax(0,1fr)] gap-3">
          <span />
          <div className="flex items-center gap-2">
            <Button size="sm" type="submit" isPending={searchMutation.isPending}>
              <Play size={14} />
              开始检索
            </Button>
            <Button
              size="sm"
              variant="secondary"
              isDisabled={searchMutation.isPending}
              onClick={() => {
                setQuery("");
                setMode("HYBRID");
                setTopK("10");
                setModality("ALL");
                setAssetIdsInput("");
                setTagsInput("");
                setScoreThresholdInput("");
                setTimeFromInput("");
                setTimeToInput("");
                setFormError(null);
                searchMutation.reset();
              }}
            >
              <RotateCcw size={14} />
              重置
            </Button>
          </div>
        </div>
      </form>
      <section className="flex flex-col gap-3" aria-busy={searchMutation.isPending}>
        <h3 className="text-sm font-semibold">检索结果</h3>
        {searchMutation.isPending ? (
          <div className="flex items-center gap-2 py-6 text-xs text-black/45">
            <Spinner label="正在检索" />
            正在检索…
          </div>
        ) : searchMutation.isError ? (
          <Alert>检索失败：{searchMutation.error.message}</Alert>
        ) : response ? (
          <>
            <div className="flex flex-wrap items-center gap-2 text-xs text-black/60">
              <span>共 {response.total} 条</span>
              <Badge tone="info">{searchModeLabel(response.mode)}</Badge>
            </div>
            {response.hits.length === 0 ? (
              <Empty description="未检索到匹配内容" />
            ) : (
              <div className="flex flex-col gap-2">
                {response.hits.map((hit) => {
                  const locator = formatLocator(hit.locator);
                  return (
                    <article key={hit.chunkId} className="rounded border border-black/10 p-3">
                      <div className="flex flex-wrap items-center gap-2 text-xs">
                        {hit.assetId ? (
                          <button
                            type="button"
                            className="cursor-pointer font-medium text-[var(--yak-color-primary)] hover:underline"
                            title="查看资产详情"
                            onClick={() => setDetailAssetId(hit.assetId as number)}
                          >
                            {hit.assetName || `资产 #${hit.assetId}`}
                          </button>
                        ) : (
                          <span className="font-medium text-black/80">
                            {hit.assetName || `资产 #${hit.assetId ?? "-"}`}
                          </span>
                        )}
                        <Badge tone="neutral">{modalityLabel(hit.modality)}</Badge>
                        <span className="text-black/45">score {formatScore(hit.score)}</span>
                        {locator !== "-" ? (
                          <span className="rounded bg-black/5 px-1.5 py-0.5 text-black/60">
                            {locator}
                          </span>
                        ) : null}
                        <span className="ml-auto font-mono text-[11px] text-black/35">
                          chunk {hit.chunkId}
                        </span>
                      </div>
                      <p className="mt-2 whitespace-pre-wrap break-words text-sm leading-6 text-black/80">
                        {hit.text || "（无文本）"}
                      </p>
                    </article>
                  );
                })}
              </div>
            )}
          </>
        ) : (
          <Empty description="填写检索条件后开始测试" />
        )}
      </section>
      <AssetDetailDrawer
        assetId={detailAssetId}
        scope={scope}
        onClose={() => setDetailAssetId(undefined)}
      />
    </div>
  );
}
