import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router-dom";

import {
  createMiningTask,
  getMiningSchedule,
  getMiningTask,
  listMiningAlgorithms,
  runMiningTask,
  saveMiningSchedule,
  updateMiningTask,
  validateMiningTask,
  type MiningAlgorithm,
  type MiningTaskPayload,
  type MiningValidateResult,
} from "@/service/data-mining";
import { sessionTimeZone, toApiDateTime, wallTime } from "@/utils/time";
import {
  listDataSourceColumns,
  listDataSourceDatabases,
  listDataSources,
  listDataSourceTables,
} from "@/service/datasource";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

type FormState = {
  name: string;
  algorithmCode: string;
  datasourceId: string;
  database: string;
  schema: string;
  table: string;
  whereClause: string;
  roles: Record<string, string>;
  params: Record<string, string>;
  outputDatasourceId: string;
  outputDatabase: string;
  outputSchema: string;
  outputTables: Record<string, string>;
  writeMode: string;
};

const emptyForm: FormState = {
  name: "",
  algorithmCode: "",
  datasourceId: "",
  database: "",
  schema: "",
  table: "",
  whereClause: "",
  roles: {},
  params: {},
  outputDatasourceId: "",
  outputDatabase: "",
  outputSchema: "",
  outputTables: {},
  writeMode: "OVERWRITE",
};

type ScheduleFormState = {
  crontab: string;
  timezoneId: string;
  startTime: string;
  endTime: string;
  missedFirePolicy: string;
  enabled: boolean;
};

function defaultScheduleForm(): ScheduleFormState {
  return {
    crontab: "0 0 3 * * ? *",
    timezoneId: sessionTimeZone(),
    startTime: `${wallTime(new Date()).toString().slice(0, 16)}:00`,
    endTime: "2099-12-31T23:59:00",
    missedFirePolicy: "FIRE_ALL_MISSED",
    enabled: true,
  };
}

function scheduleInput(value?: string | null) {
  if (!value) {
    return "";
  }
  return value.replace(" ", "T").slice(0, 19);
}

function splitColumns(value: string) {
  return value
    .split(",")
    .map((item) => item.trim())
    .filter(Boolean);
}

function toPayload(form: FormState): MiningTaskPayload {
  const fieldRoles: Record<string, string[]> = {};
  Object.entries(form.roles).forEach(([role, columns]) => {
    fieldRoles[role] = splitColumns(columns);
  });
  const params: Record<string, unknown> = {};
  Object.entries(form.params).forEach(([key, value]) => {
    if (value !== "") {
      params[key] = value;
    }
  });
  return {
    name: form.name,
    algorithmCode: form.algorithmCode,
    engineType: "PYTHON",
    input: {
      datasourceId: form.datasourceId ? Number(form.datasourceId) : undefined,
      database: form.database || undefined,
      schema: form.schema || undefined,
      table: form.table || undefined,
      whereClause: form.whereClause || undefined,
      fieldRoles,
    },
    params,
    output: {
      datasourceId: form.outputDatasourceId ? Number(form.outputDatasourceId) : undefined,
      database: form.outputDatabase || undefined,
      schema: form.outputSchema || undefined,
      tables: Object.fromEntries(
        Object.entries(form.outputTables)
          .map(([dataset, table]) => [dataset, table.trim()])
          .filter(([, table]) => Boolean(table)),
      ),
      writeMode: form.writeMode,
    },
  };
}

