import { isAllowedPlanRoute } from "./plan-route.ts";
import type {
  AgentExecutionPlanGap,
  AgentExecutionPlanHandoff,
  AgentExecutionPlanInventoryAsset,
  AgentExecutionPlanPayload,
  AgentExecutionPlanProposal,
  AgentExecutionPlanRequirement,
  AgentExecutionPlanStep,
  AgentExecutionPlanVerification,
  AgentFormPatch,
  AgentFormProposal,
  AgentFormProposalStatus,
  AgentMetricDraftIndicator,
  AgentMetricDraftProposal,
  AgentModelDraftField,
  AgentModelDraftProposal,
  AgentModelDraftTable,
  AgentPage,
  AgentPlanActionType,
  AgentPlanDomain,
  AgentPlanExecutionKind,
  AgentProposal,
} from "./types.ts";

const PLAN_ID = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/;
const PLAN_DOMAINS = new Set<AgentPlanDomain>([
  "data-sync",
  "modeling",
  "schedule",
  "datasource",
  "platform",
  "manual",
]);
const PLAN_ACTION_TYPES = new Set<AgentPlanActionType>([
  "inspect",
  "model_design",
  "model_draft",
  "handoff",
  "manual",
]);
const PLAN_EXECUTION_KINDS = new Set<AgentPlanExecutionKind>([
  "planning_agent",
  "page_assistant",
  "native_page",
  "manual",
]);
const PLANNING_ACTIONS = new Set<AgentPlanActionType>(["inspect", "model_design", "model_draft"]);

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function nonEmptyString(value: unknown): string | null {
  return typeof value === "string" && value.trim() ? value.trim() : null;
}

function optionalString(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() ? value.trim() : undefined;
}

function stringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value
    .filter((item): item is string => typeof item === "string")
    .map((item) => item.trim())
    .filter(Boolean);
}

function requiredStringArray(value: unknown): string[] | null {
  if (!Array.isArray(value)) return null;
  const result = stringArray(value);
  return result.length > 0 ? result : null;
}

function parseProposalStatus(value: unknown): AgentFormProposalStatus {
  return value === "applied" || value === "dismissed" || value === "expired" ? value : "pending";
}

function parseProposalPatch(value: unknown): AgentFormPatch[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((item) => {
    if (!item || typeof item !== "object" || Array.isArray(item)) return [];
    const patch = item as Record<string, unknown>;
    if (typeof patch.path !== "string") return [];
    return [{ path: patch.path, value: patch.value }];
  });
}

function parseFormProposal(value: unknown): AgentFormProposal | null {
  if (!isRecord(value)) return null;
  const proposal = value;
  if (
    typeof proposal.proposalId !== "string" ||
    typeof proposal.page !== "string" ||
    typeof proposal.formId !== "string" ||
    !Array.isArray(proposal.patch)
  ) {
    return null;
  }
  const patch = parseProposalPatch(proposal.patch);
  if (patch.length === 0) return null;
  return {
    proposalId: proposal.proposalId,
    page: proposal.page as AgentPage,
    formId: proposal.formId,
    mode: proposal.mode === "create" ? "create" : "update",
    version:
      typeof proposal.version === "number" && Number.isFinite(proposal.version)
        ? proposal.version
        : 0,
    summary:
      typeof proposal.summary === "string" && proposal.summary.trim()
        ? proposal.summary
        : "AI 表单修改建议",
    patch,
    warnings: Array.isArray(proposal.warnings)
      ? proposal.warnings.filter((item): item is string => typeof item === "string")
      : [],
    status: parseProposalStatus(proposal.status),
    resolvedAt: typeof proposal.resolvedAt === "string" ? proposal.resolvedAt : null,
    createdAt:
      typeof proposal.createdAt === "string" ? proposal.createdAt : new Date().toISOString(),
    expiresAt: typeof proposal.expiresAt === "string" ? proposal.expiresAt : "",
  };
}

