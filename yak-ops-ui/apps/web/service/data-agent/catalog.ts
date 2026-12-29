import {
  TOOL_CATEGORIES,
  TOOL_LABELS,
  type AgentToolCategory,
} from "../../app/data-agent/model/constants.ts";
import { responseError } from "./http.ts";
import { DATA_AGENT_API_PREFIX } from "./types.ts";

export interface AgentCatalogTool {
  name: string;
  label: string;
  category: AgentToolCategory;
  source?: string;
  domain?: string;
  risk?: string;
  surface?: string;
  readOnly?: boolean;
}

export interface AgentCatalogProfile {
  id: string;
  label: string;
  description: string;
  builtin?: boolean;
  default?: boolean;
}

export interface AgentCatalog {
  defaultProfile: string;
  profiles: AgentCatalogProfile[];
  tools: Record<string, AgentCatalogTool>;
}

const CATEGORIES = new Set<AgentToolCategory>(["exploring", "changed", "ran", "other"]);

let catalog: AgentCatalog | null = null;
let loaded = false;
let inflight: Promise<AgentCatalog | null> | null = null;
const listeners = new Set<() => void>();

function notify() {
  for (const listener of listeners) listener();
}

function asCategory(value: unknown): AgentToolCategory {
  return typeof value === "string" && CATEGORIES.has(value as AgentToolCategory)
    ? (value as AgentToolCategory)
    : "other";
}

export function normalizeAgentCatalog(value: unknown): AgentCatalog {
  const raw = value && typeof value === "object" ? (value as Record<string, unknown>) : {};
  const rawProfiles = Array.isArray(raw.profiles) ? raw.profiles : [];
  const profiles: AgentCatalogProfile[] = rawProfiles.flatMap((item) => {
    if (!item || typeof item !== "object") return [];
    const profile = item as Record<string, unknown>;
    const id = typeof profile.id === "string" ? profile.id.trim() : "";
    if (!id) return [];
    return [
      {
        id,
        label:
          typeof profile.label === "string" && profile.label.trim() ? profile.label.trim() : id,
        description: typeof profile.description === "string" ? profile.description : "",
        builtin: profile.builtin === true,
        default: profile.default === true,
      },
    ];
  });
  const rawTools =
    raw.tools && typeof raw.tools === "object" ? (raw.tools as Record<string, unknown>) : {};
  const tools: Record<string, AgentCatalogTool> = {};
  for (const [key, item] of Object.entries(rawTools)) {
    if (!item || typeof item !== "object") continue;
    const tool = item as Record<string, unknown>;
    const name = typeof tool.name === "string" && tool.name.trim() ? tool.name.trim() : key;
    if (!name) continue;
    tools[name] = {
      name,
      label: typeof tool.label === "string" && tool.label.trim() ? tool.label.trim() : name,
      category: asCategory(tool.category),
      ...(typeof tool.source === "string" ? { source: tool.source } : {}),
      ...(typeof tool.domain === "string" ? { domain: tool.domain } : {}),
      ...(typeof tool.risk === "string" ? { risk: tool.risk } : {}),
      ...(typeof tool.surface === "string" ? { surface: tool.surface } : {}),
      ...(typeof tool.readOnly === "boolean" ? { readOnly: tool.readOnly } : {}),
    };
  }
  return {
    defaultProfile:
      typeof raw.defaultProfile === "string" && raw.defaultProfile.trim()
        ? raw.defaultProfile.trim()
        : "data-sync",
    profiles,
    tools,
  };
}

export function getAgentCatalogSnapshot(): AgentCatalog | null {
  return catalog;
}

export function subscribeAgentCatalog(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function primeAgentCatalog(next: AgentCatalog | null): void {
  catalog = next;
  loaded = true;
  notify();
}

export function resetAgentCatalogCache(): void {
  catalog = null;
  loaded = false;
  inflight = null;
  notify();
}

export async function loadAgentCatalog(signal?: AbortSignal): Promise<AgentCatalog | null> {
  if (loaded) return catalog;
  if (inflight) return inflight;
  inflight = (async () => {
    try {
      const response = await fetch(DATA_AGENT_API_PREFIX + "/agent/catalog", {
        method: "GET",
        credentials: "include",
        signal,
      });
      if (!response.ok) throw await responseError(response);
      const next = normalizeAgentCatalog(await response.json());
      catalog = next;
      loaded = true;
      notify();
      return next;
    } catch (error) {
      if (error instanceof DOMException && error.name === "AbortError") return null;
      loaded = true;
      return null;
    } finally {
      inflight = null;
    }
  })();
  return inflight;
}

export function resolveToolLabel(
  name: string | undefined,
  source: AgentCatalog | null = catalog,
): string {
  if (!name) return "工具调用";
  return source?.tools[name]?.label ?? TOOL_LABELS[name] ?? name;
}

export function resolveToolCategory(
  name: string | undefined,
  source: AgentCatalog | null = catalog,
): AgentToolCategory {
  if (!name) return "other";
  return source?.tools[name]?.category ?? TOOL_CATEGORIES[name] ?? "other";
}
