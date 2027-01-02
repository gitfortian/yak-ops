package io.yak.ops.plugin.task.mining;

import io.yak.ops.plugin.task.api.TaskExecutionContext;

import java.sql.Connection;

/** Opens an ad-hoc JDBC connection for a datasource id injected by Master. */
public interface MiningConnectionProvider {

    Connection open(int datasourceId, TaskExecutionContext context) throws Exception;
}
