"""Search a keyword across the full logs of a few instances.

The logs stay in the sandbox: matches are returned with their line numbers and
a truncated excerpt, never the raw file. The cap keeps the result small enough
to enter the conversation.
"""

import json

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_MAX_INSTANCES = 20
_MAX_LINE_CHARS = 200
_MAX_OUTPUT_CHARS = 4000


def _bounded(value, default, low, high):
    try:
        return max(low, min(high, int(value)))
    except (TypeError, ValueError):
        return default


def _emit(payload, list_keys):
    """Trim list fields until the JSON conclusion fits the output budget."""
    for key in list_keys:
        items = payload.get(key) or []
        while items and len(json.dumps(payload, ensure_ascii=False)) > _MAX_OUTPUT_CHARS:
            items.pop()
            payload["truncated"] = True
    print(json.dumps(payload, ensure_ascii=False))


def _parse_ids(value):
    if isinstance(value, (list, tuple)):
        parts = value
    else:
        parts = str(value or "").replace(" ", ",").split(",")
    identifiers = []
    for part in parts:
        try:
            identifier = int(str(part).strip())
        except (TypeError, ValueError):
            continue
        if identifier not in identifiers:
            identifiers.append(identifier)
    return identifiers


instance_ids = _parse_ids(ARGS.get("instanceIds"))
keyword = str(ARGS.get("keyword") or "").strip()
max_matches = _bounded(ARGS.get("maxMatches"), 20, 1, 100)

if not instance_ids or not keyword:
    print(
        json.dumps(
            {"error": "instanceIds 和 keyword 为必填"},
            ensure_ascii=False,
        )
    )
elif len(instance_ids) > _MAX_INSTANCES:
    print(
        json.dumps(
            {"error": f"instanceIds 最多 {_MAX_INSTANCES} 个"},
            ensure_ascii=False,
        )
    )
else:
    needle = keyword.lower()
    matches = []
    total_matches = 0
    failed = []
    for instance_id in instance_ids:
        try:
            log = sdk.download_task_log(task_instance_id=instance_id) or ""
        except Exception:
            failed.append(instance_id)
            continue
        for line_number, line in enumerate(log.splitlines(), 1):
            if needle not in line.lower():
                continue
            total_matches += 1
            if len(matches) < max_matches:
                matches.append(
                    {
                        "instanceId": instance_id,
                        "line": line_number,
                        "text": line.strip()[:_MAX_LINE_CHARS],
                    }
                )
    _emit(
        {
            "keyword": keyword,
            "searchedInstances": len(instance_ids),
            "failedInstances": failed,
            "totalMatches": total_matches,
            "truncated": total_matches > len(matches),
            "matches": matches,
        },
        ["matches"],
    )
