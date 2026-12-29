"""Tool visibility rules shared by the runtime builder and the catalog API."""

from __future__ import annotations

from typing import Any

# Profiles that are not tied to one domain: `planning` inventories every domain
# without analysis, `general` is the cross-domain ops/inspection view.
BUILTIN_PROFILES = frozenset({"planning", "general"})


def is_broad_profile(profile: str) -> bool:
    return profile in BUILTIN_PROFILES


def operation_visible(op: dict[str, Any], profile: str, broad: bool | None = None) -> bool:
    """Whether an operation is exposed to the model under the active profile.

    `surface` is the primary axis (agent-business-integration-plan §5.3):
    platform primitives are always on, domain tools only in their own profile,
    inventory projections feed planning/general, and page tools stay restricted
    to page sessions (never part of a general profile).
    """
    if broad is None:
        broad = is_broad_profile(profile)
    surface = op["surface"]
    if surface == "page":
        return False  # page sessions receive these through their own page spec
    if surface == "platform":
        return True
    if surface == "inventory":
        # `planning` and `general` inventory every domain; a domain profile only
        # needs its own projection (otherwise listings would be duplicated).
        return broad or op["domain"] == profile
    if profile == "general":
        # The ops view may use read-only domain tools (overview/detail/preview)
        # so it can drill into any domain, but never domain writes.
        return op.get("risk") == "readonly"
    return op["domain"] == profile
