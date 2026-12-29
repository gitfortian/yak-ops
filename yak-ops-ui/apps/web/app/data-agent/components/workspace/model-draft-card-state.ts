import type { AgentFormProposalStatus } from "@/service/data-agent";

export type ModelDraftApplyGuard = {
  status: AgentFormProposalStatus;
  expired: boolean;
  hasWorkspace: boolean;
  permissionLoading: boolean;
  permissionError: boolean;
  canWrite: boolean;
};

export function isModelDraftExpired(
  proposal: { expiresAt?: string | null; status?: AgentFormProposalStatus },
  now = Date.now(),
) {
  if (!proposal.expiresAt) return false;
  const timestamp = Date.parse(proposal.expiresAt);
  return Number.isFinite(timestamp) && timestamp <= now;
}

export function modelDraftApplyDisabledReason(state: ModelDraftApplyGuard): string | undefined {
  if (state.status !== "pending") return "该建议已处理";
  if (state.expired) return "该建议已过期，请重新生成";
  if (!state.hasWorkspace) return "请先选择工作空间";
  if (state.permissionLoading) return "正在检查项目写权限...";
  if (state.permissionError) return "无法确认项目写权限，请稍后重试";
  if (!state.canWrite) return "当前用户没有该项目的模型写权限";
  return undefined;
}

export function modelDraftReceipt(createdModelId: string, fieldCount: number) {
  return `模型草稿已创建：${createdModelId}（${fieldCount} 个字段；未生成版本、未发布、未建同步任务）`;
}
