"""Shared proposal envelope for typed, user-confirmed actions."""

from __future__ import annotations

import secrets
from datetime import UTC, datetime, timedelta
from typing import Any

PROPOSAL_TTL = timedelta(minutes=30)
MAX_WARNINGS = 20
MAX_WARNING_CHARS = 200


def _truncate(value: Any, limit: int) -> str:
    text = str(value)
    return text if len(text) <= limit else text[: limit - 1] + "…"


def new_proposal(
    proposal_type: str,
    summary: str,
    warnings: list[str],
    payload: dict[str, Any],
    *,
    schema_version: int = 1,
) -> dict[str, Any]:
    now = datetime.now(UTC)
    return {
        "proposalId": "prop_" + secrets.token_hex(16),
        "type": proposal_type,
        "schemaVersion": schema_version,
        "summary": _truncate(summary, 500),
        "warnings": [_truncate(item, MAX_WARNING_CHARS) for item in warnings[:MAX_WARNINGS]],
        "status": "pending",
        "createdAt": now.isoformat(),
        "expiresAt": (now + PROPOSAL_TTL).isoformat(),
        "resolvedAt": None,
        "payload": payload,
    }
