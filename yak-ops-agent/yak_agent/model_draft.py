"""Map a saved model design to a platform dimension-table draft payload."""

from __future__ import annotations

import re
from typing import Any

from yak_agent.model_design import ModelDesign, PhysicalColumn, PhysicalTable

_ALLOWED_DATA_TYPES = {
    "TINYINT",
    "SMALLINT",
    "INT",
    "BIGINT",
    "BOOLEAN",
    "CHAR",
    "VARCHAR",
    "STRING",
    "TEXT",
    "DECIMAL",
    "DATE",
    "DATETIME",
    "TIMESTAMP",
    "TIME",
    "FLOAT",
    "BINARY",
    "VARBINARY",
    "JSON",
    "ARRAY",
    "DOUBLE",
    "MAP",
    "STRUCT",
}
_ALLOWED_TABLE_TYPES = {"SOURCE", "DIMENSION", "DETAIL", "SUMMARY"}
_PARAM_TYPE = re.compile(r"^([A-Z]+)(?:\(([^)]*)\))?$")


def parse_doris_type(value: str) -> dict[str, Any]:
    raw = str(value or "").strip().upper().replace(" ", "")
    match = _PARAM_TYPE.fullmatch(raw)
    if not match:
        raise ValueError(f"unsupported Doris type: {value}")
    base, params = match.group(1), match.group(2)
    if base not in _ALLOWED_DATA_TYPES:
        raise ValueError(f"unsupported dimension field type: {value}")
    result: dict[str, Any] = {"dataType": base}
    if base in {"VARCHAR", "CHAR"}:
        if params is None or not params.isdigit() or int(params) <= 0:
            raise ValueError(f"{base} requires a positive length: {value}")
        result["length"] = int(params)
    elif base == "DECIMAL":
        parts = (params or "").split(",")
        if len(parts) not in {1, 2} or not all(part.isdigit() for part in parts):
            raise ValueError(f"DECIMAL requires precision and scale: {value}")
        result["fieldPrecision"] = int(parts[0])
        if len(parts) == 2:
            result["fieldScale"] = int(parts[1])
    elif params is not None:
        raise ValueError(f"{base} does not accept parameters: {value}")
    return result


def resolve_table_type(physical: PhysicalTable, requested: str = "") -> str:
    if requested and requested.strip():
        normalized = requested.strip().upper()
        if normalized not in _ALLOWED_TABLE_TYPES:
            raise ValueError("table_type must be one of " + ", ".join(sorted(_ALLOWED_TABLE_TYPES)))
        return normalized
    if physical.table_type == "dimension" or physical.layer == "DIM":
        return "DIMENSION"
    if physical.layer == "ODS":
        return "SOURCE"
    if physical.layer == "DWS":
        return "SUMMARY"
    if physical.layer == "DWD":
        return "DETAIL"
    raise ValueError(
        "unable to derive a supported table_type for layer " + physical.layer + "; pass table_type"
    )


def build_model_draft_payload(
    design: ModelDesign,
    *,
    table_name: str,
    dwh_id: str,
    table_type: str = "",
    cn_name: str = "",
    bus_process_id: str = "",
) -> tuple[dict[str, Any], list[str]]:
    dwh_id = str(dwh_id or "").strip()
    if not dwh_id:
        raise ValueError("dwh_id is required; read list_dw_layers and pass a warehouse layer id")
    physical = _select_physical_table(design, table_name)
    resolved_type = resolve_table_type(physical, table_type)
    if resolved_type == "DETAIL" and not str(bus_process_id or "").strip():
        raise ValueError(
            "DETAIL draft requires bus_process_id; read list_business_processes and pass its id"
        )
    primary_keys = set(physical.primary_key)
    fields: list[dict[str, Any]] = []
    for ordinal, column in enumerate(physical.columns):
        fields.append(_field_payload(column, ordinal, primary_keys, physical.partition))
    business_name = next(
        (
            item.business_name
            for item in (*design.dimensions, *design.facts)
            if item.name == physical.logical_name
        ),
        "",
    )
    table = {
        "dwhId": dwh_id,
        "tableType": resolved_type,
        "tableName": physical.name,
        "cnName": (cn_name or business_name or physical.logical_name or design.title)[:200],
        "remark": f"智能建模设计 {design.design_id}".strip(),
    }
    if resolved_type == "DETAIL":
        table["busProcessId"] = str(bus_process_id).strip()
    warnings = list(dict.fromkeys(design.validation_warnings))
    warnings.extend(f"设计假设：{item}" for item in design.assumptions[:5])
    if design.metrics:
        warnings.append("模型设计中的指标不会自动创建，需后续单独确认。")
    warnings.append("草稿仅创建模型与字段，不会生成版本、发布 DDL 或创建同步任务。")
    return {"designId": design.design_id, "table": table, "fields": fields}, warnings


def _select_physical_table(design: ModelDesign, table_name: str) -> PhysicalTable:
    name = str(table_name or "").strip()
    if name:
        matches = [table for table in design.physical_tables if table.name == name]
        if not matches:
            raise ValueError(
                f"physical table {name!r} not found; available: "
                + ", ".join(table.name for table in design.physical_tables)
            )
        return matches[0]
    if len(design.physical_tables) == 1:
        return design.physical_tables[0]
    raise ValueError(
        "design contains multiple physical tables; pass table_name ("
        + ", ".join(table.name for table in design.physical_tables)
        + ")"
    )


def _field_payload(
    column: PhysicalColumn,
    ordinal: int,
    primary_keys: set[str],
    partition: str | None,
) -> dict[str, Any]:
    payload: dict[str, Any] = {
        "ordinal": ordinal,
        "fieldName": column.name,
        "cnName": (column.comment or column.description or column.name)[:200],
        "primaryFlag": column.name in primary_keys,
        "notNull": (not column.nullable) or column.name in primary_keys,
        "remark": (column.description or column.comment or "")[:500],
        "fieldType": "PARTITION" if partition and column.name == partition else "PROPERTY",
    }
    payload.update(parse_doris_type(column.data_type))
    return payload
