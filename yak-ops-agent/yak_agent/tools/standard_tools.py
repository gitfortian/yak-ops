"""Host-side read-only standard compliance audit over existing modeling APIs."""

from __future__ import annotations

import asyncio
import json
import re
from typing import Any
from urllib.parse import quote

from agentscope.message import TextBlock, ToolResultState
from agentscope.tool import FunctionTool, ToolChunk

from yak_agent.yak_client import YakApiError, YakAuth, yak_get

_MAX_ISSUES = 50
_SNAKE_CASE = re.compile(r"^[a-z][a-z0-9_]*$")
_TYPE_GROUPS: tuple[frozenset[str], ...] = (
    frozenset({"STRING", "VARCHAR", "CHAR", "TEXT", "TINYTEXT", "MEDIUMTEXT", "LONGTEXT"}),
    frozenset({"INTEGER", "INT", "BIGINT", "SMALLINT", "TINYINT", "NUMBER", "NUMERIC"}),
    frozenset({"DECIMAL", "DOUBLE", "FLOAT", "REAL"}),
    frozenset({"DATE", "DATETIME", "TIMESTAMP", "TIME"}),
    frozenset({"BOOLEAN", "BOOL"}),
    frozenset({"JSON", "MAP", "STRUCT", "ARRAY"}),
    frozenset({"BINARY", "VARBINARY", "BLOB"}),
)


def _text(value: Any) -> str:
    return str(value).strip() if value is not None else ""


def _upper(value: Any) -> str:
    return _text(value).upper()


def _types_compatible(actual: Any, expected: Any) -> bool:
    left, right = _upper(actual), _upper(expected)
    if not left or not right or left == right:
        return True
    return any(left in group and right in group for group in _TYPE_GROUPS)


def _candidate_fields(
    field: dict[str, Any], standards: list[dict[str, Any]]
) -> list[dict[str, Any]]:
    field_name = _text(field.get("fieldName")).casefold()
    cn_name = _text(field.get("cnName")).casefold()
    by_name = [
        standard
        for standard in standards
        if field_name and _text(standard.get("enShortName")).casefold() == field_name
    ]
    by_cn = [
        standard
        for standard in standards
        if cn_name and _text(standard.get("cnName")).casefold() == cn_name
    ]
    candidates = by_name or by_cn
    return [
        {
            "id": standard.get("id"),
            "stdCode": standard.get("stdCode"),
            "enShortName": standard.get("enShortName"),
            "cnName": standard.get("cnName"),
            "fieldDataType": standard.get("fieldDataType"),
            "fieldLength": standard.get("fieldLength"),
        }
        for standard in candidates[:3]
    ]


def _candidate_codes(
    field: dict[str, Any], standards: list[dict[str, Any]]
) -> list[dict[str, Any]]:
    field_name = _text(field.get("fieldName")).casefold()
    cn_name = _text(field.get("cnName")).casefold()
    by_name = [
        standard
        for standard in standards
        if field_name and _text(standard.get("enShortName")).casefold() == field_name
    ]
    by_cn = [
        standard
        for standard in standards
        if cn_name and _text(standard.get("cnName")).casefold() == cn_name
    ]
    return [
        {
            "id": standard.get("id"),
            "enShortName": standard.get("enShortName"),
            "cnName": standard.get("cnName"),
        }
        for standard in (by_name or by_cn)[:3]
    ]


