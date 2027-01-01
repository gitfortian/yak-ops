import {
  Alert,
  Button,
  Input,
  Modal,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
  Switch,
  Textarea,
} from "@yak-ops/yak-ui";
import { useState } from "react";

import { VISIBILITY_LABELS } from "@/service/multimodal/format";
import type { DatasetRequest, DatasetVO, ProviderVO } from "@/service/multimodal";

import { FormRow } from "../components/form-row";

const PROVIDER_NONE = "__NONE__";

export function DatasetEditorModal({
  open,
  dataset,
  datasources,
  datasourcesLoading,
  providers,
  saving,
  onClose,
  onSubmit,
}: {
  open: boolean;
  dataset?: DatasetVO;
  datasources: Array<{ id: number; name: string }>;
  datasourcesLoading?: boolean;
  providers: ProviderVO[];
  saving: boolean;
  onClose: () => void;
  onSubmit: (payload: DatasetRequest) => void;
}) {
  const [name, setName] = useState(dataset?.name ?? "");
  const [description, setDescription] = useState(dataset?.description ?? "");
  const [visibility, setVisibility] = useState(String(dataset?.visibility ?? "PROJECT"));
  const [indexDataSourceId, setIndexDataSourceId] = useState(
    dataset?.indexDataSourceId ? String(dataset.indexDataSourceId) : "",
  );
  const [embeddingProviderId, setEmbeddingProviderId] = useState(
    dataset?.embeddingProviderId ? String(dataset.embeddingProviderId) : PROVIDER_NONE,
  );
  const [asrProviderId, setAsrProviderId] = useState(
    dataset?.asrProviderId ? String(dataset.asrProviderId) : PROVIDER_NONE,
  );
  const [chunkMaxChars, setChunkMaxChars] = useState(String(dataset?.chunkMaxChars ?? 1200));
  const [chunkOverlap, setChunkOverlap] = useState(String(dataset?.chunkOverlap ?? 150));
  const [ocrEnabled, setOcrEnabled] = useState(dataset?.ocrEnabled ?? true);
  const [videoKeyframeIntervalSeconds, setVideoKeyframeIntervalSeconds] = useState(
    String(dataset?.videoKeyframeIntervalSeconds ?? 10),
  );
  const [errors, setErrors] = useState<Record<string, string>>({});

  const embeddingProviders = providers.filter((item) => item.type === "EMBEDDING");
  const asrProviders = providers.filter((item) => item.type === "ASR");
  const datasourceItems = Object.fromEntries(
    datasources.map((item) => [String(item.id), item.name]),
  );
  const embeddingItems = {
    [PROVIDER_NONE]: "不配置",
    ...Object.fromEntries(
      embeddingProviders.map((item) => [
        String(item.id),
        item.dimensions ? `${item.name}（${item.dimensions} 维）` : item.name,
      ]),
    ),
  };
  const asrItems = {
    [PROVIDER_NONE]: "不配置",
    ...Object.fromEntries(asrProviders.map((item) => [String(item.id), item.name])),
  };
  const visibilityItems = {
    PROJECT: VISIBILITY_LABELS.PROJECT,
    PRIVATE: VISIBILITY_LABELS.PRIVATE,
  };

  const submit = () => {
    const next: Record<string, string> = {};
    const maxChars = Number(chunkMaxChars);
    const overlap = Number(chunkOverlap);
    const videoInterval = Number(videoKeyframeIntervalSeconds);
    if (!name.trim()) next.name = "请输入数据集名称";
    if (!indexDataSourceId) next.indexDataSourceId = "请选择 Doris 数据源";
    if (!Number.isInteger(maxChars) || maxChars <= 0) {
      next.chunkMaxChars = "请输入大于 0 的整数";
    }
    if (!Number.isInteger(overlap) || overlap < 0 || overlap >= maxChars) {
      next.chunkOverlap = "需为不小于 0 且小于分块最大字符数的整数";
    }
    if (!Number.isInteger(videoInterval) || videoInterval <= 0) {
      next.videoKeyframeIntervalSeconds = "请输入大于 0 的整数";
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;

    onSubmit({
      name: name.trim(),
      description: description.trim() || null,
      visibility,
      embeddingProviderId:
        embeddingProviderId === PROVIDER_NONE ? null : Number(embeddingProviderId),
      asrProviderId: asrProviderId === PROVIDER_NONE ? null : Number(asrProviderId),
      indexDataSourceId: Number(indexDataSourceId),
      chunkMaxChars: maxChars,
      chunkOverlap: overlap,
      ocrEnabled,
      videoKeyframeIntervalSeconds: videoInterval,
    });
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={dataset ? "编辑数据集" : "新建数据集"}
      width={640}
      footer={
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="secondary" isDisabled={saving} onClick={onClose}>
            取消
          </Button>
          <Button size="sm" isPending={saving} onClick={submit}>
            {dataset ? "保存" : "创建"}
          </Button>
        </div>
      }
    >
      <div className="space-y-3">
        {!datasourcesLoading && datasources.length === 0 ? (
          <Alert>暂无 Doris 数据源，请先在数据源管理中创建。</Alert>
        ) : null}
        <FormRow label="名称" required error={errors.name}>
          <Input
            size="small"
            variant="outlined"
            value={name}
            aria-invalid={Boolean(errors.name) || undefined}
            placeholder="数据集名称"
            onChange={(event) => setName(event.target.value)}
          />
        </FormRow>
        <FormRow label="描述">
          <Textarea
            size="small"
            variant="outlined"
            rows={2}
            className="min-h-14"
            value={description}
            placeholder="可选"
            onValueChange={(value) => setDescription(String(value ?? ""))}
          />
        </FormRow>
        <FormRow label="可见范围">
          <Select<string>
            size="small"
            items={visibilityItems}
            value={visibility}
            onValueChange={(value) => {
              if (value) setVisibility(String(value));
            }}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(visibilityItems).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="Doris 数据源" required error={errors.indexDataSourceId}>
          <Select<string>
            size="small"
            items={datasourceItems}
            value={indexDataSourceId || null}
            disabled={datasourcesLoading}
            onValueChange={(value) => {
              if (value) setIndexDataSourceId(String(value));
            }}
          >
            <SelectTrigger
              variant="outlined"
              aria-invalid={Boolean(errors.indexDataSourceId) || undefined}
            >
              <SelectValue placeholder={datasourcesLoading ? "加载中..." : "请选择 Doris 数据源"} />
            </SelectTrigger>
            <SelectContent emptyContent="暂无 Doris 数据源">
              {datasources.map((item) => (
                <SelectItem key={item.id} value={String(item.id)}>
                  <SelectItemText>{item.name}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="Embedding">
          <Select<string>
            size="small"
            items={embeddingItems}
            value={embeddingProviderId}
            onValueChange={(value) => setEmbeddingProviderId(String(value ?? PROVIDER_NONE))}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={PROVIDER_NONE}>
                <SelectItemText>不配置</SelectItemText>
                <SelectItemIndicator />
              </SelectItem>
              {embeddingProviders.map((item) => (
                <SelectItem key={item.id} value={String(item.id)}>
                  <SelectItemText>
                    {item.dimensions ? `${item.name}（${item.dimensions} 维）` : item.name}
                  </SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="ASR">
          <Select<string>
            size="small"
            items={asrItems}
            value={asrProviderId}
            onValueChange={(value) => setAsrProviderId(String(value ?? PROVIDER_NONE))}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={PROVIDER_NONE}>
                <SelectItemText>不配置</SelectItemText>
                <SelectItemIndicator />
              </SelectItem>
              {asrProviders.map((item) => (
                <SelectItem key={item.id} value={String(item.id)}>
                  <SelectItemText>{item.name}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="分块字符数" required error={errors.chunkMaxChars}>
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={1}
            value={chunkMaxChars}
            aria-invalid={Boolean(errors.chunkMaxChars) || undefined}
            onChange={(event) => setChunkMaxChars(event.target.value)}
          />
        </FormRow>
        <FormRow label="分块重叠" required error={errors.chunkOverlap}>
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={0}
            value={chunkOverlap}
            aria-invalid={Boolean(errors.chunkOverlap) || undefined}
            onChange={(event) => setChunkOverlap(event.target.value)}
          />
        </FormRow>
        <FormRow label="视频抽帧（秒）" required error={errors.videoKeyframeIntervalSeconds}>
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={1}
            value={videoKeyframeIntervalSeconds}
            aria-invalid={Boolean(errors.videoKeyframeIntervalSeconds) || undefined}
            onChange={(event) => setVideoKeyframeIntervalSeconds(event.target.value)}
          />
        </FormRow>
        <FormRow label="OCR">
          <div className="flex h-7 items-center">
            <Switch
              size="small"
              aria-label="启用 OCR"
              checked={ocrEnabled}
              onCheckedChange={(checked) => setOcrEnabled(checked === true)}
            />
          </div>
        </FormRow>
      </div>
    </Modal>
  );
}
