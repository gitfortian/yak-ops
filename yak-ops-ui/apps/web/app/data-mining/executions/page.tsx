import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import {
  Badge,
  Button,
  Input,
  Pagination,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
} from "@yak-ops/yak-ui";

import { listMiningExecutions, type MiningExecution } from "@/service/data-mining";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

const STATUS_OPTIONS: Record<string, string> = {
  ALL: "全部状态",
  PENDING: "等待中",
  RUNNING: "运行中",
  SUCCESS: "成功",
  FAILED: "失败",
  CANCELED: "已取消",
};

const ALGORITHM_OPTIONS: Record<string, string> = {
  ALL: "全部算法",
  KMEANS: "K-Means 聚类",
  APRIORI: "Apriori 关联规则",
  LINEAR_REGRESSION: "线性回归",
  DECISION_TREE: "决策树分类",
  ISOLATION_FOREST: "孤立森林异常检测",
};

function statusTone(status: string) {
  if (status === "SUCCESS") return "success" as const;
  if (status === "FAILED") return "danger" as const;
  if (status === "RUNNING" || status === "PENDING") return "warning" as const;
  return "neutral" as const;
}

function normalizeDateTimeInput(value: string) {
  if (!value) return undefined;
  const normalized = value.replace(" ", "T");
  return normalized.length === 16 ? `${normalized}:00` : normalized;
}

