import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Badge,
  Button,
  CollapseSection,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
} from "@yak-ops/yak-ui";
import { Link } from "react-router-dom";

import { useWorkspace } from "@/hooks/use-workspace";
import { listMiningTasks } from "@/service/data-mining";
import type { WorkflowTaskRecord } from "@/service/workflow/definition";

import { LogicTaskEditor, type LogicTaskFormProps } from "../logic/shared/logic-task-editor";
import { useGenericLogicTaskRunConfig } from "../logic/shared/use-generic-logic-run-config";

function DataMiningTaskForm({
  params,
  onChange,
  disabled,
  projectCode,
}: LogicTaskFormProps & { projectCode: string }) {
  const rawTaskId = Number(params.miningTaskId);
  const miningTaskId =
    Number.isSafeInteger(rawTaskId) && rawTaskId > 0 ? rawTaskId : undefined;
  const tasksQuery = useQuery({
    queryKey: ["data-mining", projectCode, "workflow-node-tasks"],
    queryFn: ({ signal }) => listMiningTasks({ pageNo: 1, pageSize: 100 }, signal),
    enabled: Boolean(projectCode),
    staleTime: 30_000,
  });
  const tasks = tasksQuery.data?.totalList ?? [];
  const selected = tasks.find((task) => task.id === miningTaskId);
  const missing =
    Boolean(miningTaskId) &&
    !tasksQuery.isPending &&
    !tasksQuery.isError &&
    !selected;
  const items = Object.fromEntries(
    tasks.map((task) => [
      String(task.id),
      `${task.name}（${task.algorithmName ?? task.algorithmCode} · ${task.status}）`,
    ]),
  );

  return (
    <div className="space-y-3">
      <CollapseSection
        id="data-mining-task"
        title="挖掘任务"
        triggerClassName="!h-8 rounded-sm px-3"
        contentClassName="space-y-3 pt-3"
      >
        <div className="grid grid-cols-[148px_minmax(0,1fr)] items-center gap-3 max-md:grid-cols-1">
          <span className="text-xs text-[var(--yak-components-field-label)]">
            挖掘任务
            <span className="ml-1 text-[var(--yak-color-danger)]">*</span>
          </span>
          <div className="min-w-0 max-w-[760px]">
            <Select<string>
              size="small"
              items={items}
              value={miningTaskId ? String(miningTaskId) : ""}
              disabled={disabled || tasksQuery.isPending || tasksQuery.isError}
              onValueChange={(next) =>
                onChange({
                  ...params,
                  miningTaskId: next ? Number(next) : null,
                })
              }
            >
              <SelectTrigger variant="outlined" className="w-full">
                <SelectValue
                  placeholder={
                    tasksQuery.isPending
                      ? "正在加载挖掘任务..."
                      : tasksQuery.isError
                        ? "挖掘任务列表加载失败"
                        : "请选择挖掘任务"
                  }
                />
              </SelectTrigger>
              <SelectContent emptyContent="暂无挖掘任务">
                {tasks.map((task) => (
                  <SelectItem key={task.id} value={String(task.id)}>
                    <SelectItemText>
                      {task.name}（{task.algorithmName ?? task.algorithmCode} · {task.status}）
                    </SelectItemText>
                    <SelectItemIndicator />
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
        </div>

        {tasksQuery.isError ? (
          <Alert className="flex items-center justify-between gap-3">
            <span>挖掘任务列表加载失败，请刷新后重试。</span>
            <Button size="sm" variant="secondary" onClick={() => void tasksQuery.refetch()}>
              重试
            </Button>
          </Alert>
        ) : null}
        {missing ? (
          <Alert>当前节点引用的挖掘任务不存在或已被删除，请重新选择。</Alert>
        ) : null}
        {selected ? (
          <div className="overflow-hidden rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)]">
            <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[var(--yak-components-panel-border)] px-3 py-2.5">
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="text-[13px] font-medium">{selected.name}</span>
                  <Badge tone={selected.status === "ENABLED" ? "success" : "neutral"}>
                    {selected.status}
                  </Badge>
                  <Badge tone="neutral">{selected.algorithmName ?? selected.algorithmCode}</Badge>
                  <Badge tone="neutral">{selected.engineType}</Badge>
                </div>
                {selected.lastExecutionNo ? (
                  <div className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
                    最近执行：{selected.lastExecutionStatus ?? "-"} · {selected.lastExecutionNo}
                  </div>
                ) : null}
              </div>
              <div className="flex shrink-0 items-center gap-3">
                <Link
                  to={`/data-mining/tasks/${selected.id}/edit`}
                  target="_blank"
                  rel="noreferrer"
                  className="text-xs text-[var(--yak-color-primary)] hover:underline"
                >
                  查看任务
                </Link>
                {selected.lastExecutionNo ? (
                  <Link
                    to={`/data-mining/executions/${encodeURIComponent(selected.lastExecutionNo)}`}
                    target="_blank"
                    rel="noreferrer"
                    className="text-xs text-[var(--yak-color-primary)] hover:underline"
                  >
                    查看执行
                  </Link>
                ) : null}
              </div>
            </div>
            <div className="grid gap-x-6 gap-y-2 px-3 py-3 text-xs sm:grid-cols-2">
              <div>
                <div className="text-[11px] text-[var(--yak-components-muted-text)]">输入</div>
                <div className="mt-0.5 break-words">
                  {[
                    selected.input?.database,
                    selected.input?.schema,
                    selected.input?.table,
                  ]
                    .filter(Boolean)
                    .join(".") || "—"}
                </div>
              </div>
              <div>
                <div className="text-[11px] text-[var(--yak-components-muted-text)]">输出</div>
                <div className="mt-0.5 break-words">
                  {Object.entries(selected.output?.tables ?? {})
                    .map(([dataset, table]) => `${dataset}: ${table}`)
                    .join("、") || "—"}
                </div>
              </div>
              <div className="sm:col-span-2 text-[11px] text-[var(--yak-components-muted-text)]">
                节点仅保存 miningTaskId，运行时由 Master 冻结任务快照并创建执行记录。
              </div>
            </div>
          </div>
        ) : null}
        <div className="text-xs">
          <Link
            to="/data-mining/tasks/new"
            target="_blank"
            rel="noreferrer"
            className="text-[var(--yak-color-primary)] hover:underline"
          >
            新建挖掘任务
          </Link>
        </div>
      </CollapseSection>
    </div>
  );
}

export function DataMiningTaskEditor({
  workflowCode,
  task,
  taskName,
  readOnly,
  onApplyTask,
  onDirtyChange,
  onBackToWorkflow,
}: {
  workflowCode: number;
  task: WorkflowTaskRecord;
  taskName: string;
  readOnly: boolean;
  onApplyTask: (task: WorkflowTaskRecord) => boolean;
  onDirtyChange: (dirty: boolean) => void;
  onBackToWorkflow: () => void;
}) {
  const { currentWorkspace } = useWorkspace();
  const projectCode = currentWorkspace?.id ?? "";
  const runConfig = useGenericLogicTaskRunConfig(task, readOnly);
  const tasksQuery = useQuery({
    queryKey: ["data-mining", projectCode, "workflow-node-tasks"],
    queryFn: ({ signal }) => listMiningTasks({ pageNo: 1, pageSize: 100 }, signal),
    enabled: Boolean(projectCode),
    staleTime: 30_000,
  });

  return (
    <LogicTaskEditor
      workflowCode={workflowCode}
      task={task}
      taskName={taskName}
      taskType="DATA_MINING"
      readOnly={readOnly}
      runConfig={runConfig}
      onApplyTask={onApplyTask}
      onDirtyChange={onDirtyChange}
      onBackToWorkflow={onBackToWorkflow}
      validateParams={(params) => {
        const miningTaskId = Number(params.miningTaskId);
        if (!Number.isSafeInteger(miningTaskId) || miningTaskId <= 0) {
          return "请选择一个挖掘任务";
        }
        if (tasksQuery.isSuccess && !tasksQuery.isFetching) {
          const selected = (tasksQuery.data?.totalList ?? []).find(
            (item) => item.id === miningTaskId,
          );
          if (!selected) {
            return "所选挖掘任务不存在或已被删除，请重新选择";
          }
          if (selected.status !== "ENABLED") {
            return "所选挖掘任务已停用，无法作为工作流节点运行";
          }
        }
        return null;
      }}
    >
      {(formProps) => <DataMiningTaskForm {...formProps} projectCode={projectCode} />}
    </LogicTaskEditor>
  );
}
