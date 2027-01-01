package io.yak.ops.multimodal.service;

import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.multimodal.api.dto.DatasetRequest;
import io.yak.ops.multimodal.api.vo.DatasetStatsVO;
import io.yak.ops.multimodal.api.vo.DatasetVO;
import io.yak.ops.multimodal.api.vo.RunVO;

import com.baomidou.mybatisplus.core.metadata.IPage;

public interface MultimodalDatasetService {

    IPage<DatasetVO> listDatasets(long projectCode, String keyword, String viewer, boolean includePrivate,
                                  int pageNo, int pageSize);

    DatasetVO getDataset(long projectCode, long id, String viewer, boolean includePrivate);

    MultimodalDatasetPO requireDataset(long projectCode, long id);

    MultimodalDatasetPO requireVisible(long projectCode, long id, String viewer, boolean includePrivate);

    boolean isVisible(MultimodalDatasetPO dataset, String viewer, boolean includePrivate);

    DatasetVO createDataset(long projectCode, DatasetRequest request, String userName);

    DatasetVO updateDataset(long projectCode, long id, DatasetRequest request, String userName);

    void deleteDataset(long projectCode, long id, String userName);

    DatasetVO setEnabled(long projectCode, long id, boolean enabled);

    RunVO rebuild(long projectCode, long id, String userName);

    DatasetStatsVO getStats(long projectCode, long id, String viewer, boolean includePrivate);
}
