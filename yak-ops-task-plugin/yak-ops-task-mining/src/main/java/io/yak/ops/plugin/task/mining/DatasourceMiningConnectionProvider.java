package io.yak.ops.plugin.task.mining;

import io.yak.ops.plugin.datasource.api.plugin.DataSourceClientProvider;
import io.yak.ops.plugin.datasource.api.utils.DataSourceUtils;
import io.yak.ops.plugin.task.api.TaskExecutionContext;
import io.yak.ops.plugin.task.api.enums.ResourceType;
import io.yak.ops.plugin.task.api.parameters.resource.AbstractResourceParameters;
import io.yak.ops.plugin.task.api.parameters.resource.DataSourceParameters;
import io.yak.ops.plugin.task.api.parameters.resource.ResourceParametersHelper;
import io.yak.ops.spi.datasource.BaseConnectionParam;
import io.yak.ops.spi.enums.DbType;

import java.sql.Connection;
import java.util.Map;

/** Resolves a mining datasource through the platform datasource plugin API. */
public class DatasourceMiningConnectionProvider implements MiningConnectionProvider {

    @Override
    public Connection open(int datasourceId, TaskExecutionContext context) throws Exception {
        ResourceParametersHelper helper = context == null ? null : context.getResourceParametersHelper();
        if (helper == null) {
            throw new IllegalStateException("数据挖掘任务缺少数据源资源配置");
        }
        Map<Integer, AbstractResourceParameters> datasources = helper.getResourceMap(ResourceType.DATASOURCE);
        AbstractResourceParameters raw = datasources == null ? null : datasources.get(datasourceId);
        if (!(raw instanceof DataSourceParameters)) {
            throw new IllegalStateException("数据挖掘任务数据源资源不可用：" + datasourceId);
        }
        DataSourceParameters dataSource = (DataSourceParameters) raw;
        if (dataSource.getType() == null) {
            throw new IllegalStateException("数据源类型缺失：" + datasourceId);
        }
        DbType dbType = dataSource.getType();
        BaseConnectionParam connectionParam = (BaseConnectionParam) DataSourceUtils.buildConnectionParams(
                dbType, dataSource.getConnectionParams());
        return DataSourceClientProvider.getAdHocConnection(dbType, connectionParam);
    }
}
