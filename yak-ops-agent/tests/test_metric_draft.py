"""Atom-indicator draft mapping and propose_metric_draft host tool."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path

from agentscope.message import ToolResultState

from tests.model_design_fixture import sample_design
from yak_agent.config import Settings
from yak_agent.metric_draft import build_metric_draft_payload, infer_calculate_function
from yak_agent.model_design import parse_design
from yak_agent.tools.builder import build_tool_surface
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


class MetricDraftMappingTests(unittest.TestCase):
    def test_infers_calculate_function_from_formula(self) -> None:
        self.assertEqual(infer_calculate_function("sum(payment_value)"), "SUM")
        self.assertEqual(infer_calculate_function("COUNT(DISTINCT product_id)"), "COUNT")
        self.assertEqual(infer_calculate_function("avg(price)"), "AVG")
        self.assertEqual(infer_calculate_function("price / quantity"), "")

    def test_builds_atom_indicator_draft_payload(self) -> None:
        design = parse_design(sample_design())

        payload, warnings = build_metric_draft_payload(
            design,
            metric_name="sales_amount",
            domain_id="domain-1",
            bus_process_id="process-1",
            bus_type_id="type-1",
            decimal_number=2,
        )

        self.assertEqual(payload["designId"], "test-design")
        self.assertEqual(payload["metricName"], "sales_amount")
        indicator = payload["indicator"]
        self.assertEqual(indicator["enShortName"], "sales_amount")
        self.assertEqual(indicator["cnName"], "销售额")
        self.assertEqual(indicator["businessCaliber"], "支付金额合计")
        self.assertEqual(indicator["domainId"], "domain-1")
        self.assertEqual(indicator["busProcessId"], "process-1")
        self.assertEqual(indicator["busTypeId"], "type-1")
        self.assertEqual(indicator["calculateFunction"], "SUM")
        self.assertEqual(indicator["decimalNumber"], 2)
        self.assertTrue(indicator["removeDuplicates"])
        self.assertNotIn("submit", indicator)
        self.assertIn("公式：sum(payment_value)", indicator["remark"])
        self.assertIn("智能建模设计 test-design", indicator["remark"])
        self.assertTrue(any("submit=false" in warning for warning in warnings))

    def test_rejects_non_atomic_reused_and_unknown_metrics(self) -> None:
        data = sample_design()
        data["metrics"][0]["metric_type"] = "derived"
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                parse_design(data),
                metric_name="sales_amount",
                domain_id="domain-1",
                bus_process_id="process-1",
            )

        reused = sample_design()
        reused["metrics"][0]["status"] = "reuse"
        reused["metrics"][0]["existing_ref"] = "existing-indicator"
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                parse_design(reused),
                metric_name="sales_amount",
                domain_id="domain-1",
                bus_process_id="process-1",
            )

        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                parse_design(sample_design()),
                metric_name="missing_metric",
                domain_id="domain-1",
                bus_process_id="process-1",
            )

    def test_requires_domain_process_and_valid_calculation_parameters(self) -> None:
        design = parse_design(sample_design())
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                design,
                metric_name="sales_amount",
                domain_id=" ",
                bus_process_id="process-1",
            )
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                design,
                metric_name="sales_amount",
                domain_id="domain-1",
                bus_process_id="",
            )
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                design,
                metric_name="sales_amount",
                domain_id="domain-1",
                bus_process_id="process-1",
                calculate_function="MEDIAN",
            )
        with self.assertRaises(ValueError):
            build_metric_draft_payload(
                design,
                metric_name="sales_amount",
                domain_id="domain-1",
                bus_process_id="process-1",
                decimal_number=-1,
            )

    def test_truncates_long_caliber_and_warns_for_unit_and_extra_metrics(self) -> None:
        data = sample_design()
        data["metrics"][0]["definition"] = "口" * 600
        data["metrics"][0]["unit"] = "元"
        data["metrics"].append(
            {
                "name": "order_count",
                "business_name": "订单数",
                "metric_type": "atomic",
                "definition": "订单数量",
                "formula": "count(order_id)",
                "status": "new",
            }
        )
        payload, warnings = build_metric_draft_payload(
            parse_design(data),
            metric_name="sales_amount",
            domain_id="domain-1",
            bus_process_id="process-1",
        )

        caliber = payload["indicator"]["businessCaliber"]
        self.assertEqual(len(caliber), 500)
        self.assertTrue(caliber.endswith("…"))
        self.assertTrue(any("已截断" in warning for warning in warnings))
        self.assertTrue(any("未自动绑定" in warning for warning in warnings))
        self.assertTrue(any("还有 1 个指标不会自动创建" in warning for warning in warnings))


class ProposeMetricDraftToolTests(unittest.TestCase):
    def _surface(self, workspace: SessionWorkspace, proposals: list[dict]):
        return build_tool_surface(
            _settings(),
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            workspace=workspace,
            project_code=1,
            profile="planning",
            proposal_sink=proposals.append,
        )

    def test_emits_metric_draft_proposal_without_platform_write(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            saved = asyncio.run(tools["save_model_design"](design_json=sample_design()))

            chunk = asyncio.run(
                tools["propose_metric_draft"](
                    design_id=saved.metadata["designId"],
                    metric_name="sales_amount",
                    domain_id="domain-1",
                    bus_process_id="process-1",
                )
            )

            self.assertEqual(chunk.state, ToolResultState.SUCCESS)
            proposal = chunk.metadata["proposal"]
            self.assertEqual(proposal["type"], "metric_draft_proposal")
            self.assertEqual(proposal["status"], "pending")
            self.assertEqual(proposal["payload"]["indicator"]["enShortName"], "sales_amount")
            self.assertEqual(proposal["payload"]["indicator"]["domainId"], "domain-1")
            self.assertEqual(len(proposals), 1)
            self.assertEqual(proposals[0]["proposalId"], proposal["proposalId"])

    def test_invalid_metric_returns_error_without_proposal(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            proposals: list[dict] = []
            tools = {tool.name: tool for tool in self._surface(workspace, proposals).basic}
            saved = asyncio.run(tools["save_model_design"](design_json=sample_design()))
            design_id = saved.metadata["designId"]

            missing = asyncio.run(
                tools["propose_metric_draft"](
                    design_id=design_id,
                    metric_name="missing",
                    domain_id="domain-1",
                    bus_process_id="process-1",
                )
            )
            no_domain = asyncio.run(
                tools["propose_metric_draft"](
                    design_id=design_id,
                    metric_name="sales_amount",
                    domain_id=" ",
                    bus_process_id="process-1",
                )
            )
            missing_design = asyncio.run(
                tools["propose_metric_draft"](
                    design_id="missing-design",
                    metric_name="sales_amount",
                    domain_id="domain-1",
                    bus_process_id="process-1",
                )
            )

            self.assertEqual(missing.state, ToolResultState.ERROR)
            self.assertIn("not found in design", missing.content[0].text)
            self.assertEqual(no_domain.state, ToolResultState.ERROR)
            self.assertIn("domain_id is required", no_domain.content[0].text)
            self.assertEqual(missing_design.state, ToolResultState.ERROR)
            self.assertIn("call save_model_design first", missing_design.content[0].text)
            self.assertEqual(proposals, [])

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
            planning_without_workspace = {
                tool.name
                for tool in build_tool_surface(
                    _settings(),
                    auth=YakAuth(base_url="http://yak.example", token="test-token"),
                    project_code=1,
                    profile="planning",
                    proposal_sink=lambda _: None,
                ).basic
            }

        self.assertIn("propose_metric_draft", planning)
        self.assertNotIn("propose_metric_draft", data_sync)
        self.assertNotIn("propose_metric_draft", planning_without_workspace)


if __name__ == "__main__":
    unittest.main()
