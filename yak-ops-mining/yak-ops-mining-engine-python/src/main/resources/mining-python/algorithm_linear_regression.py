"""Linear / Ridge regression algorithm."""

import numpy as np
import pandas as pd
from sklearn.linear_model import LinearRegression, Ridge
from sklearn.metrics import mean_absolute_error, mean_squared_error, r2_score
from sklearn.model_selection import train_test_split

from mining_common import (
    MiningError,
    build_feature_frame,
    key_columns,
    load_dataframe,
    load_plan_files,
    param,
    param_bool,
    precheck,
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
    label = (roles.get("label") or [None])[0]
    report_progress("load", 20, "loading dataframe")
    df = load_dataframe(input_file)
    df = df.dropna(subset=[c for c in keys + features + [label] if c in df.columns]).reset_index(drop=True)
    df = df.copy()
    df["__label"] = pd.to_numeric(df[label], errors="coerce")
    df = df[df["__label"].notna()].reset_index(drop=True)
    if len(df) < 2:
        raise MiningError("ALGORITHM_FAILED", "有效样本不足")
    fit_intercept = param_bool(plan, "fitIntercept", True)
    ridge_alpha = float(param(plan, "ridgeAlpha", 0))
    test_ratio = float(param(plan, "testRatio", 0))
    standardize = param_bool(plan, "standardize", False)
    X_frame = build_feature_frame(df, schema, features, standardize_numeric=standardize)
    y = df["__label"].astype(float).to_numpy()
    X = X_frame.to_numpy(dtype=float)
    if test_ratio > 0 and len(df) >= 4:
        X_train, X_test, y_train, y_test = train_test_split(
            X, y, test_size=test_ratio, random_state=42
        )
        eval_mode = "test"
    else:
        X_train, X_test, y_train, y_test = X, X, y, y
        eval_mode = "all"
    model = Ridge(alpha=ridge_alpha, fit_intercept=fit_intercept) if ridge_alpha > 0 else LinearRegression(
        fit_intercept=fit_intercept
    )
    report_progress("execute", 50, "fitting regression")
    model.fit(X_train, y_train)
    eval_pred = model.predict(X_test)
    rmse = float(np.sqrt(mean_squared_error(y_test, eval_pred)))
    summary = {
        "fitIntercept": fit_intercept,
        "ridgeAlpha": ridge_alpha,
        "evalMode": eval_mode,
        "trainRows": int(len(X_train)),
        "testRows": int(len(X_test)),
        "r2": float(r2_score(y_test, eval_pred)),
        "rmse": rmse,
        "mae": float(mean_absolute_error(y_test, eval_pred)),
        "intercept": float(model.intercept_) if np.ndim(model.intercept_) == 0 else float(model.intercept_[0]),
        "coefficients": [
            {"feature": str(name), "coefficient": float(value)}
            for name, value in zip(list(X_frame.columns), np.ravel(model.coef_))
        ],
    }
    all_pred = model.predict(X)
    result_df = pd.DataFrame()
    for column in keys:
        result_df[column] = df[column].values
    result_df["prediction"] = all_pred.astype(float)
    report_progress("write", 85, "writing result")
    output = write_output(work_dir, "RESULT", result_df)
    return {
        "summary": summary,
        "outputs": [output],
        "samplePreview": sample_records(result_df),
        "inputRows": int(len(df)),
        "featureCount": len(features),
    }
