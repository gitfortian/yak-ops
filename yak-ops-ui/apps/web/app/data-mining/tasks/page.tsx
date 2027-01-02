import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogTitle,
  Input,
  Pagination,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
  toast,
} from "@yak-ops/yak-ui";

import {
  deleteMiningTask,
  listMiningAlgorithms,
  listMiningTasks,
  runMiningTask,
  type MiningTask,
} from "@/service/data-mining";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

const STATUS_OPTIONS: Record<string, string> = {
  ALL: "全部状态",
  ENABLED: "启用",
  DISABLED: "停用",
};

export function DataMiningTaskListPage() {
  const navigate = useNavigate();
  const projectCode = requireActiveProjectCode();
  const queryClient = useQueryClient();
  const [searchParams, setSearchParams] = useSearchParams();
  const [deleteTarget, setDeleteTarget] = useState<MiningTask | null>(null);
  const keyword = searchParams.get("keyword") ?? "";
  const algorithmCode = searchParams.get("algorithmCode") ?? "";
  const status = searchParams.get("status") ?? "";
  const pageNo = Math.max(1, Number(searchParams.get("pageNo") ?? "1") || 1);
  const pageSize = Math.max(1, Number(searchParams.get("pageSize") ?? "20") || 20);
  const [keywordDraft, setKeywordDraft] = useState(keyword);

  useEffect(() => {
    setKeywordDraft(keyword);
  }, [keyword]);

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

  const algorithmsQuery = useQuery({
    queryKey: ["data-mining", projectCode, "algorithms"],
    queryFn: ({ signal }) => listMiningAlgorithms(signal),
  });
  const query = useQuery({
    queryKey: [
      "data-mining",
      projectCode,
      "tasks",
      keyword,
      algorithmCode,
      status,
      pageNo,
      pageSize,
    ],
    queryFn: ({ signal }) =>
      listMiningTasks(
        {
          keyword: keyword || undefined,
          algorithmCode: algorithmCode || undefined,
          status: status || undefined,
          pageNo,
          pageSize,
        },
        signal,
      ),
  });
  const runMutation = useMutation({
    mutationFn: (task: MiningTask) => runMiningTask(task.id),
    onSuccess: (execution) => {
      toast.success("挖掘任务已触发", { description: execution.executionNo });
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
    },
    onError: (error) => toast.error("触发运行失败", { description: String(error) }),
  });
  const deleteMutation = useMutation({
    mutationFn: (task: MiningTask) => deleteMiningTask(task.id),
    onSuccess: () => {
      setDeleteTarget(null);
      toast.success("任务已删除");
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
    },
    onError: (error) => toast.error("删除任务失败", { description: String(error) }),
  });

  const tasks = query.data?.totalList ?? [];
  const total = query.data?.total ?? 0;
  const algorithmItems = useMemo<Record<string, string>>(() => {
    const items: Record<string, string> = { ALL: "全部算法" };
    (algorithmsQuery.data ?? []).forEach((item) => {
      items[item.code] = item.name;
    });
    return items;
  }, [algorithmsQuery.data]);

  const applyKeyword = () => {
    updateQuery({ keyword: keywordDraft.trim(), pageNo: 1 });
  };

  return (
    <div className="flex h-full min-h-0 flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <div>
          <h1 className="text-lg font-semibold">挖掘任务</h1>
          <div className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            共 {total} 个任务，筛选与分页状态保存在 URL 中
          </div>
        </div>
        <div className="flex gap-2">
          <Button size="sm" variant="secondary" onClick={() => navigate("/data-mining/algorithms")}>
            算法目录
          </Button>
          <Button size="sm" variant="secondary" onClick={() => navigate("/data-mining/executions")}>
            执行记录
          </Button>
          <Button size="sm" variant="primary" onClick={() => navigate("/data-mining/tasks/new")}>
            新建任务
          </Button>
        </div>
      </div>

      <div className="mb-4 flex flex-wrap items-end gap-3 rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] p-3">
        <div className="flex min-w-[220px] flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">任务名称</span>
          <Input
            placeholder="搜索任务名称，回车查询"
            value={keywordDraft}
            onChange={(event) => setKeywordDraft(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter") applyKeyword();
            }}
          />
        </div>
        <div className="flex flex-col gap-1">
          <span className="text-[11px] text-[var(--yak-components-muted-text)]">算法</span>
          <Select<string>
            size="small"
            items={algorithmItems}
            value={algorithmCode || "ALL"}
            onValueChange={(next) =>
              updateQuery({ algorithmCode: next && next !== "ALL" ? next : "", pageNo: 1 })
            }
          >
            <SelectTrigger variant="outlined" className="w-44">
              <SelectValue placeholder="全部算法" />
            </SelectTrigger>
            <SelectContent>
              {Object.entries(algorithmItems).map(([value, label]) => (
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
        <Button size="sm" variant="secondary" onClick={applyKeyword}>
          查询
        </Button>
        <Button
          size="sm"
          variant="ghost"
          onClick={() => {
            setKeywordDraft("");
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
      {!query.isLoading && !query.isError && tasks.length === 0 && (
        <div className="rounded-sm border border-dashed border-[var(--yak-components-panel-border)] p-8 text-center text-sm text-[var(--yak-components-muted-text)]">
          暂无挖掘任务
        </div>
      )}
      <div className="space-y-2">
        {tasks.map((task) => (
          <div
            key={task.id}
            className="flex flex-wrap items-center justify-between gap-3 rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-4 py-3"
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="text-sm font-medium">{task.name}</span>
                <Badge tone={task.status === "ENABLED" ? "success" : "neutral"}>
                  {task.status}
                </Badge>
                <Badge tone="neutral">{task.algorithmName ?? task.algorithmCode}</Badge>
                <Badge tone="neutral">{task.engineType}</Badge>
              </div>
              <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
                {task.input?.table ? `输入 ${task.input.table}` : "未配置输入"}
                {task.output?.tables
                  ? ` · 输出 ${Object.entries(task.output.tables)
                      .map(([dataset, table]) => `${dataset}:${table}`)
                      .join("、")}`
                  : ""}
                {task.lastExecutionStatus ? ` · 最近执行：${task.lastExecutionStatus}` : ""}
              </div>
            </div>
            <div className="flex items-center gap-2 text-xs">
              {task.lastExecutionNo && (
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={() =>
                    navigate(
                      `/data-mining/executions/${encodeURIComponent(task.lastExecutionNo as string)}`,
                    )
                  }
                >
                  最近执行
                </Button>
              )}
              <Button
                size="sm"
                variant="secondary"
                onClick={() => navigate(`/data-mining/tasks/${task.id}/edit`)}
              >
                编辑
              </Button>
              <Button
                size="sm"
                variant="secondary"
                isDisabled={runMutation.isPending || task.status !== "ENABLED"}
                onClick={() => runMutation.mutate(task)}
              >
                运行
              </Button>
              <Button
                size="sm"
                variant="danger"
                isDisabled={deleteMutation.isPending}
                onClick={() => setDeleteTarget(task)}
              >
                删除
              </Button>
            </div>
          </div>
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

      <Dialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
      >
        <DialogContent>
          <DialogTitle>删除挖掘任务</DialogTitle>
          <DialogDescription>
            确认删除“{deleteTarget?.name}”？关联的隐藏工作流与调度将被同步清理，运行中任务无法删除。
          </DialogDescription>
          <div className="mt-5 flex justify-end gap-2">
            <Button size="sm" variant="secondary" onClick={() => setDeleteTarget(null)}>
              取消
            </Button>
            <Button
              size="sm"
              variant="danger"
              isPending={deleteMutation.isPending}
              onClick={() => deleteTarget && deleteMutation.mutate(deleteTarget)}
            >
              确认删除
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
