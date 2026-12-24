import type { AgentFormPatch, AgentFormProposal } from "@/service/data-agent";
import type { SyncForm } from "@/service/data-sync/sync-form";

type ProposalFieldType = "string" | "integer";

type ProposalField = {
  pointer: string;
  segments: string[];
  type: ProposalFieldType;
};

function field(pointer: string, type: ProposalFieldType): ProposalField {
  return { pointer, segments: pointer.slice(1).split("/"), type };
}

export const DATA_SYNC_EDITOR_PROPOSAL_CONTRACT = {
  page: "data-sync.task.editor",
  formId: "data-sync-task-editor",
  mode: "update",
  version: 2,
  maxItems: 100,
  maxPatchBytes: 16384,
  sensitivePaths: ["/source/password", "/sink/password"],
  fields: [
    field("/mode", "string"),
    field("/strategy", "string"),
    field("/source/type", "string"),
    field("/source/datasourceId", "string"),
    field("/sink/type", "string"),
    field("/sink/datasourceId", "string"),
    field("/tables/*/source/table", "string"),
    field("/tables/*/target", "string"),
    field("/tables/*/chunkKey", "string"),
    field("/tables/*/projection", "string"),
    field("/tables/*/filter", "string"),
    field("/tables/*/primary-keys", "string"),
    field("/execution/parallelism", "integer"),
    field("/execution/timeZone", "string"),
  ] as readonly ProposalField[],
} as const;

export type FormProposalValidation =
  | { ok: true; patches: AgentFormPatch[] }
  | { ok: false; error: string };

const FORBIDDEN_SEGMENTS = new Set(["__proto__", "prototype", "constructor"]);

function decodePointer(path: string): string[] | null {
  if (typeof path !== "string" || !path.startsWith("/") || path === "/" || path.length > 512) {
    return null;
  }
  const raw = path.slice(1).split("/");
  if (raw.some((segment) => segment.length === 0)) return null;
  const segments: string[] = [];
  for (const segment of raw) {
    if (/~(?![01])/.test(segment)) return null;
    const decoded = segment.replace(/~1/g, "/").replace(/~0/g, "~");
    if (!decoded || FORBIDDEN_SEGMENTS.has(decoded)) return null;
    segments.push(decoded);
  }
  return segments;
}

function matchField(segments: string[]): ProposalField | null {
  for (const candidate of DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.fields) {
    if (candidate.segments.length !== segments.length) continue;
    let matched = true;
    for (let index = 0; index < segments.length; index += 1) {
      const pattern = candidate.segments[index];
      const segment = segments[index];
      if (pattern === "*") {
        if (!/^\d+$/.test(segment)) {
          matched = false;
          break;
        }
      } else if (pattern !== segment) {
        matched = false;
        break;
      }
    }
    if (matched) return candidate;
  }
  return null;
}

function overlapsSensitivePath(segments: string[]) {
  return DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.sensitivePaths.some((sensitivePath) => {
    const sensitive = decodePointer(sensitivePath);
    if (!sensitive) return false;
    if (segments.length === sensitive.length) {
      return segments.every((segment, index) => segment === sensitive[index]);
    }
    if (segments.length > sensitive.length) {
      return sensitive.every((segment, index) => segments[index] === segment);
    }
    return segments.every((segment, index) => segment === sensitive[index]);
  });
}

function valueMatchesType(value: unknown, type: ProposalFieldType) {
  if (type === "string") return typeof value === "string";
  return typeof value === "number" && Number.isSafeInteger(value);
}

