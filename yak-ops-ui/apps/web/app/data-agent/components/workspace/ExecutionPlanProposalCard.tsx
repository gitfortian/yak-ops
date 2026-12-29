import { useState } from "react";
import { useNavigate } from "react-router-dom";
import { Badge, Button } from "@yak-ops/yak-ui";
import {
  ArrowRight,
  Check,
  CheckCircle2,
  ExternalLink,
  ListChecks,
  Sparkles,
  X,
} from "lucide-react";

import type {
  AgentExecutionPlanProposal,
  AgentExecutionPlanStep,
  AgentFormProposalStatus,
} from "@/service/data-agent";
import {
  buildPlanStepPrompt,
  planDisplayStatus,
  planExecutionKindLabel,
  planStepDisabledReason,
} from "../../plan-handoff";

type ResolveStatus = Extract<AgentFormProposalStatus, "applied" | "dismissed">;

function statusLabel(status: ReturnType<typeof planDisplayStatus>): string {
  switch (status) {
    case "applied":
      return "已采用";
    case "dismissed":
      return "已忽略";
    case "expired":
      return "已过期";
    default:
      return "待确认";
  }
}

export function ExecutionPlanProposalCard({
  proposal,
  onResolve,
  onSendPrompt,
  isSending = false,
}: {
  proposal: AgentExecutionPlanProposal;
  onResolve: (proposalId: string, status: ResolveStatus) => Promise<unknown>;
  onSendPrompt?: (prompt: string) => Promise<unknown> | boolean | void;
  isSending?: boolean;
}) {
  const navigate = useNavigate();
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState("");
  const [warningsExpanded, setWarningsExpanded] = useState(false);
  const displayStatus = planDisplayStatus(proposal);
  const expired = displayStatus === "expired";
  const payload = proposal.payload;
  const visibleWarnings =
    !warningsExpanded && proposal.warnings.length > 2
      ? proposal.warnings.slice(0, 2)
      : proposal.warnings;

  const run = async (action: string, task: () => Promise<void>) => {
    if (busy) return;
    setBusy(action);
    setError("");
    try {
      await task();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "处理实施计划失败，请重试");
    } finally {
      setBusy(null);
    }
  };

  const handleStep = (step: AgentExecutionPlanStep) => {
    const reason = planStepDisabledReason({
      proposal,
      step,
      expired,
      isSending,
      hasSendPrompt: Boolean(onSendPrompt),
    });
    if (reason || busy) return;
    if (step.executionKind === "planning_agent") {
      if (!onSendPrompt) return;
      void run("step:" + step.id, async () => {
        const result = await onSendPrompt(buildPlanStepPrompt(proposal, step));
        if (result === false) throw new Error("步骤消息发送失败，请重试");
      });
      return;
    }
    if (step.executionKind === "page_assistant") {
      navigate(step.handoff.route ?? "", {
        state: { pageAssistantPrompt: buildPlanStepPrompt(proposal, step) },
      });
      return;
    }
    if (step.executionKind === "native_page") {
      navigate(step.handoff.route ?? "");
    }
  };

  return (
    <section
      data-testid="execution-plan-card"
      className="rounded-lg border border-[var(--yak-components-panel-border)] bg-white"
    >
      <div className="flex items-start gap-2 px-3 py-2.5">
        <span className="mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full bg-[var(--yak-components-badge-success-bg)] text-[var(--yak-components-badge-success-text)]">
          <Sparkles size={13} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold text-[var(--yak-components-panel-text)]">
              AI 实施计划
            </span>
            <Badge
              tone={
                displayStatus === "applied"
                  ? "success"
                  : displayStatus === "pending"
                    ? "warning"
                    : displayStatus === "expired"
                      ? "danger"
                      : "neutral"
              }
            >
              {statusLabel(displayStatus)}
            </Badge>
          </div>
          <p className="mb-0 mt-1 text-xs font-medium leading-5 text-[var(--yak-components-panel-text)]">
            {payload.title}
          </p>
          <p className="mb-0 mt-1 text-xs leading-5 text-[var(--yak-components-panel-text)]">
            {proposal.summary}
          </p>
          <div className="mt-1 flex flex-wrap gap-x-3 gap-y-1 text-[11px] text-[var(--yak-components-muted-text)]">
            <span>步骤：{payload.steps.length}</span>
            <span>验收项：{payload.requirement.acceptance.length}</span>
            <span>盘点资产：{payload.inventory.length}</span>
            <span>计划：{payload.planId}</span>
          </div>
        </div>
      </div>

      <div className="mx-3 mb-2 rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-color-hover)] px-2.5 py-2 text-[11px] leading-5">
        <div className="font-medium text-[var(--yak-components-panel-text)]">需求目标</div>
        <p className="m-0 mt-0.5 text-[var(--yak-components-panel-text)]">
          {payload.requirement.goal}
        </p>
        {payload.requirement.acceptance.length > 0 ? (
          <div className="mt-1.5 space-y-0.5">
            <div className="font-medium text-[var(--yak-components-panel-text)]">验收标准</div>
            {payload.requirement.acceptance.map((item, index) => (
              <div
                key={String(index)}
                className="flex items-start gap-1 text-[var(--yak-components-muted-text)]"
              >
                <CheckCircle2 size={12} className="mt-0.5 shrink-0" />
                <span>{item}</span>
              </div>
            ))}
          </div>
        ) : null}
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

      <div className="mx-3 mb-2 space-y-2">
        {payload.steps.map((step, index) => {
          const disabledReason = planStepDisabledReason({
            proposal,
            step,
            expired,
            isSending,
            hasSendPrompt: Boolean(onSendPrompt),
          });
          const stepBusy = busy === "step:" + step.id;
          const canAct = step.executionKind !== "manual";
          return (
            <div
              key={step.id}
              data-testid={"plan-step-" + step.id}
              className="rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-2.5 py-2"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="inline-flex size-4 items-center justify-center rounded-full bg-[var(--yak-color-hover)] text-[10px] font-medium text-[var(--yak-components-muted-text)]">
                      {index + 1}
                    </span>
                    <span className="text-xs font-medium text-[var(--yak-components-panel-text)]">
                      {step.title}
                    </span>
                    <span className="text-[10px] text-[var(--yak-components-muted-text)]">
                      {step.id}
                    </span>
                  </div>
                  <div className="mt-1 flex flex-wrap gap-x-2 gap-y-0.5 text-[10px] text-[var(--yak-components-muted-text)]">
                    <span>{step.domain}</span>
                    <span>{planExecutionKindLabel(step.executionKind)}</span>
                    {step.dependsOn.length > 0 ? (
                      <span>依赖：{step.dependsOn.join("、")}</span>
                    ) : null}
                  </div>
                  <p className="mb-0 mt-1 text-[11px] leading-5 text-[var(--yak-components-panel-text)]">
                    {step.action}
                  </p>
                  <div className="mt-1 text-[10px] leading-5 text-[var(--yak-components-muted-text)]">
                    验收：{step.verification.description}
                    <span>（{step.verification.tools.join("、")}）</span>
                  </div>
                  {canAct && disabledReason ? (
                    <div className="mt-1 text-[10px] text-[var(--yak-components-muted-text)]">
                      {disabledReason}
                    </div>
                  ) : null}
                </div>
                {canAct ? (
                  <Button
                    size="sm"
                    variant={step.executionKind === "planning_agent" ? "primary" : "secondary"}
                    data-testid={"plan-step-action-" + step.id}
                    isDisabled={Boolean(disabledReason) || busy !== null}
                    isPending={stepBusy}
                    onClick={() => handleStep(step)}
                  >
                    {step.executionKind === "planning_agent" ? (
                      <>
                        <ArrowRight size={12} />
                        在当前会话继续
                      </>
                    ) : (
                      <>
                        <ExternalLink size={12} />
                        去处理
                      </>
                    )}
                  </Button>
                ) : null}
              </div>
            </div>
          );
        })}
      </div>

      {displayStatus === "pending" ? (
        <div className="flex flex-wrap items-center justify-end gap-2 border-t border-[var(--yak-components-panel-border)] px-3 py-2">
          <Button
            size="sm"
            variant="ghost"
            isDisabled={busy !== null}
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
            isDisabled={busy !== null}
            isPending={busy === "apply"}
            onClick={() =>
              void run("apply", async () => {
                await onResolve(proposal.proposalId, "applied");
              })
            }
          >
            <Check size={13} />
            采用计划
          </Button>
        </div>
      ) : displayStatus === "applied" ? (
        <div className="flex items-center gap-1.5 border-t border-[var(--yak-components-panel-border)] px-3 py-2 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
          <ListChecks size={13} />
          计划已采用；请按步骤逐步执行，写操作仍需在对应页面确认。
        </div>
      ) : (
        <div className="border-t border-[var(--yak-components-panel-border)] px-3 py-2 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
          {displayStatus === "expired" ? "该计划已过期，请重新生成。" : "该计划已忽略。"}
        </div>
      )}
    </section>
  );
}
