"""Isolation Forest anomaly detection algorithm."""

import numpy as np
import pandas as pd
from sklearn.ensemble import IsolationForest
from sklearn.preprocessing import StandardScaler

from mining_common import (
    MiningError,
    key_columns,
    load_dataframe,
    load_plan_files,
    param,
    param_bool,
    precheck,
    prepare_numeric,
    report_progress,
    sample_records,
    write_output,
)


def execute(plan, work_dir):
    input_file, _, schema = load_plan_files(plan, work_dir)
    precheck(plan, work_dir, schema)
    roles = plan.get("fieldRoles") or {}
    features = list(roles.get("features") or [])
    keys = key_columns(plan)
    report_progress("load", 20, "loading dataframe")
    df = load_dataframe(input_file)
    df = df.dropna(subset=[c for c in keys + features if c in df.columns]).reset_index(drop=True)
    df, raw = prepare_numeric(df, features)
    if len(df) < 2:
        raise MiningError("ALGORITHM_FAILED", "有效样本不足")
    contamination = float(param(plan, "contamination", 0.1))
    if contamination <= 0 or contamination > 0.5:
        raise MiningError("INVALID_PLAN", "contamination 必须在 (0, 0.5] 内")
    num_trees = int(param(plan, "numTrees", 100))
    sample_size = int(param(plan, "sampleSize", 256))
    seed = int(param(plan, "seed", 42))
    standardize = param_bool(plan, "standardize", False)
    values = raw[features].to_numpy(dtype=float)
    if standardize:
        values = StandardScaler().fit_transform(values)
    max_samples = min(sample_size, len(values))
    model = IsolationForest(
        n_estimators=num_trees,
        contamination=contamination,
        max_samples=max_samples,
        random_state=seed,
    )
    report_progress("execute", 50, "fitting isolation forest")
    model.fit(values)
    decision = model.decision_function(values)
    anomaly_score = -decision
    predicted = model.predict(values)
    is_anomaly = predicted == -1
    result_df = pd.DataFrame()
    for column in keys:
        result_df[column] = df[column].values
    result_df["anomaly_score"] = anomaly_score.astype(float)
    result_df["is_anomaly"] = is_anomaly.astype(bool)
    anomaly_count = int(is_anomaly.sum())
    summary = {
        "contamination": contamination,
        "numTrees": num_trees,
        "sampleSize": max_samples,
        "seed": seed,
        "anomalyCount": anomaly_count,
        "anomalyRatio": round(anomaly_count / len(df), 6),
        "scoreThreshold": float(np.min(anomaly_score[is_anomaly])) if anomaly_count else None,
    }
    report_progress("write", 85, "writing result")
    output = write_output(work_dir, "RESULT", result_df)
    return {
        "summary": summary,
        "outputs": [output],
        "samplePreview": sample_records(result_df),
        "inputRows": int(len(df)),
        "featureCount": len(features),
    }
