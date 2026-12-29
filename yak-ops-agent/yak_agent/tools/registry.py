"""Operation registry and reviewed allowlist loading."""

from __future__ import annotations

from pathlib import Path
from typing import Any

import yaml

from yak_agent.yak_client import YakApiError

_REGISTRY_PATH = Path(__file__).resolve().parent.parent / "operations.yaml"
_ALLOWLIST_PATH = Path(__file__).resolve().parent.parent / "agent-allowlist.yaml"

RISK_LEVELS = frozenset({"readonly", "write", "destructive"})
# Tool layering (docs/commercial/agent-business-integration-plan.md §5.3):
# platform primitives are cross-domain, domain operations belong to one
# profile, inventory projections are the minimal read-only subset used by the
# planning profile.
SURFACES = frozenset({"platform", "domain", "inventory", "page"})
UI_CATEGORIES = frozenset({"exploring", "changed", "ran", "other"})


def operation_risk(op: dict[str, Any]) -> str:
    """Return the validated risk level; unknown values fail closed."""
    risk = op.get("risk")
    if risk not in RISK_LEVELS:
        raise YakApiError(
            f"operation {op.get('id')!r} has unsupported risk {risk!r}; "
            f"expected one of {sorted(RISK_LEVELS)}"
        )
    return risk


def operation_surface(op: dict[str, Any]) -> str:
    """Return the validated tool surface; unknown values fail closed."""
    surface = op.get("surface")
    if surface not in SURFACES:
        raise YakApiError(
            f"operation {op.get('id')!r} has unsupported surface {surface!r}; "
            f"expected one of {sorted(SURFACES)}"
        )
    return surface


def operation_ui(op: dict[str, Any]) -> dict[str, str]:
    """Optional UI metadata; the catalog derives defaults when it is absent."""
    ui = op.get("ui")
    if ui is None:
        return {}
    if not isinstance(ui, dict):
        raise YakApiError(f"operation {op.get('id')!r} ui must be a mapping")
    unknown = set(ui) - {"label", "category"}
    if unknown:
        raise YakApiError(
            f"operation {op.get('id')!r} ui has unsupported fields: {sorted(unknown)}"
        )
    result: dict[str, str] = {}
    label = ui.get("label")
    if label is not None:
        if not isinstance(label, str) or not label.strip():
            raise YakApiError(f"operation {op.get('id')!r} ui.label must be a non-empty string")
        result["label"] = label.strip()
    category = ui.get("category")
    if category is not None:
        if category not in UI_CATEGORIES:
            raise YakApiError(
                f"operation {op.get('id')!r} ui.category {category!r} is unsupported; "
                f"expected one of {sorted(UI_CATEGORIES)}"
            )
        result["category"] = str(category)
    return result


def is_read_only(op: dict[str, Any]) -> bool:
    """The permission flag is derived only from the reviewed risk level."""
    return operation_risk(op) == "readonly"


def load_operations() -> list[dict[str, Any]]:
    data = yaml.safe_load(_REGISTRY_PATH.read_text(encoding="utf-8")) or {}
    operations = data.get("operations") or []
    if not operations:
        raise YakApiError(f"operation registry is empty: {_REGISTRY_PATH}")
    for op in operations:
        operation_risk(op)
        operation_surface(op)
        operation_ui(op)
    return operations


def load_allowlist_entries() -> dict[str, dict[str, Any]]:
    """Reviewed allowlist entries keyed by tool name.

    Runtime registration is strictly limited to this set — the allowlist is an
    enforcement boundary, not documentation. The entry metadata (domain,
    surface) must match `operations.yaml`; the startup check enforces it.
    """
    with _ALLOWLIST_PATH.open(encoding="utf-8") as handle:
        data = yaml.safe_load(handle)
    entries: dict[str, dict[str, Any]] = {}
    for entry in data.get("entries", []):
        tool = str(entry.get("tool") or "")
        if tool:
            entries[tool] = entry
    return entries


def load_allowlist() -> set[str]:
    """Tool ids the reviewed allowlist exposes."""
    return set(load_allowlist_entries())
