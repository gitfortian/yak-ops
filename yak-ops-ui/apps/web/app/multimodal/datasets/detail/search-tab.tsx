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

import { FormRow } from "../../components/form-row";

const MODE_ITEMS = { ...SEARCH_MODE_LABELS };
const MODALITY_ITEMS = { ALL: "全部模态", ...MODALITY_LABELS };

export function DatasetSearchTab({ datasetId }: { datasetId: number }) {
  const [query, setQuery] = useState("");
  const [mode, setMode] = useState("HYBRID");
  const [topK, setTopK] = useState("10");
  const [modality, setModality] = useState("ALL");
  const [assetIdsInput, setAssetIdsInput] = useState("");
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
    setFormError(null);
    searchMutation.mutate({
      query: trimmed,
      mode,
      topK: topKValue,
      modality: modality === "ALL" ? undefined : modality,
      assetIds: assetIds.length > 0 ? assetIds : undefined,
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
                        <span className="font-medium text-black/80">
                          {hit.assetName || `资产 #${hit.assetId ?? "-"}`}
                        </span>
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
    </div>
  );
}
