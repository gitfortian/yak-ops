package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface MultimodalDatasetDao extends IDao<MultimodalDatasetPO> {

    MultimodalDatasetPO queryByIdAndProject(long id, long projectCode);

    MultimodalDatasetPO queryByIdAndProjectForUpdate(long id, long projectCode);

    int updateIndexTable(long id, long projectCode, int generation, String table, Date now);

    IPage<MultimodalDatasetPO> queryPageByProject(Page<MultimodalDatasetPO> page, long projectCode,
                                                  String keyword, String viewer, boolean includePrivate);

    List<MultimodalDatasetPO> listByProject(long projectCode);

    boolean existsName(long projectCode, String name, Long excludeId);
}
