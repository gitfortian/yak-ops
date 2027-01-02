"""Shared I/O, schema, precheck and error helpers for mining algorithm scripts."""

import json
import os

import pandas as pd


class MiningError(Exception):
    def __init__(self, error_code, message):
        super().__init__(message)
        self.error_code = error_code
        self.message = message


def report_progress(stage, percent, message=""):
    print(
        '[MINING_PROGRESS] {"stage":"%s","percent":%d,"message":"%s"}'
        % (stage, int(percent), message),
        flush=True,
    )


def load_plan_files(plan, work_dir):
    input_file = os.path.join(work_dir, plan.get("inputFile", "input.jsonl"))
    schema_file = os.path.join(work_dir, plan.get("schemaFile", "schema.json"))
    with open(schema_file, "r", encoding="utf-8") as handle:
        schema = json.load(handle)
    return input_file, schema_file, schema


def is_categorical(data_type):
    return str(data_type or "").upper() in ("STRING", "DATE", "TIMESTAMP", "BOOLEAN")


def _all_columns(plan):
    field_roles = plan.get("fieldRoles") or {}
    columns = []
    for role_columns in field_roles.values():
        for column in role_columns or []:
            if column not in columns:
                columns.append(column)
    return columns


def precheck(plan, work_dir, schema):
    input_file, _, _ = load_plan_files(plan, work_dir)
    limits = plan.get("limits") or {}
    max_rows = limits.get("maxRows") or 100000
    max_bytes = limits.get("maxInputBytes") or 268435456
    memory_budget_mb = limits.get("memoryBudgetMb") or 512
    if not os.path.exists(input_file):
        raise MiningError("INPUT_EXPORT_FAILED", "输入数据文件不存在")
    file_size = os.path.getsize(input_file)
    if file_size > max_bytes:
        raise MiningError("RESOURCE_INPUT_BYTES", "输入文件大小 %d 字节超过上限 %d 字节" % (file_size, max_bytes))
    field_roles = plan.get("fieldRoles") or {}
    columns = _all_columns(plan)
    schema_by_name = {item.get("name"): item for item in schema}
    missing = [column for column in columns if column not in schema_by_name]
    if missing:
        raise MiningError("INVALID_PLAN", "输入数据缺少字段：" + ",".join(missing))
    role_of = {}
    for role, role_columns in field_roles.items():
        for column in role_columns or []:
            role_of[column] = role
    features = [c for c in columns if role_of.get(c) == "features"]
    label_columns = [c for c in columns if role_of.get(c) == "label"]
    label = label_columns[0] if label_columns else None
    algorithm = (plan.get("algorithmCode") or "").upper()
    params = plan.get("params") or {}
    item_columns = field_roles.get("item") or []
    items_columns = field_roles.get("items") or []
    transaction_columns = field_roles.get("transactionId") or []
    delimiter = str(params.get("itemDelimiter") or ",")

    row_count = 0
    transactions = set()
    distinct_items = set()
    item_count = 0
    transaction_count = 0
    categorical_dims = {}
    with open(input_file, "r", encoding="utf-8") as handle:
        for line in handle:
            if not line.strip():
                continue
            row_count += 1
            if row_count > max_rows:
                raise MiningError("RESOURCE_ROWS_LIMIT", "输入行数超过上限 %d" % max_rows)
            row = json.loads(line)
            if algorithm == "APRIORI":
                if item_columns and transaction_columns:
                    tid = row.get(transaction_columns[0])
                    item = row.get(item_columns[0])
                    if tid is not None and item is not None:
                        transactions.add(str(tid))
                        distinct_items.add(str(item))
                        item_count += 1
                elif items_columns:
                    raw = row.get(items_columns[0])
                    transaction_count += 1
                    if raw is not None:
                        parsed = [part.strip() for part in str(raw).split(delimiter) if part.strip()]
                        item_count += len(parsed)
                        for item in parsed:
                            distinct_items.add(item)
            else:
                for column in features:
                    meta = schema_by_name.get(column) or {}
                    if is_categorical(meta.get("type")):
                        value = row.get(column)
                        if value is not None:
                            bucket = categorical_dims.setdefault(column, set())
                            if len(bucket) < 20000:
                                bucket.add(str(value))
    if row_count == 0:
        raise MiningError("ALGORITHM_FAILED", "输入数据为空")
    if algorithm == "APRIORI":
        tx_count = transaction_count if items_columns else len(transactions)
        avg_items = (item_count / tx_count) if tx_count else 0.0
        max_tx, max_items, max_avg = 50000, 10000, 20
        max_dense_cells = 20000000
        dense_cells = tx_count * len(distinct_items)
        if dense_cells > max_dense_cells:
            raise MiningError(
                "RESOURCE_CARDINALITY",
                "Apriori 事务×项集矩阵过大（%d×%d=%d 单元，上限 %d），请提高最小支持度、减少事务/项或切换 PySpark 引擎"
                % (tx_count, len(distinct_items), dense_cells, max_dense_cells),
            )
        if tx_count > max_tx or len(distinct_items) > max_items or avg_items > max_avg:
            raise MiningError(
                "RESOURCE_CARDINALITY",
                "Apriori 输入规模超限：事务数 %d（上限 %d）、不同项 %d（上限 %d）、平均项数 %.1f（上限 %d）"
                % (tx_count, max_tx, len(distinct_items), max_items, avg_items, max_avg),
            )
        return {
            "rowCount": row_count,
            "transactionCount": tx_count,
            "distinctItems": len(distinct_items),
            "avgItems": avg_items,
        }
    one_hot_dims = sum(len(values) for values in categorical_dims.values())
    effective_features = len(features) + one_hot_dims
    estimated_memory_mb = max(1.0, row_count * max(1, effective_features) * 8 * 6 / (1024 * 1024))
    if estimated_memory_mb > memory_budget_mb:
        raise MiningError(
            "RESOURCE_MEMORY",
            "预计内存约 %.0fMB，超过 Python 引擎内存预算 %dMB，请减少数据量/特征列或切换 PySpark 引擎"
            % (estimated_memory_mb, memory_budget_mb),
        )
    return {
        "rowCount": row_count,
        "featureCount": len(features),
        "oneHotDims": one_hot_dims,
        "label": label,
    }


