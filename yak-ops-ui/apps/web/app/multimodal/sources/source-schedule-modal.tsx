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

import { formatApiTime } from "@/utils/time";
import { parseExtensionList, scanStatusLabel, statusTone } from "@/service/multimodal/format";
import {
  updateSourceSchedule,
  type DatasetVO,
  type SourceScheduleRequest,
  type SourceVO,
} from "@/service/multimodal";

import { FormRow } from "../components/form-row";

export function SourceScheduleModal({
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
  const [enabled, setEnabled] = useState(Boolean(source.scheduleEnabled));
  const [cron, setCron] = useState(source.scheduleCron ?? "");
  const [datasetId, setDatasetId] = useState(
    source.scheduleDatasetId ? String(source.scheduleDatasetId) : "",
  );
  const [prefix, setPrefix] = useState(source.schedulePrefix ?? "");
  const [includeExtensions, setIncludeExtensions] = useState(
    (source.scheduleIncludeExtensions ?? []).join(","),
  );
  const [excludeExtensions, setExcludeExtensions] = useState(
    (source.scheduleExcludeExtensions ?? []).join(","),
  );
  const [maxObjects, setMaxObjects] = useState(
    source.scheduleMaxObjects ? String(source.scheduleMaxObjects) : "",
  );
  const [deleteMissing, setDeleteMissing] = useState(Boolean(source.scheduleDeleteMissing));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const datasetItems = Object.fromEntries(
    datasets.map((dataset) => [String(dataset.id), dataset.name]),
  );
  const mutation = useMutation({
    mutationFn: (payload: SourceScheduleRequest) => updateSourceSchedule(source.id, payload),
    onSuccess: async () => {
      toast.success("定时同步配置已保存");
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
      onClose();
    },
  });

  const submit = () => {
    const next: Record<string, string> = {};
    if (enabled && !cron.trim()) next.cron = "请输入 Cron 表达式";
    if (enabled && !datasetId) next.datasetId = "请选择目标数据集";
    const maxObjectsValue = maxObjects.trim() ? Number(maxObjects) : undefined;
    if (
      maxObjectsValue !== undefined &&
      (!Number.isInteger(maxObjectsValue) ||
        maxObjectsValue <= 0 ||
        maxObjectsValue > 1000)
    ) {
      next.maxObjects = "请输入 1-1000 的整数";
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;

    const include = parseExtensionList(includeExtensions);
    const exclude = parseExtensionList(excludeExtensions);
    mutation.mutate({
      enabled,
      cron: cron.trim() || null,
      datasetId: datasetId ? Number(datasetId) : null,
      prefix: prefix.trim() || null,
      includeExtensions: include.length > 0 ? include : null,
      excludeExtensions: exclude.length > 0 ? exclude : null,
      maxObjects: maxObjectsValue,
      deleteMissing,
    });
  };

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={`定时同步 · ${source.name}`}
      width={640}
      footer={
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="secondary" isDisabled={mutation.isPending} onClick={onClose}>
            取消
          </Button>
          <Button size="sm" isPending={mutation.isPending} onClick={submit}>
            保存
          </Button>
        </div>
      }
    >
      <div className="space-y-3">
        {source.lastScanStatus ? (
          <Alert>
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <span>上次扫描 {formatApiTime(source.lastScanTime)}</span>
                <Badge tone={statusTone(source.lastScanStatus)}>
                  {scanStatusLabel(source.lastScanStatus)}
                </Badge>
                {source.lastScanRunId ? <span>运行 #{source.lastScanRunId}</span> : null}
              </div>
              {source.lastScanMessage ? (
                <div className="break-all text-xs">{source.lastScanMessage}</div>
              ) : null}
              {source.nextScanTime ? (
                <div className="text-xs text-black/45">
                  下次扫描 {formatApiTime(source.nextScanTime)}
                </div>
              ) : null}
            </div>
          </Alert>
        ) : null}
        <FormRow label="启用定时同步">
          <div className="flex h-7 items-center gap-2">
            <Switch
              size="small"
              aria-label="启用定时同步"
              checked={enabled}
              onCheckedChange={(checked) => setEnabled(checked === true)}
            />
            <span className="text-xs text-black/45">按 Cron 周期增量扫描对象存储前缀</span>
          </div>
        </FormRow>
        <FormRow label="Cron 表达式" required={enabled} error={errors.cron}>
          <Input
            size="small"
            variant="outlined"
            value={cron}
            aria-invalid={Boolean(errors.cron) || undefined}
            placeholder="如 0 0 2 * * *（每天 02:00）或 0 2 * * *"
            onChange={(event) => setCron(event.target.value)}
          />
        </FormRow>
        <FormRow label="目标数据集" required={enabled} error={errors.datasetId}>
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
            placeholder="可选，如 pdf,docx；留空同步全部支持类型"
            onChange={(event) => setIncludeExtensions(event.target.value)}
          />
        </FormRow>
        <FormRow label="排除扩展名">
          <Input
            size="small"
            variant="outlined"
            value={excludeExtensions}
            placeholder="可选，如 tmp,bak"
            onChange={(event) => setExcludeExtensions(event.target.value)}
          />
        </FormRow>
        <FormRow label="每页对象数" error={errors.maxObjects}>
          <Input
            size="small"
            variant="outlined"
            type="number"
            min={1}
            max={1000}
            value={maxObjects}
            aria-invalid={Boolean(errors.maxObjects) || undefined}
            placeholder="默认 200，最大 1000"
            onChange={(event) => setMaxObjects(event.target.value)}
          />
        </FormRow>
        <FormRow label="同步删除">
          <div className="flex h-7 items-center gap-2">
            <Switch
              size="small"
              aria-label="定时扫描时同步删除源端已移除的文件"
              checked={deleteMissing}
              onCheckedChange={(checked) => setDeleteMissing(checked === true)}
            />
            <span className="text-xs text-black/45">
              全部页面扫描完成后，删除源端已不存在的文件
            </span>
          </div>
        </FormRow>
      </div>
    </Modal>
  );
}