export function DataMiningExecutionListPage() {
  const projectCode = requireActiveProjectCode();
  const [searchParams, setSearchParams] = useSearchParams();
  const algorithmCode = searchParams.get("algorithmCode") ?? "";
  const status = searchParams.get("status") ?? "";
  const startTime = searchParams.get("startTime") ?? "";
  const endTime = searchParams.get("endTime") ?? "";
  const pageNo = Math.max(1, Number(searchParams.get("pageNo") ?? "1") || 1);
  const pageSize = Math.max(1, Number(searchParams.get("pageSize") ?? "20") || 20);
  const [startDraft, setStartDraft] = useState(startTime);
  const [endDraft, setEndDraft] = useState(endTime);

  useEffect(() => {
    setStartDraft(startTime);
    setEndDraft(endTime);
  }, [startTime, endTime]);

  const updateQuery = (patch: Record<string, string | number | undefined>) => {
    const next = new URLSearchParams(searchParams);
    Object.entries(patch).forEach(([key, value]) => {
      if (value === undefined || value === "") {
        next.delete(key);
      } else {
        next.set(key, String(value));
      }
    });
    setSearchParams(next, { replace: true });
  };

  const query = useQuery({
    queryKey: [
      "data-mining",
      projectCode,
      "executions",
      algorithmCode,
      status,
      startTime,
      endTime,
      pageNo,
      pageSize,
    ],
    queryFn: ({ signal }) =>
      listMiningExecutions(
        {
          algorithmCode: algorithmCode || undefined,
          status: status || undefined,
          startTime: normalizeDateTimeInput(startTime),
          endTime: normalizeDateTimeInput(endTime),
          pageNo,
          pageSize,
        },
        signal,
      ),
  });
  const executions: MiningExecution[] = query.data?.totalList ?? [];
  const total = query.data?.total ?? 0;

  const applyTimeRange = () => {
    updateQuery({
      startTime: normalizeDateTimeInput(startDraft) ?? "",
      endTime: normalizeDateTimeInput(endDraft) ?? "",
      pageNo: 1,
    });
  };

  return (
    <div className="flex h-full min-h-0 flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <div>
          <h1 className="text-lg font-semibold">挖掘执行记录</h1>
          <div className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            共 {total} 条执行，筛选与分页状态保存在 URL 中
          </div>
        </div>
        <Link to="/data-mining/tasks">
          <Button size="sm" variant="secondary">
            任务列表
          </Button>
        </Link>
      </div>

      <div className="mb-4 flex flex-wrap items-end gap-3 rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] p-3">
        <div className="flex flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">算法</span>
          <Select<string>
            size="small"
            items={ALGORITHM_OPTIONS}
            value={algorithmCode || "ALL"}
            onValueChange={(next) =>
              updateQuery({ algorithmCode: next && next !== "ALL" ? next : "", pageNo: 1 })
            }
          >
            <SelectTrigger variant="outlined" className="w-44">
              <SelectValue placeholder="全部算法" />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(ALGORITHM_OPTIONS).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
        <div className="flex flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">状态</span>
          <Select<string>
            size="small"
            items={STATUS_OPTIONS}
            value={status || "ALL"}
            onValueChange={(next) =>
              updateQuery({ status: next && next !== "ALL" ? next : "", pageNo: 1 })
            }
          >
            <SelectTrigger variant="outlined" className="w-32">
              <SelectValue placeholder="全部状态" />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(STATUS_OPTIONS).map(([value, label]) => (
                <SelectItem key={value} value={value}>
                  <SelectItemText>{label}</SelectItemText>
                  <SelectItemIndicator />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
        <div className="flex flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">开始时间</span>
          <Input
            type="datetime-local"
            step={1}
            value={startDraft}
            onChange={(event) => setStartDraft(event.target.value)}
          />
        </div>
        <div className="flex flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">结束时间</span>
          <Input
            type="datetime-local"
            step={1}
            value={endDraft}
            onChange={(event) => setEndDraft(event.target.value)}
          />
        </div>
        <Button size="sm" variant="secondary" onClick={applyTimeRange}>
          查询
        </Button>
        <Button
          size="sm"
          variant="ghost"
          onClick={() => {
            setStartDraft("");
            setEndDraft("");
            setSearchParams(new URLSearchParams(), { replace: true });
          }}
        >
          重置
        </Button>
      </div>

      {query.isLoading && <div className="text-sm">加载中...</div>}
      {query.isError && (
        <div className="rounded-sm border border-red-300 p-3 text-xs text-red-600">
          加载失败：{String(query.error)}
        </div>
      )}
      {!query.isLoading && !query.isError && executions.length === 0 && (
        <div className="rounded-sm border border-dashed border-[var(--yak-components-panel-border)] p-8 text-center text-sm text-[var(--yak-components-muted-text)]">
          暂无执行记录
        </div>
      )}
      <div className="space-y-2">
        {executions.map((execution) => (
          <Link
            key={execution.executionNo}
            className="flex items-center justify-between gap-3 rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-4 py-3 text-xs hover:border-[var(--yak-color-primary)]"
            to={`/data-mining/executions/${encodeURIComponent(execution.executionNo)}`}
          >
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-sm font-medium">{execution.taskName}</span>
                <Badge tone={statusTone(execution.status)}>{execution.status}</Badge>
                {execution.triggerType ? (
                  <Badge tone="neutral">{execution.triggerType}</Badge>
                ) : null}
              </div>
              <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
                {execution.executionNo} · {execution.algorithmCode} · {execution.engineType}
                {execution.engineVersion ? ` ${execution.engineVersion}` : ""}
                {execution.operatorName ? ` · ${execution.operatorName}` : ""}
              </div>
            </div>
            <div className="shrink-0 text-right">
              <div className="text-[11px] text-[var(--yak-components-muted-text)]">
                {execution.durationMs !== undefined && execution.durationMs !== null
                  ? `${execution.durationMs} ms`
                  : "-"}
                {execution.inputRows !== undefined ? ` · 输入 ${execution.inputRows}` : ""}
                {execution.outputRows !== undefined ? ` · 输出 ${execution.outputRows}` : ""}
              </div>
              {execution.errorCode ? (
                <div className="mt-1 text-[11px] text-red-600">{execution.errorCode}</div>
              ) : null}
            </div>
          </Link>
        ))}
      </div>

      {total > 0 && (
        <div className="mt-4 flex items-center justify-between border-t border-[var(--yak-components-panel-border)] pt-3">
          <Pagination
            page={pageNo}
            pageSize={pageSize}
            total={total}
            pageSizeOptions={[10, 20, 50]}
            pageSizeLabel="每页"
            showSizeChanger
            disabled={query.isFetching}
            renderTotal={(count, [start, end]) => `显示 ${start}-${end} 条，共 ${count} 条`}
            onChange={(nextPage, nextSize) =>
              updateQuery({ pageNo: nextPage, pageSize: nextSize })
            }
          />
        </div>
      )}
    </div>
  );
}