function parseModelDraftProposal(value: unknown): AgentModelDraftProposal | null {
  if (!isRecord(value)) return null;
  const proposal = value;
  if (
    proposal.type !== "model_draft_proposal" ||
    typeof proposal.proposalId !== "string" ||
    !isRecord(proposal.payload)
  ) {
    return null;
  }
  const payload = proposal.payload;
  if (!isRecord(payload.table) || !Array.isArray(payload.fields)) return null;
  const table = payload.table;
  if (
    !nonEmptyString(table.tableName) ||
    !nonEmptyString(table.tableType) ||
    !nonEmptyString(table.dwhId)
  ) {
    return null;
  }
  const fields = payload.fields.flatMap((item) => {
    if (!isRecord(item)) return [];
    if (!nonEmptyString(item.fieldName)) return [];
    return [item as AgentModelDraftField];
  });
  if (fields.length === 0) return null;
  return {
    type: "model_draft_proposal",
    schemaVersion: typeof proposal.schemaVersion === "number" ? proposal.schemaVersion : 1,
    proposalId: proposal.proposalId,
    summary:
      typeof proposal.summary === "string" && proposal.summary.trim()
        ? proposal.summary
        : "AI 模型草稿建议",
    warnings: Array.isArray(proposal.warnings)
      ? proposal.warnings.filter((item): item is string => typeof item === "string")
      : [],
    status: parseProposalStatus(proposal.status),
    resolvedAt: typeof proposal.resolvedAt === "string" ? proposal.resolvedAt : null,
    createdAt:
      typeof proposal.createdAt === "string" ? proposal.createdAt : new Date().toISOString(),
    expiresAt: typeof proposal.expiresAt === "string" ? proposal.expiresAt : "",
    payload: {
      ...(nonEmptyString(payload.designId) ? { designId: nonEmptyString(payload.designId)! } : {}),
      table: table as AgentModelDraftTable,
      fields,
    },
  };
}

function parseMetricDraftProposal(value: unknown): AgentMetricDraftProposal | null {
  if (!isRecord(value) || value.type !== "metric_draft_proposal") return null;
  const proposalId = nonEmptyString(value.proposalId);
  if (!proposalId || !isRecord(value.payload)) return null;
  const payload = value.payload;
  const metricName = nonEmptyString(payload.metricName);
  if (!metricName || !isRecord(payload.indicator)) return null;
  const raw = payload.indicator;
  const enShortName = nonEmptyString(raw.enShortName);
  const cnName = nonEmptyString(raw.cnName);
  const businessCaliber = nonEmptyString(raw.businessCaliber);
  const domainId = nonEmptyString(raw.domainId);
  const busProcessId = nonEmptyString(raw.busProcessId);
  if (!enShortName || !cnName || !businessCaliber || !domainId || !busProcessId) return null;
  const decimalNumber = raw.decimalNumber;
  if (
    decimalNumber !== undefined &&
    (typeof decimalNumber !== "number" || !Number.isFinite(decimalNumber) || decimalNumber < 0)
  ) {
    return null;
  }
  if (raw.removeDuplicates !== undefined && typeof raw.removeDuplicates !== "boolean") return null;
  const indicator: AgentMetricDraftIndicator = {
    enShortName,
    cnName,
    businessCaliber,
    domainId,
    busProcessId,
    ...(optionalString(raw.enName) ? { enName: optionalString(raw.enName) } : {}),
    ...(optionalString(raw.busTypeId) ? { busTypeId: optionalString(raw.busTypeId) } : {}),
    ...(optionalString(raw.unitId) ? { unitId: optionalString(raw.unitId) } : {}),
    ...(optionalString(raw.calculateFunction)
      ? { calculateFunction: optionalString(raw.calculateFunction) }
      : {}),
    ...(typeof decimalNumber === "number" ? { decimalNumber } : {}),
    ...(typeof raw.removeDuplicates === "boolean"
      ? { removeDuplicates: raw.removeDuplicates }
      : {}),
    ...(typeof raw.remark === "string" ? { remark: raw.remark } : {}),
  };
  const designId = nonEmptyString(payload.designId);
  return {
    type: "metric_draft_proposal",
    schemaVersion: typeof value.schemaVersion === "number" ? value.schemaVersion : 1,
    proposalId,
    summary:
      typeof value.summary === "string" && value.summary.trim() ? value.summary : "AI 指标草稿建议",
    warnings: Array.isArray(value.warnings)
      ? value.warnings.filter((item): item is string => typeof item === "string")
      : [],
    status: parseProposalStatus(value.status),
    resolvedAt: typeof value.resolvedAt === "string" ? value.resolvedAt : null,
    createdAt: typeof value.createdAt === "string" ? value.createdAt : new Date().toISOString(),
    expiresAt: typeof value.expiresAt === "string" ? value.expiresAt : "",
    payload: {
      ...(designId ? { designId } : {}),
      metricName,
      indicator,
    },
  };
}

