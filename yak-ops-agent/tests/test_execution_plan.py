"""Structured execution plan schema, host tool and proposal envelope."""

from __future__ import annotations

import asyncio
import copy
import json
import tempfile
import unittest
from pathlib import Path

from agentscope.message import ToolResultState

from yak_agent.config import Settings
from yak_agent.execution_plan import (
    execution_plan_payload,
    execution_plan_warnings,
    parse_execution_plan,
    render_plan_markdown,
)
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth


def sample_plan() -> dict:
    return {
        "title": "热点商品销售分析落地计划",
        "requirement": {
            "goal": "支持每日热点商品销售分析",
            "deliverables": ["商品维、销售事实表", "每日同步任务"],
            "inScope": ["DWD 层", "近 7 天口径"],
            "outOfScope": ["实时链路"],
            "acceptance": ["热点商品 Top20 可按日查询", "数据每日 08:00 前就绪"],
        },
        "inventory": [
            {
                "assetType": "table",
                "id": "orders",
                "name": "orders",
                "status": "available",
                "evidence": [
                    {
                        "tool": "list_data_source_tables",
                        "objectId": "orders",
                        "observedAt": "2026-12-28T00:00:00Z",
                    }
                ],
            }
        ],
        "gaps": [
            {
                "description": "缺少目标表同步任务",
                "impact": "数据无法按日更新",
                "resolution": "创建同步任务",
            }
        ],
        "steps": [
            {
                "id": "step-1",
                "title": "生成模型设计与草稿提案",
                "domain": "modeling",
                "actionType": "model_design",
                "action": "使用 intelligent-modeling 输出设计并生成模型草稿提案",
                "dependsOn": [],
                "executionKind": "planning_agent",
                "handoff": {"instruction": "按需求与盘点结果生成"},
                "verification": {
                    "description": "模型草稿存在且字段完整",
                    "tools": ["list_dimensions", "get_dimension_fields"],
                },
            },
            {
                "id": "step-2",
                "title": "配置同步任务",
                "domain": "data-sync",
                "actionType": "handoff",
                "action": "在数据同步页面创建任务并发布",
                "dependsOn": ["step-1"],
                "executionKind": "native_page",
                "handoff": {"route": "/data-sync?create=1"},
                "verification": {
                    "description": "任务存在且状态为 ONLINE",
                    "tools": ["list_sync_tasks", "get_sync_task"],
                },
            },
        ],
        "assumptions": ["主键/粒度暂按源表元数据假设"],
        "openQuestions": ["退款是否计入销售额"],
        "validationWarnings": [],
    }


def _settings() -> Settings:
    return Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        llm_context_size=64000,
        profile="planning",
    )


