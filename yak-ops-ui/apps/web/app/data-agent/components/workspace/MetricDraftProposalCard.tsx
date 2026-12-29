import { useState } from "react";
import { Link } from "react-router-dom";
import { useQueryClient } from "@tanstack/react-query";
import { Badge, Button } from "@yak-ops/yak-ui";
import { Check, ExternalLink, Sparkles, X } from "lucide-react";

import type { AgentFormProposalStatus, AgentMetricDraftProposal } from "@/service/data-agent";
import { atomIndicatorApi } from "@/service/data-modeling/indicators/atom-indicator";
import { useModelAccess } from "@/app/data-modeling/components/versions/version-compare";
import { useWorkspace } from "@/hooks/use-workspace";
import { isModelDraftExpired } from "./model-draft-card-state";
import { metricDraftApplyDisabledReason, metricDraftReceipt } from "./metric-draft-card-state";

type ResolveStatus = Extract<AgentFormProposalStatus, "applied" | "dismissed">;

export function MetricDraftProposalCard({
  proposal,
  onResolve,
}: {
  proposal: AgentMetricDraftProposal;
  onResolve: (proposalId: string, status: ResolveStatus) => Promise<unknown>;
}) {
  const queryClient = useQueryClient();
  const { currentWorkspace } = useWorkspace();
  const projectCode = currentWorkspace?.id ?? "";
  const access = useModelAccess(projectCode);
  const [busy, setBusy] = useState<"apply" | "dismiss" | null>(null);
  const [error, setError] = useState("");
  const [createdIndicatorId, setCreatedIndicatorId] = useState("");
  const [warningsExpanded, setWarningsExpanded] = useState(false);
  const expired = proposal.status === "pending" && isModelDraftExpired(proposal);
  const hasWorkspace = Boolean(projectCode);
  const disabledReason = metricDraftApplyDisabledReason({
    status: proposal.status,
    expired,
    hasWorkspace,
    permissionLoading: hasWorkspace && access.isLoading,
    permissionError: hasWorkspace && access.isError,
    canWrite: access.data?.write === true,
  });
  const dismissDisabled = busy !== null || proposal.status !== "pending" || expired;
  const indicator = proposal.payload.indicator;
  const designId = proposal.payload.designId;
  const visibleWarnings =
    !warningsExpanded && proposal.warnings.length > 2
      ? proposal.warnings.slice(0, 2)
      : proposal.warnings;

  const run = async (action: "apply" | "dismiss", task: () => Promise<void>) => {
    if (busy) return;
    setBusy(action);
    setError("");
    try {
      await task();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "处理指标草稿建议失败，请重试");
    } finally {
      setBusy(null);
    }
  };

  const createDraft = async () => {
    if (!projectCode) throw new Error("请先选择工作空间");
    const created = await atomIndicatorApi.create(
      projectCode,
      indicator as Record<string, unknown>,
    );
    const createdId = typeof created === "string" ? created : String(created ?? "");
    if (!createdId) throw new Error("指标草稿已创建但未返回指标ID");
    setCreatedIndicatorId(createdId);
    void queryClient.invalidateQueries({
      queryKey: ["modeling", "indicator-tree", projectCode],
    });
    void queryClient.invalidateQueries({
      queryKey: ["modeling", "indicator-page", projectCode, "atomIndicator"],
    });
    try {
      await onResolve(proposal.proposalId, "applied");
    } catch (failure) {
      setError(
        "指标草稿已创建，但建议状态同步失败：" +
          (failure instanceof Error ? failure.message : "请稍后重试"),
      );
    }
  };

  return (
    <section
      data-testid="metric-draft-card"
      className="rounded-lg border border-[var(--yak-components-panel-border)] bg-white"
    >
      <div className="flex items-start gap-2 px-3 py-2.5">
        <span className="mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full bg-[var(--yak-components-badge-success-bg)] text-[var(--yak-components-badge-success-text)]">
          <Sparkles size={13} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold text-[var(--yak-components-panel-text)]">
              AI 指标草稿建议
            </span>
            <Badge tone={createdIndicatorId ? "success" : "warning"}>
              {createdIndicatorId ? "已创建" : expired ? "已过期" : "待处理"}
            </Badge>
          </div>
          <p className="mb-0 mt-1 text-xs leading-5 text-[var(--yak-components-panel-text)]">
            {proposal.summary}
          </p>
          <div className="mt-1 flex flex-wrap gap-x-3 gap-y-1 text-[11px] text-[var(--yak-components-muted-text)]">
            <span>指标：{proposal.payload.metricName}</span>
            <span>名称：{indicator.cnName}</span>
            <span>英文缩写：{indicator.enShortName}</span>
            {indicator.calculateFunction ? (
              <span>计算函数：{indicator.calculateFunction}</span>
            ) : null}
            {designId ? <span>设计：{designId}</span> : null}
            <span>数据域：{indicator.domainId}</span>
            <span>业务过程：{indicator.busProcessId}</span>
          </div>
          <p className="mb-0 mt-1 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
            业务口径：{indicator.businessCaliber}
          </p>
          {disabledReason && !createdIndicatorId ? (
            <div className="mt-1 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
              {disabledReason}
            </div>
          ) : null}
        </div>
      </div>

      {proposal.warnings.length > 0 ? (
        <div className="mx-3 mb-2 rounded-md border border-[var(--yak-components-alert-warning-border)] bg-[var(--yak-components-alert-warning-bg)] px-2.5 py-2 text-[11px] leading-5 text-[var(--yak-components-alert-warning-text)]">
          <div className="mb-0.5 font-medium">注意事项</div>
          {visibleWarnings.map((warning, index) => (
            <p key={String(index)} className="m-0">
              {warning}
            </p>
          ))}
          {proposal.warnings.length > 2 ? (
            <button
              type="button"
              className="mt-1 cursor-pointer border-0 bg-transparent p-0 text-[11px] font-medium underline-offset-2 hover:underline"
              onClick={() => setWarningsExpanded((value) => !value)}
            >
              {warningsExpanded
                ? "收起注意事项"
                : `展开全部注意事项（${proposal.warnings.length} 条）`}
            </button>
          ) : null}
        </div>
      ) : null}

      {error ? (
        <div
          role="alert"
          className="mx-3 mb-2 text-[11px] leading-5 text-[var(--yak-components-danger-text)]"
        >
          {error}
        </div>
      ) : null}

      {createdIndicatorId ? (
        <div className="mx-3 mb-3 flex flex-wrap items-center justify-between gap-2 rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-color-hover)] px-2.5 py-2 text-xs">
          <span>{metricDraftReceipt(createdIndicatorId)}</span>
          <Link
            className="inline-flex items-center gap-1 font-medium text-[var(--yak-color-primary)] hover:underline"
            to={`/kimball/indicators/atom?indicatorId=${encodeURIComponent(createdIndicatorId)}`}
          >
            打开指标
            <ExternalLink size={12} />
          </Link>
        </div>
      ) : (
        <div className="flex flex-wrap items-center justify-end gap-2 border-t border-[var(--yak-components-panel-border)] px-3 py-2">
          <Button
            size="sm"
            variant="ghost"
            isDisabled={dismissDisabled}
            isPending={busy === "dismiss"}
            onClick={() =>
              void run("dismiss", async () => {
                await onResolve(proposal.proposalId, "dismissed");
              })
            }
          >
            <X size={13} />
            忽略
          </Button>
          <Button
            size="sm"
            variant="primary"
            data-testid="metric-draft-action-create"
            isDisabled={Boolean(disabledReason) || busy !== null}
            isPending={busy === "apply"}
            onClick={() => void run("apply", createDraft)}
          >
            <Check size={13} />
            创建指标草稿
          </Button>
        </div>
      )}
    </section>
  );
}
