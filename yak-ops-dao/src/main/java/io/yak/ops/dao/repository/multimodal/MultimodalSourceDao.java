package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

public interface MultimodalSourceDao extends IDao<MultimodalSourcePO> {

    MultimodalSourcePO queryByIdAndProject(long id, long projectCode);

    MultimodalSourcePO queryByIdAndProjectForUpdate(long id, long projectCode);

    List<MultimodalSourcePO> listByProject(long projectCode);

    boolean existsName(long projectCode, String name, Long excludeId);

    List<MultimodalSourcePO> listDueScheduled(Date now, int limit);

    boolean claimDueScan(long id, Date now, Date nextScanTime);

    void updateScanResult(long id, Date scanTime, String status, String message, Long runId, Date nextScanTime);
}