function validatePathAgainstDefinition(segments: string[], definition: SyncForm) {
  let current: unknown = definition;
  for (let index = 0; index < segments.length - 1; index += 1) {
    const segment = segments[index];
    if (Array.isArray(current)) {
      if (!/^\d+$/.test(segment)) return "引用了不存在的配置项";
      const arrayIndex = Number(segment);
      if (arrayIndex >= current.length) return "引用了不存在的配置项";
      current = current[arrayIndex];
    } else if (current && typeof current === "object") {
      if (!Object.prototype.hasOwnProperty.call(current, segment)) {
        return "引用了不存在的配置项";
      }
      current = (current as Record<string, unknown>)[segment];
    } else {
      return "引用了不存在的配置项";
    }
  }

  const last = segments[segments.length - 1];
  if (Array.isArray(current)) {
    if (!/^\d+$/.test(last) || Number(last) >= current.length) {
      return "引用了不存在的配置项";
    }
  } else if (!current || typeof current !== "object") {
    return "引用了不存在的配置项";
  }
  return null;
}

function formatPointerError(path: string, reason: string) {
  return `修改建议路径 ${path} ${reason}`;
}

export function validateFormProposal(
  proposal: AgentFormProposal,
  definition: SyncForm,
): FormProposalValidation {
  if (!proposal || typeof proposal !== "object") {
    return { ok: false, error: "修改建议格式不正确" };
  }
  if (proposal.page !== DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.page) {
    return { ok: false, error: "修改建议所属页面与当前页面不一致" };
  }
  if (proposal.formId !== DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.formId) {
    return { ok: false, error: "修改建议表单与当前表单不一致" };
  }
  if (proposal.mode !== DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.mode) {
    return { ok: false, error: "当前仅支持应用更新表单的建议" };
  }
  if (proposal.version !== DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.version) {
    return {
      ok: false,
      error: `修改建议版本（${String(proposal.version)}）与当前表单版本（${DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.version}）不一致`,
    };
  }
  if (proposal.status !== "pending") {
    return { ok: false, error: "修改建议已处理，无法再次应用" };
  }
  if (proposal.expiresAt) {
    const expiresAt = Date.parse(proposal.expiresAt);
    if (Number.isFinite(expiresAt) && expiresAt <= Date.now()) {
      return { ok: false, error: "修改建议已过期，请重新生成" };
    }
  }
  if (!Array.isArray(proposal.patch) || proposal.patch.length === 0) {
    return { ok: false, error: "修改建议没有可应用的字段变更" };
  }
  if (proposal.patch.length > DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.maxItems) {
    return {
      ok: false,
      error: `修改建议包含的字段过多（最多 ${DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.maxItems} 项）`,
    };
  }
  try {
    const encodedBytes = new TextEncoder().encode(JSON.stringify(proposal.patch)).length;
    if (encodedBytes > DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.maxPatchBytes) {
      return {
        ok: false,
        error: `修改建议内容过大（最多 ${DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.maxPatchBytes} 字节）`,
      };
    }
  } catch {
    return { ok: false, error: "修改建议内容无法序列化" };
  }

  const seenPaths = new Set<string>();
  for (const item of proposal.patch) {
    if (!item || typeof item !== "object" || typeof item.path !== "string") {
      return { ok: false, error: "修改建议包含无效的字段变更" };
    }
    if (seenPaths.has(item.path)) {
      return { ok: false, error: `修改建议包含重复字段路径：${item.path}` };
    }
    seenPaths.add(item.path);
    const segments = decodePointer(item.path);
    if (!segments) {
      return { ok: false, error: formatPointerError(item.path, "不是有效字段路径") };
    }
    if (overlapsSensitivePath(segments)) {
      return { ok: false, error: formatPointerError(item.path, "涉及敏感字段，不允许修改") };
    }
    const matched = matchField(segments);
    if (!matched) {
      return { ok: false, error: formatPointerError(item.path, "不在允许修改的字段范围内") };
    }
    if (!valueMatchesType(item.value, matched.type)) {
      return {
        ok: false,
        error: formatPointerError(item.path, `的值必须是 ${matched.type} 类型`),
      };
    }
    const pathError = validatePathAgainstDefinition(segments, definition);
    if (pathError) {
      return { ok: false, error: formatPointerError(item.path, pathError) };
    }
  }
  return { ok: true, patches: proposal.patch };
}

