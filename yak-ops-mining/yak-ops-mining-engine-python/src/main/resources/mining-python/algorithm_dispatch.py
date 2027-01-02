"""Dispatch a mining plan to the corresponding algorithm implementation."""

from mining_common import MiningError


def dispatch(plan, work_dir):
    algorithm = (plan.get("algorithmCode") or "").strip().upper()
    if algorithm == "KMEANS":
        import algorithm_kmeans as module
    elif algorithm == "APRIORI":
        import algorithm_apriori as module
    elif algorithm == "LINEAR_REGRESSION":
        import algorithm_linear_regression as module
    elif algorithm == "DECISION_TREE":
        import algorithm_decision_tree as module
    elif algorithm == "ISOLATION_FOREST":
        import algorithm_isolation_forest as module
    else:
        raise MiningError("INVALID_PLAN", "不支持的算法：" + algorithm)
    return module.execute(plan, work_dir)
