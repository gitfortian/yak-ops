import { Badge, Button } from "@yak-ops/yak-ui";
import { Check, ChevronDown, ChevronUp, Sparkles, X } from "lucide-react";
import { useState } from "react";

import type { AgentFormProposal, AgentPage } from "@/service/data-agent";

export interface PageAssistantProposalTarget {
  page: AgentPage;
  formId: string;
  version: number;
  objectId: string;
  editable: boolean;
  disabledReason?: string;
  getCurrentValue: (path: string) => unknown;
  describePath: (path: string) => string;
  applyProposal: (proposal: AgentFormProposal) => void;
}

function isExpired(proposal: AgentFormProposal) {
  if (!proposal.expiresAt) return false;
  const timestamp = Date.parse(proposal.expiresAt);
  return Number.isFinite(timestamp) && timestamp <= Date.now();
}

function proposalDisabledReason(
  proposal: AgentFormProposal,
  target: PageAssistantProposalTarget | undefined,
) {
  if (proposal.status !== "pending") {
    if (proposal.status === "applied") return "该建议已应用";
    if (proposal.status === "dismissed") return "该建议已忽略";
    return "该建议已过期";
  }
  if (isExpired(proposal)) return "该建议已过期，请重新生成";
  if (!target) return "当前页面不支持应用修改建议";
  if (proposal.page !== target.page) return "修改建议所属页面与当前页面不一致";
  if (proposal.formId !== target.formId) return "修改建议表单与当前表单不一致";
  if (proposal.mode !== "update") return "当前仅支持应用更新表单的建议";
  if (proposal.version !== target.version) {
    return `修改建议版本（${proposal.version}）与当前表单版本（${target.version}）不一致`;
  }
  if (!target.editable) return target.disabledReason || "当前表单不可编辑";
  return undefined;
}

function displayValue(value: unknown) {
  if (value === undefined) return "未设置";
  if (value === null) return "null";
  if (typeof value === "string") return value || '""';
  try {
    return JSON.stringify(value);
  } catch {
    return String(value);
  }
}

function statusLabel(proposal: AgentFormProposal) {
  if (isExpired(proposal) && proposal.status === "pending") return "已过期";
  switch (proposal.status) {
    case "applied":
      return "已应用";
    case "dismissed":
      return "已忽略";
    case "expired":
      return "已过期";
    default:
      return "待处理";
  }
}

function statusTone(proposal: AgentFormProposal) {
  if (isExpired(proposal) && proposal.status === "pending") return "warning" as const;
  switch (proposal.status) {
    case "applied":
      return "success" as const;
    case "dismissed":
    case "expired":
      return "neutral" as const;
    default:
      return "warning" as const;
  }
}

