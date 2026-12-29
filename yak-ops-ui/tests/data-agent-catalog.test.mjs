import assert from "node:assert/strict";
import { test } from "node:test";

import {
  loadAgentCatalog,
  normalizeAgentCatalog,
  primeAgentCatalog,
  resetAgentCatalogCache,
  resolveToolCategory,
  resolveToolLabel,
} from "../apps/web/service/data-agent/catalog.ts";
import { createAgentSession } from "../apps/web/service/data-agent/sessions.ts";

test("normalizes the capability catalog and keeps only valid tools", () => {
  const catalog = normalizeAgentCatalog({
    defaultProfile: "planning",
    profiles: [
      { id: "data-sync", label: "数据同步", description: "同步任务", builtin: false },
      { id: "planning", label: "实施规划", description: "跨域计划", builtin: true, default: true },
      { id: "" },
    ],
    tools: {
      custom_tool: { label: "自定义工具", category: "changed", risk: "write" },
      broken_category: { label: "未知分类", category: "mutating" },
      invalid: "not-an-object",
    },
  });

  assert.equal(catalog.defaultProfile, "planning");
  assert.deepEqual(
    catalog.profiles.map((profile) => profile.id),
    ["data-sync", "planning"],
  );
  assert.equal(catalog.profiles[1].default, true);
  assert.equal(catalog.tools.custom_tool.label, "自定义工具");
  assert.equal(catalog.tools.custom_tool.category, "changed");
  assert.equal(catalog.tools.broken_category.category, "other");
  assert.equal(catalog.tools.invalid, undefined);
});

test("tool label and category prefer the live catalog over local fallbacks", () => {
  primeAgentCatalog({
    defaultProfile: "data-sync",
    profiles: [],
    tools: {
      new_api_tool: {
        name: "new_api_tool",
        label: "调用新接口",
        category: "ran",
      },
      list_sync_tasks: {
        name: "list_sync_tasks",
        label: "目录中的任务查询",
        category: "changed",
      },
    },
  });
  try {
    assert.equal(resolveToolLabel("new_api_tool"), "调用新接口");
    assert.equal(resolveToolCategory("new_api_tool"), "ran");
    assert.equal(resolveToolLabel("list_sync_tasks"), "目录中的任务查询");
    assert.equal(resolveToolCategory("list_sync_tasks"), "changed");
    assert.equal(resolveToolLabel("unknown_tool"), "unknown_tool");
    assert.equal(resolveToolCategory("unknown_tool"), "other");
    assert.equal(resolveToolLabel(undefined), "工具调用");
  } finally {
    resetAgentCatalogCache();
  }
});

test("loads the catalog once and returns null on failures without throwing", async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  resetAgentCatalogCache();
  globalThis.fetch = async (input, init) => {
    calls.push({ url: String(input), init });
    return new Response(
      JSON.stringify({
        defaultProfile: "data-sync",
        profiles: [{ id: "data-sync", label: "数据同步", description: "" }],
        tools: { list_sync_tasks: { label: "列出同步任务", category: "exploring" } },
      }),
      { status: 200, headers: { "Content-Type": "application/json" } },
    );
  };
  try {
    const first = await loadAgentCatalog();
    const second = await loadAgentCatalog();
    assert.equal(calls.length, 1);
    assert.equal(calls[0].url, "/yak-ops/agent-api/agent/catalog");
    assert.equal(calls[0].init.method, "GET");
    assert.equal(first?.tools.list_sync_tasks.label, "列出同步任务");
    assert.equal(second, first);
  } finally {
    globalThis.fetch = originalFetch;
    resetAgentCatalogCache();
  }

  globalThis.fetch = async () => new Response("boom", { status: 500 });
  try {
    resetAgentCatalogCache();
    assert.equal(await loadAgentCatalog(), null);
    assert.equal(resolveToolLabel("list_sync_tasks"), "查询同步任务");
  } finally {
    globalThis.fetch = originalFetch;
    resetAgentCatalogCache();
  }
});

test("session creation sends the selected profile and omits empty values", async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (input, init) => {
    calls.push({ url: String(input), init });
    return new Response(JSON.stringify({ sessionId: "sid-1" }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };
  try {
    const identity = { userId: "u-1", workspaceId: "1" };
    await createAgentSession(identity, { profile: "planning" });
    assert.deepEqual(JSON.parse(calls[0].init.body), { profile: "planning" });

    await createAgentSession(identity, {});
    assert.equal(calls[1].init.body, undefined);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
