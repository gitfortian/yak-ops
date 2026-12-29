import assert from "node:assert/strict";
import { test } from "node:test";

import {
  agentTabForAnchor,
  resolveAnchorId,
} from "../apps/web/app/data-sync/editor/layout/anchor-state.ts";

const sections = [
  { id: "datasource", top: 120 },
  { id: "source", top: 420 },
  { id: "target", top: 720 },
  { id: "field-mapping", top: 1020 },
];

test("initial non-scrolled layout keeps the first anchor active", () => {
  assert.equal(
    resolveAnchorId(sections, 144, { userScrolled: false, scrollable: false, atBottom: true }),
    "datasource",
  );
  assert.equal(
    resolveAnchorId(sections, 144, { userScrolled: false, scrollable: true, atBottom: true }),
    "datasource",
  );
});

test("user scroll to bottom activates the last anchor", () => {
  assert.equal(
    resolveAnchorId(sections, 144, { userScrolled: true, scrollable: true, atBottom: true }),
    "field-mapping",
  );
});

test("activation line selects the last section passed", () => {
  assert.equal(
    resolveAnchorId(
      sections.map((section) => ({ ...section, top: section.top - 800 })),
      144,
      { userScrolled: true, scrollable: true, atBottom: false },
    ),
    "target",
  );
});

test("anchor ids map to agent tab names", () => {
  assert.equal(agentTabForAnchor("source"), "source");
  assert.equal(agentTabForAnchor("target"), "sink");
  assert.equal(agentTabForAnchor("field-mapping"), "transform");
  assert.equal(agentTabForAnchor("datasource"), "basic");
  assert.equal(agentTabForAnchor("unknown"), "basic");
});