export function DataMiningTaskEditorPage() {
  const navigate = useNavigate();
  const params = useParams();
  const [search] = useSearchParams();
  const queryClient = useQueryClient();
  const projectCode = requireActiveProjectCode();
  const editingId = params.id ? Number(params.id) : undefined;
  const [form, setForm] = useState<FormState>(() => ({
    ...emptyForm,
    algorithmCode: search.get("algorithm") ?? "",
  }));
  const [revision, setRevision] = useState<number | undefined>();
  const [validation, setValidation] = useState<MiningValidateResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [scheduleForm, setScheduleForm] = useState<ScheduleFormState>(() => defaultScheduleForm());

  const algorithmsQuery = useQuery({
    queryKey: ["data-mining", projectCode, "algorithms"],
    queryFn: ({ signal }) => listMiningAlgorithms(signal),
  });
  const datasourcesQuery = useQuery({
    queryKey: ["data-mining", projectCode, "datasources"],
    queryFn: ({ signal }) => listDataSources({ pageNo: 1, pageSize: 100 }, signal),
  });
  const inputDatasourceId = form.datasourceId || undefined;
  const databasesQuery = useQuery({
    queryKey: ["data-mining", projectCode, "databases", inputDatasourceId],
    queryFn: () => listDataSourceDatabases(inputDatasourceId as string),
    enabled: Boolean(inputDatasourceId),
  });
  const tablesQuery = useQuery({
    queryKey: ["data-mining", projectCode, "tables", inputDatasourceId, form.database, form.schema],
    queryFn: ({ signal }) =>
      listDataSourceTables(
        inputDatasourceId as string,
        { database: form.database, schema: form.schema || undefined, limit: 200 },
        signal,
      ),
    enabled: Boolean(inputDatasourceId) && Boolean(form.database),
  });
  const columnsQuery = useQuery({
    queryKey: [
      "data-mining",
      projectCode,
      "columns",
      inputDatasourceId,
      form.database,
      form.schema,
      form.table,
    ],
    queryFn: ({ signal }) =>
      listDataSourceColumns(
        inputDatasourceId as string,
        { database: form.database, schema: form.schema || undefined, table: form.table },
        signal,
      ),
    enabled: Boolean(inputDatasourceId) && Boolean(form.database) && Boolean(form.table),
  });
  const taskQuery = useQuery({
    queryKey: ["data-mining", projectCode, "task", editingId],
    queryFn: ({ signal }) => getMiningTask(editingId as number, signal),
    enabled: Boolean(editingId),
  });
  const scheduleQuery = useQuery({
    queryKey: ["data-mining", projectCode, "schedule", editingId],
    queryFn: ({ signal }) => getMiningSchedule(editingId as number, signal),
    enabled: Boolean(editingId),
  });

  useEffect(() => {
    if (!editingId || !scheduleQuery.isSuccess) {
      return;
    }
    const schedule = scheduleQuery.data;
    if (!schedule) {
      setScheduleForm(defaultScheduleForm());
      return;
    }
    setScheduleForm({
      crontab: schedule.crontab ?? "",
      timezoneId: schedule.timezoneId || sessionTimeZone(),
      startTime: scheduleInput(schedule.startTime),
      endTime: scheduleInput(schedule.endTime),
      missedFirePolicy: schedule.missedFirePolicy ?? "FIRE_ALL_MISSED",
      enabled: schedule.releaseState === "ONLINE",
    });
  }, [editingId, scheduleQuery.data, scheduleQuery.isSuccess]);

  const algorithms = algorithmsQuery.data ?? [];

  useEffect(() => {
    if (!taskQuery.data || revision !== undefined) {
      return;
    }
    const task = taskQuery.data;
    const roleValues: Record<string, string> = {};
    Object.entries(task.input?.fieldRoles ?? {}).forEach(([role, columns]) => {
      roleValues[role] = columns.join(",");
    });
    const paramValues: Record<string, string> = {};
    Object.entries(task.params ?? {}).forEach(([key, value]) => {
      paramValues[key] = value === null || value === undefined ? "" : String(value);
    });
    const outputTables: Record<string, string> = { ...(task.output?.tables ?? {}) };
    if (Object.keys(outputTables).length === 0 && task.output?.table) {
      const descriptor = algorithms.find((item) => item.code === task.algorithmCode);
      if (!descriptor) {
        return;
      }
      descriptor.outputs.forEach((contract) => {
        outputTables[contract.dataset] = `${task.output?.table}${contract.defaultTableSuffix ?? ""}`;
      });
    }
    setRevision(task.revision);
    setForm({
      name: task.name,
      algorithmCode: task.algorithmCode,
      datasourceId: task.input?.datasourceId ? String(task.input.datasourceId) : "",
      database: task.input?.database ?? "",
      schema: task.input?.schema ?? "",
      table: task.input?.table ?? "",
      whereClause: task.input?.whereClause ?? "",
      roles: roleValues,
      params: paramValues,
      outputDatasourceId: task.output?.datasourceId ? String(task.output.datasourceId) : "",
      outputDatabase: task.output?.database ?? "",
      outputSchema: task.output?.schema ?? "",
      outputTables,
      writeMode: task.output?.writeMode ?? "OVERWRITE",
    });
  }, [taskQuery.data, revision, algorithms]);
  const datasources = datasourcesQuery.data?.totalList ?? [];
  const datasourceOptions = datasources.filter((item) => item.id !== undefined);
  const databases = databasesQuery.data ?? [];
  const tables = tablesQuery.data ?? [];
  const columns = columnsQuery.data ?? [];
  const algorithm = useMemo<MiningAlgorithm | undefined>(
    () => algorithms.find((item) => item.code === form.algorithmCode),
    [algorithms, form.algorithmCode],
  );

  const saveMutation = useMutation({
    mutationFn: async (runAfterSave: boolean) => {
      const payload = toPayload(form);
      const saved = editingId
        ? await updateMiningTask(editingId, { ...payload, expectedRevision: revision })
        : await createMiningTask(payload);
      const execution = runAfterSave ? await runMiningTask(saved.id) : undefined;
      return { saved, execution };
    },
    onSuccess: ({ saved, execution }) => {
      queryClient.invalidateQueries({ queryKey: ["data-mining"] });
      if (execution?.executionNo) {
        navigate(`/data-mining/executions/${encodeURIComponent(execution.executionNo)}`);
      } else if (!editingId) {
        navigate(`/data-mining/tasks/${saved.id}/edit`);
      }
    },
    onError: (mutationError) => setError(String(mutationError)),
  });

  const validateMutation = useMutation({
    mutationFn: () => validateMiningTask(toPayload(form)),
    onSuccess: (result) => {
      setValidation(result);
      setError(null);
    },
    onError: (mutationError) => setError(String(mutationError)),
  });

  const scheduleMutation = useMutation({
    mutationFn: () => {
      if (!editingId) {
        throw new Error("请先保存任务");
      }
      return saveMiningSchedule(
        editingId,
        {
          startTime: toApiDateTime(scheduleForm.startTime),
          endTime: toApiDateTime(scheduleForm.endTime),
          timezoneId: scheduleForm.timezoneId.trim() || sessionTimeZone(),
          crontab: scheduleForm.crontab.trim(),
          missedFirePolicy: scheduleForm.missedFirePolicy,
        },
        scheduleForm.enabled,
      );
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["data-mining", projectCode, "schedule", editingId] });
      queryClient.invalidateQueries({ queryKey: ["data-mining", projectCode, "tasks"] });
      setError(null);
    },
    onError: (mutationError) => setError(String(mutationError)),
  });

  const updateField = (patch: Partial<FormState>) =>
    setForm((current) => ({ ...current, ...patch }));

  return (
    <div className="flex h-full flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <h1 className="text-lg font-semibold">{editingId ? "编辑挖掘任务" : "新建挖掘任务"}</h1>
        <button
          className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs"
          type="button"
          onClick={() => navigate("/data-mining/tasks")}
        >
          返回列表
        </button>
      </div>

      <div className="max-w-4xl space-y-4">
        <div className="grid grid-cols-[104px_1fr] items-center gap-3 text-xs">
          <label>任务名称</label>
          <input
            className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
            value={form.name}
            onChange={(event) => updateField({ name: event.target.value })}
          />
          <label>算法</label>
          <select
            className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
            value={form.algorithmCode}
            onChange={(event) =>
              updateField({
                algorithmCode: event.target.value,
                roles: {},
                params: {},
                outputTables: {},
              })
            }
          >
            <option value="">请选择算法</option>
            {algorithms.map((item) => (
              <option key={item.code} value={item.code}>
                {item.name}
              </option>
            ))}
          </select>
        </div>

        {algorithm && (
          <>
            <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
              <div className="mb-2 text-sm font-medium">输入配置</div>
              <div className="grid grid-cols-[104px_1fr] items-center gap-3 text-xs">
                <label>数据源</label>
                <select
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  value={form.datasourceId}
                  onChange={(event) =>
                    updateField({
                      datasourceId: event.target.value,
                      database: "",
                      schema: "",
                      table: "",
                    })
                  }
                >
                  <option value="">请选择数据源</option>
                  {datasourceOptions.map((item) => (
                    <option key={item.id} value={String(item.id)}>
                      {item.name}（{item.dbType} · ID {item.id}）
                    </option>
                  ))}
                </select>
                <label>库/模式</label>
                <div className="flex gap-2">
                  <input
                    className="min-w-0 flex-1 rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                    list="mining-database-options"
                    placeholder="数据库"
                    value={form.database}
                    onChange={(event) => updateField({ database: event.target.value })}
                  />
                  <input
                    className="w-40 rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                    placeholder="模式（可选）"
                    value={form.schema}
                    onChange={(event) => updateField({ schema: event.target.value })}
                  />
                </div>
                <label>表名</label>
                <input
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  list="mining-table-options"
                  value={form.table}
                  onChange={(event) => {
                    const nextTable = event.target.value;
                    const matched = tables.find((item) => item.name === nextTable);
                    updateField({
                      table: nextTable,
                      database: matched?.database ?? form.database,
                      schema: matched?.schema ?? form.schema,
                    });
                  }}
                />
                <label>过滤条件</label>
                <input
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  placeholder="可选，例如 status = 'PAID'"
                  value={form.whereClause}
                  onChange={(event) => updateField({ whereClause: event.target.value })}
                />
                {algorithm.fieldRoles.map((role) => (
                  <div key={role.name} className="contents">
                    <label>
                      {role.label}
                      {role.required ? "*" : ""}
                    </label>
                    <input
                      className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                      list="mining-column-options"
                      placeholder={role.multiple ? "多列用逗号分隔" : "选择一列"}
                      value={form.roles[role.name] ?? ""}
                      onChange={(event) =>
                        updateField({ roles: { ...form.roles, [role.name]: event.target.value } })
                      }
                    />
                  </div>
                ))}
              </div>
            </div>

            <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
              <div className="mb-2 text-sm font-medium">算法参数</div>
              <div className="grid grid-cols-[104px_1fr] items-center gap-3 text-xs">
                {algorithm.params.map((param) => (
                  <div key={param.name} className="contents">
                    <label>
                      {param.label}
                      {param.required ? "*" : ""}
                    </label>
                    {param.type === "BOOLEAN" ? (
                      <select
                        className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                        value={form.params[param.name] ?? ""}
                        onChange={(event) =>
                          updateField({
                            params: { ...form.params, [param.name]: event.target.value },
                          })
                        }
                      >
                        <option value="">默认（{String(param.defaultValue ?? true)}）</option>
                        <option value="true">true</option>
                        <option value="false">false</option>
                      </select>
                    ) : param.type === "ENUM" ? (
                      <select
                        className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                        value={form.params[param.name] ?? ""}
                        onChange={(event) =>
                          updateField({
                            params: { ...form.params, [param.name]: event.target.value },
                          })
                        }
                      >
                        <option value="">默认（{String(param.defaultValue ?? "")}）</option>
                        {(param.options ?? []).map((option) => (
                          <option key={option.value} value={option.value}>
                            {option.label}
                          </option>
                        ))}
                      </select>
                    ) : (
                      <input
                        className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                        placeholder={
                          param.defaultValue !== undefined && param.defaultValue !== null
                            ? `默认 ${String(param.defaultValue)}`
                            : (param.description ?? "")
                        }
                        value={form.params[param.name] ?? ""}
                        onChange={(event) =>
                          updateField({
                            params: { ...form.params, [param.name]: event.target.value },
                          })
                        }
                      />
                    )}
                  </div>
                ))}
              </div>
            </div>

            <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
              <div className="mb-2 text-sm font-medium">输出配置</div>
              <div className="grid grid-cols-[104px_1fr] items-center gap-3 text-xs">
                <label>数据源</label>
                <select
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  value={form.outputDatasourceId}
                  onChange={(event) => updateField({ outputDatasourceId: event.target.value })}
                >
                  <option value="">请选择数据源</option>
                  {datasourceOptions.map((item) => (
                    <option key={item.id} value={String(item.id)}>
                      {item.name}（{item.dbType} · ID {item.id}）
                    </option>
                  ))}
                </select>
                <label>库名</label>
                <input
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  value={form.outputDatabase}
                  onChange={(event) => updateField({ outputDatabase: event.target.value })}
                />
                <label>模式</label>
                <input
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  value={form.outputSchema}
                  onChange={(event) => updateField({ outputSchema: event.target.value })}
                />
                <label>写入模式</label>
                <select
                  className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                  value={form.writeMode}
                  onChange={(event) => updateField({ writeMode: event.target.value })}
                >
                  <option value="OVERWRITE">OVERWRITE</option>
                  <option value="APPEND">APPEND</option>
                </select>
                {algorithm.outputs.map((contract) => (
                  <div key={contract.dataset} className="contents">
                    <label>
                      {contract.label}表（{contract.dataset}）*
                    </label>
                    <input
                      className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                      placeholder={
                        contract.defaultTableSuffix
                          ? `目标表名，例如 result${contract.defaultTableSuffix}`
                          : "目标结果表名（不存在时自动建表）"
                      }
                      value={form.outputTables[contract.dataset] ?? ""}
                      onChange={(event) =>
                        updateField({
                          outputTables: {
                            ...form.outputTables,
                            [contract.dataset]: event.target.value,
                          },
                        })
                      }
                    />
                  </div>
                ))}
                <div className="col-start-2 space-y-1 text-[var(--yak-components-muted-text)]">
                  {algorithm.outputs.map((contract) => (
                    <div key={contract.dataset}>
                      {contract.dataset} 输出列：
                      {contract.columns
                        .map((column) => `${column.name} ${column.dataType}`)
                        .join("、")}
                      {["RESULT", "RULES", "ITEMSETS"].includes(contract.dataset)
                        ? "（含输入主键列，以实际结果为准）"
                        : ""}
                    </div>
                  ))}
                </div>
              </div>
            </div>
          </>
        )}

        <datalist id="mining-database-options">
          {databases.map((database) => (
            <option key={database} value={database} />
          ))}
        </datalist>
        <datalist id="mining-table-options">
          {tables.map((table) => (
            <option
              key={`${table.database ?? ""}.${table.schema ?? ""}.${table.name}`}
              value={table.name}
            />
          ))}
        </datalist>
        <datalist id="mining-column-options">
          {columns.map((column) => (
            <option key={column.name} value={column.name} />
          ))}
        </datalist>

        {validation && (
          <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3 text-xs">
            <div className={validation.valid ? "text-green-600" : "text-red-600"}>
              {validation.valid ? "校验通过" : "校验未通过"}
            </div>
            {validation.errors.length > 0 && (
              <ul className="mt-1 list-disc pl-5 text-red-600">
                {validation.errors.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            )}
            {validation.warnings.length > 0 && (
              <ul className="mt-1 list-disc pl-5 text-orange-600">
                {validation.warnings.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            )}
            {validation.estimatedRows !== undefined && (
              <div className="mt-2 text-[var(--yak-components-muted-text)]">
                估算行数：{validation.estimatedRows}
                {validation.estimateTruncated ? "+" : ""}，预计内存：
                {validation.estimatedMemoryMb ?? "-"}MB
                {validation.recommendedEngine ? `，推荐引擎：${validation.recommendedEngine}` : ""}
                {validation.reason ? `（${validation.reason}）` : ""}
              </div>
            )}
          </div>
        )}

        {error && <div className="text-xs text-red-600">{error}</div>}

        <div className="flex gap-2">
          <button
            className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs disabled:opacity-50"
            disabled={!algorithm || validateMutation.isPending}
            type="button"
            onClick={() => validateMutation.mutate()}
          >
            校验与估算
          </button>
          <button
            className="rounded-sm bg-[var(--yak-color-primary)] px-3 py-1.5 text-xs text-white disabled:opacity-50"
            disabled={!algorithm || !form.name.trim() || saveMutation.isPending}
            type="button"
            onClick={() => saveMutation.mutate(false)}
          >
            {saveMutation.isPending ? "保存中..." : editingId ? "保存" : "保存并继续配置"}
          </button>
          <button
            className="rounded-sm border border-[var(--yak-color-primary)] px-3 py-1.5 text-xs text-[var(--yak-color-primary)] disabled:opacity-50"
            disabled={!algorithm || !form.name.trim() || saveMutation.isPending}
            type="button"
            onClick={() => saveMutation.mutate(true)}
          >
            保存并运行
          </button>
        </div>

        {editingId && (
          <div className="rounded-sm border border-[var(--yak-components-panel-border)] p-3">
            <div className="mb-2 flex items-center justify-between">
              <div className="text-sm font-medium">定时调度</div>
              <div className="text-[11px] text-[var(--yak-components-muted-text)]">
                {scheduleQuery.data
                  ? scheduleQuery.data.releaseState === "ONLINE"
                    ? "调度已上线"
                    : "调度已下线"
                  : "尚未配置调度"}
              </div>
            </div>
            <div className="grid grid-cols-[104px_1fr] items-center gap-3 text-xs">
              <label>Cron 表达式</label>
              <input
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                placeholder="0 0 3 * * ? *"
                value={scheduleForm.crontab}
                onChange={(event) =>
                  setScheduleForm((current) => ({ ...current, crontab: event.target.value }))
                }
              />
              <label>时区</label>
              <input
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                placeholder="Asia/Shanghai"
                value={scheduleForm.timezoneId}
                onChange={(event) =>
                  setScheduleForm((current) => ({ ...current, timezoneId: event.target.value }))
                }
              />
              <label>开始时间</label>
              <input
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                type="datetime-local"
                step={1}
                value={scheduleForm.startTime}
                onChange={(event) =>
                  setScheduleForm((current) => ({ ...current, startTime: event.target.value }))
                }
              />
              <label>结束时间</label>
              <input
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                type="datetime-local"
                step={1}
                value={scheduleForm.endTime}
                onChange={(event) =>
                  setScheduleForm((current) => ({ ...current, endTime: event.target.value }))
                }
              />
              <label>错过触发策略</label>
              <select
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                value={scheduleForm.missedFirePolicy}
                onChange={(event) =>
                  setScheduleForm((current) => ({
                    ...current,
                    missedFirePolicy: event.target.value,
                  }))
                }
              >
                <option value="FIRE_ALL_MISSED">FIRE_ALL_MISSED</option>
                <option value="SKIP_MISSED">SKIP_MISSED</option>
                <option value="FIRE_ONCE_NOW">FIRE_ONCE_NOW</option>
              </select>
              <label>启用调度</label>
              <select
                className="rounded-sm border border-[var(--yak-components-control-border)] bg-transparent px-2 py-1.5"
                value={scheduleForm.enabled ? "true" : "false"}
                onChange={(event) =>
                  setScheduleForm((current) => ({
                    ...current,
                    enabled: event.target.value === "true",
                  }))
                }
              >
                <option value="true">是（保存后上线）</option>
                <option value="false">否（保存为下线）</option>
              </select>
            </div>
            <div className="mt-3">
              <button
                className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs disabled:opacity-50"
                disabled={
                  !scheduleForm.crontab.trim() ||
                  !scheduleForm.startTime ||
                  !scheduleForm.endTime ||
                  scheduleMutation.isPending
                }
                type="button"
                onClick={() => scheduleMutation.mutate()}
              >
                {scheduleMutation.isPending ? "保存中..." : "保存调度"}
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
