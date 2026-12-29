import type { AgentPage, AgentPageContext } from "@/service/data-agent";

const PAGE_TITLES: Record<AgentPage, string> = {
  "datasource.detail": "数据源详情",
  "data-sync.task.list": "数据同步任务列表",
  "data-sync.task.detail": "同步任务详情",
  "data-sync.task.editor": "同步任务编辑",
  "modeling.dimension.workbench": "维度模型工作台",
  "modeling.indicator.workbench": "指标工作台",
  "data-quality.overview": "数据质量概览",
  "data-quality.execution.detail": "数据质量运行详情",
  "data-service.overview": "数据服务概览",
  "data-service.alerts": "数据服务告警",
  "data-service.detail": "数据服务详情",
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
  editor: "模型编辑",
  atom: "原子指标",
  derived: "派生指标",
  composite: "复合指标",
  current: "本次运行记录",
  history: "历史运行记录",
  handling: "问题处理",
  log: "原始日志",
  alerts: "告警",
};

const DEFAULT_PROMPTS: Record<AgentPage, string[]> = {
  "data-sync.task.list": ["概览当前数据同步任务的状态分布和异常", "哪些同步任务最近运行失败了？"],
  "data-sync.task.detail": ["分析当前任务最近一次失败的原因", "检查当前任务配置是否存在风险"],
  "data-sync.task.editor": ["检查当前同步任务配置，指出问题和风险", "帮我优化目标表和并发配置"],
  "datasource.detail": ["检查这个数据源有哪些表", "确认表字段和主键情况"],
  "modeling.dimension.workbench": [
    "检查当前模型发布前的完整性和阻塞项",
    "当前模型有版本和发布历史吗？最近状态怎么样？",
  ],
  "modeling.indicator.workbench": [
    "检查当前指标发布前的完整性和阻塞项",
    "当前指标有版本历史吗？提交状态怎么样？",
  ],
  "data-quality.overview": [
    "总结当前项目的数据质量现状和主要风险",
    "哪些已发布模型表缺少质量规则或监控？",
    "最近有哪些质量问题需要优先处理？",
  ],
  "data-quality.execution.detail": [
    "解释当前运行的结果和失败原因",
    "哪些规则存在问题或尚未处理？",
    "针对当前运行给出排查和修复建议",
  ],
  "data-service.overview": [
    "总结当前项目数据服务的运行情况和主要风险",
    "哪些 API 调用失败或耗时偏高？",
    "有哪些 API 存在未读告警或缺少告警规则？",
  ],
  "data-service.alerts": [
    "总结当前未读的数据服务告警",
    "这些告警分别对应哪些 API，应该先处理哪个？",
    "检查出现告警的 API 是否配置了告警规则",
  ],
  "data-service.detail": [
    "检查当前 API 的配置和运行风险",
    "当前 API 最近调用有没有异常或失败？",
    "当前 API 的告警规则和未读告警情况怎么样？",
  ],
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
