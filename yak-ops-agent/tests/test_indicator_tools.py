"""Indicator read-only tools: profile visibility and detail/version coverage."""

from __future__ import annotations

import unittest

from yak_agent.config import Settings
from yak_agent.tools.builder import build_tools
from yak_agent.yak_client import YakAuth

_DETAIL = {
    "get_atom_indicator",
    "get_derived_indicator",
    "get_composite_indicator",
}
_VERSIONS = {
    "get_atom_indicator_versions",
    "get_derived_indicator_versions",
    "get_composite_indicator_versions",
}


def _tools(profile: str) -> dict[str, object]:
    settings = Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        profile=profile,
    )
    return {
        tool.name: tool
        for tool in build_tools(
            settings,
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            project_code=1,
        )
    }


class IndicatorToolVisibilityTests(unittest.TestCase):
    def test_planning_sees_indicator_details_only(self) -> None:
        tools = _tools("planning")

        self.assertTrue(set(tools) >= _DETAIL)
        self.assertTrue(_VERSIONS.isdisjoint(tools))

    def test_general_sees_details_and_versions(self) -> None:
        tools = _tools("general")

        self.assertTrue(set(tools) >= (_DETAIL | _VERSIONS))
        for name in _DETAIL | _VERSIONS:
            self.assertTrue(tools[name].is_read_only, name)

    def test_other_profiles_do_not_see_indicator_details(self) -> None:
        for profile in ("data-sync", "schedule", "data-quality"):
            with self.subTest(profile=profile):
                self.assertTrue(_DETAIL.isdisjoint(_tools(profile)))
                self.assertTrue(_VERSIONS.isdisjoint(_tools(profile)))


if __name__ == "__main__":
    unittest.main()