def _bound_standard_issues(field: dict[str, Any], standard: dict[str, Any]) -> list[dict[str, Any]]:
    field_name = _text(field.get("fieldName"))
    issues: list[dict[str, Any]] = []
    expected_name = _text(standard.get("enShortName"))
    if expected_name and expected_name.casefold() != field_name.casefold():
        issues.append(
            {
                "kind": "field_name_mismatch",
                "message": f"字段名 {field_name!r} 与标准英文名 {expected_name!r} 不一致",
                "expected": expected_name,
                "actual": field_name,
            }
        )
    expected_cn = _text(standard.get("cnName"))
    actual_cn = _text(field.get("cnName"))
    if expected_cn and actual_cn and expected_cn != actual_cn:
        issues.append(
            {
                "kind": "cn_name_mismatch",
                "message": f"字段中文名 {actual_cn!r} 与标准中文名 {expected_cn!r} 不一致",
                "expected": expected_cn,
                "actual": actual_cn,
            }
        )
    expected_type = _text(standard.get("fieldDataType"))
    actual_type = _text(field.get("dataType"))
    if not _types_compatible(actual_type, expected_type):
        issues.append(
            {
                "kind": "data_type_mismatch",
                "message": f"字段类型 {actual_type!r} 与标准类型 {expected_type!r} 不兼容",
                "expected": expected_type,
                "actual": actual_type,
            }
        )
    expected_length = standard.get("fieldLength")
    actual_length = field.get("length")
    if (
        isinstance(expected_length, int)
        and isinstance(actual_length, int)
        and expected_length != actual_length
    ):
        issues.append(
            {
                "kind": "length_mismatch",
                "message": f"字段长度 {actual_length} 与标准长度 {expected_length} 不一致",
                "expected": expected_length,
                "actual": actual_length,
            }
        )
    expected_precision = standard.get("fieldPrecision")
    actual_precision = field.get("fieldPrecision")
    if (
        isinstance(expected_precision, int)
        and isinstance(actual_precision, int)
        and expected_precision != actual_precision
    ):
        issues.append(
            {
                "kind": "precision_mismatch",
                "message": f"字段精度 {actual_precision} 与标准精度 {expected_precision} 不一致",
                "expected": expected_precision,
                "actual": actual_precision,
            }
        )
    can_null = standard.get("fieldCanNull")
    actual_not_null = field.get("notNull")
    if isinstance(can_null, bool) and isinstance(actual_not_null, bool):
        if (not actual_not_null) != can_null:
            issues.append(
                {
                    "kind": "nullable_mismatch",
                    "message": (
                        f"字段可空性（notNull={actual_not_null}）与标准"
                        f"（fieldCanNull={can_null}）不一致"
                    ),
                    "expected": can_null,
                    "actual": actual_not_null,
                }
            )
    return issues


def _audit_payload(
    dimension: dict[str, Any],
    fields: list[dict[str, Any]],
    field_standards: list[dict[str, Any]],
    code_standards: list[dict[str, Any]],
    naming_dictionaries: list[dict[str, Any]],
) -> dict[str, Any]:
    field_by_id = {
        str(standard.get("id")): standard
        for standard in field_standards
        if isinstance(standard, dict) and standard.get("id")
    }
    code_by_id = {
        str(standard.get("id")): standard
        for standard in code_standards
        if isinstance(standard, dict) and standard.get("id")
    }
    issues: list[dict[str, Any]] = []
    bound_field_count = 0
    bound_field_ok_count = 0
    bound_field_mismatch_count = 0
    unbound_field_count = 0
    candidate_match_count = 0
    broken_reference_count = 0
    code_bound_count = 0
    naming_warning_count = 0

    for field in fields:
        if not isinstance(field, dict):
            continue
        field_name = _text(field.get("fieldName"))
        base = {"fieldId": field.get("id"), "fieldName": field_name}
        field_std_id = _text(field.get("fieldStdId"))
        if field_std_id:
            bound_field_count += 1
            standard = field_by_id.get(field_std_id)
            if standard is None:
                broken_reference_count += 1
                issues.append(
                    {
                        **base,
                        "kind": "broken_field_standard_reference",
                        "message": f"绑定的字段标准 {field_std_id} 不存在或不可见",
                        "fieldStdId": field_std_id,
                    }
                )
            else:
                mismatches = _bound_standard_issues(field, standard)
                if mismatches:
                    bound_field_mismatch_count += 1
                    for mismatch in mismatches:
                        issues.append(
                            {
                                **base,
                                "kind": mismatch["kind"],
                                "message": mismatch["message"],
                                "fieldStdId": field_std_id,
                                "stdCode": standard.get("stdCode"),
                                "expected": mismatch.get("expected"),
                                "actual": mismatch.get("actual"),
                            }
                        )
                else:
                    bound_field_ok_count += 1
        else:
            unbound_field_count += 1
            candidates = _candidate_fields(field, field_standards)
            if candidates:
                candidate_match_count += 1
            issues.append(
                {
                    **base,
                    "kind": "unbound_field_standard",
                    "message": (
                        "未绑定字段标准；存在同名/同中文名候选标准"
                        if candidates
                        else "未绑定字段标准；未找到同名候选标准"
                    ),
                    "candidates": candidates,
                }
            )

        code_std_id = _text(field.get("codeStdId"))
        if code_std_id:
            code_bound_count += 1
            if code_std_id not in code_by_id:
                broken_reference_count += 1
                issues.append(
                    {
                        **base,
                        "kind": "broken_code_standard_reference",
                        "message": f"绑定的编码标准 {code_std_id} 不存在或不可见",
                        "codeStdId": code_std_id,
                    }
                )
        else:
            code_candidates = _candidate_codes(field, code_standards)
            if code_candidates:
                issues.append(
                    {
                        **base,
                        "kind": "unbound_code_standard",
                        "message": "未绑定编码标准；存在同名/同中文名候选编码标准",
                        "candidates": code_candidates,
                    }
                )

        if field_name and not _SNAKE_CASE.fullmatch(field_name):
            naming_warning_count += 1
            issues.append(
                {
                    **base,
                    "kind": "naming_convention_warning",
                    "message": f"字段名 {field_name!r} 不是 snake_case",
                }
            )

    truncated = len(issues) > _MAX_ISSUES
    return {
        "dimension": {
            "id": dimension.get("id"),
            "tableName": dimension.get("tableName"),
            "cnName": dimension.get("cnName"),
            "tableType": dimension.get("tableType"),
            "dwhName": dimension.get("dwhName"),
            "currentVersion": dimension.get("currentVersion"),
        },
        "summary": {
            "fieldCount": len(fields),
            "fieldStandardCount": len(field_standards),
            "codeStandardCount": len(code_standards),
            "namingDictionaryCount": len(naming_dictionaries),
            "boundFieldStandardCount": bound_field_count,
            "boundFieldStandardOkCount": bound_field_ok_count,
            "boundFieldStandardMismatchCount": bound_field_mismatch_count,
            "unboundFieldStandardCount": unbound_field_count,
            "candidateMatchCount": candidate_match_count,
            "brokenReferenceCount": broken_reference_count,
            "boundCodeStandardCount": code_bound_count,
            "namingWarningCount": naming_warning_count,
            "issueCount": len(issues),
        },
        "issues": issues[:_MAX_ISSUES],
        "truncated": truncated,
        "readOnly": True,
        "boundaries": [
            "仅只读检查，不修改模型字段、不绑定/修改标准、不创建标准",
            "字段类型兼容按大类比较（如 STRING 与 VARCHAR/CHAR/TEXT），不代表数据库 DDL 完全等价",
            "nullable 比较以标准 fieldCanNull 与字段 notNull 推断；缺失值不判定不一致",
        ],
    }