export function FormProposalCard({
  proposal,
  target,
  onApply,
  onDismiss,
}: {
  proposal: AgentFormProposal;
  target?: PageAssistantProposalTarget;
  onApply: (proposal: AgentFormProposal) => Promise<void>;
  onDismiss: (proposalId: string) => Promise<void>;
}) {
  const [expanded, setExpanded] = useState(true);
  const [warningsExpanded, setWarningsExpanded] = useState(false);
  const [busy, setBusy] = useState<"apply" | "dismiss" | null>(null);
  const [error, setError] = useState("");
  const disabledReason = proposalDisabledReason(proposal, target);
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
      setError(failure instanceof Error ? failure.message : "处理修改建议失败，请重试");
    } finally {
      setBusy(null);
    }
  };

  const patchItems = proposal.patch.map((item, index) => {
    const currentValue = target?.getCurrentValue(item.path);
    const pathLabel = target?.describePath(item.path) ?? item.path;
    return (
      <div
        key={item.path + ":" + String(index)}
        className="rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-2.5 py-2"
      >
        <div className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-0.5">
          <span className="text-[12px] font-medium text-[var(--yak-components-panel-text)]">
            {pathLabel}
          </span>
          <span className="break-all font-mono text-[10px] text-[var(--yak-components-muted-text)]">
            {item.path}
          </span>
        </div>
        <div className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-2">
          <div className="min-w-0">
            <div className="mb-0.5 text-[10px] text-[var(--yak-components-muted-text)]">当前值</div>
            <div className="break-words text-xs leading-5 text-[var(--yak-components-muted-text)]">
              {displayValue(currentValue)}
            </div>
          </div>
          <div className="min-w-0">
            <div className="mb-0.5 text-[10px] font-medium text-[var(--yak-components-badge-success-text)]">
              建议值
            </div>
            <div className="break-words text-xs font-medium leading-5 text-[var(--yak-components-panel-text)]">
              {displayValue(item.value)}
            </div>
          </div>
        </div>
      </div>
    );
  });

  return (
    <section className="rounded-lg border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)]">
      <div className="flex items-start gap-2 px-3 py-2.5">
        <span className="mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full bg-[var(--yak-components-badge-success-bg)] text-[var(--yak-components-badge-success-text)]">
          <Sparkles size={13} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold text-[var(--yak-components-panel-text)]">
              AI 表单修改建议
            </span>
            <Badge tone={statusTone(proposal)}>{statusLabel(proposal)}</Badge>
          </div>
          <p className="mb-0 mt-1 text-xs leading-5 text-[var(--yak-components-panel-text)]">
            {proposal.summary}
          </p>
          {disabledReason ? (
            <div className="mt-1 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
              {disabledReason}
            </div>
          ) : null}
        </div>
        <button
          type="button"
          aria-label={expanded ? "收起修改明细" : "展开修改明细"}
          title={expanded ? "收起修改明细" : "展开修改明细"}
          className="flex size-7 shrink-0 cursor-pointer items-center justify-center rounded text-[var(--yak-components-muted-text)] hover:bg-[var(--yak-color-hover)]"
          onClick={() => setExpanded((value) => !value)}
        >
          {expanded ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
        </button>
      </div>

      {expanded ? (
        <div className="border-t border-[var(--yak-components-panel-border)]">
          <div className="space-y-2.5 px-3 py-2.5">
            <div className="space-y-1.5">{patchItems}</div>
            {proposal.warnings.length > 0 ? (
              <div className="rounded-md border border-[var(--yak-components-alert-warning-border)] bg-[var(--yak-components-alert-warning-bg)] px-2.5 py-2 text-[11px] leading-5 text-[var(--yak-components-alert-warning-text)]">
                <div className="mb-0.5 font-medium">注意事项</div>
                {visibleWarnings.map((warning, index) => (
                  <p key={String(index)} className="m-0">
                    {warning}
                  </p>
                ))}
                {proposal.warnings.length > 2 ? (
                  <button
                    type="button"
                    className="mt-1 cursor-pointer border-0 bg-transparent p-0 text-[11px] font-medium text-[var(--yak-components-alert-warning-text)] underline-offset-2 hover:underline"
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
                className="text-[11px] leading-5 text-[var(--yak-components-danger-text)]"
              >
                {error}
              </div>
            ) : null}
          </div>
          <div className="sticky bottom-0 z-10 flex flex-wrap items-center justify-end gap-2 border-t border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-3 py-2">
            <Button
              size="sm"
              variant="ghost"
              isDisabled={busy !== null}
              isPending={busy === "dismiss"}
              onClick={() =>
                void run("dismiss", async () => {
                  await onDismiss(proposal.proposalId);
                })
              }
            >
              <X size={13} />
              忽略
            </Button>
            <Button
              size="sm"
              variant="primary"
              isDisabled={Boolean(disabledReason) || busy !== null || proposal.patch.length === 0}
              isPending={busy === "apply"}
              onClick={() =>
                void run("apply", async () => {
                  await onApply(proposal);
                })
              }
            >
              <Check size={13} />
              应用到表单
            </Button>
          </div>
        </div>
      ) : null}
    </section>
  );
}
