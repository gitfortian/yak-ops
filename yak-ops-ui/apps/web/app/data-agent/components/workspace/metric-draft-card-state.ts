import type { AgentFormProposalStatus } from "@/service/data-agent";

export type MetricDraftApplyGuard = {
  status: AgentFormProposalStatus;
  expired: boolean;
  hasWorkspace: boolean;
  permissionLoading: boolean;
  permissionError: boolean;
  canWrite: boolean;
};

export function metricDraftApplyDisabledReason(state: MetricDraftApplyGuard): string | undefined {
  if (state.status !== "pending") return "该建议已处理";
  if (state.expired) return "该建议已过期，请重新生成";
  if (!state.hasWorkspace) return "请先选择工作空间";
  if (state.permissionLoading) return "正在检查项目写权限...";
  if (state.permissionError) return "无法确认项目写权限，请稍后重试";
  if (!state.canWrite) return "当前用户没有该项目的模型写权限";
  return undefined;
}

export function metricDraftReceipt(createdIndicatorId: string) {
  return `指标草稿已创建：${createdIndicatorId}（submit=false；未生成版本、未发布，派生/复合指标需人工处理）`;
}
