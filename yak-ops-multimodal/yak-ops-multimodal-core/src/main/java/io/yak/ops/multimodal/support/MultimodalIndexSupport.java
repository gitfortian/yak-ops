package io.yak.ops.multimodal.support;

import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.spi.enums.DbType;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MultimodalIndexSupport {

    private final DataSourceDao dataSourceDao;

    public MultimodalDatasetPO withIndexTable(MultimodalDatasetPO dataset, String table) {
        MultimodalDatasetPO copy = new MultimodalDatasetPO();
        copy.setId(dataset.getId());
        copy.setProjectCode(dataset.getProjectCode());
        copy.setIndexTable(table);
        copy.setIndexGeneration(dataset.getIndexGeneration());
        copy.setIndexDataSourceId(dataset.getIndexDataSourceId());
        return copy;
    }

    public DataSource requireDorisDataSource(long projectCode, MultimodalDatasetPO dataset) {
        if (dataset.getIndexDataSourceId() == null) {
            throw new IllegalStateException("检索数据源不存在");
        }
        DataSource dataSource = dataSourceDao.queryByIdAndProjectCode(
                dataset.getIndexDataSourceId().intValue(), projectCode);
        if (dataSource == null) {
            throw new IllegalStateException("检索数据源不存在");
        }
        if (dataSource.getType() != DbType.DORIS) {
            throw new IllegalStateException("检索数据源必须为 Doris 类型");
        }
        return dataSource;
    }
}
