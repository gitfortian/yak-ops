import assert from "node:assert/strict";
import { test } from "node:test";

import { parseAgentProposal, parseAgentSseFrame } from "../apps/web/service/data-agent/stream.ts";

test("parses form proposal SSE events into a typed proposal payload", () => {
  const event = parseAgentSseFrame(`event: form_proposal
id: 7
data: {"type":"form_proposal","seq":7,"toolCallId":"call-1","replyId":"reply-1","proposal":{"proposalId":"prop_1","page":"data-sync.task.editor","formId":"data-sync-task-editor","mode":"update","version":2,"summary":"调整目标表","patch":[{"path":"/tables/0/target","value":"dwd.orders"}],"warnings":["请确认目标表存在"],"status":"pending","createdAt":"2026-12-23T00:00:00Z","expiresAt":"2026-12-23T00:30:00Z"}}

`);

  assert.equal(event?.type, "form_proposal");
  if (event?.type !== "form_proposal") return;
  assert.equal(event.proposal.proposalId, "prop_1");
  assert.equal(event.proposal.formId, "data-sync-task-editor");
  assert.equal(event.proposal.version, 2);
  assert.equal(event.proposal.patch[0].path, "/tables/0/target");
  assert.equal(event.proposal.patch[0].value, "dwd.orders");
  assert.deepEqual(event.proposal.warnings, ["请确认目标表存在"]);
  assert.equal(event.proposal.status, "pending");
  assert.equal(event.toolCallId, "call-1");
  assert.equal(event.replyId, "reply-1");
  assert.equal(event.seq, 7);
});

test("ignores malformed form proposal SSE events", () => {
  const event = parseAgentSseFrame(`event: form_proposal
data: {"type":"form_proposal","proposal":{"proposalId":"prop_1","page":"data-sync.task.editor","formId":"data-sync-task-editor","patch":"invalid"}}

`);

  assert.equal(event, null);
});

test("parses typed model draft proposal SSE events", () => {
  const proposal = {
    proposalId: "prop_model_1",
    type: "model_draft_proposal",
    schemaVersion: 1,
    summary: "根据设计 test-design 创建模型草稿",
    warnings: ["不会自动创建指标"],
    status: "pending",
    createdAt: "2026-12-28T00:00:00Z",
    expiresAt: "2026-12-28T00:30:00Z",
    payload: {
      designId: "test-design",
      table: { dwhId: "layer-1", tableType: "DIMENSION", tableName: "dim_product" },
      fields: [{ fieldName: "product_id", dataType: "VARCHAR", length: 32, primaryFlag: true }],
    },
  };
  const event = parseAgentSseFrame(`event: proposal
data: ${JSON.stringify({ type: "proposal", seq: 8, toolCallId: "call-2", replyId: "reply-2", proposal })}

`);

  assert.equal(event?.type, "proposal");
  if (event?.type !== "proposal") return;
  assert.equal(event.proposal.proposalId, "prop_model_1");
  assert.equal(event.proposal.payload.designId, "test-design");
  assert.equal(event.proposal.payload.table.tableName, "dim_product");
  assert.equal(event.proposal.payload.fields[0].fieldName, "product_id");
  assert.deepEqual(event.proposal.warnings, ["不会自动创建指标"]);
  assert.equal(event.toolCallId, "call-2");
  assert.equal(event.seq, 8);
});

test("ignores malformed typed proposal events and parses restored proposals", () => {
  assert.equal(
    parseAgentSseFrame(`event: proposal
data: {"type":"proposal","proposal":{"proposalId":"bad","type":"model_draft_proposal","payload":{},"status":"pending"}}

`),
    null,
  );
  assert.equal(
    parseAgentSseFrame(`event: proposal
data: {"type":"proposal","proposal":{"proposalId":"bad2","type":"model_draft_proposal","payload":{"table":{"dwhId":"layer-1","tableType":"DIMENSION","tableName":"dim_product"},"fields":[]},"status":"pending"}}

`),
    null,
  );
  assert.equal(
    parseAgentSseFrame(`event: proposal
data: {"type":"proposal","proposal":{"proposalId":"bad3","type":"model_draft_proposal","payload":{"table":{"dwhId":"layer-1","tableType":"DIMENSION","tableName":" "},"fields":[{"fieldName":"id"}]},"status":"pending"}}

`),
    null,
  );
  const restored = parseAgentProposal({
    proposalId: "prop_form_1",
    page: "data-sync.task.editor",
    formId: "data-sync-task-editor",
    mode: "update",
    version: 2,
    patch: [{ path: "/tables/0/target", value: "orders" }],
    summary: "调整目标表",
    warnings: [],
    status: "pending",
  });
  assert.equal(restored?.type, undefined);
  assert.equal(restored && "patch" in restored ? restored.patch[0].path : "", "/tables/0/target");
});

