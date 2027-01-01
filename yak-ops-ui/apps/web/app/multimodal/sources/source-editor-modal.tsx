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

import { SOURCE_TYPE_LABELS } from "@/service/multimodal/format";
import type { SourceRequest, SourceVO } from "@/service/multimodal";

import { FormRow } from "../components/form-row";

const SOURCE_TYPES = { S3: SOURCE_TYPE_LABELS.S3, OSS: SOURCE_TYPE_LABELS.OSS };

export function SourceEditorModal({
  open,
  source,
  saving,
  onClose,
  onSubmit,
}: {
  open: boolean;
  source?: SourceVO;
  saving: boolean;
  onClose: () => void;
  onSubmit: (payload: SourceRequest) => void;
}) {
  const [name, setName] = useState(source?.name ?? "");
  const [type, setType] = useState(String(source?.type ?? "S3"));
  const [endpoint, setEndpoint] = useState(source?.endpoint ?? "");
  const [region, setRegion] = useState(source?.region ?? "");
  const [bucket, setBucket] = useState(source?.bucket ?? "");
  const [basePrefix, setBasePrefix] = useState(source?.basePrefix ?? "");
  const [accessKey, setAccessKey] = useState("");
  const [secretKey, setSecretKey] = useState("");
  const [description, setDescription] = useState(source?.description ?? "");
  const [errors, setErrors] = useState<Record<string, string>>({});

  const submit = () => {
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = "请输入文件源名称";
    if (type === "OSS" && !endpoint.trim()) next.endpoint = "OSS 必须配置 Endpoint";
    if (!bucket.trim()) next.bucket = "请输入 Bucket";
    if (!accessKey.trim()) next.accessKey = "请输入 AccessKey";
    if (!source && !secretKey.trim()) next.secretKey = "请输入 SecretKey";
    setErrors(next);
    if (Object.keys(next).length > 0) return;

    onSubmit({
      name: name.trim(),
      type,
      endpoint: endpoint.trim() || null,
      region: region.trim() || null,
      bucket: bucket.trim(),
      basePrefix: basePrefix.trim() || null,
      accessKey: accessKey.trim(),
      secretKey: secretKey.trim() || undefined,
      description: description.trim() || null,
    });
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={source ? "编辑文件源" : "新建文件源"}
      width={640}
      footer={
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="secondary" isDisabled={saving} onClick={onClose}>
            取消
          </Button>
          <Button size="sm" isPending={saving} onClick={submit}>
            {source ? "保存" : "创建"}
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
            placeholder="文件源名称"
            onChange={(event) => setName(event.target.value)}
          />
        </FormRow>
        <FormRow label="类型" required>
          <Select<string>
            size="small"
            items={SOURCE_TYPES}
            value={type}
            onValueChange={(value) => {
              if (value) setType(String(value));
            }}
          >
            <SelectTrigger variant="outlined">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(SOURCE_TYPES).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </FormRow>
        <FormRow label="Endpoint" required={type === "OSS"} error={errors.endpoint}>
          <Input
            size="small"
            variant="outlined"
            value={endpoint}
            aria-invalid={Boolean(errors.endpoint) || undefined}
            placeholder={type === "OSS" ? "https://oss-cn-hangzhou.aliyuncs.com" : "可选"}
            onChange={(event) => setEndpoint(event.target.value)}
          />
        </FormRow>
        <FormRow label="Region">
          <Input
            size="small"
            variant="outlined"
            value={region}
            placeholder="可选"
            onChange={(event) => setRegion(event.target.value)}
          />
        </FormRow>
        <FormRow label="Bucket" required error={errors.bucket}>
          <Input
            size="small"
            variant="outlined"
            value={bucket}
            aria-invalid={Boolean(errors.bucket) || undefined}
            placeholder="Bucket 名称"
            onChange={(event) => setBucket(event.target.value)}
          />
        </FormRow>
        <FormRow label="Base Prefix">
          <Input
            size="small"
            variant="outlined"
            value={basePrefix}
            placeholder="可选，如 datasets/raw"
            onChange={(event) => setBasePrefix(event.target.value)}
          />
        </FormRow>
        <FormRow label="AccessKey" required error={errors.accessKey}>
          <Input
            size="small"
            variant="outlined"
            value={accessKey}
            aria-invalid={Boolean(errors.accessKey) || undefined}
            placeholder={
              source ? `当前 ${source.accessKeyMasked || "已配置"}，请重新填写` : "AccessKey"
            }
            onChange={(event) => setAccessKey(event.target.value)}
          />
        </FormRow>
        <FormRow label="SecretKey" required={!source} error={errors.secretKey}>
          <Input
            size="small"
            variant="outlined"
            type="password"
            autoComplete="new-password"
            value={secretKey}
            aria-invalid={Boolean(errors.secretKey) || undefined}
            placeholder={source ? "留空则保持现有密钥" : "SecretKey"}
            onChange={(event) => setSecretKey(event.target.value)}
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
      </div>
    </Modal>
  );
}