class ExecutionPlanSchemaTests(unittest.TestCase):
    def test_parses_camel_case_plan_and_builds_payload_and_markdown(self) -> None:
        plan = parse_execution_plan(sample_plan())
        plan.plan_id = "plan-test"
        plan.project_code = 1

        payload = execution_plan_payload(plan)
        markdown = render_plan_markdown(plan)

        self.assertEqual(payload["planId"], "plan-test")
        self.assertEqual(payload["requirement"]["inScope"], ["DWD 层", "近 7 天口径"])
        self.assertEqual(payload["inventory"][0]["assetType"], "table")
        self.assertEqual(payload["steps"][0]["actionType"], "model_design")
        self.assertEqual(payload["steps"][1]["dependsOn"], ["step-1"])
        self.assertNotIn("route", payload["steps"][0]["handoff"])
        self.assertEqual(payload["steps"][1]["handoff"]["route"], "/data-sync?create=1")
        self.assertIn("# 实施计划：热点商品销售分析落地计划", markdown)
        self.assertIn("`step-2`", markdown)
        self.assertIn("list_sync_tasks", markdown)

    def test_warnings_include_gaps_assumptions_and_open_questions(self) -> None:
        plan = parse_execution_plan(sample_plan())

        warnings = execution_plan_warnings(plan)

        self.assertIn("设计假设：主键/粒度暂按源表元数据假设", warnings)
        self.assertIn("待确认：退款是否计入销售额", warnings)
        self.assertIn("缺口：缺少目标表同步任务", warnings)

    def test_rejects_duplicate_ids_unknown_dependencies_and_cycles(self) -> None:
        duplicate = sample_plan()
        duplicate["steps"][1]["id"] = "step-1"
        with self.assertRaises(ValueError):
            parse_execution_plan(duplicate)

        unknown = sample_plan()
        unknown["steps"][1]["dependsOn"] = ["missing-step"]
        with self.assertRaises(ValueError):
            parse_execution_plan(unknown)

        cyclic = sample_plan()
        cyclic["steps"][0]["dependsOn"] = ["step-2"]
        with self.assertRaises(ValueError):
            parse_execution_plan(cyclic)

        self_dep = sample_plan()
        self_dep["steps"][1]["dependsOn"] = ["step-2"]
        with self.assertRaises(ValueError):
            parse_execution_plan(self_dep)

    def test_rejects_planning_agent_write_or_route(self) -> None:
        write = sample_plan()
        write["steps"][0]["actionType"] = "handoff"
        with self.assertRaises(ValueError):
            parse_execution_plan(write)

        route = sample_plan()
        route["steps"][0]["handoff"]["route"] = "/data-sync?create=1"
        with self.assertRaises(ValueError):
            parse_execution_plan(route)

    def test_validates_handoff_routes(self) -> None:
        plan = sample_plan()
        plan["steps"][1]["executionKind"] = "page_assistant"
        plan["steps"][1]["handoff"]["route"] = "/data-sync/190617828672864/edit"
        parse_execution_plan(plan)

        modeling_page = sample_plan()
        modeling_page["steps"][1]["executionKind"] = "page_assistant"
        modeling_page["steps"][1]["handoff"]["route"] = "/kimball/models/positive"
        with self.assertRaises(ValueError):
            parse_execution_plan(modeling_page)

        for bad in (
            "https://evil.example/data-sync",
            "//evil.example/data-sync",
            "javascript:alert(1)",
            "/data-sync?create=2",
            "/data-sync/abc/edit",
            "/data-sync/1/edit?x=1",
            "/kimball/models/positive?modelId=../../x",
        ):
            with self.subTest(route=bad):
                invalid = sample_plan()
                invalid["steps"][1]["handoff"]["route"] = bad
                with self.assertRaises(ValueError):
                    parse_execution_plan(invalid)

    def test_requires_evidence_for_known_inventory(self) -> None:
        missing_evidence = sample_plan()
        missing_evidence["inventory"][0]["evidence"] = []
        with self.assertRaises(ValueError):
            parse_execution_plan(missing_evidence)

        unknown = sample_plan()
        unknown["inventory"][0]["status"] = "unknown"
        unknown["inventory"][0]["evidence"] = []
        parse_execution_plan(unknown)

    def test_requires_readonly_planning_visible_verification_tools(self) -> None:
        for tool in ("create_sync_task", "query_task_log", "read_workspace_file", "missing_tool"):
            with self.subTest(tool=tool):
                invalid = sample_plan()
                invalid["steps"][0]["verification"]["tools"] = [tool]
                with self.assertRaises(ValueError):
                    parse_execution_plan(invalid)

    def test_rejects_too_many_steps_and_empty_acceptance(self) -> None:
        too_many = sample_plan()
        base = too_many["steps"][1]
        too_many["steps"] = []
        for index in range(13):
            step = copy.deepcopy(base)
            step["id"] = f"step-{index + 1}"
            step["dependsOn"] = []
            too_many["steps"].append(step)
        with self.assertRaises(ValueError):
            parse_execution_plan(too_many)

        no_acceptance = sample_plan()
        no_acceptance["requirement"]["acceptance"] = []
        with self.assertRaises(ValueError):
            parse_execution_plan(no_acceptance)

    def test_rejects_malformed_json_and_code_fence_is_stripped(self) -> None:
        with self.assertRaises(ValueError):
            parse_execution_plan("{not json")
        fenced = "```json\n" + json.dumps(sample_plan(), ensure_ascii=False) + "\n```"
        self.assertEqual(parse_execution_plan(fenced).title, "热点商品销售分析落地计划")

    def test_planning_domain_alias_maps_to_platform(self) -> None:
        plan = sample_plan()
        plan["steps"][0]["domain"] = "planning"
        plan["steps"][0]["executionKind"] = "manual"
        plan["steps"][0]["actionType"] = "manual"
        plan["steps"][0]["handoff"] = {}
        parsed = parse_execution_plan(plan)
        self.assertEqual(parsed.steps[0].domain, "platform")