test("drops malformed patch entries and defaults unknown status to pending", () => {
  const event = parseAgentSseFrame(`event: form_proposal
data: {"type":"form_proposal","proposal":{"proposalId":"prop_2","page":"data-sync.task.editor","formId":"data-sync-task-editor","version":2,"mode":"update","summary":"","patch":[{"path":"/tables/0/target","value":"orders"},{"value":"ignored"}],"warnings":["warn",1],"status":"unexpected"}}

`);

  assert.equal(event?.type, "form_proposal");
  if (event?.type !== "form_proposal") return;
  assert.equal(event.proposal.patch.length, 1);
  assert.deepEqual(event.proposal.warnings, ["warn"]);
  assert.equal(event.proposal.status, "pending");
  assert.equal(event.proposal.summary, "AI 表单修改建议");
});

const sampleExecutionPlan = {
  proposalId: "prop_plan_1",
  type: "execution_plan_proposal",
  schemaVersion: 1,
  summary: "实施计划：热点商品销售分析",
  warnings: ["设计假设：主键待验证"],
  status: "pending",
  createdAt: "2026-12-28T00:00:00Z",
  expiresAt: "2026-12-28T00:30:00Z",
  payload: {
    planId: "plan-test",
    title: "热点商品销售分析落地计划",
    requirement: {
      goal: "支持每日热点商品销售分析",
      deliverables: ["商品维、销售事实表"],
      inScope: ["DWD 层"],
      outOfScope: ["实时链路"],
      acceptance: ["Top20 可按日查询"],
    },
    inventory: [
      {
        assetType: "table",
        id: "orders",
        name: "orders",
        status: "available",
      },
    ],
    gaps: [
      {
        description: "缺少目标表同步任务",
        impact: "数据无法按日更新",
        resolution: "创建同步任务",
      },
    ],
    steps: [
      {
        id: "step-1",
        title: "生成模型设计与草稿提案",
        domain: "modeling",
        actionType: "model_design",
        action: "输出设计并生成模型草稿提案",
        dependsOn: [],
        executionKind: "planning_agent",
        handoff: { instruction: "按需求与盘点结果生成" },
        verification: {
          description: "模型草稿存在且字段完整",
          tools: ["list_dimensions", "get_dimension_fields"],
        },
      },
      {
        id: "step-2",
        title: "配置同步任务",
        domain: "data-sync",
        actionType: "handoff",
        action: "在数据同步页面创建任务",
        dependsOn: ["step-1"],
        executionKind: "native_page",
        handoff: { route: "/data-sync?create=1" },
        verification: {
          description: "任务存在且为 ONLINE",
          tools: ["list_sync_tasks", "get_sync_task"],
        },
      },
    ],
    assumptions: ["主键/粒度暂按源表元数据假设"],
    openQuestions: ["退款是否计入销售额"],
    validationWarnings: [],
  },
};

test("parses execution plan proposal SSE events", () => {
  const event = parseAgentSseFrame(`event: proposal
data: ${JSON.stringify({
    type: "proposal",
    seq: 9,
    toolCallId: "call-plan",
    replyId: "reply-plan",
    proposal: sampleExecutionPlan,
  })}

`);

  assert.equal(event?.type, "proposal");
  if (event?.type !== "proposal") return;
  assert.equal(event.proposal.type, "execution_plan_proposal");
  if (event.proposal.type !== "execution_plan_proposal") return;
  assert.equal(event.proposal.payload.planId, "plan-test");
  assert.equal(event.proposal.payload.steps[1].dependsOn[0], "step-1");
  assert.equal(event.proposal.payload.steps[1].executionKind, "native_page");
  assert.equal(event.proposal.payload.steps[1].handoff.route, "/data-sync?create=1");
  assert.equal(event.toolCallId, "call-plan");
});

