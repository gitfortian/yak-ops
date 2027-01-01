package io.yak.ops.multimodal.service;

import io.yak.ops.multimodal.api.dto.AssetDownloadInfo;
import io.yak.ops.multimodal.api.vo.AssetDetailVO;
import io.yak.ops.multimodal.api.vo.AssetVO;

import java.util.List;
import java.util.Map;

import org.springframework.web.multipart.MultipartFile;

import com.baomidou.mybatisplus.core.metadata.IPage;

public interface MultimodalAssetService {

    IPage<AssetVO> listAssets(long projectCode, Long datasetId, String keyword, String status, String modality,
                              String viewer, boolean includePrivate, int pageNo, int pageSize);

    AssetVO upload(long projectCode, long datasetId, MultipartFile file, String userName);

    AssetDetailVO detail(long projectCode, long assetId, String viewer, boolean includePrivate);

    AssetVO reprocess(long projectCode, long assetId, String userName);

    void delete(long projectCode, long assetId, String userName);

    AssetDownloadInfo getDownloadInfo(long projectCode, long assetId, String viewer, boolean includePrivate);

    Map<String, Object> batchReprocess(long projectCode, List<Long> assetIds, String userName);

    Map<String, Object> batchDelete(long projectCode, List<Long> assetIds, String userName);
}