function parsePlanRequirement(value: unknown): AgentExecutionPlanRequirement | null {
  if (!isRecord(value)) return null;
  const goal = nonEmptyString(value.goal);
  const deliverables = requiredStringArray(value.deliverables);
  const acceptance = requiredStringArray(value.acceptance);
  if (!goal || !deliverables || !acceptance) return null;
  return {
    goal,
    deliverables,
    inScope: stringArray(value.inScope),
    outOfScope: stringArray(value.outOfScope),
    acceptance,
  };
}

function parsePlanInventory(value: unknown): AgentExecutionPlanInventoryAsset[] | null {
  if (!Array.isArray(value) || value.length === 0) return null;
  const assets: AgentExecutionPlanInventoryAsset[] = [];
  for (const item of value) {
    if (!isRecord(item)) return null;
    const assetType = nonEmptyString(item.assetType);
    const id = nonEmptyString(item.id);
    const name = nonEmptyString(item.name);
    const status = nonEmptyString(item.status);
    if (!assetType || !id || !name || !status) return null;
    assets.push({ assetType, id, name, status });
  }
  return assets;
}

function parsePlanGaps(value: unknown): AgentExecutionPlanGap[] | null {
  if (value === undefined) return [];
  if (!Array.isArray(value)) return null;
  const gaps: AgentExecutionPlanGap[] = [];
  for (const item of value) {
    if (!isRecord(item)) return null;
    const description = nonEmptyString(item.description);
    const impact = nonEmptyString(item.impact);
    const resolution = nonEmptyString(item.resolution);
    if (!description || !impact || !resolution) return null;
    gaps.push({ description, impact, resolution });
  }
  return gaps;
}

function parsePlanStep(value: unknown): AgentExecutionPlanStep | null {
  if (!isRecord(value)) return null;
  const id = nonEmptyString(value.id);
  const title = nonEmptyString(value.title);
  const action = nonEmptyString(value.action);
  const domain = nonEmptyString(value.domain) as AgentPlanDomain | null;
  const actionType = nonEmptyString(value.actionType) as AgentPlanActionType | null;
  const executionKind = nonEmptyString(value.executionKind) as AgentPlanExecutionKind | null;
  if (
    !id ||
    !PLAN_ID.test(id) ||
    !title ||
    !action ||
    !domain ||
    !PLAN_DOMAINS.has(domain) ||
    !actionType ||
    !PLAN_ACTION_TYPES.has(actionType) ||
    !executionKind ||
    !PLAN_EXECUTION_KINDS.has(executionKind)
  ) {
    return null;
  }
  if (value.dependsOn !== undefined && !Array.isArray(value.dependsOn)) return null;
  const dependsOn = stringArray(value.dependsOn);
  let handoff: AgentExecutionPlanHandoff = {};
  if (value.handoff !== undefined) {
    if (!isRecord(value.handoff)) return null;
    handoff = {
      ...(optionalString(value.handoff.route)
        ? { route: optionalString(value.handoff.route) }
        : {}),
      ...(optionalString(value.handoff.instruction)
        ? { instruction: optionalString(value.handoff.instruction) }
        : {}),
    };
  }
  if (!isRecord(value.verification)) return null;
  const verificationDescription = nonEmptyString(value.verification.description);
  const verificationTools = requiredStringArray(value.verification.tools);
  if (!verificationDescription || !verificationTools) return null;
  const verification: AgentExecutionPlanVerification = {
    description: verificationDescription,
    tools: verificationTools,
  };

  if (executionKind === "planning_agent") {
    if (!PLANNING_ACTIONS.has(actionType) || handoff.route) return null;
  } else if (executionKind === "page_assistant" || executionKind === "native_page") {
    if (actionType !== "handoff" || !handoff.route) return null;
    if (!isAllowedPlanRoute(handoff.route, executionKind === "page_assistant")) return null;
  } else if (handoff.route && !isAllowedPlanRoute(handoff.route)) {
    return null;
  }

  return {
    id,
    title,
    domain,
    actionType,
    action,
    dependsOn,
    executionKind,
    handoff,
    verification,
  };
}

function validatePlanSteps(steps: AgentExecutionPlanStep[]): boolean {
  const ids = steps.map((step) => step.id);
  if (new Set(ids).size !== ids.length) return false;
  const known = new Set(ids);
  for (const step of steps) {
    if (step.dependsOn.some((dep) => dep === step.id || !known.has(dep))) return false;
  }
  const visiting = new Set<string>();
  const visited = new Set<string>();
  const byId = new Map(steps.map((step) => [step.id, step]));
  const visit = (id: string): boolean => {
    if (visited.has(id)) return true;
    if (visiting.has(id)) return false;
    visiting.add(id);
    for (const dep of byId.get(id)?.dependsOn ?? []) {
      if (!visit(dep)) return false;
    }
    visiting.delete(id);
    visited.add(id);
    return true;
  };
  return ids.every(visit);
}

