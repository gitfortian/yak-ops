import assert from "node:assert/strict";
import { test } from "node:test";

import {
  applyFormProposal,
  DATA_SYNC_EDITOR_PROPOSAL_CONTRACT,
  describeFormPath,
  readFormValue,
  validateFormProposal,
} from "../apps/web/app/data-sync/editor/agent/form-proposal.ts";

function definition() {
  return {
    version: 2,
    mode: "OFFLINE",
    strategy: "FULL",
    source: { type: "mysql", datasourceId: "1", options: {} },
    sink: { type: "doris", datasourceId: "2", options: {} },
    tables: [{ source: { database: "shop", table: "orders" } }],
    excludeTables: [],
    schema: {},
    execution: {},
  };
}

function proposal(patch, overrides = {}) {
  return {
    proposalId: "prop_1",
    page: "data-sync.task.editor",
    formId: "data-sync-task-editor",
    mode: "update",
    version: 2,
    summary: "调整配置",
    patch,
    warnings: [],
    status: "pending",
    createdAt: new Date().toISOString(),
    expiresAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
    ...overrides,
  };
}

test("applies allowlisted v2 scalar and optional leaf patches immutably", () => {
  const source = definition();
  const result = applyFormProposal(
    source,
    proposal([
      { path: "/mode", value: "REALTIME" },
      { path: "/strategy", value: "FULL_INCREMENTAL" },
      { path: "/source/datasourceId", value: "11" },
      { path: "/sink/datasourceId", value: "22" },
      { path: "/tables/0/target", value: "dwd.orders" },
      { path: "/tables/0/chunkKey", value: "id" },
      { path: "/tables/0/projection", value: "*" },
      { path: "/tables/0/filter", value: "id > 0" },
      { path: "/tables/0/primary-keys", value: "id" },
      { path: "/execution/parallelism", value: 4 },
      { path: "/execution/timeZone", value: "Asia/Shanghai" },
    ]),
  );

  assert.equal(result.mode, "REALTIME");
  assert.equal(result.strategy, "FULL_INCREMENTAL");
  assert.equal(result.source.datasourceId, "11");
  assert.equal(result.sink.datasourceId, "22");
  assert.equal(result.tables[0].target, "dwd.orders");
  assert.equal(result.tables[0].chunkKey, "id");
  assert.equal(result.tables[0]["primary-keys"], "id");
  assert.equal(result.execution.parallelism, 4);
  assert.equal(result.execution.timeZone, "Asia/Shanghai");

  assert.equal(source.mode, "OFFLINE");
  assert.equal(source.source.datasourceId, "1");
  assert.equal(source.tables[0].target, undefined);
  assert.equal(source.execution.parallelism, undefined);
});

test("rejects sensitive, unknown, duplicate, malformed and out-of-range paths", () => {
  const source = definition();
  assert.match(
    validateFormProposal(proposal([{ path: "/source/password", value: "x" }]), source).error,
    /敏感字段/,
  );
  assert.match(
    validateFormProposal(proposal([{ path: "/route/0/sink-table", value: "x" }]), source).error,
    /不在允许修改的字段范围内/,
  );
  assert.match(
    validateFormProposal(
      proposal([
        { path: "/sink/type", value: "jdbc" },
        { path: "/sink/type", value: "doris" },
      ]),
      source,
    ).error,
    /重复字段路径/,
  );
  assert.match(
    validateFormProposal(proposal([{ path: "/tables/1/target", value: "x" }]), source).error,
    /不存在的配置项/,
  );
  assert.match(
    validateFormProposal(proposal([{ path: "/tables/foo/target", value: "x" }]), source).error,
    /不在允许修改的字段范围内/,
  );
});

test("rejects wrong value types, expired, mismatched and oversized proposals", () => {
  const source = definition();
  assert.match(
    validateFormProposal(proposal([{ path: "/execution/parallelism", value: "4" }]), source).error,
    /integer 类型/,
  );
  assert.match(
    validateFormProposal(proposal([{ path: "/tables/0/target", value: 5 }]), source).error,
    /string 类型/,
  );
  assert.match(
    validateFormProposal(
      proposal([{ path: "/tables/0/target", value: "x" }], {
        expiresAt: new Date(Date.now() - 1000).toISOString(),
      }),
      source,
    ).error,
    /已过期/,
  );
  assert.match(
    validateFormProposal(
      proposal([{ path: "/tables/0/target", value: "x" }], { version: 1 }),
      source,
    ).error,
    /版本/,
  );
  assert.match(
    validateFormProposal(
      proposal([{ path: "/tables/0/target", value: "x" }], { formId: "other" }),
      source,
    ).error,
    /表单/,
  );
  assert.match(
    validateFormProposal(
      proposal([
        {
          path: "/tables/0/target",
          value: "x".repeat(DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.maxPatchBytes + 1),
        },
      ]),
      source,
    ).error,
    /过大/,
  );
});

test("reads current values and describes v2 field paths", () => {
  const source = definition();
  assert.deepEqual(readFormValue(source, "/tables/0/source/table"), {
    exists: true,
    value: "orders",
  });
  assert.deepEqual(readFormValue(source, "/tables/0/target"), {
    exists: false,
    value: undefined,
  });
  assert.equal(describeFormPath("/tables/0/target", source), "表 1（orders） · 目标表");
  assert.equal(describeFormPath("/execution/parallelism"), "执行并发度");
  assert.equal(describeFormPath("/unknown/path"), "/unknown/path");
});
