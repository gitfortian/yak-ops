import assert from "node:assert/strict";
import { test } from "node:test";

import { parseAgentSseFrame } from "../apps/web/service/data-agent/stream.ts";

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
