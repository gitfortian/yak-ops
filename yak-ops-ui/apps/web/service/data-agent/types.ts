export interface AgentRequestIdentity {
  userId: string;
  workspaceId: string;
}

export type AgentPage =
  | "datasource.detail"
  | "data-sync.task.list"
  | "data-sync.task.detail"
  | "data-sync.task.editor"
  | "modeling.dimension.workbench"
  | "modeling.indicator.workbench"
  | "data-quality.overview"
  | "data-quality.execution.detail"
  | "data-service.overview"
  | "data-service.alerts"
  | "data-service.detail";

export type AgentPageObjectType =
  | "datasource"
  | "data-sync-task"
  | "dimension-model"
  | "indicator-model"
  | "data-quality"
  | "data-quality-execution"
  | "data-service"
  | "data-service-api";

export interface AgentPageContext {
  page: AgentPage;
  objectType: AgentPageObjectType;
  objectId?: string;
  objectName?: string;
  tab?: string;
}

export interface AgentSessionCreateResult {
  sessionId: string;
  created?: boolean;
  pageContext?: AgentPageContext | null;
}

export type AgentFormProposalStatus = "pending" | "applied" | "dismissed" | "expired";

export interface AgentFormPatch {
  path: string;
  value: unknown;
}

export interface AgentFormProposal {
  type?: "form_proposal";
  proposalId: string;
  page: AgentPage;
  formId: string;
  mode: "create" | "update";
  version: number;
  summary: string;
  patch: AgentFormPatch[];
  warnings: string[];
  status: AgentFormProposalStatus;
  resolvedAt?: string | null;
  createdAt: string;
  expiresAt: string;
}

export interface AgentModelDraftTable {
  dwhId: string;
  tableType: string;
  tableName: string;
  cnName?: string;
  busProcessId?: string;
  remark?: string;
  [key: string]: unknown;
}

export interface AgentModelDraftField {
  ordinal?: number;
  fieldName: string;
  cnName?: string;
  dataType?: string;
  length?: number;
  fieldPrecision?: number;
  fieldScale?: number;
  primaryFlag?: boolean;
  notNull?: boolean;
  fieldType?: string;
  remark?: string;
  [key: string]: unknown;
}

export interface AgentModelDraftPayload {
  designId?: string;
  table: AgentModelDraftTable;
  fields: AgentModelDraftField[];
}

export interface AgentModelDraftProposal {
  type: "model_draft_proposal";
  schemaVersion?: number;
  proposalId: string;
  summary: string;
  warnings: string[];
  status: AgentFormProposalStatus;
  resolvedAt?: string | null;
  createdAt: string;
  expiresAt: string;
  payload: AgentModelDraftPayload;
}

export interface AgentMetricDraftIndicator {
  enShortName: string;
  enName?: string;
  cnName: string;
  businessCaliber: string;
  domainId: string;
  busProcessId: string;
  busTypeId?: string;
  unitId?: string;
  calculateFunction?: string;
  decimalNumber?: number;
  removeDuplicates?: boolean;
  remark?: string;
  [key: string]: unknown;
}

export interface AgentMetricDraftPayload {
  designId?: string;
  metricName: string;
  indicator: AgentMetricDraftIndicator;
}

export interface AgentMetricDraftProposal {
  type: "metric_draft_proposal";
  schemaVersion?: number;
  proposalId: string;
  summary: string;
  warnings: string[];
  status: AgentFormProposalStatus;
  resolvedAt?: string | null;
  createdAt: string;
  expiresAt: string;
  payload: AgentMetricDraftPayload;
}

export type AgentProposalStatus = AgentFormProposalStatus;

export type AgentPlanDomain =
  | "data-sync"
  | "modeling"
  | "schedule"
  | "datasource"
  | "platform"
  | "manual";

export type AgentPlanActionType = "inspect" | "model_design" | "model_draft" | "handoff" | "manual";

