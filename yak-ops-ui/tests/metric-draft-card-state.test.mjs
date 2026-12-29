import assert from "node:assert/strict";
import { test } from "node:test";

import {
  metricDraftApplyDisabledReason,
  metricDraftReceipt,
} from "../apps/web/app/data-agent/components/workspace/metric-draft-card-state.ts";
import {
  isMetricDraftProposal,
  parseAgentProposal,
} from "../apps/web/service/data-agent/proposal-parsers.ts";

test("metric draft card disables apply when expired, without workspace or write permission", () => {
  const base = {
    status: "pending",
    expired: false,
    hasWorkspace: true,
    permissionLoading: false,
    permissionError: false,
    canWrite: true,
  };
  assert.equal(metricDraftApplyDisabledReason(base), undefined);
  assert.match(metricDraftApplyDisabledReason({ ...base, expired: true }) ?? "", /过期/);
  assert.match(metricDraftApplyDisabledReason({ ...base, hasWorkspace: false }) ?? "", /工作空间/);
  assert.match(metricDraftApplyDisabledReason({ ...base, permissionLoading: true }) ?? "", /检查/);
  assert.match(
    metricDraftApplyDisabledReason({ ...base, permissionError: true }) ?? "",
    /无法确认/,
  );
  assert.match(metricDraftApplyDisabledReason({ ...base, canWrite: false }) ?? "", /写权限/);
  assert.match(metricDraftApplyDisabledReason({ ...base, status: "applied" }) ?? "", /已处理/);
});

test("metric draft card builds a receipt and parses proposals", () => {
  assert.match(metricDraftReceipt("indicator-1"), /indicator-1/);
  assert.match(metricDraftReceipt("indicator-1"), /submit=false/);

  const proposal = parseAgentProposal({
    proposalId: "prop_metric",
    type: "metric_draft_proposal",
    summary: "指标草稿",
    warnings: [],
    status: "pending",
    payload: {
      designId: "test-design",
      metricName: "sales_amount",
      indicator: {
        enShortName: "sales_amount",
        cnName: "销售额",
        businessCaliber: "支付金额合计",
        domainId: "domain-1",
        busProcessId: "process-1",
      },
    },
  });
  assert.ok(proposal && isMetricDraftProposal(proposal));
  assert.equal(proposal.payload.indicator.enShortName, "sales_amount");
});
