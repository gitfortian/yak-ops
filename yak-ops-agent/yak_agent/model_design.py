"""Structured model-design schema, validation and rendering.

The design is the source of truth: JSON is validated by Pydantic, while the
Markdown card and Doris DDL draft are rendered from it. Nothing here writes to
the platform; `save_model_design` only persists artifacts in the workspace.
"""

from __future__ import annotations

import json
import re
from typing import Annotated, Any, Literal

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, field_validator, model_validator

_DORIS_TYPE = re.compile(
    r"^(BOOLEAN|TINYINT|SMALLINT|INT|BIGINT|LARGEINT|FLOAT|DOUBLE|"
    r"DECIMAL\(\d{1,2},\d{1,2}\)|DATE|DATETIME|VARCHAR\(\d{1,5}\)|STRING|JSON)$"
)
_IDENTIFIER = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,63}$")
_DESIGN_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")


def _lookup(value: Any, aliases: dict[str, str]) -> Any:
    if not isinstance(value, str):
        return value
    key = value.strip().lower().replace("-", "_").replace(" ", "_")
    if key in aliases:
        return aliases[key]
    # A normalized enum value such as "needs change" should still validate.
    return key if re.fullmatch(r"[a-z0-9_]+", key) else value


def _as_list(value: Any) -> Any:
    if isinstance(value, str):
        return [item.strip() for item in re.split(r"[,，;；]", value) if item.strip()]
    return value


def _doris_type_value(value: Any) -> str:
    raw = str(value or "").strip().upper().replace(" ", "")
    for base in ("TINYINT", "SMALLINT", "INT", "BIGINT"):
        if raw.startswith(base + "(") and raw.endswith(")"):
            inner = raw[len(base) + 1 : -1]
            if inner.isdigit():
                raw = base
                break
    if raw.startswith("CHAR(") and raw.endswith(")"):
        inner = raw[5:-1]
        if inner.isdigit():
            raw = "VARCHAR(" + inner + ")"
    if raw.startswith("NUMERIC(") and raw.endswith(")"):
        parts = raw[8:-1].split(",")
        if len(parts) == 2 and all(part.isdigit() for part in parts):
            raw = "DECIMAL(" + parts[0] + "," + parts[1] + ")"
    if raw.startswith("NUMBER(") and raw.endswith(")"):
        parts = raw[7:-1].split(",")
        if len(parts) == 2 and all(part.isdigit() for part in parts):
            raw = "DECIMAL(" + parts[0] + "," + parts[1] + ")"
    if raw.startswith("DATETIME(") and raw.endswith(")") and raw[9:-1].isdigit():
        raw = "DATETIME"
    if raw.startswith("VARCHAR2(") and raw.endswith(")") and raw[9:-1].isdigit():
        raw = "VARCHAR(" + raw[9:-1] + ")"
    raw = {
        "TEXT": "STRING",
        "LONGTEXT": "STRING",
        "MEDIUMTEXT": "STRING",
        "TIMESTAMP": "DATETIME",
        "INTEGER": "INT",
        "VARCHAR": "VARCHAR(255)",
        "CHAR": "VARCHAR(255)",
        "DECIMAL": "DECIMAL(18,2)",
        "NUMERIC": "DECIMAL(18,2)",
        "NUMBER": "DECIMAL(18,2)",
    }.get(raw, raw)
    if not _DORIS_TYPE.fullmatch(raw):
        raise ValueError("data_type must be a Doris type, e.g. VARCHAR(64) or DATETIME")
    return raw


