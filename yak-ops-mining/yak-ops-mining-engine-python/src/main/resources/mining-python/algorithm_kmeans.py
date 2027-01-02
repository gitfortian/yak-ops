"""K-Means clustering algorithm."""

import numpy as np
import pandas as pd
from sklearn.cluster import KMeans
from sklearn.metrics import silhouette_score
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
    k = int(param(plan, "k", 3))
    if k < 2:
        raise MiningError("INVALID_PLAN", "k 必须大于等于 2")
    if k > len(df):
        raise MiningError("ALGORITHM_FAILED", "簇数量 k=%d 大于有效样本数 %d" % (k, len(df)))
    max_iter = int(param(plan, "maxIter", 300))
    seed = int(param(plan, "seed", 42))
    standardize = param_bool(plan, "standardize", True)
    values = raw[features].to_numpy(dtype=float)
    scaler = None
    if standardize:
        scaler = StandardScaler()
        values = scaler.fit_transform(values)
    report_progress("execute", 40, "fitting kmeans")
    model = KMeans(n_clusters=k, max_iter=max_iter, random_state=seed, n_init=10)
    labels = model.fit_predict(values)
    centers_space = model.cluster_centers_
    distances = np.linalg.norm(values - centers_space[labels], axis=1)
    result_df = pd.DataFrame()
    for column in keys:
        result_df[column] = df[column].values
    result_df["cluster_id"] = labels.astype(int)
    result_df["distance"] = distances.astype(float)
    centers_original = centers_space
    if scaler is not None:
        centers_original = scaler.inverse_transform(centers_space)
    cluster_counts = [int((labels == index).sum()) for index in range(k)]
    summary = {
        "k": k,
        "iterations": int(model.n_iter_),
        "inertia": float(model.inertia_),
        "clusterCounts": cluster_counts,
        "centers": [
            {"clusterId": index, "count": cluster_counts[index],
             "center": [round(float(v), 6) for v in centers_original[index]]}
            for index in range(k)
        ],
    }
    if 1 < k < len(values) and len(values) <= 5000:
        try:
            summary["silhouette"] = float(silhouette_score(values, labels))
        except Exception:
            pass
    report_progress("write", 85, "writing result")
    output = write_output(work_dir, "RESULT", result_df)
    return {
        "summary": summary,
        "outputs": [output],
        "samplePreview": sample_records(result_df),
        "inputRows": int(len(df)),
        "featureCount": len(features),
    }
