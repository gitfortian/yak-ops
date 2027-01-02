export type MiningFieldRole = {
  name: string;
  label: string;
  description?: string;
  required: boolean;
  multiple: boolean;
  acceptedTypes?: string[];
};

export type MiningParamDefinition = {
  name: string;
  label: string;
  description?: string;
  type: "INTEGER" | "NUMBER" | "BOOLEAN" | "STRING" | "ENUM";
  required: boolean;
  defaultValue?: unknown;
  min?: number;
  max?: number;
  options?: Array<{ value: string; label: string }>;
};

export type MiningOutputContract = {
  dataset: string;
  label: string;
  defaultTableSuffix?: string;
  columns: Array<{ name: string; dataType: string; description?: string }>;
};

export type MiningEngine = {
  engineType: string;
  version?: string;
  available: boolean;
  supportedAlgorithms?: string[];
  maxRows?: number;
  maxInputBytes?: number;
  memoryBudgetMb?: number;
  timeoutSeconds?: number;
  constraints?: string[];
  unavailableReason?: string;
};

export type MiningAlgorithm = {
  code: string;
  name: string;
  category: string;
  description: string;
  fieldRoles: MiningFieldRole[];
  params: MiningParamDefinition[];
  outputs: MiningOutputContract[];
  engines: MiningEngine[];
};

export type MiningInput = {
  datasourceId?: number;
  database?: string;
  schema?: string;
  table?: string;
  whereClause?: string;
  fieldRoles?: Record<string, string[]>;
};

export type MiningOutput = {
  datasourceId?: number;
  database?: string;
  schema?: string;
  tables?: Record<string, string>;
  table?: string;
  writeMode?: string;
};

export type MiningTaskPayload = {
  name?: string;
  algorithmCode?: string;
  engineType?: string;
  expectedRevision?: number;
  remark?: string;
  workerGroup?: string;
  tenantCode?: string;
  input?: MiningInput;
  params?: Record<string, unknown>;
  output?: MiningOutput;
};

export type MiningTask = {
  id: number;
  projectCode: number;
  name: string;
  algorithmCode: string;
  algorithmName?: string;
  engineType: string;
  input: MiningInput;
  params: Record<string, unknown>;
  output: MiningOutput;
  workflowDefinitionCode?: number;
  workerGroup?: string;
  tenantCode?: string;
  status: string;
  revision: number;
  lastExecutionNo?: string;
  lastExecutionStatus?: string;
  lastRunTime?: string;
  remark?: string;
  createTime?: string;
  updateTime?: string;
};

export type MiningValidateResult = {
  valid: boolean;
  errors: string[];
  warnings: string[];
  estimatedRows?: number;
  estimatedMemoryMb?: number;
  featureCount?: number;
  estimateTruncated: boolean;
  recommendedEngine?: string;
  reason?: string;
  availableEngines: MiningEngine[];
};

export type MiningSchedule = {
  id: number;
  workflowDefinitionCode: number;
  crontab: string;
  startTime: string;
  endTime: string;
  timezoneId: string;
  missedFirePolicy?: string;
  releaseState?: string;
  failureStrategy?: string;
  warningType?: string;
  workerGroup?: string;
  tenantCode?: string;
  workflowInstancePriority?: string;
};

export type MiningExecution = {
  id: number;
  executionNo: string;
  taskId: number;
  taskName: string;
  algorithmCode: string;
  engineType: string;
  engineVersion?: string;
  triggerType?: string;
  status: string;
  taskInstanceId?: number;
  workflowInstanceId?: number;
  inputRows?: number;
  outputRows?: number;
  featureCount?: number;
  peakMemoryMb?: number;
  durationMs?: number;
  resultSummary?: unknown;
  errorCode?: string;
  errorMessage?: string;
  operatorName?: string;
  startedAt?: string;
  finishedAt?: string;
  createTime?: string;
};