export type AgentPlanExecutionKind = "planning_agent" | "page_assistant" | "native_page" | "manual";

export interface AgentExecutionPlanRequirement {
  goal: string;
  deliverables: string[];
  inScope: string[];
  outOfScope: string[];
  acceptance: string[];
}

export interface AgentExecutionPlanInventoryAsset {
  assetType: string;
  id: string;
  name: string;
  status: string;
}

export interface AgentExecutionPlanGap {
  description: string;
  impact: string;
  resolution: string;
}

export interface AgentExecutionPlanHandoff {
  route?: string;
  instruction?: string;
}

export interface AgentExecutionPlanVerification {
  description: string;
  tools: string[];
}

export interface AgentExecutionPlanStep {
  id: string;
  title: string;
  domain: AgentPlanDomain;
  actionType: AgentPlanActionType;
  action: string;
  dependsOn: string[];
  executionKind: AgentPlanExecutionKind;
  handoff: AgentExecutionPlanHandoff;
  verification: AgentExecutionPlanVerification;
}

export interface AgentExecutionPlanPayload {
  planId: string;
  title: string;
  requirement: AgentExecutionPlanRequirement;
  inventory: AgentExecutionPlanInventoryAsset[];
  gaps: AgentExecutionPlanGap[];
  steps: AgentExecutionPlanStep[];
  assumptions: string[];
  openQuestions: string[];
  validationWarnings: string[];
}

export interface AgentExecutionPlanProposal {
  type: "execution_plan_proposal";
  schemaVersion?: number;
  proposalId: string;
  summary: string;
  warnings: string[];
  status: AgentFormProposalStatus;
  resolvedAt?: string | null;
  createdAt: string;
  expiresAt: string;
  payload: AgentExecutionPlanPayload;
}

export type AgentProposal =
  | AgentFormProposal
  | AgentModelDraftProposal
  | AgentMetricDraftProposal
  | AgentExecutionPlanProposal;

export interface AgentSessionUsage {
  inputTokens: number;
  outputTokens: number;
  cacheInputTokens: number;
  cacheCreationInputTokens: number;
}

export interface AgentSessionContextBreakdown {
  key: string;
  label: string;
  tokens: number;
  ratio: number;
}

export interface AgentSessionContext {
  usedTokens: number;
  limitTokens: number;
  triggerTokens: number;
  ratio: number;
  averageCacheHitRate: number;
  compressed: boolean;
  breakdown: AgentSessionContextBreakdown[];
}

export interface AgentSessionSummary {
  sessionId: string;
  title: string;
  preview: string;
  updatedAt: number;
  usage?: AgentSessionUsage;
  contextTokens?: number;
  profile?: string | null;
  page?: AgentPage | null;
  pageTitle?: string | null;
  objectType?: AgentPageObjectType | null;
  objectId?: string | null;
}

export type AgentSessionState =
  | "idle"
  | "queued"
  | "running"
  | "awaiting_confirmation"
  | "interrupting"
  | "stale";

export interface AgentSessionStatus {
  sessionId: string;
  state: AgentSessionState;
  busy: boolean;
  queued: number;
  stale: boolean;
  turnId?: string | null;
  replyId?: string | null;
  startedAt?: string | null;
  activeTurnMessage?: string | null;
  pendingConfirmation?: {
    replyId: string;
    toolCalls: AgentToolCallRequest[];
  } | null;
  title: string;
  preview: string;
  updatedAt?: number | null;
  usage?: AgentSessionUsage;
  context?: AgentSessionContext;
  profile?: string | null;
  pageContext?: AgentPageContext | null;
  proposals?: AgentProposal[];
}

export interface AgentSessionQueueItem {
  queueId: string;
  position: number;
  createdAt: string;
  messagePreview: string;
}

export interface AgentSessionQueue {
  items: AgentSessionQueueItem[];
  max: number;
}

