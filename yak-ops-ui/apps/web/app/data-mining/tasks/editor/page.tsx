import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router-dom";
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  CronSchedulerPicker,
  Field,
  FieldDescription,
  FieldLabel,
  Input,
} from "@yak-ops/yak-ui";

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
import { listDataSources } from "@/service/datasource";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";
import { sessionTimeZone, toApiDateTime, wallTime } from "@/utils/time";

import { MiningDateTimePicker, MiningSelect } from "../../components/mining-controls";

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

const FIELD_CLASS = "grid grid-cols-[120px_minmax(0,1fr)] items-center !gap-3";

const TIME_ZONES = [
  "Asia/Shanghai",
  "Asia/Hong_Kong",
  "Asia/Taipei",
  "Asia/Tokyo",
  "Asia/Seoul",
  "Asia/Singapore",
  "UTC",
  "Europe/London",
  "America/New_York",
  "America/Los_Angeles",
];

const MISSED_FIRE_POLICY_OPTIONS: Record<string, string> = {
  FIRE_ALL_MISSED: "补跑全部错过的触发",
  SKIP_MISSED: "跳过错过的触发",
  FIRE_ONCE_NOW: "恢复后补跑一次",
};

const ENABLED_OPTIONS: Record<string, string> = {
  true: "是（保存后上线）",
  false: "否（保存为下线）",
};

