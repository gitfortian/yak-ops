import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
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
import { useEffect, useRef, useState } from "react";

import {
  formatCounters,
  parseExtensionList,
  runStatusLabel,
  scanStatusLabel,
  statusTone,
  triggerTypeLabel,
} from "@/service/multimodal/format";
import {
  cancelSourceScan,
  importSource,
  listSourceScans,
  resumeSourceScan,
  type DatasetVO,
  type ImportRequest,
  type SourceImportResultVO,
  type SourceScanVO,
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
  const [result, setResult] = useState<SourceImportResultVO | null>(null);
  const [autoRunning, setAutoRunning] = useState(false);
  const [progressText, setProgressText] = useState<string | null>(null);
  const autoCancelledRef = useRef(false);
  useEffect(
    () => () => {
      autoCancelledRef.current = true;
    },
    [],
  );
  const datasetNames = Object.fromEntries(
    datasets.map((dataset) => [String(dataset.id), dataset.name]),
  );
  const queryClientInvalidate = () =>
    queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
  const scansQuery = useQuery({
    queryKey: ["multimodal", scope, "source-scans", source.id],
    queryFn: ({ signal }) => listSourceScans(source.id, 20, signal),
    enabled: open && Boolean(scope),
  });
  const activeScans = (scansQuery.data ?? []).filter((scan) => Boolean(scan.hasMore));
  const importMutation = useMutation({
    mutationFn: (payload: ImportRequest) => importSource(source.id, payload),
    onSuccess: async (data) => {
      setResult(data);
      if (data.scan.hasMore) {
        toast.success(`第 ${data.scan.pages ?? 1} 页处理完成`);
      } else {
        toast.success("扫描已完成");
      }
      await queryClientInvalidate();
    },
    onError: async (error) => {
      toast.error(error instanceof Error ? error.message : "导入失败");
      await queryClientInvalidate();
    },
  });
  const resumeMutation = useMutation({
    mutationFn: (scanId: number) => resumeSourceScan(source.id, scanId),
    onSuccess: async (data) => {
      setResult(data);
      if (!data.scan.hasMore) toast.success("扫描已完成");
      await queryClientInvalidate();
    },
    onError: async (error) => {
      toast.error(error instanceof Error ? error.message : "继续扫描失败");
      setResult(null);
      await queryClientInvalidate();
    },
  });
  const cancelMutation = useMutation({
    mutationFn: (scanId: number) => cancelSourceScan(source.id, scanId),
    onSuccess: async () => {
      toast.success("扫描已放弃");
      setResult(null);
      await queryClientInvalidate();
    },
    onError: async (error) => {
      toast.error(error instanceof Error ? error.message : "放弃扫描失败");
      await queryClientInvalidate();
    },
  });

  const runAuto = async (scanId: number) => {
    autoCancelledRef.current = false;
    setAutoRunning(true);
    setProgressText("正在继续扫描…");
    let previousPages = -1;
    let iterations = 0;
    try {
      let currentScanId = scanId;
      while (!autoCancelledRef.current) {
        iterations += 1;
        if (iterations > 10000) {
          throw new Error("扫描页数超过自动处理上限，请手动继续");
        }
        const data = await resumeSourceScan(source.id, currentScanId);
        if (autoCancelledRef.current) return;
        setResult(data);
        await queryClientInvalidate();
        if (!data.scan.hasMore) {
          setProgressText(null);
          toast.success("扫描已完成");
          break;
        }
        const pages = data.scan.pages ?? 0;
        if (pages <= previousPages) {
          throw new Error("扫描进度未推进，已停止自动扫描");
        }
        previousPages = pages;
        setProgressText(`已处理 ${pages} 页，累计：${formatCounters(data.scan.counters)}`);
        currentScanId = data.scan.id;
      }
    } catch (error) {
      if (!autoCancelledRef.current) {
        toast.error(error instanceof Error ? error.message : "继续扫描失败");
        setResult(null);
      }
      setProgressText(null);
      await queryClientInvalidate();
    } finally {
      setAutoRunning(false);
    }
  };

  const submit = () => {
    const next: Record<string, string> = {};
    if (!datasetId) next.datasetId = "请选择数据集";
    const maxObjectsValue = maxObjects.trim() ? Number(maxObjects) : undefined;
    if (
      maxObjectsValue !== undefined &&
      (!Number.isInteger(maxObjectsValue) || maxObjectsValue <= 0 || maxObjectsValue > 1000)
    ) {
      next.maxObjects = "请输入 1-1000 的整数";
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

  const renderActiveScan = (scan: SourceScanVO) => (
    <Alert key={scan.id}>
      <div className="space-y-2">
        <div className="flex flex-wrap items-center gap-2 text-xs">
          <span className="font-medium">未完成扫描 #{scan.id}</span>
          <Badge tone={statusTone(scan.status)}>{scanStatusLabel(scan.status)}</Badge>
          <span>{triggerTypeLabel(scan.triggerType)}</span>
          <span className="text-black/45">
            数据集：{datasetNames[String(scan.datasetId)] ?? `#${scan.datasetId}`}
          </span>
        </div>
        <div className="text-xs">
          已处理 {scan.pages ?? 0} 页 · {formatCounters(scan.counters)}
        </div>
        {scan.error ? <div className="break-all text-xs text-red-600">{scan.error}</div> : null}
        <div className="flex flex-wrap gap-2">
          <Button
            size="sm"
            variant="secondary"
            isDisabled={autoRunning || resumeMutation.isPending}
            isPending={resumeMutation.isPending && resumeMutation.variables === scan.id && !autoRunning}
            onClick={() => resumeMutation.mutate(scan.id)}
          >
            继续下一页
          </Button>
          <Button
            size="sm"
            isDisabled={autoRunning || resumeMutation.isPending}
            isPending={autoRunning}
            onClick={() => void runAuto(scan.id)}
          >
            自动扫描全部
          </Button>
          <Button
            size="sm"
            variant="ghost"
            isDisabled={autoRunning || resumeMutation.isPending}
            isPending={cancelMutation.isPending && cancelMutation.variables === scan.id}
            onClick={() => cancelMutation.mutate(scan.id)}
          >
            放弃扫描
          </Button>
        </div>
      </div>
    </Alert>
  );

  const footer = result ? (
    <div className="flex flex-wrap justify-end gap-2">
      {result.scan.hasMore ? (
        <>
          <Button
            size="sm"
            variant="secondary"
            isDisabled={autoRunning}
            isPending={resumeMutation.isPending && !autoRunning}
            onClick={() => resumeMutation.mutate(result.scan.id)}
          >
            继续下一页
          </Button>
          <Button
            size="sm"
            isDisabled={autoRunning || resumeMutation.isPending}
            isPending={autoRunning}
            onClick={() => void runAuto(result.scan.id)}
          >
            自动扫描全部
          </Button>
          <Button
            size="sm"
            variant="ghost"
            isDisabled={autoRunning || resumeMutation.isPending}
            isPending={cancelMutation.isPending}
            onClick={() => cancelMutation.mutate(result.scan.id)}
          >
            放弃扫描
          </Button>
        </>
      ) : null}
      <Button
        size="sm"
        variant="secondary"
        isDisabled={autoRunning}
        onClick={() => {
          setResult(null);
          setProgressText(null);
          setErrors({});
        }}
      >
        继续导入
      </Button>
      <Button size="sm" isDisabled={autoRunning} onClick={onClose}>
        关闭
      </Button>
    </div>
  ) : (
    <div className="flex justify-end gap-2">
      <Button
        size="sm"
        variant="secondary"
        isDisabled={importMutation.isPending || autoRunning}
        onClick={onClose}
      >
        取消
      </Button>
      <Button size="sm" isPending={importMutation.isPending} onClick={submit}>
        开始导入
      </Button>
    </div>
  );

  const scan = result?.scan;
  const run = result?.run;

  return (
    <Modal
      open={open}
      onClose={() => {
        if (!autoRunning) onClose();
      }}
      title={`从「${source.name}」导入`}
      width={640}
      footer={footer}
    >
      {scan ? (
        <div className="space-y-3">
          <Alert>
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <span>扫描 #{scan.id}</span>
                <Badge tone={statusTone(scan.status)}>{scanStatusLabel(scan.status)}</Badge>
                <span>第 {scan.pages ?? 0} 页</span>
                {scan.hasMore ? <span className="text-xs text-black/45">待继续</span> : null}
              </div>
              <div className="text-xs">累计：{formatCounters(scan.counters)}</div>
              {scan.error ? <div className="break-all text-xs text-red-600">{scan.error}</div> : null}
              {run ? (
                <div className="flex flex-wrap items-center gap-2 border-t border-black/10 pt-1 text-xs">
                  <span>本次运行 #{run.id}</span>
                  <Badge tone={statusTone(run.status)}>{runStatusLabel(run.status)}</Badge>
                  <span>{formatCounters(run.counters)}</span>
                </div>
              ) : null}
              {progressText ? <div className="text-xs text-black/45">{progressText}</div> : null}
            </div>
          </Alert>
        </div>
      ) : (
        <div className="space-y-3">
          {activeScans.length > 0 ? (
            <div className="space-y-2">
              <div className="text-xs font-medium text-black/60">未完成的扫描</div>
              {activeScans.slice(0, 3).map(renderActiveScan)}
            </div>
          ) : null}
          <div className="space-y-3">
            <FormRow label="数据集" required error={errors.datasetId}>
              <Select<string>
                size="small"
                items={datasetNames}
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
                  aria-label="全部页面扫描完成后同步删除源端已移除的文件"
                  checked={deleteMissing}
                  onCheckedChange={(checked) => setDeleteMissing(checked === true)}
                />
                <span className="text-xs text-black/45">
                  全部页面扫描完成后，删除源端已不存在的文件
                </span>
              </div>
            </FormRow>
          </div>
        </div>
      )}
    </Modal>
  );
}
