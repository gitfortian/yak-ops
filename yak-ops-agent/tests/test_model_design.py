"""Structured model-design validation and rendering."""

from __future__ import annotations

import unittest

from pydantic import ValidationError

from tests.model_design_fixture import sample_design
from yak_agent.model_design import parse_design, render_ddl, render_markdown


class ModelDesignValidationTests(unittest.TestCase):
    def test_valid_design_parses(self) -> None:
        design = parse_design(sample_design())

        self.assertEqual(design.design_id, "test-design")
        self.assertEqual(len(design.dimensions), 1)
        self.assertEqual(len(design.facts), 1)

    def test_missing_physical_table_is_a_warning(self) -> None:
        data = sample_design()
        data["physical_tables"] = [data["physical_tables"][0]]

        design = parse_design(data)

        self.assertTrue(
            any("missing physical table" in item for item in design.validation_warnings)
        )

    def test_existing_ref_must_be_in_inventory(self) -> None:
        data = sample_design()
        data["dimensions"][0]["status"] = "reuse"
        data["dimensions"][0]["existing_ref"] = "not-in-inventory"

        with self.assertRaises(ValidationError):
            parse_design(data)

    def test_new_object_with_existing_ref_is_treated_as_reuse(self) -> None:
        data = sample_design()
        data["metrics"][0]["existing_ref"] = "orders"

        design = parse_design(data)

        self.assertEqual(design.metrics[0].status, "reuse")
        self.assertTrue(any("treated as reuse" in item for item in design.validation_warnings))

    def test_unknown_dimension_reference_is_a_warning(self) -> None:
        data = sample_design()
        data["facts"][0]["foreign_keys"] = ["dim_missing"]

        design = parse_design(data)

        self.assertTrue(any("undefined dimensions" in item for item in design.validation_warnings))

    def test_mapping_target_is_a_warning(self) -> None:
        data = sample_design()
        data["mappings"][0]["target_table"] = "fct_missing"

        design = parse_design(data)

        self.assertTrue(any("unknown target table" in item for item in design.validation_warnings))

    def test_unsafe_design_id_is_rejected(self) -> None:
        data = sample_design()
        data["design_id"] = "../../escape"

        with self.assertRaises(ValueError):
            parse_design(data)

    def test_enum_spaces_and_types_are_normalized(self) -> None:
        data = sample_design()
        data["dimensions"][0]["status"] = "needs change"
        data["dimensions"][0]["fields"][0]["data_type"] = "CHAR(32)"
        data["facts"][0]["measures"][0]["aggregation"] = "count distinct"

        design = parse_design(data)

        self.assertEqual(design.dimensions[0].status, "modify")
        self.assertEqual(design.dimensions[0].fields[0].data_type, "VARCHAR(32)")
        self.assertEqual(design.facts[0].measures[0].aggregation, "count_distinct")

    def test_reuse_type_mismatch_is_a_warning(self) -> None:
        data = sample_design()
        data["metrics"][0]["status"] = "reuse"
        data["metrics"][0]["existing_ref"] = "orders"

        design = parse_design(data)

        self.assertTrue(any("reuses table" in item for item in design.validation_warnings))

    def test_single_object_sections_are_normalized(self) -> None:
        data = sample_design()
        data["bus_matrix"] = {"business_process": "order_submit", "dimensions": ["dim_product"]}

        design = parse_design(data)

        self.assertEqual(design.bus_matrix[0].process, "order_submit")

    def test_nullable_key_is_a_warning(self) -> None:
        data = sample_design()
        data["physical_tables"][0]["columns"][0]["nullable"] = True

        design = parse_design(data)

        self.assertTrue(any("key column" in item for item in design.validation_warnings))

    def test_fenced_json_is_accepted(self) -> None:
        design = parse_design("```json\n" + __import__("json").dumps(sample_design()) + "\n```")

        self.assertEqual(design.title, "订单销售模型")


class ModelDesignRenderTests(unittest.TestCase):
    def test_ddl_contains_dimension_and_fact_keys(self) -> None:
        ddl = render_ddl(parse_design(sample_design()))

        self.assertIn("CREATE TABLE IF NOT EXISTS `dim_product`", ddl)
        self.assertIn("UNIQUE KEY(`product_id`)", ddl)
        self.assertIn("CREATE TABLE IF NOT EXISTS `fct_sales`", ddl)
        self.assertIn("DUPLICATE KEY(`product_id`, `dt`)", ddl)
        self.assertIn("-- 分区建议", ddl)

    def test_markdown_contains_boundary_statement(self) -> None:
        markdown = render_markdown(parse_design(sample_design()))

        self.assertIn("# 建模设计：订单销售模型", markdown)
        self.assertIn("未创建任何任务、调度或平台对象", markdown)
        self.assertIn("Doris DDL 草案", markdown)


if __name__ == "__main__":
    unittest.main()
