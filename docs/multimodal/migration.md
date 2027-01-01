# 多模态数据模块迁移说明

## 新增表

全部表统一前缀 `t_yak_ops_mm_`，完整基线已写入：

- `yak-ops-dao/src/main/resources/sql/yak-ops_mysql.sql`
- `yak-ops-dao/src/main/resources/sql/yak-ops_postgresql.sql`
- `yak-ops-dao/src/main/resources/sql/yak-ops_h2.sql`

已有 MySQL 环境可执行 `docs/multimodal/schema-mysql.sql` 增量补齐。PostgreSQL 环境参照
`yak-ops_postgresql.sql` 的 `Multimodal` 段落执行。

启动时 `MultimodalSchemaGuard` 会检查上述表是否存在，缺失时在日志中提示。

## 检索引擎依赖

多模态检索索引复用项目内已配置的 **Doris 数据源**：

1. 在「数据源管理」中新增 Doris 类型数据源并确保连通性；
2. 创建多模态数据集时选择该 Doris 数据源作为检索索引库；
3. 系统会在该 Doris 库中按数据集代际创建物理表 `yak_ops_mm_chunks_{datasetId}_{generation}`，
   表内包含 `project_code`、`dataset_id`、`asset_id`、`version_id`、`chunk_id`、`modality`、
   `text`、`embedding`、`locator_json`、`metadata_json` 等字段。

当前 Doris 适配器使用通用 SQL 能力（`LOWER(text) LIKE` 关键词检索 + `cosine_distance` 向量检索，
建表不强制依赖特定版本的倒排索引/ANN 索引 DDL）。上线前请按实际 Doris 版本做一次 POC，
验证并补充倒排索引/HNSW 索引、中文分词与过滤条件下的性能。

## 处理 Worker

Python 抽取 Worker 为独立 CPU 服务，通过内部接口领取任务并读写平台 Blob 存储：

- 环境变量：`MULTIMODAL_API_BASE`（平台 API 地址）、`MULTIMODAL_WORKER_TOKEN`（与后端
  `multimodal.worker-token` 一致）、`MULTIMODAL_WORKER_ID`；
- 内部接口路径：`/internal/multimodal/jobs/*` 与 `/internal/multimodal/blobs`，网关不应对外暴露；
- 模型调用（Embedding/ASR）由 Java 控制面通过 Provider 配置发起，Worker 不持有模型与存储凭证。

## 已有库升级：文件源定时同步

如果数据库已按早期版本创建过 `t_yak_ops_mm_source`，需补充定时同步字段与索引。

MySQL：

```sql
ALTER TABLE `t_yak_ops_mm_source`
  ADD COLUMN `schedule_enabled` TINYINT(1) NOT NULL DEFAULT 0,
  ADD COLUMN `schedule_cron` VARCHAR(64) DEFAULT NULL,
  ADD COLUMN `schedule_config_json` TEXT,
  ADD COLUMN `last_scan_time` DATETIME(3) DEFAULT NULL,
  ADD COLUMN `next_scan_time` DATETIME(3) DEFAULT NULL,
  ADD COLUMN `last_scan_status` VARCHAR(16) DEFAULT NULL,
  ADD COLUMN `last_scan_message` VARCHAR(1000) DEFAULT NULL,
  ADD COLUMN `last_scan_run_id` BIGINT DEFAULT NULL,
  ADD INDEX `idx_yak_ops_mm_source_schedule` (`schedule_enabled`, `next_scan_time`);
```

PostgreSQL：

```sql
ALTER TABLE t_yak_ops_mm_source
  ADD COLUMN IF NOT EXISTS schedule_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS schedule_cron VARCHAR(64),
  ADD COLUMN IF NOT EXISTS schedule_config_json TEXT,
  ADD COLUMN IF NOT EXISTS last_scan_time TIMESTAMP(3),
  ADD COLUMN IF NOT EXISTS next_scan_time TIMESTAMP(3),
  ADD COLUMN IF NOT EXISTS last_scan_status VARCHAR(16),
  ADD COLUMN IF NOT EXISTS last_scan_message VARCHAR(1000),
  ADD COLUMN IF NOT EXISTS last_scan_run_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_yak_ops_mm_source_schedule
  ON t_yak_ops_mm_source (schedule_enabled, next_scan_time);
```

