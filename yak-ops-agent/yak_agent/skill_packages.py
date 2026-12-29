"""Skill packages: standard layout, manifest validation and safe resource access.

A package is a directory below `yak_agent/skills/` containing `SKILL.md`
(AgentScope frontmatter: `name` + `description`) and, optionally, a
`manifest.yaml`, `scripts/`, `references/` and `assets/`. Packages without a
manifest stay in the always-on `basic` group; the manifest can move a package
into a tool group (`analysis`) so its catalog only appears once the group is
activated.

The manifest is validated at startup, together with the operation registry:
name must match the frontmatter, `required_tools` must be reviewed tools, and
resources must stay inside the package directory.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml
from agentscope.skill import Skill

_DEFAULT_ROOT = Path(__file__).resolve().parent / "skills"
_SKILL_FILE = "SKILL.md"
_MANIFEST_FILE = "manifest.yaml"

_GROUPS = frozenset({"basic", "analysis"})
_RESOURCE_DIRS = frozenset({"references", "scripts", "assets"})
_TEXT_SUFFIXES = frozenset({".md", ".txt", ".yaml", ".yml", ".json", ".py", ".sql", ".csv"})
_MAX_RESOURCE_CHARS = 64_000
_VERSION = re.compile(r"^\d+\.\d+\.\d+$")
_FRONTMATTER = re.compile(r"^---[ \t]*\r?\n(.*?)\r?\n---[ \t]*(?:\r?\n|$)(.*)$", re.DOTALL)

# Tools built by the agent itself (not REST operations in agent-allowlist.yaml)
# that a skill may declare as a requirement.
HOST_TOOLS = frozenset(
    {
        "get_current_time",
        "run_skill_script",
        "read_skill_resource",
        "read_workspace_file",
        "list_workspace_files",
        "memory_search",
        "save_model_design",
        "propose_model_draft",
        "propose_metric_draft",
        "propose_execution_plan",
        "audit_dimension_standards",
    }
)


# Tools that exist only in the flat profile (no grouping); the commercial
# grouped profile ships skill-bundled scripts instead, so a package must not
# declare them as requirements.
FLAT_ONLY_TOOLS = frozenset({"run_analysis_script"})


class SkillPackageError(RuntimeError):
    """Raised when a skill package is invalid; the tool layer maps it to a 422."""


@dataclass(frozen=True)
class SkillPackage:
    """One validated skill package, ready to register with a ToolGroup."""

    name: str
    group: str
    version: str
    dir: Path
    skill: Skill
    manifest: dict[str, Any] = field(default_factory=dict)

    def read_resource(self, relative: str) -> str:
        """Read a text resource from `references/`, `scripts/` or `assets/`."""
        target = self._resolve(relative)
        if target.suffix.lower() not in _TEXT_SUFFIXES:
            raise ValueError(f"{relative!r} is not a text resource")
        return self._read(target, relative)

    def script_source(self, script: str) -> str:
        """Read a bundled script; only a `.py` file name under `scripts/` is valid."""
        if Path(script).name != script or Path(script).suffix.lower() != ".py":
            raise ValueError("script must be a .py file name under scripts/")
        target = self._resolve(f"scripts/{script}")
        return self._read(target, script)

    def _resolve(self, relative: str) -> Path:
        if not relative or Path(relative).is_absolute():
            raise ValueError("path must be relative to the skill package")
        parts = Path(relative).parts
        if ".." in parts or not parts or parts[0] not in _RESOURCE_DIRS:
            raise ValueError(f"path must be under {sorted(_RESOURCE_DIRS)}")
        root = self.dir.resolve()
        target = (root / relative).resolve()
        if not target.is_relative_to(root):
            raise ValueError("path escapes the skill package")
        if not target.is_file():
            raise ValueError(f"resource not found: {relative}")
        return target

    @staticmethod
    def _read(target: Path, relative: str) -> str:
        text = target.read_text(encoding="utf-8", errors="replace")
        if len(text) > _MAX_RESOURCE_CHARS:
            raise ValueError(f"{relative!r} is larger than {_MAX_RESOURCE_CHARS} characters")
        return text


def load_skill_packages(root: Path | None = None) -> list[SkillPackage]:
    """Load and validate every package below the skills root."""
    root = Path(root) if root is not None else _DEFAULT_ROOT
    if not root.is_dir():
        raise SkillPackageError(f"skill directory is missing: {root}")

    packages: list[SkillPackage] = []
    seen: dict[str, Path] = {}
    for skill_md in sorted(root.rglob(_SKILL_FILE)):
        package = _load_package(skill_md)
        previous = seen.get(package.name)
        if previous is not None:
            raise SkillPackageError(
                f"duplicate skill name {package.name!r}: {previous} and {package.dir}"
            )
        seen[package.name] = package.dir
        packages.append(package)
    return packages


def packages_in_group(packages: list[SkillPackage], group: str) -> list[SkillPackage]:
    return [package for package in packages if package.group == group]


def _load_package(skill_md: Path) -> SkillPackage:
    text = skill_md.read_text(encoding="utf-8-sig")
    metadata, markdown = _split_frontmatter(text)
    name = str(metadata.get("name") or "").strip()
    description = str(metadata.get("description") or "").strip()
    if not name or not description:
        raise SkillPackageError(f"{skill_md} is missing the required name/description frontmatter")

    manifest_path = skill_md.parent / _MANIFEST_FILE
    manifest: dict[str, Any] = {}
    if manifest_path.is_file():
        loaded = yaml.safe_load(manifest_path.read_text(encoding="utf-8")) or {}
        if not isinstance(loaded, dict):
            raise SkillPackageError(f"{manifest_path} must contain a YAML mapping")
        manifest = loaded
        declared = str(manifest.get("name") or "").strip()
        if declared and declared != name:
            raise SkillPackageError(
                f"{manifest_path} name {declared!r} does not match SKILL.md name {name!r}"
            )

    group = str(manifest.get("group") or "basic").strip()
    if group not in _GROUPS:
        raise SkillPackageError(
            f"skill {name!r} has unsupported group {group!r}; expected one of {sorted(_GROUPS)}"
        )

    version = str(manifest.get("version") or "").strip()
    if version and not _VERSION.fullmatch(version):
        raise SkillPackageError(f"skill {name!r} has invalid version {version!r}; expected x.y.z")

    required = manifest.get("required_tools") or []
    if not isinstance(required, list) or not all(isinstance(item, str) for item in required):
        raise SkillPackageError(f"skill {name!r} required_tools must be a list of tool names")
    # Lazy import: `yak_agent.tools` imports the builder, which imports this
    # module; resolving the allowlist at load time keeps the import graph flat.
    from yak_agent.tools.registry import load_allowlist

    reviewed = (load_allowlist() | HOST_TOOLS) - FLAT_ONLY_TOOLS
    unknown = sorted(set(required) - reviewed)
    if unknown:
        raise SkillPackageError(
            f"skill {name!r} requires tools that are not reviewed: {', '.join(unknown)}"
        )

    skill = Skill(
        name=name,
        description=description,
        dir=str(skill_md.parent),
        markdown=markdown,
        updated_at=skill_md.stat().st_mtime,
    )
    return SkillPackage(
        name=name,
        group=group,
        version=version,
        dir=skill_md.parent,
        skill=skill,
        manifest=manifest,
    )


def _split_frontmatter(text: str) -> tuple[dict[str, Any], str]:
    match = _FRONTMATTER.match(text.lstrip("\ufeff"))
    if match is None:
        return {}, text
    metadata = yaml.safe_load(match.group(1)) or {}
    if not isinstance(metadata, dict):
        raise SkillPackageError("SKILL.md frontmatter must be a YAML mapping")
    return metadata, match.group(2)
