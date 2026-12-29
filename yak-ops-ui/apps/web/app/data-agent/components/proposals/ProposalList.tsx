import type { AgentProposal } from "@/service/data-agent";
import { renderProposalCard, type ProposalCardContext } from "./proposal-card-registry";

export function ProposalList({
  proposals,
  context,
  className = "space-y-2",
}: {
  proposals: AgentProposal[];
  context: ProposalCardContext;
  className?: string;
}) {
  if (proposals.length === 0) return null;
  return (
    <div className={className}>
      {proposals.map((proposal) => (
        <div key={proposal.proposalId}>{renderProposalCard(proposal, context)}</div>
      ))}
    </div>
  );
}