class ProposeExecutionPlanToolTests(unittest.TestCase):
    def _surface(self, workspace: SessionWorkspace, proposals: list[dict]):
        return build_tool_surface(
            _settings(),
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            workspace=workspace,
            project_code=1,
            profile="planning",
            proposal_sink=proposals.append,
        )

    def test_saves_plan_artifacts_and_emits_proposal(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            self.assertIn("propose_execution_plan", tools)

            chunk = asyncio.run(tools["propose_execution_plan"](plan_json=sample_plan()))

            self.assertEqual(chunk.state, ToolResultState.SUCCESS)
            plan_id = chunk.metadata["planId"]
            self.assertTrue(plan_id.startswith("plan-"))
            self.assertTrue((Path(workspace.root) / "plans" / f"{plan_id}.json").is_file())
            self.assertTrue((Path(workspace.root) / "plans" / f"{plan_id}.md").is_file())
            proposal = chunk.metadata["proposal"]
            self.assertEqual(proposal["type"], "execution_plan_proposal")
            self.assertEqual(proposal["status"], "pending")
            self.assertEqual(proposal["payload"]["planId"], plan_id)
            self.assertEqual(proposal["payload"]["steps"][1]["executionKind"], "native_page")
            self.assertEqual(len(proposals), 1)
            self.assertEqual(proposals[0]["proposalId"], proposal["proposalId"])
            stored = json.loads(
                (Path(workspace.root) / "plans" / f"{plan_id}.json").read_text(encoding="utf-8")
            )
            self.assertEqual(stored["plan"]["project_code"], 1)
            self.assertEqual(stored["plan"]["requirement"]["goal"], "支持每日热点商品销售分析")

    def test_invalid_plan_returns_error_without_side_effects(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            invalid = sample_plan()
            invalid["steps"][0]["verification"]["tools"] = ["create_sync_task"]

            chunk = asyncio.run(tools["propose_execution_plan"](plan_json=invalid))

            self.assertEqual(chunk.state, ToolResultState.ERROR)
            self.assertIn("must be readonly", chunk.content[0].text)
            self.assertEqual(proposals, [])
            plans_dir = Path(workspace.root) / "plans"
            self.assertFalse(plans_dir.exists() and any(plans_dir.iterdir()))

    def test_rejects_project_mismatch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            plan = sample_plan()
            plan["projectCode"] = 999

            chunk = asyncio.run(tools["propose_execution_plan"](plan_json=plan))

            self.assertEqual(chunk.state, ToolResultState.ERROR)
            self.assertIn("project_code", chunk.content[0].text)
            self.assertEqual(proposals, [])

    def test_colliding_plan_id_is_renamed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            plan = sample_plan()
            plan["planId"] = "plan-fixed"
            first = asyncio.run(tools["propose_execution_plan"](plan_json=plan))
            second = asyncio.run(tools["propose_execution_plan"](plan_json=plan))

            self.assertEqual(first.state, ToolResultState.SUCCESS)
            self.assertEqual(second.state, ToolResultState.SUCCESS)
            self.assertEqual(first.metadata["planId"], "plan-fixed")
            self.assertNotEqual(second.metadata["planId"], "plan-fixed")
            self.assertEqual(len(proposals), 2)

    def test_tool_is_only_exposed_in_planning_with_workspace(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            planning = {tool.name for tool in self._surface(workspace, []).basic}
            data_sync = {
                tool.name
                for tool in build_tool_surface(
                    _settings(),
                    auth=YakAuth(base_url="http://yak.example", token="test-token"),
                    workspace=workspace,
                    project_code=1,
                    profile="data-sync",
                ).basic
            }
            without_workspace = {
                tool.name
                for tool in build_tool_surface(
                    _settings(),
                    auth=YakAuth(base_url="http://yak.example", token="test-token"),
                    project_code=1,
                    profile="planning",
                    proposal_sink=lambda _: None,
                ).basic
            }

        self.assertIn("propose_execution_plan", planning)
        self.assertNotIn("propose_execution_plan", data_sync)
        self.assertNotIn("propose_execution_plan", without_workspace)


if __name__ == "__main__":
    unittest.main()
