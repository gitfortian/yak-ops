# 数据挖掘 PYTHON 引擎基准与阈值校准

Status: Completed（M2-07）
日期：2027-01-02
脚本：[benchmark.py](./benchmark.py)

## 1. 方法

- 直接调用 Worker 同款 `mining-python/runner.py` 与算法脚本，输入通过 `input.jsonl` / `schema.json` / `plan.json` 提供；不包含 Java 导出/写入数据库耗时（该部分为流式 JDBC，受数据源网络影响，不计入 Python 引擎阈值）。
- 合成数据：
  - 数值数据集（KMEANS / LINEAR_REGRESSION / DECISION_TREE / ISOLATION_FOREST）：`id, x1, x2, y, label` 共 2 个特征；
  - Apriori：长表 2 项/事务、20 个不同项（低基数，用于测 Python 计算基线；真实高基数受 `RESOURCE_CARDINALITY` 20M 单元与 50k 事务上限保护）。
- 环境：本机 Windows 11 + Python 3.14 + numpy 1.26 / pandas 2.2 / scikit-learn 1.4 / mlxtend 0.23（与镜像锁定的主版本一致）；RSS 通过 `psutil` 每 20ms 采样，包含 Python 解释器与 sklearn/pandas 导入基线（约 80–165MB）。
- 规模：1k / 10k / 50k / 100k 行（全部算法均成功，无超时/OOM）。

## 2. 结果

| 算法 | 行数 | 耗时(s) | 峰值 RSS(MB) | 输入(MB) | 输出(MB) | 结果 |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| KMEANS | 1,000 | 5.06 | 168.9 | 0.07 | 0.05 | SUCCESS（1000 行） |
| KMEANS | 10,000 | 4.92 | 170.7 | 0.66 | 0.48 | SUCCESS（10000 行） |
| KMEANS | 50,000 | 5.39 | 201.5 | 3.34 | 2.46 | SUCCESS（50000 行） |
| KMEANS | 100,000 | 6.10 | 248.3 | 6.70 | 4.94 | SUCCESS（100000 行） |
| APRIORI | 1,000 | 1.12 | 83.9 | 0.03 | <0.01 | SUCCESS（40 规则/40 项集） |
| APRIORI | 10,000 | 1.43 | 88.5 | 0.32 | <0.01 | SUCCESS（40 规则/40 项集） |
| APRIORI | 50,000 | 2.71 | 116.1 | 1.62 | <0.01 | SUCCESS（40 规则/40 项集） |
| APRIORI | 100,000 | 4.36 | 143.3 | 3.27 | <0.01 | SUCCESS（40 规则/40 项集） |
| LINEAR_REGRESSION | 1,000 | 2.75 | 158.7 | 0.07 | 0.04 | SUCCESS（1000 行） |
| LINEAR_REGRESSION | 10,000 | 2.89 | 162.4 | 0.66 | 0.38 | SUCCESS（10000 行） |
| LINEAR_REGRESSION | 50,000 | 3.33 | 195.2 | 3.34 | 1.92 | SUCCESS（50000 行） |
| LINEAR_REGRESSION | 100,000 | 3.67 | 236.6 | 6.70 | 3.85 | SUCCESS（100000 行） |
| DECISION_TREE | 1,000 | 2.88 | 160.0 | 0.07 | 0.05 | SUCCESS（1000 行） |
| DECISION_TREE | 10,000 | 2.94 | 168.0 | 0.66 | 0.53 | SUCCESS（10000 行） |
| DECISION_TREE | 50,000 | 3.58 | 200.3 | 3.34 | 2.71 | SUCCESS（50000 行） |
| DECISION_TREE | 100,000 | 4.24 | 242.2 | 6.70 | 5.42 | SUCCESS（100000 行） |
| ISOLATION_FOREST | 1,000 | 3.03 | 162.6 | 0.07 | 0.06 | SUCCESS（1000 行） |
| ISOLATION_FOREST | 10,000 | 3.28 | 169.5 | 0.66 | 0.58 | SUCCESS（10000 行） |
| ISOLATION_FOREST | 50,000 | 4.19 | 205.3 | 3.34 | 2.93 | SUCCESS（50000 行） |
| ISOLATION_FOREST | 100,000 | 5.03 | 245.2 | 6.70 | 5.87 | SUCCESS（100000 行） |

## 3. 阈值校准结论

当前默认值（`yak-ops.mining.python.*`，api/master/worker/standalone 一致）：

| 配置 | 默认值 | 校准说明 |
| --- | --- | --- |
| `max-rows` | 100000 | 5 个算法 100k 行、2 特征均成功；100k 时峰值 RSS ≤ 250MB。保持 100k，高基数/高特征场景由预检内存估算与 `RESOURCE_CARDINALITY` 拦截 |
| `max-input-bytes` | 268435456（256MB） | 100k 行约 7MB JSONL；256MB 为多特征留足余量并限制临时磁盘/导出耗时 |
| `memory-budget-mb` | 512 | Python 进程基线约 160MB + 100k×2 特征约 90MB；512MB 对 100k 行 × 个位数特征有约 2 倍余量。若特征列明显增多，预检估算 `rows × features × 8 × 6` 会提前拦截并建议缩小范围/切换后续 PySpark 引擎 |
| `default-timeout-seconds` | 600 | 100k 行最慢 6.1s（不含 JVM/数据库 I/O）；600s 容忍慢磁盘、数据库导出与多个特征/类别 one-hot 扩展 |

补充：

- 支持按算法覆盖 `yak-ops.mining.python.algorithms.<algorithm>.max-rows` 与 `.timeout-seconds`（小写算法名），默认无需覆盖；如需更保守可对 `apriori` 单独设置 `max-rows: 50000`，但当前基准下 100k 低基数事务正常且高基数已由基数预检拦截。
- `memory-budget-mb` 为全局配置（500–512MB 量级），不在每算法覆盖范围内；Worker 通过轮询 `/proc/<pid>/status`（Linux）监控 Python RSS，超过预算终止进程并上报 `RESOURCE_MEMORY`。
- 本基准未覆盖 Java Worker 导出/写入耗时与高基数 Apriori；这两部分分别由 JDBC 流式实现和 `RESOURCE_CARDINALITY` 预检保护，生产部署后应按目标 Worker 规格复测并更新本表。
- 100k 行 KMEANS 含 `n_init=10` 与轮廓系数（仅 ≤5000 样本计算），耗时稳定；`APRIORI` 低基数结果集小，实际高基数会显著增加 mlxtend 稀疏矩阵与规则数量，优先通过 `minSupport`/`maxItemsetLength` 控制。
