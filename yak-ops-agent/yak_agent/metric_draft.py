"""Map a saved model design metric to a platform atom-indicator draft payload."""

from __future__ import annotations

import re
from typing import Any

from yak_agent.model_design import Metric, ModelDesign

_CALCULATE_FUNCTIONS = ("COUNT", "SUM", "AVG", "MAX", "MIN", "RATE", "RANK", "OTHER")
_DEFINITION_LIMIT = 500
_REMARK_LIMIT = 2048


def infer_calculate_function(formula: str) -> str:
    """Infer the atom-indicator calculate function from a formula prefix when possible."""
    normalized = str(formula or "").upper().replace(" ", "")
    if re.search(r"\bCOUNT\s*\(\s*DISTINCT\b", str(formula or "").upper()):
        return "COUNT"
    for name in ("SUM", "COUNT", "AVG", "MAX", "MIN"):
        if normalized.startswith(name + "("):
            return name
    return ""


def _select_metric(design: ModelDesign, metric_name: str) -> Metric:
    name = str(metric_name or "").strip()
    if not name:
        raise ValueError("metric_name is required")
    metric = next((item for item in design.metrics if item.name == name), None)
    if metric is None:
        available = ", ".join(item.name for item in design.metrics)
        raise ValueError(f"metric {name!r} not found in design; available: {available}")
    return metric


def _remark(design: ModelDesign, metric: Metric) -> str:
    parts = [f"公式：{metric.formula}"]
    if metric.dimensions:
        parts.append("分析维度：" + "、".join(metric.dimensions))
    if metric.time_grain:
        parts.append(f"时间粒度：{metric.time_grain}")
    if metric.unit:
        parts.append(f"度量单位：{metric.unit}")
    if metric.owner:
        parts.append(f"负责人：{metric.owner}")
    if metric.note:
        parts.append(f"说明：{metric.note}")
    parts.append(f"智能建模设计 {design.design_id}")
    return "；".join(parts)[:_REMARK_LIMIT]


def build_metric_draft_payload(
    design: ModelDesign,
    *,
    metric_name: str,
    domain_id: str,
    bus_process_id: str,
    bus_type_id: str = "",
    unit_id: str = "",
    calculate_function: str = "",
    decimal_number: int = 0,
    remove_duplicates: bool = True,
) -> tuple[dict[str, Any], list[str]]:
    """Build the metric_draft_proposal payload; only atomic, new metrics are supported."""
    metric = _select_metric(design, metric_name)
    if metric.metric_type != "atomic":
        raise ValueError(
            f"metric {metric.name!r} is {metric.metric_type}; only atomic indicator drafts are supported"
        )
    if metric.status != "new" or metric.existing_ref:
        raise ValueError(
            f"metric {metric.name!r} reuses existing indicator "
            f"{metric.existing_ref or ''}; do not create a duplicate atom indicator"
        )
    domain_id = str(domain_id or "").strip()
    bus_process_id = str(bus_process_id or "").strip()
    if not domain_id:
        raise ValueError(
            "domain_id is required; read list_data_domains and list_business_processes first"
        )
    if not bus_process_id:
        raise ValueError("bus_process_id is required; read list_business_processes first")
    function = str(calculate_function or "").strip().upper() or infer_calculate_function(
        metric.formula
    )
    if function and function not in _CALCULATE_FUNCTIONS:
        raise ValueError("calculate_function must be one of " + ", ".join(_CALCULATE_FUNCTIONS))
    if decimal_number < 0:
        raise ValueError("decimal_number must be >= 0")

    warnings = list(dict.fromkeys(design.validation_warnings))
    warnings.extend(f"设计假设：{item}" for item in design.assumptions[:5])
    definition = metric.definition.strip()
    if len(definition) > _DEFINITION_LIMIT:
        warnings.append("业务口径超过 500 字符，已截断，请在指标页补充。")
        definition = definition[: _DEFINITION_LIMIT - 1] + "…"
    if metric.unit:
        warnings.append(f"度量单位“{metric.unit}”未自动绑定，请在指标页选择对应单位。")
    other_metrics = [item for item in design.metrics if item.name != metric.name]
    if other_metrics:
        warnings.append(f"设计中还有 {len(other_metrics)} 个指标不会自动创建，需逐个确认。")
    warnings.append(
        "指标草稿仅创建 submit=false 的原子指标，不会提交版本、发布或创建派生/复合指标。"
    )

    indicator: dict[str, Any] = {
        "enShortName": metric.name[:500],
        "enName": metric.name[:128],
        "cnName": metric.business_name[:2048],
        "businessCaliber": definition,
        "domainId": domain_id,
        "busProcessId": bus_process_id,
        "decimalNumber": int(decimal_number),
        "removeDuplicates": bool(remove_duplicates),
        "remark": _remark(design, metric),
    }
    if str(bus_type_id or "").strip():
        indicator["busTypeId"] = str(bus_type_id).strip()
    if str(unit_id or "").strip():
        indicator["unitId"] = str(unit_id).strip()
    if function:
        indicator["calculateFunction"] = function
    return {
        "designId": design.design_id,
        "metricName": metric.name,
        "indicator": indicator,
    }, list(dict.fromkeys(warnings))
