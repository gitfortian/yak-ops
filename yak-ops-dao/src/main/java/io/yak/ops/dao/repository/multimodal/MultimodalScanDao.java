package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalScanPO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

public interface MultimodalScanDao extends IDao<MultimodalScanPO> {

    MultimodalScanPO queryByIdAndProject(long id, long projectCode);

    MultimodalScanPO queryByIdAndProjectForUpdate(long id, long projectCode);

    List<MultimodalScanPO> listBySource(long projectCode, long sourceId, int limit);

    MultimodalScanPO findActiveScheduledScan(long projectCode, long sourceId);

    int cancelActiveScans(long projectCode, long sourceId, String triggerType, Date now);

    int cancelById(long id, Date now);

    int markFailed(long id, String error, Date now);

    int deleteBySource(long projectCode, long sourceId);

    int deleteByDataset(long projectCode, long datasetId);
}
