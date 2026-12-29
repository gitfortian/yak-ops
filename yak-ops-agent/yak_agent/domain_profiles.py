"""Domain profiles declared by ``skills/<domain>/domain.yaml``.

A domain profile is the delivery unit of one business domain: its prompt
fragment, scenario skills, tool domains and the minimal read-only inventory
projection used by the planning profile. Profiles are optional; when the file
is missing the legacy single-domain behaviour applies.
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml

_DEFAULT_SKILLS_ROOT = Path(__file__).resolve().parent / "skills"
_DEFAULT_PROMPT_DIR = Path(__file__).resolve().parent / "prompts"
_PROFILE_FILE = "domain.yaml"


class DomainProfileError(RuntimeError):
    """Raised when a domain declaration is invalid; the tool layer maps it to 422."""


@dataclass(frozen=True)
class DomainProfile:
    """One validated ``skills/<domain>/domain.yaml`` declaration."""

    name: str
    display_name: str
    description: str
    prompt: str
    scenarios: tuple[str, ...]
    tool_domains: tuple[str, ...]
    inventory_tools: tuple[str, ...]
    evals: str | None
    dir: Path


def _names(value: Any, field: str, path: Path) -> tuple[str, ...]:
    if not isinstance(value, list) or not all(isinstance(item, str) for item in value):
        raise DomainProfileError(f"{path}: {field} must be a list of names")
    names = tuple(item.strip() for item in value if item.strip())
    if not names:
        raise DomainProfileError(f"{path}: {field} must not be empty")
    return names


def load_domain_profiles(root: Path | None = None) -> list[DomainProfile]:
    """Load every declaration below the skills root, without validation."""
    root = Path(root) if root is not None else _DEFAULT_SKILLS_ROOT
    if not root.is_dir():
        return []
    profiles: list[DomainProfile] = []
    seen: dict[str, Path] = {}
    for path in sorted(root.glob(f"*/{_PROFILE_FILE}")):
        try:
            data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        except yaml.YAMLError as ex:
            raise DomainProfileError(f"{path}: invalid YAML: {ex}") from ex
        if not isinstance(data, dict):
            raise DomainProfileError(f"{path} must contain a YAML mapping")
        name = str(data.get("name") or "").strip()
        if not name or name != path.parent.name:
            raise DomainProfileError(
                f"{path}: name {name!r} must match the directory {path.parent.name!r}"
            )
        if name in seen:
            raise DomainProfileError(f"duplicate domain profile {name!r}: {seen[name]} and {path}")
        seen[name] = path
        evals = str(data.get("evals") or "").strip() or None
        profiles.append(
            DomainProfile(
                name=name,
                display_name=str(data.get("display_name") or name).strip(),
                description=str(data.get("description") or "").strip(),
                prompt=str(data.get("prompt") or "").strip(),
                scenarios=_names(data.get("scenarios"), "scenarios", path),
                tool_domains=_names(data.get("tool_domains"), "tool_domains", path),
                inventory_tools=_names(data.get("inventory_tools"), "inventory_tools", path),
                evals=evals,
                dir=path.parent,
            )
        )
    return profiles


def validate_domain_profiles(
    profiles: list[DomainProfile],
    operations: list[dict[str, Any]],
    allowlist_entries: dict[str, dict[str, Any]],
    prompt_dir: Path | None = None,
) -> None:
    """Validate declarations against the prompt bundle, skills and registry."""
    prompt_dir = Path(prompt_dir) if prompt_dir is not None else _DEFAULT_PROMPT_DIR
    by_id = {str(op.get("id")): op for op in operations}
    by_domain: dict[str, set[str]] = {}
    for op in operations:
        by_domain.setdefault(str(op.get("domain") or ""), set()).add(str(op.get("id")))

    for profile in profiles:
        if not profile.prompt:
            raise DomainProfileError(f"{profile.dir}: prompt is required")
        if not (prompt_dir / "domains" / f"{profile.prompt}.md").is_file():
            raise DomainProfileError(
                f"{profile.dir}: prompt fragment {profile.prompt!r} is missing from {prompt_dir}"
            )
        for scenario in profile.scenarios:
            if not (profile.dir / scenario / "SKILL.md").is_file():
                raise DomainProfileError(
                    f"{profile.dir}: scenario {scenario!r} has no {scenario}/SKILL.md"
                )
        unknown_domains = sorted(set(profile.tool_domains) - set(by_domain))
        if unknown_domains:
            raise DomainProfileError(
                f"{profile.dir}: tool_domains not in the registry: {', '.join(unknown_domains)}"
            )
        for tool in profile.inventory_tools:
            op = by_id.get(tool)
            if op is None:
                raise DomainProfileError(
                    f"{profile.dir}: inventory tool {tool!r} is not in the registry"
                )
            if op.get("surface") != "inventory":
                raise DomainProfileError(
                    f"{profile.dir}: inventory tool {tool!r} has surface {op.get('surface')!r}, "
                    "expected 'inventory'"
                )
            if str(op.get("domain")) not in profile.tool_domains:
                raise DomainProfileError(
                    f"{profile.dir}: inventory tool {tool!r} belongs to a domain "
                    "missing from tool_domains"
                )
            if tool not in allowlist_entries:
                raise DomainProfileError(
                    f"{profile.dir}: inventory tool {tool!r} is not allowlisted"
                )
        if profile.evals and not (profile.dir / profile.evals).is_file():
            raise DomainProfileError(f"{profile.dir}: evals file {profile.evals!r} does not exist")