function writeAtPath(definition: SyncForm, segments: string[], value: unknown) {
  let current: unknown = definition;
  for (let index = 0; index < segments.length - 1; index += 1) {
    const segment = segments[index];
    if (Array.isArray(current)) {
      if (!/^\d+$/.test(segment)) throw new Error("修改建议引用了不存在的配置项");
      const arrayIndex = Number(segment);
      if (arrayIndex >= current.length) throw new Error("修改建议引用了不存在的配置项");
      current = current[arrayIndex];
    } else if (current && typeof current === "object") {
      if (!Object.prototype.hasOwnProperty.call(current, segment)) {
        throw new Error("修改建议引用了不存在的配置项");
      }
      current = (current as Record<string, unknown>)[segment];
    } else {
      throw new Error("修改建议引用了不存在的配置项");
    }
  }
  const last = segments[segments.length - 1];
  if (Array.isArray(current)) {
    if (!/^\d+$/.test(last) || Number(last) >= current.length) {
      throw new Error("修改建议引用了不存在的配置项");
    }
    current[Number(last)] = value;
  } else if (current && typeof current === "object") {
    (current as Record<string, unknown>)[last] = value;
  } else {
    throw new Error("修改建议引用了不存在的配置项");
  }
}

export function applyFormProposal(definition: SyncForm, proposal: AgentFormProposal): SyncForm {
  const validation = validateFormProposal(proposal, definition);
  if (!validation.ok) throw new Error(validation.error);
  const next = structuredClone(definition);
  for (const patch of validation.patches) {
    const segments = decodePointer(patch.path);
    if (!segments) throw new Error(`修改建议路径 ${patch.path} 无效`);
    writeAtPath(next, segments, patch.value);
  }
  return next;
}

export function readFormValue(
  definition: SyncForm,
  path: string,
): { exists: boolean; value: unknown } {
  const segments = decodePointer(path);
  if (!segments) return { exists: false, value: undefined };
  let current: unknown = definition;
  for (const segment of segments) {
    if (Array.isArray(current)) {
      if (!/^\d+$/.test(segment)) return { exists: false, value: undefined };
      const index = Number(segment);
      if (index >= current.length) return { exists: false, value: undefined };
      current = current[index];
    } else if (current && typeof current === "object") {
      if (!Object.prototype.hasOwnProperty.call(current, segment)) {
        return { exists: false, value: undefined };
      }
      current = (current as Record<string, unknown>)[segment];
    } else {
      return { exists: false, value: undefined };
    }
  }
  return { exists: true, value: current };
}

const STATIC_LABELS: Record<string, string> = {
  "/mode": "同步模式",
  "/strategy": "同步策略",
  "/source/type": "来源连接器类型",
  "/source/datasourceId": "来源数据源",
  "/sink/type": "目标连接器类型",
  "/sink/datasourceId": "目标数据源",
  "/execution/parallelism": "执行并发度",
  "/execution/timeZone": "执行时区",
};

const TABLE_FIELD_LABELS: Record<string, string> = {
  "source/table": "来源表",
  target: "目标表",
  chunkKey: "快照切分列",
  projection: "字段映射表达式",
  filter: "数据过滤条件",
  "primary-keys": "主键列",
};

export function describeFormPath(path: string, definition?: SyncForm) {
  if (STATIC_LABELS[path]) return STATIC_LABELS[path];
  const segments = decodePointer(path);
  if (!segments || segments[0] !== "tables" || segments.length < 3) return path;
  const tableIndex = Number(segments[1]);
  if (!/^\d+$/.test(segments[1])) return path;
  const fieldKey = segments.slice(2).join("/");
  const fieldLabel = TABLE_FIELD_LABELS[fieldKey];
  if (!fieldLabel) return path;
  const sourceTable = definition?.tables[tableIndex]?.source?.table;
  return `表 ${tableIndex + 1}${sourceTable ? `（${sourceTable}）` : ""} · ${fieldLabel}`;
}