test("rejects malformed execution plan proposals and unknown proposal types", () => {
  const clone = () => JSON.parse(JSON.stringify(sampleExecutionPlan));
  const cases = [];

  const duplicate = clone();
  duplicate.payload.steps[1].id = "step-1";
  cases.push(duplicate);

  const cycle = clone();
  cycle.payload.steps[0].dependsOn = ["step-2"];
  cases.push(cycle);

  const badRoute = clone();
  badRoute.payload.steps[1].handoff.route = "https://evil.example/data-sync";
  cases.push(badRoute);

  const planningWrite = clone();
  planningWrite.payload.steps[0].actionType = "handoff";
  cases.push(planningWrite);

  const pageAssistantOnModeling = clone();
  pageAssistantOnModeling.payload.steps[1].executionKind = "page_assistant";
  pageAssistantOnModeling.payload.steps[1].handoff.route = "/kimball/models/positive";
  cases.push(pageAssistantOnModeling);

  for (const proposal of cases) {
    assert.equal(
      parseAgentSseFrame(`event: proposal
data: ${JSON.stringify({ type: "proposal", proposal })}

`),
      null,
    );
  }
  assert.equal(
    parseAgentProposal({ proposalId: "unknown", type: "unknown_proposal", status: "pending" }),
    null,
  );
  assert.equal(
    parseAgentProposal({
      ...clone(),
    })?.type,
    "execution_plan_proposal",
  );
});

const sampleMetricDraft = {
  proposalId: "prop_metric_1",
  type: "metric_draft_proposal",
  schemaVersion: 1,
  summary: "根据设计 test-design 创建原子指标草稿：销售额（sales_amount）",
  warnings: ["指标草稿仅创建 submit=false 的原子指标"],
  status: "pending",
  createdAt: "2026-12-29T00:00:00Z",
  expiresAt: "2026-12-29T00:30:00Z",
  payload: {
    designId: "test-design",
    metricName: "sales_amount",
    indicator: {
      enShortName: "sales_amount",
      enName: "sales_amount",
      cnName: "销售额",
      businessCaliber: "支付金额合计",
      domainId: "domain-1",
      busProcessId: "process-1",
      busTypeId: "type-1",
      calculateFunction: "SUM",
      decimalNumber: 2,
      removeDuplicates: true,
      remark: "公式：sum(payment_value)",
    },
  },
};

test("parses metric draft proposal SSE events", () => {
  const event = parseAgentSseFrame(`event: proposal
data: ${JSON.stringify({
    type: "proposal",
    seq: 10,
    toolCallId: "call-metric",
    proposal: sampleMetricDraft,
  })}

`);

  assert.equal(event?.type, "proposal");
  if (event?.type !== "proposal") return;
  assert.equal(event.proposal.type, "metric_draft_proposal");
  if (event.proposal.type !== "metric_draft_proposal") return;
  assert.equal(event.proposal.payload.metricName, "sales_amount");
  assert.equal(event.proposal.payload.indicator.cnName, "销售额");
  assert.equal(event.proposal.payload.indicator.domainId, "domain-1");
  assert.equal(event.proposal.payload.indicator.calculateFunction, "SUM");
});

test("rejects malformed metric draft proposals", () => {
  const clone = () => JSON.parse(JSON.stringify(sampleMetricDraft));
  const cases = [];

  const missingName = clone();
  missingName.payload.indicator.enShortName = " ";
  cases.push(missingName);

  const missingDomain = clone();
  missingDomain.payload.indicator.domainId = "";
  cases.push(missingDomain);

  const negativeDecimal = clone();
  negativeDecimal.payload.indicator.decimalNumber = -1;
  cases.push(negativeDecimal);

  for (const proposal of cases) {
    assert.equal(
      parseAgentSseFrame(`event: proposal
data: ${JSON.stringify({ type: "proposal", proposal })}

`),
      null,
    );
  }
});
