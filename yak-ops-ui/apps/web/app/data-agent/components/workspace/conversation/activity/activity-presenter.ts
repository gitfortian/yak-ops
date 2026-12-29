import { resolveToolCategory, type AgentCatalog } from "@/service/data-agent/catalog";
import type { AgentToolCategory } from "../../../../model/constants";
import type { AgentActivity } from "../../../../model/types";

export type ActivityGroupCategory = AgentToolCategory;

export type AgentActivityGroup = {
  id: string;
  category: ActivityGroupCategory;
  activities: AgentActivity[];
  hasRunning: boolean;
  requiresAttention: boolean;
};

export type AgentActivityTimelineEntry =
  | { type: "activity"; id: string; activity: AgentActivity }
  | { type: "group"; id: string; group: AgentActivityGroup };

const ATTENTION_STATUSES = new Set([
  "error",
  "denied",
  "rejected",
  "interrupted",
  "awaiting-confirmation",
]);

const EXPLORING_PHASES = new Set([
  "analysis",
  "plan",
  "planning",
  "search",
  "research",
  "inspect",
  "read",
  "query",
  "discover",
  "context",
]);
const CHANGED_PHASES = new Set([
  "create",
  "update",
  "edit",
  "write",
  "publish",
  "delete",
  "save",
  "change",
  "modify",
]);
const RAN_PHASES = new Set([
  "run",
  "execute",
  "test",
  "validate",
  "build",
  "sync",
  "dispatch",
  "trigger",
  "process",
]);

function progressCategory(phase?: string): ActivityGroupCategory {
  const phaseName = (phase ?? "").trim().toLowerCase().split(/[:_-]/, 1)[0] ?? "";

  if (EXPLORING_PHASES.has(phaseName)) return "exploring";
  if (CHANGED_PHASES.has(phaseName)) return "changed";
  if (RAN_PHASES.has(phaseName)) return "ran";
  return "other";
}

export function getActivityGroupCategory(
  activity: AgentActivity,
  catalog?: AgentCatalog | null,
): ActivityGroupCategory {
  if (activity.kind === "tool") {
    return resolveToolCategory(activity.toolName, catalog);
  }
  if (activity.kind === "progress") return progressCategory(activity.phase);
  return "other";
}

function requiresAttention(activity: AgentActivity) {
  return ATTENTION_STATUSES.has(activity.status);
}

export function buildActivityTimeline(
  activities: AgentActivity[],
  catalog?: AgentCatalog | null,
): AgentActivityTimelineEntry[] {
  const entries: AgentActivityTimelineEntry[] = [];

  for (const activity of activities) {
    if (activity.kind === "text" || activity.kind === "thinking") {
      entries.push({
        type: "activity",
        id: activity.id,
        activity,
      });
      continue;
    }

    const category = getActivityGroupCategory(activity, catalog);
    const previous = entries[entries.length - 1];

    if (previous?.type === "group" && previous.group.category === category) {
      previous.group.activities.push(activity);
      previous.group.hasRunning ||= activity.status === "running";
      previous.group.requiresAttention ||= requiresAttention(activity);
      continue;
    }

    const group: AgentActivityGroup = {
      id: category + ":" + activity.id,
      category,
      activities: [activity],
      hasRunning: activity.status === "running",
      requiresAttention: requiresAttention(activity),
    };
    entries.push({ type: "group", id: group.id, group });
  }

  return entries;
}