定时同步由后端 `MultimodalSourceScheduler` 轮询执行，默认每 30 秒检查一次，可通过
`multimodal.schedule-enabled`、`multimodal.schedule-poll-interval-ms`、`multimodal.schedule-batch-size`
调整；Cron 支持 5 段（分 时 日 月 周）或 6 段（秒 分 时 日 月 周）表达式。

## 已有库升级：大文件源分页与断点扫描

新增扫描会话表 `t_yak_ops_mm_scan`，并为资产表增加扫描标记列 `last_seen_scan_id`（用于在完整扫描结束后安全执行同步删除）。

MySQL：

```sql
ALTER TABLE `t_yak_ops_mm_asset`
  ADD COLUMN `last_seen_scan_id` BIGINT DEFAULT NULL;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_scan` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `source_id` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `trigger_type` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  `config_json` TEXT,
  `continuation_token` TEXT,
  `pages` INT NOT NULL DEFAULT 0,
  `counters_json` TEXT,
  `last_run_id` BIGINT DEFAULT NULL,
  `error` VARCHAR(1000) DEFAULT NULL,
  `created_by` VARCHAR(64) DEFAULT NULL,
  `started_at` DATETIME(3) DEFAULT NULL,
  `finished_at` DATETIME(3) DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_scan_source` (`project_code`, `source_id`, `id`),
  KEY `idx_yak_ops_mm_scan_dataset` (`project_code`, `dataset_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

PostgreSQL：

```sql
ALTER TABLE t_yak_ops_mm_asset
  ADD COLUMN IF NOT EXISTS last_seen_scan_id BIGINT;

CREATE TABLE IF NOT EXISTS t_yak_ops_mm_scan (
  id BIGSERIAL PRIMARY KEY,
  project_code BIGINT NOT NULL,
  source_id BIGINT NOT NULL,
  dataset_id BIGINT NOT NULL,
  trigger_type VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  config_json TEXT,
  continuation_token TEXT,
  pages INT NOT NULL DEFAULT 0,
  counters_json TEXT,
  last_run_id BIGINT,
  error VARCHAR(1000),
  created_by VARCHAR(64),
  started_at TIMESTAMP(3),
  finished_at TIMESTAMP(3),
  create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_yak_ops_mm_scan_source
  ON t_yak_ops_mm_scan (project_code, source_id, id);
CREATE INDEX IF NOT EXISTS idx_yak_ops_mm_scan_dataset
  ON t_yak_ops_mm_scan (project_code, dataset_id, id);
```

扫描按页处理并持久化 `continuation_token` 断点；手动导入每次处理一页并通过“继续扫描”推进，
定时同步每个调度周期最多处理 `multimodal.schedule-pages-per-run`（默认 10）页，未完成时自动在下一轮继续。
同步删除只在整个扫描列表读取完成后执行，避免分页中途误删后续页资产。

## 已有库升级：索引重建切换字段

索引重建改为在独立的待切换索引表中构建，完成后再原子切换，旧索引在切换前保持可检索。

MySQL：

```sql
ALTER TABLE `t_yak_ops_mm_dataset`
  ADD COLUMN `pending_index_table` VARCHAR(128) DEFAULT NULL,
  ADD COLUMN `pending_index_generation` INT DEFAULT NULL;
```

PostgreSQL：

```sql
ALTER TABLE t_yak_ops_mm_dataset
  ADD COLUMN IF NOT EXISTS pending_index_table VARCHAR(128),
  ADD COLUMN IF NOT EXISTS pending_index_generation INT;
```