export type AgentHistoryBlock =
  | { type: "text"; text: string }
  | { type: "thinking"; id: string; startedAt?: string; completedAt?: string }
  | { type: "tool_call"; id: string; name: string; input: string }
  | {
      type: "tool_result";
      id: string;
      name: string;
      state: string;
      output: string;
      truncated?: boolean;
    };

export interface AgentHistoryMessage {
  id: string;
  role: "user" | "assistant";
  createdAt: string;
  blocks: AgentHistoryBlock[];
}

export interface AgentSessionHistory {
  sessionId: string;
  truncated: boolean;
  messages: AgentHistoryMessage[];
  usage?: AgentSessionUsage;
}

export interface AgentToolCallRequest {
  id: string;
  name: string;
  input: string;
}

type AgentEventIdentity = {
  replyId?: string;
};

type AgentBlockIdentity = AgentEventIdentity & {
  blockId: string;
};

export type AgentStreamMetadata = {
  seq?: number;
  turnId?: string;
  at?: string;
  eventId?: string;
};

type AgentStreamPayload =
  | (AgentEventIdentity & {
      type: "reply_start";
      name: string;
      role: string;
    })
  | (AgentEventIdentity & {
      type: "text_delta";
      delta: string;
      blockId?: string;
    })
  | (AgentBlockIdentity & { type: "thinking_start" })
  | (AgentBlockIdentity & { type: "thinking_delta"; delta: string })
  | (AgentBlockIdentity & { type: "thinking_end" })
  | (AgentEventIdentity & {
      type: "tool_start";
      tool: string;
      toolCallId: string;
    })
  | (AgentEventIdentity & {
      type: "tool_call_delta";
      toolCallId: string;
      delta: string;
    })
  | (AgentEventIdentity & {
      type: "tool_call_end";
      toolCallId: string;
    })
  | (AgentEventIdentity & {
      type: "tool_result_start";
      tool: string;
      toolCallId: string;
    })
  | (AgentEventIdentity & {
      type: "tool_result_delta";
      toolCallId: string;
      delta: string;
    })
  | (AgentEventIdentity & {
      type: "tool_result";
      toolCallId: string;
      state?: string;
    })
  | (AgentEventIdentity & {
      type: "form_proposal";
      proposal: AgentFormProposal;
      toolCallId?: string;
    })
  | (AgentEventIdentity & {
      type: "proposal";
      proposal: AgentProposal;
      toolCallId?: string;
    })
  | (AgentEventIdentity & {
      type: "progress";
      phase: string;
      title: string;
      status: "running" | "completed" | "error";
    })
  | (AgentEventIdentity & {
      type: "usage";
      inputTokens: number;
      outputTokens: number;
      cacheInputTokens: number;
      cacheCreationInputTokens: number;
      contextTokens?: number;
    })
  | (AgentEventIdentity & {
      type: "exceed_max_iters";
      name: string;
    })
  | (AgentEventIdentity & {
      type: "reply_end";
      finishedReason: string;
      error?: Record<string, unknown> | null;
    })
  | {
      type: "confirm_required";
      replyId: string;
      toolCalls: AgentToolCallRequest[];
    }
  | {
      type: "queue_waiting";
      queueId: string;
      position: number;
      messagePreview: string;
    }
  | {
      type: "queue_started";
      queueId: string;
    }
  | {
      type: "queue_cancelled";
      queueId: string;
      reason: string;
    }
  | { type: "done"; finishedReason?: string }
  | { type: "error"; message: string }
  | { type: "replay_reset"; firstSeq: number }
  | { type: "stream_idle"; state?: string };

export type AgentStreamEvent = AgentStreamPayload & AgentStreamMetadata;

export class DataAgentApiError extends Error {
  readonly status?: number;

  constructor(message: string, status?: number) {
    super(message);
    this.name = "DataAgentApiError";
    this.status = status;
  }
}

export class DataAgentStreamError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "DataAgentStreamError";
  }
}

export const DATA_AGENT_API_PREFIX = "/yak-ops/agent-api";