function parseExecutionPlanPayload(value: unknown): AgentExecutionPlanPayload | null {
  if (!isRecord(value)) return null;
  const planId = nonEmptyString(value.planId);
  const title = nonEmptyString(value.title);
  if (!planId || !PLAN_ID.test(planId) || !title) return null;
  const requirement = parsePlanRequirement(value.requirement);
  const inventory = parsePlanInventory(value.inventory);
  const gaps = parsePlanGaps(value.gaps);
  if (!requirement || !inventory || !gaps) return null;
  if (!Array.isArray(value.steps) || value.steps.length === 0 || value.steps.length > 12)
    return null;
  const steps: AgentExecutionPlanStep[] = [];
  for (const item of value.steps) {
    const step = parsePlanStep(item);
    if (!step) return null;
    steps.push(step);
  }
  if (!validatePlanSteps(steps)) return null;
  return {
    planId,
    title,
    requirement,
    inventory,
    gaps,
    steps,
    assumptions: stringArray(value.assumptions),
    openQuestions: stringArray(value.openQuestions),
    validationWarnings: stringArray(value.validationWarnings),
  };
}

function parseExecutionPlanProposal(value: unknown): AgentExecutionPlanProposal | null {
  if (!isRecord(value) || value.type !== "execution_plan_proposal") return null;
  if (typeof value.proposalId !== "string" || !nonEmptyString(value.proposalId)) return null;
  const payload = parseExecutionPlanPayload(value.payload);
  if (!payload) return null;
  return {
    type: "execution_plan_proposal",
    schemaVersion: typeof value.schemaVersion === "number" ? value.schemaVersion : 1,
    proposalId: value.proposalId,
    summary:
      typeof value.summary === "string" && value.summary.trim() ? value.summary : "AI 实施计划",
    warnings: Array.isArray(value.warnings)
      ? value.warnings.filter((item): item is string => typeof item === "string")
      : [],
    status: parseProposalStatus(value.status),
    resolvedAt: typeof value.resolvedAt === "string" ? value.resolvedAt : null,
    createdAt: typeof value.createdAt === "string" ? value.createdAt : new Date().toISOString(),
    expiresAt: typeof value.expiresAt === "string" ? value.expiresAt : "",
    payload,
  };
}

const PROPOSAL_PARSERS: Record<string, (value: unknown) => AgentProposal | null> = {
  form_proposal: parseFormProposal,
  model_draft_proposal: parseModelDraftProposal,
  metric_draft_proposal: parseMetricDraftProposal,
  execution_plan_proposal: parseExecutionPlanProposal,
};

export function proposalKind(proposal: AgentProposal): string {
  return proposal.type ?? "form_proposal";
}

export function parseAgentProposal(value: unknown): AgentProposal | null {
  if (!isRecord(value)) return null;
  const type = typeof value.type === "string" && value.type ? value.type : "form_proposal";
  const parser = PROPOSAL_PARSERS[type];
  return parser ? parser(value) : null;
}

export function isFormProposal(proposal: AgentProposal): proposal is AgentFormProposal {
  return proposalKind(proposal) === "form_proposal" && "patch" in proposal;
}

export function isModelDraftProposal(proposal: AgentProposal): proposal is AgentModelDraftProposal {
  return proposal.type === "model_draft_proposal";
}

export function isMetricDraftProposal(
  proposal: AgentProposal,
): proposal is AgentMetricDraftProposal {
  return proposal.type === "metric_draft_proposal";
}

export function isExecutionPlanProposal(
  proposal: AgentProposal,
): proposal is AgentExecutionPlanProposal {
  return proposal.type === "execution_plan_proposal";
}

export function proposalAfterResolve(
  proposal: AgentProposal,
  status: Extract<AgentFormProposalStatus, "applied" | "dismissed">,
): AgentProposal | null {
  if (status === "dismissed") return null;
  if (isFormProposal(proposal)) return null;
  return { ...proposal, status };
}

export function parseStoredProposals(proposals?: unknown[] | null): AgentProposal[] {
  if (!Array.isArray(proposals)) return [];
  return proposals.flatMap((item) => {
    const proposal = parseAgentProposal(item);
    if (!proposal) return [];
    if (proposal.status === "pending") return [proposal];
    if (proposal.status === "applied" && isExecutionPlanProposal(proposal)) return [proposal];
    return [];
  });
}
