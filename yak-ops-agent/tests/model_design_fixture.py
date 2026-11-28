"""Small valid model design used by schema/tool tests."""

from __future__ import annotations


def sample_design() -> dict:
    return {
        "design_id": "test-design",
        "title": "订单销售模型",
        "requirement": {
            "goal": "每日看商品销售额",
            "metrics": ["销售额"],
            "dimensions": ["商品"],
            "time_window": "近7天",
            "granularity": "商品-日",
            "acceptance": ["每日更新"],
            "target_layer": "DWD",
        },
        "inventory": [
            {
                "asset_type": "table",
                "id": "orders",
                "name": "orders",
                "status": "available",
                "evidence": [
                    {
                        "tool": "list_data_source_tables",
                        "object_id": "orders",
                        "observed_at": "2026-11-28T00:00:00Z",
                    }
                ],
            }
        ],
        "dimensions": [
            {
                "name": "dim_product",
                "business_name": "商品维",
                "status": "new",
                "fields": [{"name": "product_id", "data_type": "VARCHAR(32)", "role": "key"}],
            }
        ],
        "facts": [
            {
                "name": "fct_sales",
                "business_name": "销售事实",
                "status": "new",
                "grain": ["product_id", "dt"],
                "measures": [
                    {"name": "sales_amount", "aggregation": "sum", "expression": "payment_value"}
                ],
                "foreign_keys": ["dim_product"],
            }
        ],
        "metrics": [
            {
                "name": "sales_amount",
                "business_name": "销售额",
                "metric_type": "atomic",
                "definition": "支付金额合计",
                "formula": "sum(payment_value)",
                "dimensions": ["dim_product"],
                "status": "new",
            }
        ],
        "physical_tables": [
            {
                "name": "dim_product",
                "logical_name": "dim_product",
                "layer": "DWD",
                "table_type": "dimension",
                "columns": [{"name": "product_id", "data_type": "VARCHAR(32)", "nullable": False}],
                "primary_key": ["product_id"],
            },
            {
                "name": "fct_sales",
                "logical_name": "fct_sales",
                "layer": "DWD",
                "table_type": "fact",
                "columns": [
                    {"name": "product_id", "data_type": "VARCHAR(32)", "nullable": False},
                    {"name": "dt", "data_type": "DATE", "nullable": False},
                    {"name": "payment_value", "data_type": "DECIMAL(18,2)"},
                ],
                "primary_key": ["product_id", "dt"],
                "partition": "dt",
            },
        ],
        "mappings": [
            {
                "source_table": "orders",
                "source_fields": ["product_id", "payment_value"],
                "target_table": "fct_sales",
                "target_fields": ["product_id", "payment_value"],
            }
        ],
        "quality_rules": [
            {"target_table": "fct_sales", "rule": "product_id 非空", "severity": "high"}
        ],
    }
