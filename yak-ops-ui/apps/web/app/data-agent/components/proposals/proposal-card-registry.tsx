import type { ReactNode } from "react";

import type {
  AgentExecutionPlanProposal,
  AgentFormProposal,
  AgentFormProposalStatus,
  AgentMetricDraftProposal,
  AgentModelDraftProposal,
  AgentProposal,
} from "@/service/data-agent";
import {
  isExecutionPlanProposal,
  isFormProposal,
  isMetricDraftProposal,
  isModelDraftProposal,
  proposalKind,
} from "@/service/data-agent";
import {
  FormProposalCard,
  type PageAssistantProposalTarget,
} from "../../page-assistant/proposal-card";
import { ExecutionPlanProposalCard } from "../workspace/ExecutionPlanProposalCard";
import { MetricDraftProposalCard } from "../workspace/MetricDraftProposalCard";
import { ModelDraftProposalCard } from "../workspace/ModelDraftProposalCard";

export type ProposalCardContext = {
  onResolve: (
    proposalId: string,
    status: Extract<AgentFormProposalStatus, "applied" | "dismissed">,
  ) => Promise<unknown>;
  onSendPrompt?: (prompt: string) => Promise<unknown> | boolean | void;
  isSending?: boolean;
  form?: {
    target?: PageAssistantProposalTarget;
    onApply: (proposal: AgentFormProposal) => Promise<void>;
    onDismiss: (proposalId: string) => Promise<void>;
  };
};

type ProposalCardRenderer = (proposal: AgentProposal, context: ProposalCardContext) => ReactNode;

const CARD_REGISTRY = new Map<string, ProposalCardRenderer>();

export function registerProposalCard(kind: string, renderer: ProposalCardRenderer): void {
  CARD_REGISTRY.set(kind, renderer);
}

function UnsupportedProposalCard({ kind }: { kind: string }) {
  return (
    <section className="rounded-lg border border-[var(--yak-components-panel-border)] bg-white px-3 py-2.5 text-[11px] leading-5 text-[var(--yak-components-muted-text)]">
      当前版本暂不支持展示该类型提案（{kind}），请刷新页面或升级后重试。
    </section>
  );
}

registerProposalCard("form_proposal", (proposal, context) => {
  if (!isFormProposal(proposal)) return null;
  if (!context.form) {
    return <UnsupportedProposalCard kind="form_proposal" />;
  }
  return (
    <FormProposalCard
      proposal={proposal}
      target={context.form.target}
      onApply={context.form.onApply}
      onDismiss={context.form.onDismiss}
    />
  );
});

registerProposalCard("model_draft_proposal", (proposal, context) => {
  if (!isModelDraftProposal(proposal)) return null;
  return (
    <ModelDraftProposalCard
      proposal={proposal as AgentModelDraftProposal}
      onResolve={context.onResolve}
    />
  );
});

registerProposalCard("metric_draft_proposal", (proposal, context) => {
  if (!isMetricDraftProposal(proposal)) return null;
  return (
    <MetricDraftProposalCard
      proposal={proposal as AgentMetricDraftProposal}
      onResolve={context.onResolve}
    />
  );
});

registerProposalCard("execution_plan_proposal", (proposal, context) => {
  if (!isExecutionPlanProposal(proposal)) return null;
  return (
    <ExecutionPlanProposalCard
      proposal={proposal as AgentExecutionPlanProposal}
      onResolve={context.onResolve}
      onSendPrompt={context.onSendPrompt}
      isSending={context.isSending}
    />
  );
});

export function renderProposalCard(
  proposal: AgentProposal,
  context: ProposalCardContext,
): ReactNode {
  const kind = proposalKind(proposal);
  const renderer = CARD_REGISTRY.get(kind);
  if (!renderer) return <UnsupportedProposalCard kind={kind} />;
  return renderer(proposal, context);
}
