"""Read-only standard compliance audit: matching, mismatch detection and scope."""

from __future__ import annotations

import asyncio
import json
import unittest
from unittest.mock import patch

from yak_agent.config import Settings
from yak_agent.tools.builder import build_tools
from yak_agent.tools.standard_tools import _audit_payload, build_standard_tools
from yak_agent.yak_client import YakAuth

_AUTH = YakAuth(base_url="http://yak.example", token="test-token")


def _field(**overrides):
    values = {
        "id": "field-1",
        "fieldName": "product_id",
        "cnName": "商品ID",
        "dataType": "VARCHAR",
        "length": 32,
        "fieldPrecision": None,
        "notNull": True,
        "fieldStdId": None,
        "codeStdId": None,
        "fieldType": "PROPERTY",
    }
    values.update(overrides)
    return values


def _standard(**overrides):
    values = {
        "id": "std-1",
        "stdCode": "STD_PRODUCT_ID",
        "enShortName": "product_id",
        "cnName": "商品ID",
        "fieldDataType": "STRING",
        "fieldLength": 32,
        "fieldPrecision": None,
        "fieldCanNull": False,
    }
    values.update(overrides)
    return values


def _build_tools(profile: str) -> dict[str, object]:
    settings = Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        profile=profile,
    )
    return {tool.name: tool for tool in build_tools(settings, auth=_AUTH, project_code=1)}


class StandardAuditPayloadTests(unittest.TestCase):
    def test_unbound_field_finds_candidate_by_name(self) -> None:
        payload = _audit_payload(
            {"id": "dim-1", "tableName": "dim_product", "cnName": "商品维度"},
            [_field()],
            [_standard()],
            [{"id": "code-1", "enShortName": "product_id", "cnName": "商品ID"}],
            [{"id": "n-1", "enShortName": "PRODUCT"}],
        )

        self.assertEqual(payload["summary"]["unboundFieldStandardCount"], 1)
        self.assertEqual(payload["summary"]["candidateMatchCount"], 1)
        kinds = [issue["kind"] for issue in payload["issues"]]
        self.assertIn("unbound_field_standard", kinds)
        self.assertIn("unbound_code_standard", kinds)
        unbound = next(i for i in payload["issues"] if i["kind"] == "unbound_field_standard")
        self.assertEqual(unbound["candidates"][0]["stdCode"], "STD_PRODUCT_ID")
        self.assertTrue(payload["readOnly"])

    def test_bound_field_reports_mismatches(self) -> None:
        field = _field(
            fieldName="product_id_v2",
            cnName="商品编号",
            dataType="INT",
            length=64,
            fieldPrecision=4,
            notNull=False,
            fieldStdId="std-1",
        )
        payload = _audit_payload(
            {"id": "dim-1"},
            [field],
            [_standard(fieldPrecision=2)],
            [],
            [],
        )

        self.assertEqual(payload["summary"]["boundFieldStandardCount"], 1)
        self.assertEqual(payload["summary"]["boundFieldStandardMismatchCount"], 1)
        kinds = {issue["kind"] for issue in payload["issues"]}
        self.assertTrue(
            {
                "field_name_mismatch",
                "cn_name_mismatch",
                "data_type_mismatch",
                "length_mismatch",
                "precision_mismatch",
                "nullable_mismatch",
            }
            <= kinds
        )

    def test_bound_standard_ok_and_broken_reference(self) -> None:
        payload = _audit_payload(
            {"id": "dim-1"},
            [
                _field(fieldStdId="std-1", codeStdId="code-1"),
                _field(fieldName="sku_id", fieldStdId="missing", codeStdId="missing"),
            ],
            [_standard()],
            [{"id": "code-1", "enShortName": "product_id"}],
            [],
        )

        self.assertEqual(payload["summary"]["boundFieldStandardOkCount"], 1)
        self.assertEqual(payload["summary"]["brokenReferenceCount"], 2)
        kinds = {issue["kind"] for issue in payload["issues"]}
        self.assertIn("broken_field_standard_reference", kinds)
        self.assertIn("broken_code_standard_reference", kinds)

    def test_naming_warning_and_truncation(self) -> None:
        fields = [
            _field(fieldName=f"Bad-Field-{index}", fieldId=f"f-{index}") for index in range(60)
        ]
        payload = _audit_payload({"id": "dim-1"}, fields, [], [], [])

        self.assertEqual(payload["summary"]["namingWarningCount"], 60)
        self.assertEqual(len(payload["issues"]), 50)
        self.assertTrue(payload["truncated"])


class StandardAuditToolTests(unittest.TestCase):
    def test_tool_is_only_exposed_to_planning_and_general(self) -> None:
        self.assertIn("audit_dimension_standards", _build_tools("planning"))
        self.assertIn("audit_dimension_standards", _build_tools("general"))
        for profile in ("data-sync", "schedule", "data-quality"):
            with self.subTest(profile=profile):
                self.assertNotIn("audit_dimension_standards", _build_tools(profile))

    def test_tool_runs_read_only_audit_with_existing_apis(self) -> None:
        responses = {
            "/projects/1/modeling/dimensions/dim-1": {
                "id": "dim-1",
                "tableName": "dim_product",
                "cnName": "商品维度",
            },
            "/projects/1/modeling/dimensions/dim-1/fields": [_field()],
            "/projects/1/modeling/field-standards/list": [_standard()],
            "/projects/1/modeling/code-standards/list": [],
            "/projects/1/modeling/naming-dictionaries/list": [],
        }

        def fake_get(_auth, path, _params=None):
            return responses[path]

        with patch("yak_agent.tools.standard_tools.yak_get", side_effect=fake_get):
            tool = build_standard_tools(_AUTH, 1)[0]
            result = asyncio.run(tool.call(dimension_id="dim-1"))

        payload = json.loads(result.content[0].text)
        self.assertEqual(payload["dimension"]["tableName"], "dim_product")
        self.assertEqual(payload["summary"]["candidateMatchCount"], 1)
        self.assertTrue(payload["readOnly"])


if __name__ == "__main__":
    unittest.main()
