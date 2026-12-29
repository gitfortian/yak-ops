"""Model draft mapping and propose_model_draft host tool."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from datetime import UTC, datetime
from pathlib import Path

from agentscope.message import ToolResultState

from tests.model_design_fixture import sample_design
from yak_agent.config import Settings
from yak_agent.model_design import parse_design
from yak_agent.model_draft import build_model_draft_payload, parse_doris_type
from yak_agent.tools.builder import build_tool_surface
from yak_agent.tools.proposal_envelope import new_proposal
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth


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


class ModelDraftMappingTests(unittest.TestCase):
    def test_parses_doris_types_into_platform_fields(self) -> None:
        self.assertEqual(parse_doris_type("VARCHAR(64)"), {"dataType": "VARCHAR", "length": 64})
        self.assertEqual(
            parse_doris_type("DECIMAL(18,2)"),
            {"dataType": "DECIMAL", "fieldPrecision": 18, "fieldScale": 2},
        )
        self.assertEqual(parse_doris_type("DATETIME"), {"dataType": "DATETIME"})
        with self.assertRaises(ValueError):
            parse_doris_type("UNKNOWN(10)")

    def test_builds_dimension_draft_payload(self) -> None:
        design = parse_design(sample_design())
        payload, warnings = build_model_draft_payload(
            design,
            table_name="dim_product",
            dwh_id="layer-1",
        )

        self.assertEqual(payload["designId"], "test-design")
        self.assertEqual(payload["table"]["tableType"], "DIMENSION")
        self.assertEqual(payload["table"]["tableName"], "dim_product")
        self.assertEqual(payload["table"]["cnName"], "商品维")
        self.assertEqual(payload["table"]["dwhId"], "layer-1")
        field = payload["fields"][0]
        self.assertEqual(field["fieldName"], "product_id")
        self.assertEqual(field["dataType"], "VARCHAR")
        self.assertEqual(field["length"], 32)
        self.assertTrue(field["primaryFlag"])
        self.assertTrue(field["notNull"])
        self.assertTrue(any("指标不会自动创建" in warning for warning in warnings))

    def test_detail_draft_requires_business_process(self) -> None:
        design = parse_design(sample_design())
        with self.assertRaises(ValueError):
            build_model_draft_payload(design, table_name="fct_sales", dwh_id="layer-1")

        payload, _ = build_model_draft_payload(
            design,
            table_name="fct_sales",
            dwh_id="layer-1",
            bus_process_id="process-1",
        )
        self.assertEqual(payload["table"]["tableType"], "DETAIL")
        self.assertEqual(payload["table"]["busProcessId"], "process-1")
        partition = next(field for field in payload["fields"] if field["fieldName"] == "dt")
        self.assertEqual(partition["fieldType"], "PARTITION")
        amount = next(field for field in payload["fields"] if field["fieldName"] == "payment_value")
        self.assertEqual(amount["fieldPrecision"], 18)
        self.assertEqual(amount["fieldScale"], 2)

    def test_rejects_unsupported_table_type_and_unknown_table(self) -> None:
        design = parse_design(sample_design())
        with self.assertRaises(ValueError):
            build_model_draft_payload(
                design,
                table_name="dim_product",
                dwh_id="layer-1",
                table_type="DIM",
            )
        with self.assertRaises(ValueError):
            build_model_draft_payload(design, table_name="missing_table", dwh_id="layer-1")
        with self.assertRaises(ValueError):
            build_model_draft_payload(design, table_name="dim_product", dwh_id="")

    def test_duplicate_validation_warnings_are_deduplicated(self) -> None:
        data = sample_design()
        data["validation_warnings"] = ["duplicate warning", "duplicate warning"]
        design = parse_design(data)
        _, warnings = build_model_draft_payload(
            design,
            table_name="dim_product",
            dwh_id="layer-1",
        )

        self.assertEqual(warnings.count("duplicate warning"), 1)

    def test_assumptions_become_separate_warnings_and_truncate_with_ellipsis(self) -> None:
        data = sample_design()
        data["assumptions"] = ["下单日期口径", "x" * 260]
        design = parse_design(data)
        _, warnings = build_model_draft_payload(
            design,
            table_name="dim_product",
            dwh_id="layer-1",
        )

        self.assertIn("设计假设：下单日期口径", warnings)
        self.assertTrue(any(item.startswith("设计假设：xxx") for item in warnings))
        proposal = new_proposal("model_draft_proposal", "summary", warnings, {})
        long_warning = next(
            item for item in proposal["warnings"] if item.startswith("设计假设：xxx")
        )
        self.assertEqual(len(long_warning), 200)
        self.assertTrue(long_warning.endswith("…"))


class ProposeModelDraftToolTests(unittest.TestCase):
    def _surface(self, workspace: SessionWorkspace, proposals: list[dict]):
        return build_tool_surface(
            _settings(),
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            workspace=workspace,
            project_code=1,
            profile="planning",
            proposal_sink=proposals.append,
        )

    def test_saves_pending_draft_proposal_without_platform_write(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            asyncio.run(tools["save_model_design"](design_json=sample_design()))

            chunk = asyncio.run(
                tools["propose_model_draft"](
                    design_id="test-design",
                    dwh_id="layer-1",
                    table_name="dim_product",
                )
            )

            self.assertEqual(chunk.state, ToolResultState.SUCCESS)
            proposal = chunk.metadata["proposal"]
            self.assertEqual(proposal["type"], "model_draft_proposal")
            self.assertEqual(proposal["schemaVersion"], 1)
            self.assertEqual(proposal["status"], "pending")
            created = datetime.fromisoformat(proposal["createdAt"])
            expires = datetime.fromisoformat(proposal["expiresAt"])
            self.assertAlmostEqual((expires - created).total_seconds(), 1800, delta=1)
            self.assertGreater(expires, datetime.now(UTC))
            self.assertEqual(len(proposals), 1)
            self.assertEqual(proposals[0]["proposalId"], proposal["proposalId"])
            self.assertEqual(proposal["payload"]["designId"], "test-design")
            self.assertEqual(proposal["payload"]["table"]["tableType"], "DIMENSION")
            self.assertEqual(proposal["payload"]["fields"][0]["fieldName"], "product_id")

    def test_rejects_detail_without_business_process_and_missing_design(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            asyncio.run(tools["save_model_design"](design_json=sample_design()))

            detail = asyncio.run(
                tools["propose_model_draft"](
                    design_id="test-design",
                    dwh_id="layer-1",
                    table_name="fct_sales",
                )
            )
            missing = asyncio.run(
                tools["propose_model_draft"](design_id="missing-design", dwh_id="layer-1")
            )

            self.assertEqual(detail.state, ToolResultState.ERROR)
            self.assertIn("bus_process_id", detail.content[0].text)
            self.assertEqual(missing.state, ToolResultState.ERROR)
            self.assertEqual(proposals, [])

    def test_rejects_invalid_design_id_and_missing_dwh(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            asyncio.run(tools["save_model_design"](design_json=sample_design()))

            traversal = asyncio.run(
                tools["propose_model_draft"](design_id="../escape", dwh_id="layer-1")
            )
            missing_dwh = asyncio.run(
                tools["propose_model_draft"](design_id="test-design", dwh_id=" ")
            )

            self.assertEqual(traversal.state, ToolResultState.ERROR)
            self.assertIn("design_id is invalid", traversal.content[0].text)
            self.assertEqual(missing_dwh.state, ToolResultState.ERROR)
            self.assertIn("dwh_id is required", missing_dwh.content[0].text)
            self.assertEqual(proposals, [])

    def test_planning_profile_exposes_the_proposal_tool_only_with_workspace(self) -> None:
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

        self.assertIn("propose_model_draft", planning)
        self.assertNotIn("propose_model_draft", data_sync)


if __name__ == "__main__":
    unittest.main()
