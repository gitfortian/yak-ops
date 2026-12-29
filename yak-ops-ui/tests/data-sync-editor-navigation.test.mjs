import assert from "node:assert/strict";
import { test } from "node:test";

import { resolveEditorRedirect } from "../apps/web/app/data-sync/editor/route-state.ts";

test("editor page keeps existing task and draft routes", () => {
  assert.equal(resolveEditorRedirect({ id: "42", hasDraft: false }), undefined);
  assert.equal(resolveEditorRedirect({ id: undefined, hasDraft: true }), undefined);
});

test("new task save uses createdTaskId instead of reopening the create dialog", () => {
  assert.equal(
    resolveEditorRedirect({ id: undefined, hasDraft: false, createdTaskId: "99" }),
    "/data-sync/99/edit",
  );
});

test("missing draft without created task returns to the create dialog", () => {
  assert.equal(resolveEditorRedirect({ id: undefined, hasDraft: false }), "/data-sync?create=1");
});
