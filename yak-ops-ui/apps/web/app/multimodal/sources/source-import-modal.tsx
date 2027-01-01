import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Badge,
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
  toast,
} from "@yak-ops/yak-ui";
import { useState } from "react";

import {
  formatCounters,
  parseExtensionList,
  runStatusLabel,
  statusTone,
} from "@/service/multimodal/format";
import {
  importSource,
  type DatasetVO,
  type ImportRequest,
  type SourceVO,
} from "@/service/multimodal";

import { FormRow } from "../components/form-row";

export function SourceImportModal({
  open,
  source,
  datasets,
  scope,
  onClose,
}: {
  open: boolean;
  source: SourceVO;
  datasets: DatasetVO[];
  scope: string;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [datasetId, setDatasetId] = useState("");
  const [prefix, setPrefix] = useState("");
  const [includeExtensions, setIncludeExtensions] = useState("");
  const [maxObjects, setMaxObjects] = useState("");
  const [deleteMissing, setDeleteMissing] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const datasetItems = Object.fromEntries(
    datasets.map((dataset) => [String(dataset.id), dataset.name]),
  );
  const importMutation = useMutation({
    mutationFn: (payload: ImportRequest) => importSource(source.id, payload),
    onSuccess: async (run) => {
      toast.success(`导入任务已创建 #${run.id}`);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const run = importMutation.data;

  const submit = () => {
    const next: Record<string, string> = {};
    if (!datasetId) next.datasetId = "请选择数据集";
    const maxObjectsValue = maxObjects.trim() ? Number(maxObjects) : undefined;
    if (
      maxObjectsValue !== undefined &&
      (!Number.isInteger(maxObjectsValue) || maxObjectsValue <= 0)
    ) {
      next.maxObjects = "请输入大于 0 的整数";
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;

    const extensions = parseExtensionList(includeExtensions);
    importMutation.mutate({
      datasetId: Number(datasetId),
      prefix: prefix.trim() || undefined,
      includeExtensions: extensions.length > 0 ? extensions : undefined,
      maxObjects: maxObjectsValue,
      deleteMissing,
    });
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={`从「${source.name}」导入`}
      width={600}
      footer={
        run ? (
          <div className="flex justify-end gap-2">
            <Button
              size="sm"
              variant="secondary"
              onClick={() => {
                importMutation.reset();
                setErrors({});
              }}
            >
              继续导入
            </Button>
            <Button size="sm" onClick={onClose}>
              关闭
            </Button>
          </div>
        ) : (
          <div className="flex justify-end gap-2">
            <Button
              size="sm"
              variant="secondary"
              isDisabled={importMutation.isPending}
              onClick={onClose}
            >
              取消
            </Button>
            <Button size="sm" isPending={importMutation.isPending} onClick={submit}>
              开始导入
            </Button>
          </div>
        )
      }
    >
      {run ? (
        <div className="space-y-3">
          <Alert>
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <span>运行 #{run.id}</span>
                <Badge tone={statusTone(run.status)}>{runStatusLabel(run.status)}</Badge>
                <span>{formatCounters(run.counters)}</span>
              </div>
              {run.error ? <div className="break-all">{run.error}</div> : null}
            </div>
          </Alert>
        </div>
      ) : (
        <div className="space-y-3">
          <FormRow label="数据集" required error={errors.datasetId}>
            <Select<string>
              size="small"
              items={datasetItems}
              value={datasetId || null}
              onValueChange={(value) => {
                if (value) setDatasetId(String(value));
              }}
            >
              <SelectTrigger
                variant="outlined"
                aria-invalid={Boolean(errors.datasetId) || undefined}
              >
                <SelectValue placeholder="请选择数据集" />
              </SelectTrigger>
              <SelectContent emptyContent="暂无可用数据集">
                {datasets.map((dataset) => (
                  <SelectItem key={dataset.id} value={String(dataset.id)}>
                    <SelectItemText>{dataset.name}</SelectItemText>
                    <SelectItemIndicator />
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </FormRow>
          <FormRow label="Prefix">
            <Input
              size="small"
              variant="outlined"
              value={prefix}
              placeholder="可选，相对 Base Prefix"
              onChange={(event) => setPrefix(event.target.value)}
            />
          </FormRow>
          <FormRow label="扩展名">
            <Input
              size="small"
              variant="outlined"
              value={includeExtensions}
              placeholder="可选，如 pdf,docx；留空导入全部支持类型"
              onChange={(event) => setIncludeExtensions(event.target.value)}
            />
          </FormRow>
          <FormRow label="最大对象数" error={errors.maxObjects}>
            <Input
              size="small"
              variant="outlined"
              type="number"
              min={1}
              value={maxObjects}
              aria-invalid={Boolean(errors.maxObjects) || undefined}
              placeholder="默认 200"
              onChange={(event) => setMaxObjects(event.target.value)}
            />
          </FormRow>
          <FormRow label="同步删除">
            <div className="flex h-7 items-center gap-2">
              <Switch
                size="small"
                aria-label="同步删除源端已移除的文件"
                checked={deleteMissing}
                onCheckedChange={(checked) => setDeleteMissing(checked === true)}
              />
              <span className="text-xs text-black/45">
                源端前缀下已不存在的文件同步删除（需保证未达到最大对象数）
              </span>
            </div>
          </FormRow>
        </div>
      )}
    </Modal>
  );
}
