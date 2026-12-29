import assert from "node:assert/strict";
import { test } from "node:test";

import {
  isModelDraftExpired,
  modelDraftApplyDisabledReason,
  modelDraftReceipt,
} from "../apps/web/app/data-agent/components/workspace/model-draft-card-state.ts";

const ready = {
  status: "pending",
  expired: false,
  hasWorkspace: true,
  permissionLoading: false,
  permissionError: false,
  canWrite: true,
};

test("model draft card disables apply when expired, without workspace or write permission", () => {
  assert.equal(modelDraftApplyDisabledReason(ready), undefined);
  assert.equal(modelDraftApplyDisabledReason({ ...ready, status: "applied" }), "该建议已处理");
  assert.equal(modelDraftApplyDisabledReason({ ...ready, expired: true }), "该建议已过期，请重新生成");
  assert.equal(modelDraftApplyDisabledReason({ ...ready, hasWorkspace: false }), "请先选择工作空间");
  assert.equal(
    modelDraftApplyDisabledReason({ ...ready, permissionLoading: true }),
    "正在检查项目写权限...",
  );
  assert.equal(
    modelDraftApplyDisabledReason({ ...ready, permissionError: true }),
    "无法确认项目写权限，请稍后重试",
  );
  assert.equal(
    modelDraftApplyDisabledReason({ ...ready, canWrite: false }),
    "当前用户没有该项目的模型写权限",
  );
});

test("model draft card detects expiry and builds receipt", () => {
  assert.equal(
    isModelDraftExpired({ expiresAt: "2026-12-28T00:30:00Z" }, Date.parse("2026-12-28T00:29:59Z")),
    false,
  );
  assert.equal(
    isModelDraftExpired({ expiresAt: "2026-12-28T00:30:00Z" }, Date.parse("2026-12-28T00:30:00Z")),
    true,
  );
  assert.equal(isModelDraftExpired({ expiresAt: "" }), false);
  assert.equal(
    modelDraftReceipt("model-1", 3),
    "模型草稿已创建：model-1（3 个字段；未生成版本、未发布、未建同步任务）",
  );
});