const WRITE_MODE_OPTIONS: Record<string, string> = {
  OVERWRITE: "OVERWRITE",
  APPEND: "APPEND",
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
    const outputTables: Record<string, string> = Object.assign({}, task.output?.tables);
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

  const datasourceOptions = useMemo<Record<string, string>>(() => {
    const options: Record<string, string> = {};
    (datasourcesQuery.data?.totalList ?? []).forEach((item) => {
      if (item.id !== undefined) {
        options[String(item.id)] = `${item.name}（${item.dbType} · ID ${item.id}）`;
      }
    });
    return options;
  }, [datasourcesQuery.data]);

  const algorithmOptions = useMemo<Record<string, string>>(() => {
    const options: Record<string, string> = {};
    algorithms.forEach((item) => {
      options[item.code] = item.name;
    });
    return options;
  }, [algorithms]);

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

  const timezoneOptions = useMemo<Record<string, string>>(() => {
    const options: Record<string, string> = {};
    TIME_ZONES.concat(scheduleForm.timezoneId ? [scheduleForm.timezoneId] : []).forEach((zone) => {
      options[zone] = zone;
    });
    return options;
  }, [scheduleForm.timezoneId]);

  const updateParam = (name: string, value: string) =>
    updateField({ params: { ...form.params, [name]: value } });

  return (
    <div className="flex h-full min-h-0 flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <h1 className="text-lg font-semibold">{editingId ? "编辑挖掘任务" : "新建挖掘任务"}</h1>
        <Button size="sm" variant="secondary" onClick={() => navigate("/data-mining/tasks")}>
          返回列表
        </Button>
      </div>

      <div className="max-w-4xl space-y-4">
        <Card>
          <CardHeader title="基础配置" />
          <CardContent className="space-y-3">
            <Field className={FIELD_CLASS}>
              <FieldLabel required>任务名称</FieldLabel>
              <Input
                size="small"
                variant="outlined"
                value={form.name}
                onChange={(event) => updateField({ name: event.target.value })}
              />
            </Field>
            <Field className={FIELD_CLASS}>
              <FieldLabel required>算法</FieldLabel>
              <MiningSelect
                value={form.algorithmCode}
                options={algorithmOptions}
                placeholder={algorithmsQuery.isPending ? "正在加载算法..." : "请选择算法"}
                disabled={algorithmsQuery.isPending || algorithmsQuery.isError}
                ariaLabel="算法"
                onChange={(value) =>
                  updateField({
                    algorithmCode: value,
                    roles: {},
                    params: {},
                    outputTables: {},
                  })
                }
              />
            </Field>
            {algorithmsQuery.isError ? <Alert>算法目录加载失败，请刷新后重试。</Alert> : null}
          </CardContent>
        </Card>

        {algorithm && (
          <>
            <Card>
              <CardHeader title="输入配置" />
              <CardContent className="space-y-3">
                <Field className={FIELD_CLASS}>
                  <FieldLabel required>数据源</FieldLabel>
                  <MiningSelect
                    value={form.datasourceId}
                    options={datasourceOptions}
                    placeholder={
                      datasourcesQuery.isPending
                        ? "正在加载数据源..."
                        : datasourcesQuery.isError
                          ? "数据源列表加载失败"
                          : "请选择数据源"
                    }
                    disabled={datasourcesQuery.isPending || datasourcesQuery.isError}
                    ariaLabel="输入数据源"
                    onChange={(value) =>
                      updateField({
                        datasourceId: value,
                        database: "",
                        schema: "",
                        table: "",
                      })
                    }
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>数据库</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="数据库名称"
                    value={form.database}
                    onChange={(event) => updateField({ database: event.target.value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>模式</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="可选，例如 public"
                    value={form.schema}
                    onChange={(event) => updateField({ schema: event.target.value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel required>表名</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="输入表名"
                    value={form.table}
                    onChange={(event) => updateField({ table: event.target.value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>过滤条件</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="可选，例如 status = 'PAID'"
                    value={form.whereClause}
                    onChange={(event) => updateField({ whereClause: event.target.value })}
                  />
                </Field>
                {algorithm.fieldRoles.map((role) => (
                  <Field key={role.name} className={FIELD_CLASS}>
                    <FieldLabel required={role.required}>{role.label}</FieldLabel>
                    <div className="space-y-1">
                      <Input
                        size="small"
                        variant="outlined"
                        placeholder={role.multiple ? "多列用逗号分隔" : "输入列名"}
                        value={form.roles[role.name] ?? ""}
                        onChange={(event) =>
                          updateField({ roles: { ...form.roles, [role.name]: event.target.value } })
                        }
                      />
                      {role.description ? <FieldDescription>{role.description}</FieldDescription> : null}
                    </div>
                  </Field>
                ))}
              </CardContent>
            </Card>

            <Card>
              <CardHeader title="算法参数" />
              <CardContent className="space-y-3">
                {algorithm.params.map((param) => (
                  <Field key={param.name} className={FIELD_CLASS}>
                    <FieldLabel required={param.required}>{param.label}</FieldLabel>
                    <div className="space-y-1">
                      {param.type === "BOOLEAN" ? (
                        <MiningSelect
                          value={form.params[param.name] ?? ""}
                          options={{ true: "true", false: "false" }}
                          emptyOptionLabel={`默认（${String(param.defaultValue ?? true)}）`}
                          ariaLabel={param.label}
                          onChange={(value) => updateParam(param.name, value)}
                        />
                      ) : param.type === "ENUM" ? (
                        <MiningSelect
                          value={form.params[param.name] ?? ""}
                          options={Object.fromEntries(
                            (param.options ?? []).map((option) => [option.value, option.label]),
                          )}
                          emptyOptionLabel={`默认（${String(param.defaultValue ?? "")}）`}
                          ariaLabel={param.label}
                          onChange={(value) => updateParam(param.name, value)}
                        />
                      ) : (
                        <Input
                          size="small"
                          variant="outlined"
                          placeholder={
                            param.defaultValue !== undefined && param.defaultValue !== null
                              ? `默认 ${String(param.defaultValue)}`
                              : (param.description ?? "")
                          }
                          value={form.params[param.name] ?? ""}
                          onChange={(event) => updateParam(param.name, event.target.value)}
                        />
                      )}
                      {param.description ? (
                        <FieldDescription>{param.description}</FieldDescription>
                      ) : null}
                    </div>
                  </Field>
                ))}
              </CardContent>
            </Card>

            <Card>
              <CardHeader title="输出配置" />
              <CardContent className="space-y-3">
                <Field className={FIELD_CLASS}>
                  <FieldLabel required>数据源</FieldLabel>
                  <MiningSelect
                    value={form.outputDatasourceId}
                    options={datasourceOptions}
                    placeholder={
                      datasourcesQuery.isPending
                        ? "正在加载数据源..."
                        : datasourcesQuery.isError
                          ? "数据源列表加载失败"
                          : "请选择数据源"
                    }
                    disabled={datasourcesQuery.isPending || datasourcesQuery.isError}
                    ariaLabel="输出数据源"
                    onChange={(value) => updateField({ outputDatasourceId: value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>数据库</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="数据库名称"
                    value={form.outputDatabase}
                    onChange={(event) => updateField({ outputDatabase: event.target.value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>模式</FieldLabel>
                  <Input
                    size="small"
                    variant="outlined"
                    placeholder="可选，例如 public"
                    value={form.outputSchema}
                    onChange={(event) => updateField({ outputSchema: event.target.value })}
                  />
                </Field>
                <Field className={FIELD_CLASS}>
                  <FieldLabel>写入模式</FieldLabel>
                  <MiningSelect
                    value={form.writeMode}
                    options={WRITE_MODE_OPTIONS}
                    ariaLabel="写入模式"
                    onChange={(value) => updateField({ writeMode: value })}
                  />
                </Field>
                {algorithm.outputs.map((contract) => (
                  <Field key={contract.dataset} className={FIELD_CLASS}>
                    <FieldLabel required>
                      {contract.label}表（{contract.dataset}）
                    </FieldLabel>
                    <div className="space-y-1">
                      <Input
                        size="small"
                        variant="outlined"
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
                      <FieldDescription>
                        {contract.dataset} 输出列：
                        {contract.columns
                          .map((column) => `${column.name} ${column.dataType}`)
                          .join("、")}
                        （含输入主键列，以实际结果为准）
                      </FieldDescription>
                    </div>
                  </Field>
                ))}
              </CardContent>
            </Card>
          </>
        )}

        {validation && (
          <Card>
            <CardContent className="space-y-2 text-xs">
              <Badge tone={validation.valid ? "success" : "danger"}>
                {validation.valid ? "校验通过" : "校验未通过"}
              </Badge>
              {validation.errors.length > 0 && (
                <Alert>
                  <ul className="list-disc pl-4">
                    {validation.errors.map((item) => (
                      <li key={item}>{item}</li>
                    ))}
                  </ul>
                </Alert>
              )}
              {validation.warnings.length > 0 && (
                <Alert>
                  <ul className="list-disc pl-4">
                    {validation.warnings.map((item) => (
                      <li key={item}>{item}</li>
                    ))}
                  </ul>
                </Alert>
              )}
              {validation.estimatedRows !== undefined && (
                <div className="text-[var(--yak-components-muted-text)]">
                  估算行数：{validation.estimatedRows}
                  {validation.estimateTruncated ? "+" : ""}，预计内存：
                  {validation.estimatedMemoryMb ?? "-"}MB
                  {validation.recommendedEngine ? `，推荐引擎：${validation.recommendedEngine}` : ""}
                  {validation.reason ? `（${validation.reason}）` : ""}
                </div>
              )}
            </CardContent>
          </Card>
        )}

        {error && <Alert>{error}</Alert>}

        <div className="flex flex-wrap gap-2">
          <Button
            size="sm"
            variant="secondary"
            isDisabled={!algorithm}
            isPending={validateMutation.isPending}
            onClick={() => validateMutation.mutate()}
          >
            校验与估算
          </Button>
          <Button
            size="sm"
            variant="primary"
            isDisabled={!algorithm || !form.name.trim()}
            isPending={saveMutation.isPending}
            onClick={() => saveMutation.mutate(false)}
          >
            {editingId ? "保存" : "保存并继续配置"}
          </Button>
          <Button
            size="sm"
            variant="outline"
            isDisabled={!algorithm || !form.name.trim()}
            isPending={saveMutation.isPending}
            onClick={() => saveMutation.mutate(true)}
          >
            保存并运行
          </Button>
        </div>

        {editingId && (
          <Card>
            <CardHeader
              title="定时调度"
              extra={
                <Badge
                  tone={
                    scheduleQuery.data?.releaseState === "ONLINE" ? "success" : "neutral"
                  }
                >
                  {scheduleQuery.data
                    ? scheduleQuery.data.releaseState === "ONLINE"
                      ? "调度已上线"
                      : "调度已下线"
                    : "尚未配置调度"}
                </Badge>
              }
            />
            <CardContent className="space-y-3">
              <Field className={FIELD_CLASS}>
                <FieldLabel required>Cron 表达式</FieldLabel>
                <CronSchedulerPicker
                  value={scheduleForm.crontab}
                  allowClear
                  placeholder="0 0 3 * * ? *"
                  size="small"
                  variant="outlined"
                  onValueChange={(crontab) =>
                    setScheduleForm((current) => ({ ...current, crontab }))
                  }
                />
              </Field>
              <Field className={FIELD_CLASS}>
                <FieldLabel>时区</FieldLabel>
                <MiningSelect
                  value={scheduleForm.timezoneId}
                  options={timezoneOptions}
                  ariaLabel="时区"
                  onChange={(timezoneId) =>
                    setScheduleForm((current) => ({ ...current, timezoneId }))
                  }
                />
              </Field>
              <Field className={FIELD_CLASS}>
                <FieldLabel required>开始时间</FieldLabel>
                <MiningDateTimePicker
                  label="开始时间"
                  value={scheduleForm.startTime}
                  onChange={(startTime) =>
                    setScheduleForm((current) => ({ ...current, startTime }))
                  }
                />
              </Field>
              <Field className={FIELD_CLASS}>
                <FieldLabel required>结束时间</FieldLabel>
                <MiningDateTimePicker
                  label="结束时间"
                  value={scheduleForm.endTime}
                  onChange={(endTime) => setScheduleForm((current) => ({ ...current, endTime }))}
                />
              </Field>
              <Field className={FIELD_CLASS}>
                <FieldLabel>错过触发策略</FieldLabel>
                <MiningSelect
                  value={scheduleForm.missedFirePolicy}
                  options={MISSED_FIRE_POLICY_OPTIONS}
                  ariaLabel="错过触发策略"
                  onChange={(missedFirePolicy) =>
                    setScheduleForm((current) => ({ ...current, missedFirePolicy }))
                  }
                />
              </Field>
              <Field className={FIELD_CLASS}>
                <FieldLabel>启用调度</FieldLabel>
                <MiningSelect
                  value={scheduleForm.enabled ? "true" : "false"}
                  options={ENABLED_OPTIONS}
                  ariaLabel="启用调度"
                  onChange={(value) =>
                    setScheduleForm((current) => ({ ...current, enabled: value === "true" }))
                  }
                />
              </Field>
              <div>
                <Button
                  size="sm"
                  variant="secondary"
                  isPending={scheduleMutation.isPending}
                  isDisabled={
                    !scheduleForm.crontab.trim() ||
                    !scheduleForm.startTime ||
                    !scheduleForm.endTime
                  }
                  onClick={() => scheduleMutation.mutate()}
                >
                  保存调度
                </Button>
              </div>
            </CardContent>
          </Card>
        )}
      </div>
    </div>
  );
}
