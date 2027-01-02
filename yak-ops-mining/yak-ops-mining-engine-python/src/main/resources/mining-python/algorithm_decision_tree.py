"""Decision tree classification algorithm."""

import numpy as np
import pandas as pd
from sklearn.metrics import accuracy_score, confusion_matrix
from sklearn.model_selection import train_test_split
from sklearn.tree import DecisionTreeClassifier

from mining_common import (
    MiningError,
    build_feature_frame,
    key_columns,
    load_dataframe,
    load_plan_files,
    param,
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
    if len(df) < 2:
        raise MiningError("ALGORITHM_FAILED", "有效样本不足")
    X_frame = build_feature_frame(df, schema, features)
    y = df[label].astype(str).to_numpy()
    X = X_frame.to_numpy(dtype=float)
    max_depth = int(param(plan, "maxDepth", 5))
    min_samples_leaf = int(param(plan, "minSamplesLeaf", 1))
    criterion = str(param(plan, "criterion", "gini"))
    test_ratio = float(param(plan, "testRatio", 0))
    if test_ratio > 0 and len(df) >= 4:
        X_train, X_test, y_train, y_test = train_test_split(
            X, y, test_size=test_ratio, random_state=42
        )
        eval_mode = "test"
    else:
        X_train, X_test, y_train, y_test = X, X, y, y
        eval_mode = "all"
    model = DecisionTreeClassifier(
        max_depth=max_depth,
        min_samples_leaf=min_samples_leaf,
        criterion=criterion,
        random_state=42,
    )
    report_progress("execute", 50, "fitting decision tree")
    model.fit(X_train, y_train)
    eval_pred = model.predict(X_test)
    labels = [str(item) for item in model.classes_]
    matrix = confusion_matrix(y_test, eval_pred, labels=list(model.classes_)).tolist()
    summary = {
        "evalMode": eval_mode,
        "trainRows": int(len(X_train)),
        "testRows": int(len(X_test)),
        "accuracy": float(accuracy_score(y_test, eval_pred)),
        "criterion": criterion,
        "maxDepth": max_depth,
        "treeDepth": int(model.tree_.max_depth),
        "leafCount": int(model.tree_.n_leaves),
        "classes": labels,
        "confusionMatrix": matrix,
        "featureImportances": [
            {"feature": str(name), "importance": float(value)}
            for name, value in zip(list(X_frame.columns), np.ravel(model.feature_importances_))
        ],
    }
    all_pred = model.predict(X)
    probabilities = model.predict_proba(X)
    max_probability = probabilities.max(axis=1)
    result_df = pd.DataFrame()
    for column in keys:
        result_df[column] = df[column].values
    result_df["prediction"] = [str(value) for value in all_pred]
    result_df["probability"] = max_probability.astype(float)
    report_progress("write", 85, "writing result")
    output = write_output(work_dir, "RESULT", result_df)
    return {
        "summary": summary,
        "outputs": [output],
        "samplePreview": sample_records(result_df),
        "inputRows": int(len(df)),
        "featureCount": len(features),
    }