def build_standard_tools(auth: YakAuth, project_code: int) -> list[FunctionTool]:
    """Build the read-only standard compliance tool for planning/general profiles."""

    async def audit_dimension_standards(dimension_id: str) -> ToolChunk:
        """只读检查维度模型的字段标准落标情况。

        读取当前维度模型详情、字段、字段标准、编码标准和命名词典，返回：
        - 未绑定字段标准的字段及同名/同中文名候选标准；
        - 已绑定标准但字段名/中文名/类型/长度/精度/可空性不一致的明细；
        - 编码标准绑定状态、候选编码标准与 snake_case 命名提示。
        本工具只读：不修改字段、不绑定标准、不创建标准、不发布模型。
        dimension_id 来自 list_dimensions，不可编造。

        Args:
            dimension_id: Dimension model id from list_dimensions.
        """
        key = _text(dimension_id)
        if not key:
            return ToolChunk(
                content=[TextBlock(text="StandardAuditError: dimension_id is required")],
                state=ToolResultState.ERROR,
            )
        base = f"/projects/{int(project_code)}/modeling"
        encoded = quote(key, safe="")
        try:
            dimension, fields, field_standards, code_standards, naming = await asyncio.gather(
                asyncio.to_thread(yak_get, auth, f"{base}/dimensions/{encoded}"),
                asyncio.to_thread(yak_get, auth, f"{base}/dimensions/{encoded}/fields"),
                asyncio.to_thread(yak_get, auth, f"{base}/field-standards/list"),
                asyncio.to_thread(yak_get, auth, f"{base}/code-standards/list"),
                asyncio.to_thread(yak_get, auth, f"{base}/naming-dictionaries/list"),
            )
            if not isinstance(dimension, dict) or not isinstance(fields, list):
                raise ValueError("模型详情或字段返回格式异常")
            payload = _audit_payload(
                dimension,
                fields,
                field_standards if isinstance(field_standards, list) else [],
                code_standards if isinstance(code_standards, list) else [],
                naming if isinstance(naming, list) else [],
            )
        except (YakApiError, ValueError, TypeError) as ex:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=(
                            f"StandardAuditError: {str(ex)[:2000]} "
                            "请确认 dimension_id 来自 list_dimensions 且当前工作空间有权限；"
                            "不要编造标准或模型数据。"
                        )
                    )
                ],
                state=ToolResultState.ERROR,
            )
        return ToolChunk(
            content=[TextBlock(text=json.dumps(payload, ensure_ascii=False))],
            state=ToolResultState.SUCCESS,
            metadata={"summary": payload["summary"], "readOnly": True},
        )

    return [FunctionTool(audit_dimension_standards, is_read_only=True, is_concurrency_safe=True)]
