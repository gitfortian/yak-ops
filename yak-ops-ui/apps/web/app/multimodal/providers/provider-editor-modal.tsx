import {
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
  Textarea,
} from "@yak-ops/yak-ui";
import { useState } from "react";

import { PROVIDER_TYPE_LABELS } from "@/service/multimodal/format";
import type { ProviderRequest, ProviderVO } from "@/service/multimodal";

import { FormRow } from "../components/form-row";

const PROVIDER_TYPES = {
  EMBEDDING: PROVIDER_TYPE_LABELS.EMBEDDING,
  ASR: PROVIDER_TYPE_LABELS.ASR,
  VISION: PROVIDER_TYPE_LABELS.VISION,
};

export function ProviderEditorModal({
  open,
  provider,
  saving,
  onClose,
  onSubmit,
}: {
  open: boolean;
  provider?: ProviderVO;
  saving: boolean;
  onClose: () => void;
  onSubmit: (payload: ProviderRequest) => void;
}) {
  const [name, setName] = useState(provider?.name ?? "");
  const [type, setType] = useState(String(provider?.type ?? "EMBEDDING"));
  const [baseUrl, setBaseUrl] = useState(provider?.baseUrl ?? "");
  const [model, setModel] = useState(provider?.model ?? "");
  const [apiKey, setApiKey] = useState("");
  const [dimensions, setDimensions] = useState(
    provider?.dimensions != null ? String(provider.dimensions) : "",
  );
  const [description, setDescription] = useState(provider?.description ?? "");
  const [errors, setErrors] = useState<Record<string, string>>({});

  const submit = () => {
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = "请输入模型服务名称";
    if (!baseUrl.trim()) next.baseUrl = "请输入 Base URL";
    else if (!/^https?:\/\//i.test(baseUrl.trim())) {
      next.baseUrl = "Base URL 需以 http:// 或 https:// 开头";
    }
    if (!model.trim()) next.model = "请输入模型名称";
    const dimensionsValue = Number(dimensions);
    if (type === "EMBEDDING" && (!Number.isInteger(dimensionsValue) || dimensionsValue <= 0)) {
      next.dimensions = "Embedding Provider 需配置大于 0 的向量维度";
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;

    onSubmit({
      name: name.trim(),
      type,
      baseUrl: baseUrl.trim(),
      model: model.trim(),
      apiKey: apiKey.trim() || undefined,
      dimensions: type === "EMBEDDING" ? dimensionsValue : undefined,
      description: description.trim() || null,
    });
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={provider ? "编辑模型服务" : "新建模型服务"}
      width={620}
      footer={
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="secondary" isDisabled={saving} onClick={onClose}>
            取消
          </Button>
          <Button size="sm" isPending={saving} onClick={submit}>
            {provider ? "保存" : "创建"}
          </Button>
        </div>
      }
    >
      <div className="space-y-3">
        <FormRow label="名称" required error={errors.name}>
          <Input
            size="small"
            variant="outlined"
            value={name}
            aria-invalid={Boolean(errors.name) || undefined}
            placeholder="模型服务名称"
            onChange={(event) => setName(event.target.value)}
          />
        </FormRow>
        <FormRow label="类型" required>
          <Select<string>
            size="small"
            items={PROVIDER_TYPES}
            value={type}
            onValueChange={(value) => {
              if (value) setType(String(value));
            }}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(PROVIDER_TYPES).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="Base URL" required error={errors.baseUrl}>
          <Input
            size="small"
            variant="outlined"
            value={baseUrl}
            aria-invalid={Boolean(errors.baseUrl) || undefined}
            placeholder="https://api.example.com/v1"
            onChange={(event) => setBaseUrl(event.target.value)}
          />
        </FormRow>
        <FormRow label="模型" required error={errors.model}>
          <Input
            size="small"
            variant="outlined"
            value={model}
            aria-invalid={Boolean(errors.model) || undefined}
            placeholder="模型名称"
            onChange={(event) => setModel(event.target.value)}
          />
        </FormRow>
        <FormRow label="API Key">
          <Input
            size="small"
            variant="outlined"
            type="password"
            autoComplete="new-password"
            value={apiKey}
            placeholder={
              provider
                ? provider.apiKeyMasked
                  ? `当前 ${provider.apiKeyMasked}，留空保持不变`
                  : "留空保持不变"
                : "API Key"
            }
            onChange={(event) => setApiKey(event.target.value)}
          />
        </FormRow>
        {type === "EMBEDDING" ? (
          <FormRow label="向量维度" required error={errors.dimensions}>
            <Input
              size="small"
              variant="outlined"
              type="number"
              min={1}
              value={dimensions}
              aria-invalid={Boolean(errors.dimensions) || undefined}
              placeholder="如 1536"
              onChange={(event) => setDimensions(event.target.value)}
            />
          </FormRow>
        ) : null}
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
      </div>
    </Modal>
  );
}
