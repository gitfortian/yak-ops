import assert from "node:assert/strict";
import { test } from "node:test";

import {
  agentPageContextKey,
  agentPageContextSignature,
  agentPageTabLabel,
  agentPageTitle,
  defaultPagePrompts,
} from "../apps/web/app/data-agent/page-assistant/page-context-labels.ts";
import {
  createAgentSession,
  resolveAgentFormProposal,
} from "../apps/web/service/data-agent/sessions.ts";

test("page context key ignores tab and object name while signature tracks them", () => {
  const detail = {
    page: "data-sync.task.detail",
    objectType: "data-sync-task",
    objectId: "42",
    objectName: "orders_sync",
    tab: "instances",
  };
  const tabChanged = { ...detail, tab: "logs" };
  const renamed = { ...detail, objectName: "orders_sync_v2" };
  const otherTask = { ...detail, objectId: "43" };
  const otherPage = { ...detail, page: "data-sync.task.editor" };

  assert.equal(agentPageContextKey(detail), "data-sync.task.detail|data-sync-task|42");
  assert.equal(agentPageContextKey(detail), agentPageContextKey(tabChanged));
  assert.equal(agentPageContextKey(detail), agentPageContextKey(renamed));
  assert.notEqual(agentPageContextKey(detail), agentPageContextKey(otherTask));
  assert.notEqual(agentPageContextKey(detail), agentPageContextKey(otherPage));

  assert.notEqual(agentPageContextSignature(detail), agentPageContextSignature(tabChanged));
  assert.notEqual(agentPageContextSignature(detail), agentPageContextSignature(renamed));
});

test("list page context omits objectId and produces a stable signature", () => {
  const listContext = {
    page: "data-sync.task.list",
    objectType: "data-sync-task",
    tab: "list",
  };
  assert.equal(agentPageContextKey(listContext), "data-sync.task.list|data-sync-task|");
  assert.equal(
    agentPageContextSignature(listContext),
    '{"page":"data-sync.task.list","objectType":"data-sync-task","tab":"list"}',
  );
});

test("labels and default prompts cover registered pages", () => {
  assert.equal(agentPageTitle("data-sync.task.editor"), "同步任务编辑");
  assert.equal(agentPageTitle("modeling.dimension.workbench"), "维度模型工作台");
  assert.equal(agentPageTitle("modeling.indicator.workbench"), "指标工作台");
  assert.equal(agentPageTitle("data-quality.overview"), "数据质量概览");
  assert.equal(agentPageTitle("data-quality.execution.detail"), "数据质量运行详情");
  assert.equal(agentPageTitle("data-service.overview"), "数据服务概览");
  assert.equal(agentPageTitle("data-service.alerts"), "数据服务告警");
  assert.equal(agentPageTitle("data-service.detail"), "数据服务详情");
  assert.equal(agentPageTabLabel("instances"), "执行实例");
  assert.equal(agentPageTabLabel("editor"), "模型编辑");
  assert.equal(agentPageTabLabel("atom"), "原子指标");
  assert.equal(agentPageTabLabel("derived"), "派生指标");
  assert.equal(agentPageTabLabel("composite"), "复合指标");
  assert.equal(agentPageTabLabel("current"), "本次运行记录");
  assert.equal(agentPageTabLabel("history"), "历史运行记录");
  assert.equal(agentPageTabLabel("handling"), "问题处理");
  assert.equal(agentPageTabLabel("log"), "原始日志");
  assert.equal(agentPageTabLabel("alerts"), "告警");
  assert.equal(
    agentPageContextKey({ page: "data-sync.task.list", objectType: "data-sync-task" }),
    "data-sync.task.list|data-sync-task|",
  );
  assert.equal(
    agentPageContextKey({ page: "data-quality.overview", objectType: "data-quality" }),
    "data-quality.overview|data-quality|",
  );
  assert.equal(
    agentPageContextKey({ page: "data-service.overview", objectType: "data-service" }),
    "data-service.overview|data-service|",
  );
  assert.equal(
    agentPageContextKey({
      page: "data-service.detail",
      objectType: "data-service-api",
      objectId: "6",
    }),
    "data-service.detail|data-service-api|6",
  );
  assert.ok(defaultPagePrompts("data-sync.task.list").length > 0);
  assert.ok(defaultPagePrompts("modeling.dimension.workbench").length > 0);
  assert.ok(defaultPagePrompts("modeling.indicator.workbench").length > 0);
  assert.ok(defaultPagePrompts("data-quality.overview").length > 0);
  assert.ok(defaultPagePrompts("data-quality.execution.detail").length > 0);
  assert.ok(defaultPagePrompts("data-service.overview").length > 0);
  assert.ok(defaultPagePrompts("data-service.alerts").length > 0);
  assert.ok(defaultPagePrompts("data-service.detail").length > 0);
});

test("page session and proposal requests follow the agent HTTP contract", async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (input, init) => {
    calls.push({ url: String(input), init });
    const body =
      calls.length === 1
        ? {
            sessionId: "sid-1",
            created: false,
            pageContext: { page: "data-sync.task.list", objectType: "data-sync-task", tab: "list" },
          }
        : { proposal: { proposalId: "prop_1", status: "applied" } };
    return new Response(JSON.stringify(body), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };
  try {
    const identity = { userId: "u-1", workspaceId: "1" };
    const session = await createAgentSession(identity, {
      pageContext: {
        page: "data-sync.task.list",
        objectType: "data-sync-task",
        tab: "list",
      },
    });
    assert.equal(session.sessionId, "sid-1");
    assert.equal(calls[0].url, "/yak-ops/agent-api/agent/sessions");
    assert.equal(calls[0].init.method, "POST");
    assert.deepEqual(JSON.parse(calls[0].init.body), {
      page: "data-sync.task.list",
      objectType: "data-sync-task",
      tab: "list",
    });

    await resolveAgentFormProposal("sid-1", "prop_1", "applied", identity);
    assert.equal(calls[1].url, "/yak-ops/agent-api/agent/sessions/sid-1/proposals/prop_1");
    assert.deepEqual(JSON.parse(calls[1].init.body), { status: "applied" });
  } finally {
    globalThis.fetch = originalFetch;
  }
});
