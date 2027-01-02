"""Apriori association rule mining using mlxtend."""

import pandas as pd
from mlxtend.frequent_patterns import apriori, association_rules

from mining_common import (
    MiningError,
    load_dataframe,
    load_plan_files,
    param,
    precheck,
    report_progress,
    sample_records,
    write_output,
)


def _items_to_text(items):
    return ",".join(sorted(str(item) for item in items))


def execute(plan, work_dir):
    input_file, _, schema = load_plan_files(plan, work_dir)
    precheck_info = precheck(plan, work_dir, schema)
    roles = plan.get("fieldRoles") or {}
    item_columns = list(roles.get("item") or [])
    items_columns = list(roles.get("items") or [])
    transaction_columns = list(roles.get("transactionId") or [])
    min_support = float(param(plan, "minSupport", 0.1))
    min_confidence = float(param(plan, "minConfidence", 0.5))
    max_len = int(param(plan, "maxItemsetLength", 3))
    delimiter = str(param(plan, "itemDelimiter", ","))
    if min_support <= 0 or min_support > 1:
        raise MiningError("INVALID_PLAN", "minSupport 必须在 (0,1] 内")
    if min_confidence <= 0 or min_confidence > 1:
        raise MiningError("INVALID_PLAN", "minConfidence 必须在 (0,1] 内")
    report_progress("load", 20, "loading transactions")
    df = load_dataframe(input_file)
    transactions = []
    if item_columns and transaction_columns:
        tx_col, item_col = transaction_columns[0], item_columns[0]
        df = df.dropna(subset=[tx_col, item_col])
        for tx_id, group in df.groupby(tx_col, sort=False):
            items = []
            for value in group[item_col].tolist():
                if value is not None:
                    items.append(str(value))
            if items:
                transactions.append(items)
    elif items_columns:
        items_col = items_columns[0]
        for raw in df[items_col].tolist():
            if raw is None:
                continue
            items = [part.strip() for part in str(raw).split(delimiter) if part.strip()]
            if items:
                transactions.append(items)
    if not transactions:
        raise MiningError("ALGORITHM_FAILED", "没有可用事务数据")
    report_progress("encode", 35, "encoding transactions")
    encoded_rows = []
    all_items = sorted({item for tx in transactions for item in tx})
    index = {item: idx for idx, item in enumerate(all_items)}
    for tx in transactions:
        row = [False] * len(all_items)
        for item in tx:
            row[index[item]] = True
        encoded_rows.append(row)
    bool_frame = pd.DataFrame(encoded_rows, columns=all_items)
    report_progress("execute", 55, "mining frequent itemsets")
    frequent = apriori(bool_frame, min_support=min_support, use_colnames=True, max_len=max_len)
    rule_frame = pd.DataFrame(columns=["antecedent", "consequent", "support", "confidence", "lift"])
    itemset_frame = pd.DataFrame(columns=["itemset", "support"])
    if frequent is not None and not frequent.empty:
        itemset_frame = pd.DataFrame({
            "itemset": [_items_to_text(items) for items in frequent["itemsets"]],
            "support": frequent["support"].astype(float),
        })
        try:
            rules = association_rules(frequent, metric="confidence", min_threshold=min_confidence)
            if rules is not None and not rules.empty:
                rules = rules[rules["confidence"] >= min_confidence]
                rule_frame = pd.DataFrame({
                    "antecedent": [_items_to_text(items) for items in rules["antecedents"]],
                    "consequent": [_items_to_text(items) for items in rules["consequents"]],
                    "support": rules["support"].astype(float),
                    "confidence": rules["confidence"].astype(float),
                    "lift": rules["lift"].astype(float),
                })
        except Exception:
            rule_frame = pd.DataFrame(columns=["antecedent", "consequent", "support", "confidence", "lift"])
    report_progress("write", 85, "writing result")
    rules_output = write_output(work_dir, "RULES", rule_frame)
    itemsets_output = write_output(work_dir, "ITEMSETS", itemset_frame)
    summary = {
        "transactionCount": precheck_info.get("transactionCount"),
        "distinctItems": precheck_info.get("distinctItems"),
        "avgItems": round(float(precheck_info.get("avgItems") or 0), 3),
        "frequentItemsetCount": int(len(itemset_frame)),
        "ruleCount": int(len(rule_frame)),
    }
    return {
        "summary": summary,
        "outputs": [rules_output, itemsets_output],
        "samplePreview": sample_records(rule_frame),
        "inputRows": int(len(df)),
        "featureCount": len(all_items),
    }
