import type { AgentPage, AgentPageContext } from "@/service/data-agent";

const PAGE_TITLES: Record<AgentPage, string> = {
  "datasource.detail": "数据源详情",
  "data-sync.task.list": "数据同步任务列表",
  "data-sync.task.detail": "同步任务详情",
  "data-sync.task.editor": "同步任务编辑",
};

const TAB_LABELS: Record<string, string> = {
  overview: "概览",
  tables: "表",
  columns: "字段",
  list: "任务列表",
  definition: "任务定义",
  instances: "执行实例",
  logs: "运行日志",
  offset: "偏移量",
  basic: "基础配置",
  source: "来源配置",
  sink: "目标配置",
  route: "路由配置",
  transform: "字段映射",
};

const DEFAULT_PROMPTS: Record<AgentPage, string[]> = {
  "data-sync.task.list": ["概览当前数据同步任务的状态分布和异常", "哪些同步任务最近运行失败了？"],
  "data-sync.task.detail": ["分析当前任务最近一次失败的原因", "检查当前任务配置是否存在风险"],
  "data-sync.task.editor": ["检查当前同步任务配置，指出问题和风险", "帮我优化目标表和并发配置"],
  "datasource.detail": ["检查这个数据源有哪些表", "确认表字段和主键情况"],
};

export function agentPageTitle(page: AgentPage) {
  return PAGE_TITLES[page] ?? page;
}

export function agentPageTabLabel(tab?: string | null) {
  if (!tab) return "";
  return TAB_LABELS[tab] ?? tab;
}

export function agentPageContextKey(context: AgentPageContext) {
  return [context.page, context.objectType, context.objectId ?? ""].join("|");
}

export function agentPageContextSignature(context: AgentPageContext) {
  const normalized: Record<string, string> = {
    page: context.page,
    objectType: context.objectType,
  };
  if (context.objectId) normalized.objectId = context.objectId;
  if (context.objectName) normalized.objectName = context.objectName;
  if (context.tab) normalized.tab = context.tab;
  return JSON.stringify(normalized);
}

export function defaultPagePrompts(page: AgentPage) {
  return DEFAULT_PROMPTS[page] ?? [];
}
