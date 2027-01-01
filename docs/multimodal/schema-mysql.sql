-- Yak Ops Multimodal incremental schema (MySQL)
-- 适用于已有数据库的增量补齐，与 yak-ops-dao/src/main/resources/sql/yak-ops_mysql.sql 保持一致。

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_source` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `name` VARCHAR(128) NOT NULL,
  `type` VARCHAR(32) NOT NULL,
  `endpoint` VARCHAR(500) DEFAULT NULL,
  `region` VARCHAR(64) DEFAULT NULL,
  `bucket` VARCHAR(128) NOT NULL,
  `base_prefix` VARCHAR(500) DEFAULT NULL,
  `access_key` VARCHAR(255) NOT NULL,
  `secret_key` VARCHAR(1000) NOT NULL,
  `description` VARCHAR(500) DEFAULT NULL,
  `owner` VARCHAR(64) DEFAULT NULL,
  `schedule_enabled` TINYINT(1) NOT NULL DEFAULT 0,
  `schedule_cron` VARCHAR(64) DEFAULT NULL,
  `schedule_config_json` TEXT,
  `last_scan_time` DATETIME(3) DEFAULT NULL,
  `next_scan_time` DATETIME(3) DEFAULT NULL,
  `last_scan_status` VARCHAR(16) DEFAULT NULL,
  `last_scan_message` VARCHAR(1000) DEFAULT NULL,
  `last_scan_run_id` BIGINT DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_yak_ops_mm_source_name` (`project_code`, `name`),
  KEY `idx_yak_ops_mm_source_schedule` (`schedule_enabled`, `next_scan_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_provider` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `name` VARCHAR(128) NOT NULL,
  `type` VARCHAR(16) NOT NULL,
  `protocol` VARCHAR(32) NOT NULL DEFAULT 'OPENAI_COMPATIBLE',
  `base_url` VARCHAR(500) NOT NULL,
  `model` VARCHAR(128) NOT NULL,
  `api_key` VARCHAR(1000) DEFAULT NULL,
  `dimensions` INT DEFAULT NULL,
  `description` VARCHAR(500) DEFAULT NULL,
  `owner` VARCHAR(64) DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_yak_ops_mm_provider_name` (`project_code`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_dataset` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `name` VARCHAR(128) NOT NULL,
  `description` VARCHAR(500) DEFAULT NULL,
  `visibility` VARCHAR(16) NOT NULL DEFAULT 'PROJECT',
  `owner` VARCHAR(64) DEFAULT NULL,
  `embedding_provider_id` BIGINT DEFAULT NULL,
  `asr_provider_id` BIGINT DEFAULT NULL,
  `index_data_source_id` BIGINT NOT NULL,
  `config_json` TEXT,
  `index_generation` INT NOT NULL DEFAULT 1,
  `index_table` VARCHAR(128) DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_yak_ops_mm_dataset_name` (`project_code`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_asset` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `name` VARCHAR(500) NOT NULL,
  `modality` VARCHAR(16) NOT NULL,
  `mime_type` VARCHAR(128) DEFAULT NULL,
  `extension` VARCHAR(32) DEFAULT NULL,
  `source_type` VARCHAR(16) NOT NULL DEFAULT 'UPLOAD',
  `source_id` BIGINT DEFAULT NULL,
  `source_path` VARCHAR(1000) DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PROCESSING',
  `sensitivity` VARCHAR(16) NOT NULL DEFAULT 'INTERNAL',
  `tags_json` TEXT,
  `owner` VARCHAR(64) DEFAULT NULL,
  `current_version_id` BIGINT DEFAULT NULL,
  `current_version_no` INT DEFAULT NULL,
  `last_error` VARCHAR(1000) DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_asset_dataset` (`project_code`, `dataset_id`),
  KEY `idx_yak_ops_mm_asset_status` (`project_code`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_asset_version` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `asset_id` BIGINT NOT NULL,
  `version_no` INT NOT NULL,
  `sha256` VARCHAR(64) NOT NULL,
  `size` BIGINT NOT NULL DEFAULT 0,
  `storage_key` VARCHAR(1000) NOT NULL,
  `source_etag` VARCHAR(128) DEFAULT NULL,
  `source_mtime` DATETIME(3) DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PROCESSING',
  `error` VARCHAR(1000) DEFAULT NULL,
  `metadata_json` TEXT,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_yak_ops_mm_asset_version_no` (`asset_id`, `version_no`),
  KEY `idx_yak_ops_mm_asset_version_sha` (`dataset_id`, `sha256`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_artifact` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `asset_id` BIGINT NOT NULL,
  `version_id` BIGINT NOT NULL,
  `type` VARCHAR(32) NOT NULL,
  `storage_key` VARCHAR(1000) NOT NULL,
  `format` VARCHAR(32) DEFAULT NULL,
  `sha256` VARCHAR(64) DEFAULT NULL,
  `size` BIGINT DEFAULT NULL,
  `processor` VARCHAR(64) DEFAULT NULL,
  `processor_version` VARCHAR(64) DEFAULT NULL,
  `metadata_json` TEXT,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_artifact_version` (`version_id`),
  KEY `idx_yak_ops_mm_artifact_asset` (`project_code`, `asset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_chunk` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `asset_id` BIGINT NOT NULL,
  `version_id` BIGINT NOT NULL,
  `artifact_id` BIGINT DEFAULT NULL,
  `chunk_no` INT NOT NULL,
  `modality` VARCHAR(16) NOT NULL,
  `text_hash` VARCHAR(64) NOT NULL,
  `char_count` INT NOT NULL DEFAULT 0,
  `locator_json` TEXT,
  `metadata_json` TEXT,
  `index_state` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_chunk_version` (`version_id`),
  KEY `idx_yak_ops_mm_chunk_asset` (`project_code`, `asset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_run` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `trigger_type` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  `counters_json` TEXT,
  `error` VARCHAR(1000) DEFAULT NULL,
  `created_by` VARCHAR(64) DEFAULT NULL,
  `started_at` DATETIME(3) DEFAULT NULL,
  `finished_at` DATETIME(3) DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_run_dataset` (`project_code`, `dataset_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_job` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `dataset_id` BIGINT NOT NULL,
  `run_id` BIGINT NOT NULL,
  `asset_id` BIGINT DEFAULT NULL,
  `version_id` BIGINT DEFAULT NULL,
  `job_type` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `attempts` INT NOT NULL DEFAULT 0,
  `max_attempts` INT NOT NULL DEFAULT 3,
  `lease_owner` VARCHAR(128) DEFAULT NULL,
  `lease_expires_at` DATETIME(3) DEFAULT NULL,
  `payload_json` TEXT,
  `result_json` TEXT,
  `error` VARCHAR(2000) DEFAULT NULL,
  `started_at` DATETIME(3) DEFAULT NULL,
  `finished_at` DATETIME(3) DEFAULT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_job_claim` (`status`, `lease_expires_at`, `job_type`),
  KEY `idx_yak_ops_mm_job_run` (`run_id`),
  KEY `idx_yak_ops_mm_job_asset` (`project_code`, `asset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `t_yak_ops_mm_lineage_edge` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `project_code` BIGINT NOT NULL,
  `from_type` VARCHAR(32) NOT NULL,
  `from_id` BIGINT NOT NULL,
  `to_type` VARCHAR(32) NOT NULL,
  `to_id` BIGINT NOT NULL,
  `relation` VARCHAR(32) NOT NULL,
  `transform` VARCHAR(128) DEFAULT NULL,
  `metadata_json` TEXT,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_yak_ops_mm_lineage_from` (`project_code`, `from_type`, `from_id`),
  KEY `idx_yak_ops_mm_lineage_to` (`project_code`, `to_type`, `to_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