def _snake_key(key: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", str(key)).lower()


def _snake_keys(value: Any) -> Any:
    if isinstance(value, dict):
        return {_snake_key(key): _snake_keys(item) for key, item in value.items()}
    if isinstance(value, list):
        return [_snake_keys(item) for item in value]
    return value


_STATUS_ALIASES = {
    "modify": "needs_change",
    "needs_modify": "needs_change",
    "exists": "available",
    "ok": "available",
    "absent": "missing",
    "no_permission": "blocked",
    "permission_denied": "blocked",
    "reuse": "available",
    "reused": "available",
}
_DESIGN_STATUS_ALIASES = {
    "existing": "reuse",
    "reuse_existing": "reuse",
    "available": "reuse",
    "change": "modify",
    "needs_change": "modify",
    "needs_modify": "modify",
    "create": "new",
    "missing": "new",
}
_ASSET_TYPE_ALIASES = {
    "datasource": "data_source",
    "layer": "dw_layer",
    "dwh_layer": "dw_layer",
    "dim": "dimension",
    "sync": "sync_task",
    "process": "business_process",
    "atom_indicator": "indicator",
    "derived_indicator": "indicator",
    "composite_indicator": "indicator",
    "metric": "indicator",
    "physical_table": "table",
    "dataset": "table",
    "schema": "table",
    "dwd_table": "table",
    "dws_table": "table",
    "ods_table": "table",
    "dim_table": "table",
    "ads_table": "table",
    "logical_table": "table",
    "dwd_fact": "table",
    "dws_fact": "table",
    "independent_dimension": "dimension",
    "model_table": "table",
    "model_view": "table",
    "modeling_table": "table",
    "data_table": "table",
    "dwd_model": "table",
    "dws_model": "table",
    "dim_model": "dimension",
    "data_model": "table",
    "field": "column",
    "fields": "column",
    "physical": "table",
    "dwh_table": "table",
    "dimension_table": "dimension",
    "fact_table": "table",
    "model": "table",
}
_METRIC_TYPE_ALIASES = {"atom": "atomic", "derive": "derived"}
_AGGREGATION_ALIASES = {
    "average": "avg",
    "count": "count",
    "count_distinct": "count_distinct",
    "countdistinct": "count_distinct",
    "distinct_count": "count_distinct",
    "distinct": "count_distinct",
    "sum": "sum",
    "avg": "avg",
    "min": "min",
    "max": "max",
    "derived": "derived",
    "none": "derived",
    "identity": "derived",
    "constant": "derived",
    "rank": "derived",
    "dense_rank": "derived",
    "rownumber": "derived",
    "row_number": "derived",
}
_ROLE_ALIASES = {
    "pk": "key",
    "primary_key": "key",
    "primary": "key",
    "fk": "attribute",
    "foreign_key": "attribute",
    "audit": "attribute",
    "metadata": "attribute",
    "system": "attribute",
    "measure": "attribute",
    "dimension": "attribute",
    "date": "time",
}
_TABLE_TYPE_ALIASES = {
    "dim": "dimension",
    "fact_table": "fact",
    "wide_table": "wide",
}
_SCD_ALIASES = {"scd1": "type1", "scd2": "type2", "1": "type1", "2": "type2"}
_SEVERITY_ALIASES = {"warning": "medium", "error": "high", "info": "low"}

AssetStatus = Annotated[
    Literal["available", "needs_change", "missing", "blocked", "unknown"],
    BeforeValidator(lambda value: _lookup(value, _STATUS_ALIASES)),
]
DesignStatus = Annotated[
    Literal["reuse", "modify", "new"],
    BeforeValidator(lambda value: _lookup(value, _DESIGN_STATUS_ALIASES)),
]
TargetLayer = Annotated[
    Literal["ODS", "DWD", "DWS", "DIM", "ADS"],
    BeforeValidator(lambda value: str(value or "").strip().upper()),
]
MetricType = Annotated[
    Literal["atomic", "derived", "composite"],
    BeforeValidator(lambda value: _lookup(value, _METRIC_TYPE_ALIASES)),
]
FieldRole = Annotated[
    Literal["key", "attribute", "time"],
    BeforeValidator(lambda value: _lookup(value, _ROLE_ALIASES)),
]
TableType = Annotated[
    Literal["dimension", "fact", "wide"],
    BeforeValidator(lambda value: _lookup(value, _TABLE_TYPE_ALIASES)),
]
ScdType = Annotated[
    Literal["none", "type1", "type2"],
    BeforeValidator(lambda value: _lookup(value, _SCD_ALIASES)),
]
Severity = Annotated[
    Literal["high", "medium", "low"],
    BeforeValidator(lambda value: _lookup(value, _SEVERITY_ALIASES)),
]
StringList = Annotated[list[str], BeforeValidator(_as_list)]
DorisType = Annotated[str, BeforeValidator(_doris_type_value)]


class Evidence(BaseModel):
    model_config = ConfigDict(extra="ignore")

    tool: str = Field(min_length=1)
    object_id: str = Field(min_length=1)
    observed_at: str = Field(min_length=1)


class Requirement(BaseModel):
    model_config = ConfigDict(extra="ignore")

    goal: str = Field(min_length=1)
    metrics: StringList = Field(min_length=1)
    dimensions: StringList = Field(min_length=1)
    time_window: str = Field(min_length=1)
    granularity: str = Field(min_length=1)
    filters: StringList = []
    freshness: str = ""
    acceptance: StringList = Field(min_length=1)
    target_layer: TargetLayer = "DWD"
    open_questions: list[str] = []


class InventoryAsset(BaseModel):
    model_config = ConfigDict(extra="ignore")

    @field_validator("asset_type", mode="before")
    @classmethod
    def _normalize_asset_type(cls, value: Any) -> str:
        return str(_lookup(value, _ASSET_TYPE_ALIASES) or "").strip().lower()

    asset_type: str = Field(min_length=1)
    id: str = Field(min_length=1)
    name: str = Field(min_length=1)
    status: AssetStatus
    owner: str | None = None
    evidence: list[Evidence] = []
    notes: str | None = None


class DimensionField(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    data_type: DorisType
    nullable: bool = True
    role: FieldRole = "attribute"
    description: str = ""
    source: str = ""

    @field_validator("name")
    @classmethod
    def _name_is_identifier(cls, value: str) -> str:
        if not _IDENTIFIER.fullmatch(value):
            raise ValueError("field name must be a safe identifier")
        return value

    @field_validator("data_type")
    @classmethod
    def _doris_type(cls, value: str) -> str:
        return _doris_type_value(value)


class Dimension(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    business_name: str = Field(min_length=1)
    status: DesignStatus
    scd: ScdType = "type1"
    existing_ref: str | None = None
    source: str = ""
    description: str = ""
    fields: list[DimensionField] = Field(min_length=1)

    @field_validator("name")
    @classmethod
    def _name_is_identifier(cls, value: str) -> str:
        if not _IDENTIFIER.fullmatch(value):
            raise ValueError("dimension name must be a safe identifier")
        return value


class Measure(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    aggregation: str = Field(min_length=1)
    expression: str = Field(min_length=1)
    description: str = ""

    @field_validator("aggregation", mode="before")
    @classmethod
    def _normalize_aggregation(cls, value: Any) -> str:
        return str(_lookup(value, _AGGREGATION_ALIASES) or "derived").strip().lower()


class Fact(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    business_name: str = Field(min_length=1)
    status: DesignStatus
    existing_ref: str | None = None
    grain: StringList = Field(min_length=1)
    grain_description: str = ""
    measures: list[Measure] = Field(min_length=1)
    foreign_keys: StringList = []
    source: str = ""
    partition: str | None = None

    @field_validator("name")
    @classmethod
    def _name_is_identifier(cls, value: str) -> str:
        if not _IDENTIFIER.fullmatch(value):
            raise ValueError("fact name must be a safe identifier")
        return value


class Metric(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    business_name: str = Field(min_length=1)
    metric_type: MetricType
    definition: str = Field(min_length=1)
    formula: str = Field(min_length=1)
    dimensions: StringList = []
    time_grain: str = ""
    unit: str = ""
    owner: str | None = None
    status: DesignStatus
    existing_ref: str | None = None
    note: str = ""


class BusMatrixCell(BaseModel):
    model_config = ConfigDict(extra="ignore")

    @model_validator(mode="before")
    @classmethod
    def _alias_process(cls, data: Any) -> Any:
        if isinstance(data, dict) and not data.get("process"):
            data = dict(data)
            data["process"] = data.get("business_process") or data.get("name") or ""
        return data

    process: str = ""
    dimensions: StringList = []


class PhysicalColumn(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1)
    data_type: DorisType
    nullable: bool = True
    description: str = ""
    comment: str = ""

    @field_validator("name")
    @classmethod
    def _name_is_identifier(cls, value: str) -> str:
        if not _IDENTIFIER.fullmatch(value):
            raise ValueError("column name must be a safe identifier")
        return value

    @field_validator("data_type")
    @classmethod
    def _doris_type(cls, value: str) -> str:
        return _doris_type_value(value)


class PhysicalTable(BaseModel):
    model_config = ConfigDict(extra="ignore")

    @model_validator(mode="before")
    @classmethod
    def _fill_defaults(cls, data: Any) -> Any:
        if isinstance(data, dict):
            data = dict(data)
            if not data.get("logical_name"):
                data["logical_name"] = data.get("name", "")
            if not data.get("table_type"):
                name = str(data.get("name", "")).lower()
                data["table_type"] = "dimension" if name.startswith("dim") else "fact"
        return data

    name: str = Field(min_length=1)
    logical_name: str = Field(min_length=1)
    layer: TargetLayer
    table_type: TableType
    columns: list[PhysicalColumn] = Field(min_length=1)
    primary_key: StringList = []
    partition: str | None = None
    database: str | None = None

    @field_validator("name")
    @classmethod
    def _name_is_identifier(cls, value: str) -> str:
        if not _IDENTIFIER.fullmatch(value):
            raise ValueError("table name must be a safe identifier")
        return value

    @field_validator("database")
    @classmethod
    def _database_is_identifier(cls, value: str | None) -> str | None:
        if value is not None and not _IDENTIFIER.fullmatch(value):
            raise ValueError("database must be a safe identifier")
        return value


class Mapping(BaseModel):
    model_config = ConfigDict(extra="ignore")

    source_table: str = Field(min_length=1)
    source_fields: StringList = Field(min_length=1)
    target_table: str = Field(min_length=1)
    target_fields: StringList = []
    transform: str = ""
    transformation: str = ""


class QualityRule(BaseModel):
    model_config = ConfigDict(extra="ignore")

    target_table: str = Field(min_length=1)
    rule: str = Field(min_length=1)
    severity: Severity = "medium"


class ModelDesign(BaseModel):
    model_config = ConfigDict(extra="ignore")

    @model_validator(mode="before")
    @classmethod
    def _normalize_sections(cls, data: Any) -> Any:
        if not isinstance(data, dict):
            return data
        data = dict(data)
        for key in (
            "inventory",
            "bus_matrix",
            "dimensions",
            "facts",
            "metrics",
            "physical_tables",
            "mappings",
            "quality_rules",
        ):
            if isinstance(data.get(key), dict):
                data[key] = [data[key]]
        for key in ("assumptions", "open_questions"):
            if isinstance(data.get(key), str):
                data[key] = _as_list(data[key])
        return data

    design_id: str = ""
    project_code: int | None = None
    title: str = Field(min_length=1)
    requirement: Requirement
    inventory: list[InventoryAsset] = Field(min_length=1)
    bus_matrix: list[BusMatrixCell] = []
    dimensions: list[Dimension] = Field(min_length=1)
    facts: list[Fact] = Field(min_length=1)
    metrics: list[Metric] = Field(min_length=1)
    physical_tables: list[PhysicalTable] = Field(min_length=1)
    mappings: list[Mapping] = Field(min_length=1)
    quality_rules: list[QualityRule] = []
    assumptions: list[str] = []
    open_questions: list[str] = []
    validation_warnings: list[str] = []

    @model_validator(mode="after")
    def _cross_checks(self) -> ModelDesign:
        self._check_unique_names()
        self._check_scoped_references()
        self._check_provenance()
        self._check_physical_tables()
        return self

    def _check_unique_names(self) -> None:
        for label, names in (
            ("dimension", [item.name for item in self.dimensions]),
            ("fact", [item.name for item in self.facts]),
            ("metric", [item.name for item in self.metrics]),
            ("physical table", [item.name for item in self.physical_tables]),
        ):
            if len(names) != len(set(names)):
                raise ValueError(f"duplicate {label} names")

    def _check_scoped_references(self) -> None:
        dimension_names = {item.name for item in self.dimensions}
        for fact in self.facts:
            missing = set(fact.foreign_keys) - dimension_names
            if missing:
                self.validation_warnings.append(
                    f"fact {fact.name} references undefined dimensions: {sorted(missing)}"
                )
        for metric in self.metrics:
            missing = set(metric.dimensions) - dimension_names
            if missing:
                self.validation_warnings.append(
                    f"metric {metric.name} references undefined dimensions: {sorted(missing)}"
                )
        for cell in self.bus_matrix:
            if not cell.process:
                self.validation_warnings.append("bus matrix entry has no process")
            missing = set(cell.dimensions) - dimension_names
            if missing:
                self.validation_warnings.append(
                    f"bus matrix references undefined dimensions: {sorted(missing)}"
                )

    def _check_physical_tables(self) -> None:
        logical_names = {item.name for item in self.dimensions} | {item.name for item in self.facts}
        reused = {item.name for item in [*self.dimensions, *self.facts] if item.status == "reuse"}
        table_by_logical = {item.logical_name: item for item in self.physical_tables}
        if len(table_by_logical) != len(self.physical_tables):
            raise ValueError("each logical object must have at most one physical table")
        for logical in logical_names - reused:
            if logical not in table_by_logical:
                self.validation_warnings.append(
                    f"missing physical table for logical object {logical}"
                )
        table_names = {item.name for item in self.physical_tables}
        known_targets = table_names | logical_names
        for table in self.physical_tables:
            if table.logical_name not in logical_names:
                self.validation_warnings.append(
                    f"physical table {table.name} has unknown logical object"
                )
            column_names = [column.name for column in table.columns]
            if len(column_names) != len(set(column_names)):
                raise ValueError(f"table {table.name} has duplicate columns")
            columns = set(column_names)
            key_names = set(table.primary_key)
            if len(key_names) != len(table.primary_key):
                raise ValueError(f"table {table.name} has duplicate primary key columns")
            for column in table.columns:
                if column.name in key_names and column.nullable:
                    self.validation_warnings.append(
                        f"table {table.name} key column {column.name} is nullable"
                    )
            missing_keys = key_names - columns
            if missing_keys:
                raise ValueError(
                    f"table {table.name} primary key missing columns: {sorted(missing_keys)}"
                )
            if table.partition and table.partition not in columns:
                self.validation_warnings.append(
                    f"table {table.name} partition column {table.partition} is not defined"
                )
        for mapping in self.mappings:
            if mapping.target_table not in known_targets:
                self.validation_warnings.append(
                    f"mapping references unknown target table {mapping.target_table}"
                )
        for rule in self.quality_rules:
            if rule.target_table not in known_targets:
                self.validation_warnings.append(
                    f"quality rule references unknown table {rule.target_table}"
                )

    def _check_provenance(self) -> None:
        inventory_ids = {asset.id for asset in self.inventory}
        for asset in self.inventory:
            if not asset.evidence:
                self.validation_warnings.append(f"inventory asset {asset.id} has no evidence")
        inventory_types = {asset.id: asset.asset_type for asset in self.inventory}
        for item in [*self.dimensions, *self.facts, *self.metrics]:
            if item.status == "new" and item.existing_ref:
                item.status = "reuse"
                self.validation_warnings.append(
                    f"{item.name} had status=new with existing_ref; treated as reuse"
                )
            if item.status in ("reuse", "modify") and not item.existing_ref:
                self.validation_warnings.append(
                    f"{item.name} is {item.status} without existing_ref"
                )
            if item.existing_ref and item.existing_ref not in inventory_ids:
                raise ValueError(
                    f"{item.name} existing_ref {item.existing_ref} is not in inventory"
                )
            expected_type = None
            if isinstance(item, Dimension):
                expected_type = "dimension"
            elif isinstance(item, Metric):
                expected_type = "indicator"
            elif isinstance(item, Fact):
                expected_type = "table"
            actual_type = inventory_types.get(item.existing_ref or "")
            if expected_type and actual_type and actual_type != expected_type:
                self.validation_warnings.append(
                    f"{item.name} reuses {actual_type} {item.existing_ref} as {expected_type}"
                )


def _ensure_design_id(value: str | None) -> str:
    if not value:
        return ""
    if not _DESIGN_ID.fullmatch(value):
        raise ValueError("design_id must contain only letters, digits, _ or -")
    return value


def parse_design(payload: str | dict[str, Any]) -> ModelDesign:
    """Parse JSON (or a dict) into a validated ModelDesign."""
    if isinstance(payload, dict):
        data = dict(payload)
    else:
        text = str(payload or "").strip()
        if text.startswith("```"):
            text = text.strip("`")
            if text.startswith("json"):
                text = text[4:]
        try:
            data = json.loads(text)
        except json.JSONDecodeError as ex:
            raise ValueError(f"design JSON is invalid: {ex}") from ex
    if not isinstance(data, dict):
        raise ValueError("design JSON must be an object")
    data = _snake_keys(data)
    data["design_id"] = _ensure_design_id(str(data.get("design_id") or ""))
    return ModelDesign.model_validate(data)


def _ordered_columns(table: PhysicalTable) -> list[PhysicalColumn]:
    keys = set(table.primary_key)
    first = [column for column in table.columns if column.name in keys]
    rest = [column for column in table.columns if column.name not in keys]
    return first + rest


def _quote(value: str) -> str:
    return "`" + value.replace("`", "") + "`"


def _comment(value: str) -> str:
    return (
        value.replace("\\\\", "\\\\\\\\")
        .replace("'", "''")
        .replace("```", "'''")
        .replace("\n", " ")
    )


def render_ddl(design: ModelDesign) -> str:
    """Render a Doris DDL draft from the structured physical model."""
    blocks = []
    for table in design.physical_tables:
        columns = _ordered_columns(table)
        key = table.primary_key or [columns[0].name]
        key_sql = ", ".join(_quote(name) for name in key)
        column_lines = []
        for column in columns:
            line = f"  {_quote(column.name)} {column.data_type}"
            if not column.nullable:
                line += " NOT NULL"
            comment = column.description or column.comment
            if comment:
                line += f" COMMENT '{_comment(comment)}'"
            column_lines.append(line)
        target = (
            f"{_quote(table.database)}.{_quote(table.name)}"
            if table.database
            else _quote(table.name)
        )
        engine = "UNIQUE KEY" if table.table_type in ("dimension", "wide") else "DUPLICATE KEY"
        partition_note = (
            f"-- 分区建议：PARTITION BY RANGE({_quote(table.partition)})\n"
            if table.partition
            else ""
        )
        blocks.append(
            f"{partition_note}CREATE TABLE IF NOT EXISTS {target} (\n"
            + ",\n".join(column_lines)
            + f"\n) ENGINE=OLAP\n{engine}({key_sql})\n"
            + f"COMMENT '{_comment(design.title)} - {_comment(table.logical_name)}'\n"
            + f"DISTRIBUTED BY HASH({key_sql}) BUCKETS 10\n"
            + 'PROPERTIES ("replication_num" = "1");'
        )
    return "\n\n".join(blocks)


def _cell(value: Any) -> str:
    return str(value or "—").replace("|", "\\|").replace("\n", " ")


def _table(headers: list[str], rows: list[list[Any]]) -> list[str]:
    lines = ["| " + " | ".join(headers) + " |", "| " + " | ".join("---" for _ in headers) + " |"]
    lines.extend("| " + " | ".join(_cell(value) for value in row) + " |" for row in rows)
    return lines


def render_markdown(design: ModelDesign) -> str:
    """Render the human-readable design card from the same structured model."""
    requirement = design.requirement
    lines = [
        f"# 建模设计：{design.title}",
        "",
        f"- 设计 ID：{design.design_id}",
        f"- 目标层：{requirement.target_layer}",
        f"- 业务目标：{requirement.goal}",
        f"- 时间/粒度：{requirement.time_window} / {requirement.granularity}",
        f"- 新鲜度：{requirement.freshness or '未指定'}",
        "",
        "## 需求口径",
        "",
        *_table(
            ["项目", "内容"],
            [
                ["指标", "、".join(requirement.metrics)],
                ["维度", "、".join(requirement.dimensions)],
                ["过滤", "、".join(requirement.filters) or "—"],
                ["验收", "；".join(requirement.acceptance)],
            ],
        ),
        "",
        "## 资产盘点",
        "",
        *_table(
            ["类型", "对象", "状态", "负责人", "证据"],
            [
                [
                    asset.asset_type,
                    f"{asset.name} ({asset.id})",
                    asset.status,
                    asset.owner or "—",
                    ", ".join(f"{item.tool}:{item.object_id}" for item in asset.evidence),
                ]
                for asset in design.inventory
            ],
        ),
        "",
        "## 总线矩阵",
        "",
    ]
    if design.bus_matrix:
        lines.extend(
            _table(
                ["业务过程", "一致性维度"],
                [[cell.process, "、".join(cell.dimensions)] for cell in design.bus_matrix],
            )
        )
    else:
        lines.append("（单业务过程，未展开）")
    lines.extend(["", "## 维度", ""])
    for dimension in design.dimensions:
        lines.extend(
            [
                f"### {dimension.business_name}（{dimension.name}，{dimension.status}，SCD {dimension.scd}）",
                "",
                *_table(
                    ["字段", "类型", "角色", "说明"],
                    [
                        [field.name, field.data_type, field.role, field.description or field.source]
                        for field in dimension.fields
                    ],
                ),
                "",
            ]
        )
    lines.extend(["## 事实", ""])
    for fact in design.facts:
        lines.extend(
            [
                f"### {fact.business_name}（{fact.name}，{fact.status}）",
                "",
                f"- 粒度：{'、'.join(fact.grain)}",
                f"- 外键：{'、'.join(fact.foreign_keys) or '—'}",
                f"- 分区：{fact.partition or '未指定'}",
                "",
                *_table(
                    ["度量", "聚合", "表达式", "说明"],
                    [
                        [measure.name, measure.aggregation, measure.expression, measure.description]
                        for measure in fact.measures
                    ],
                ),
                "",
            ]
        )
    lines.extend(
        [
            "## 指标",
            "",
            *_table(
                ["指标", "类型", "口径", "公式", "时间粒度", "单位", "状态"],
                [
                    [
                        f"{metric.business_name} ({metric.name})",
                        metric.metric_type,
                        metric.definition,
                        metric.formula,
                        metric.time_grain or "—",
                        metric.unit or "—",
                        metric.status,
                    ]
                    for metric in design.metrics
                ],
            ),
            "",
            "## 物理模型与映射",
            "",
            *_table(
                ["表", "层", "类型", "主键", "逻辑对象"],
                [
                    [
                        table.name,
                        table.layer,
                        table.table_type,
                        "、".join(table.primary_key) or "—",
                        table.logical_name,
                    ]
                    for table in design.physical_tables
                ],
            ),
            "",
            *_table(
                ["源表", "源字段", "目标表", "目标字段", "转换"],
                [
                    [
                        mapping.source_table,
                        "、".join(mapping.source_fields),
                        mapping.target_table,
                        "、".join(mapping.target_fields),
                        mapping.transform or mapping.transformation or "—",
                    ]
                    for mapping in design.mappings
                ],
            ),
            "",
            "## Doris DDL 草案",
            "",
            "```sql",
            render_ddl(design),
            "```",
            "",
            "## 质量规则",
            "",
        ]
    )
    if design.quality_rules:
        lines.extend(
            _table(
                ["目标表", "规则", "级别"],
                [[rule.target_table, rule.rule, rule.severity] for rule in design.quality_rules],
            )
        )
    else:
        lines.append("（未提供）")
    lines.extend(["", "## 校验警告", ""])
    if design.validation_warnings:
        lines.extend(f"- {item}" for item in design.validation_warnings)
    else:
        lines.append("（无）")
    lines.extend(["", "## 假设与待确认", ""])
    lines.extend(f"- 假设：{item}" for item in design.assumptions)
    lines.extend(f"- 待确认：{item}" for item in design.open_questions)
    if not design.assumptions and not design.open_questions:
        lines.append("（无）")
    lines.extend(
        [
            "",
            "> 本次只输出建模设计；未创建任何任务、调度或平台对象。",
            "> DDL 为草案，未发布、未执行；主键/粒度若无数据画像，属于元数据假设，需人工确认。",
        ]
    )
    return "\n".join(lines)
