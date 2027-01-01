package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.repository.IDao;

import java.util.List;

public interface MultimodalProviderDao extends IDao<MultimodalProviderPO> {

    MultimodalProviderPO queryByIdAndProject(long id, long projectCode);

    List<MultimodalProviderPO> listByProject(long projectCode);

    boolean existsName(long projectCode, String name, Long excludeId);
}