def load_dataframe(input_file):
    report_progress("load", 10, "loading input")
    return pd.read_json(input_file, lines=True)


def drop_null_rows(df, columns):
    existing = [column for column in columns if column in df.columns]
    if not existing:
        return df
    before = len(df)
    cleaned = df.dropna(subset=existing)
    if cleaned.empty:
        raise MiningError("ALGORITHM_FAILED", "去掉空值后没有可用样本")
    if len(cleaned) < before:
        report_progress("clean", 15, "dropped %d rows with null values" % (before - len(cleaned)))
    return cleaned.reset_index(drop=True)


def prepare_numeric(df, features):
    frame = df[features].apply(pd.to_numeric, errors="coerce")
    mask = frame.notna().all(axis=1)
    if not mask.any():
        raise MiningError("ALGORITHM_FAILED", "数值特征列没有有效样本")
    return df[mask].reset_index(drop=True), frame[mask].reset_index(drop=True)


def build_feature_frame(df, schema, features, standardize_numeric=False):
    from sklearn.compose import ColumnTransformer
    from sklearn.impute import SimpleImputer
    from sklearn.pipeline import Pipeline
    from sklearn.preprocessing import OneHotEncoder, StandardScaler

    schema_by_name = {item.get("name"): item for item in schema}
    numeric = []
    categorical = []
    for column in features:
        meta = schema_by_name.get(column) or {}
        if is_categorical(meta.get("type")):
            categorical.append(column)
        else:
            numeric.append(column)
    frame = df.copy()
    for column in numeric:
        frame[column] = pd.to_numeric(frame[column], errors="coerce")
    transformers = []
    if numeric:
        steps = [("imputer", SimpleImputer(strategy="median"))]
        if standardize_numeric:
            steps.append(("scaler", StandardScaler()))
        transformers.append(("num", Pipeline(steps), numeric))
    if categorical:
        transformers.append((
            "cat",
            Pipeline([
                ("imputer", SimpleImputer(strategy="most_frequent")),
                ("onehot", OneHotEncoder(handle_unknown="ignore", sparse_output=False)),
            ]),
            categorical,
        ))
    if not transformers:
        raise MiningError("INVALID_PLAN", "缺少可用特征列")
    transformer = ColumnTransformer(transformers=transformers, remainder="drop")
    matrix = transformer.fit_transform(frame[features])
    try:
        names = [str(name) for name in transformer.get_feature_names_out()]
    except Exception:
        names = ["feature_%d" % index for index in range(matrix.shape[1])]
    return pd.DataFrame(matrix, columns=names, index=frame.index)


def write_output(work_dir, dataset, frame):
    filename = "output_%s.jsonl" % dataset.lower()
    path = os.path.join(work_dir, filename)
    frame.to_json(path, orient="records", lines=True, force_ascii=False, date_format="iso")
    columns = [{"name": str(column), "dataType": infer_column_type(frame[column])} for column in frame.columns]
    return {
        "dataset": dataset,
        "fileName": filename,
        "columns": columns,
        "rowCount": int(len(frame)),
    }


def infer_column_type(series):
    if pd.api.types.is_bool_dtype(series):
        return "BOOLEAN"
    if pd.api.types.is_integer_dtype(series):
        return "LONG"
    if pd.api.types.is_float_dtype(series):
        return "DOUBLE"
    return "STRING"


def sample_records(frame, limit=5):
    if frame is None or frame.empty:
        return []
    records = frame.head(limit).to_dict(orient="records")
    return json.loads(json.dumps(records, ensure_ascii=False, default=str))


def key_columns(plan):
    return list((plan.get("fieldRoles") or {}).get("key") or [])


def param(plan, name, default):
    params = plan.get("params") or {}
    value = params.get(name)
    return default if value is None else value


def param_bool(plan, name, default):
    value = param(plan, name, default)
    if isinstance(value, bool):
        return value
    if value is None:
        return bool(default)
    if isinstance(value, str):
        return value.strip().lower() in ("true", "1", "yes", "on")
    return bool(value)
