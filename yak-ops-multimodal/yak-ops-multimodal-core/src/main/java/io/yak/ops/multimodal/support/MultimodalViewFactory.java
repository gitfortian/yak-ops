package io.yak.ops.multimodal.support;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.entity.MultimodalScanPO;
import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.api.dto.DatasetConfig;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.vo.AssetVO;
import io.yak.ops.multimodal.api.vo.DatasetVO;
import io.yak.ops.multimodal.api.vo.JobVO;
import io.yak.ops.multimodal.api.vo.ProviderVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SourceScanVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.config.MultimodalProperties;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MultimodalViewFactory {

    private final MultimodalProperties properties;

    public DatasetConfig parseConfig(String json) {
        DatasetConfig config = new DatasetConfig();
        if (StringUtils.isNotBlank(json)) {
            try {
                DatasetConfig parsed = JSONUtils.parseObject(json, DatasetConfig.class);
                if (parsed != null) {
                    config = parsed;
                }
            } catch (RuntimeException ignored) {
                config = new DatasetConfig();
            }
        }
        if (config.getChunkMaxChars() == null || config.getChunkMaxChars() <= 0) {
            config.setChunkMaxChars(properties.getChunkMaxChars());
        }
        if (config.getChunkOverlap() == null || config.getChunkOverlap() < 0) {
            config.setChunkOverlap(properties.getChunkOverlap());
        }
        if (config.getChunkOverlap() >= config.getChunkMaxChars()) {
            config.setChunkOverlap(Math.max(0, config.getChunkMaxChars() - 1));
        }
        if (config.getOcrEnabled() == null) {
            config.setOcrEnabled(Boolean.TRUE);
        }
        if (config.getVideoKeyframeIntervalSeconds() == null
                || config.getVideoKeyframeIntervalSeconds() <= 0) {
            config.setVideoKeyframeIntervalSeconds(10);
        }
        return config;
    }

    public String configJson(DatasetConfig config) {
        return JSONUtils.toJsonString(config);
    }

    public ImportRequest parseImportRequest(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return JSONUtils.parseObject(json, ImportRequest.class);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public String importRequestJson(ImportRequest request) {
        return JSONUtils.toJsonString(request);
    }

    public String mapJson(Map<String, Object> map) {
        return JSONUtils.toJsonString(map == null ? new HashMap<>() : map);
    }

    public SourceScanVO toScanVO(MultimodalScanPO po) {
        SourceScanVO vo = new SourceScanVO();
        vo.setId(po.getId());
        vo.setProjectCode(po.getProjectCode());
        vo.setSourceId(po.getSourceId());
        vo.setDatasetId(po.getDatasetId());
        vo.setTriggerType(po.getTriggerType());
        vo.setStatus(po.getStatus());
        ImportRequest config = parseImportRequest(po.getConfigJson());
        if (config != null) {
            vo.setPrefix(config.getPrefix());
            vo.setIncludeExtensions(config.getIncludeExtensions());
            vo.setExcludeExtensions(config.getExcludeExtensions());
            vo.setMaxObjects(config.getMaxObjects());
            vo.setDeleteMissing(Boolean.TRUE.equals(config.getDeleteMissing()));
        }
        vo.setPages(po.getPages());
        vo.setHasMore(!MultimodalConstants.STATUS_SUCCEEDED.equalsIgnoreCase(po.getStatus())
                && !MultimodalConstants.STATUS_CANCELLED.equalsIgnoreCase(po.getStatus()));
        vo.setCounters(parseMap(po.getCountersJson()));
        vo.setLastRunId(po.getLastRunId());
        vo.setError(po.getError());
        vo.setCreatedBy(po.getCreatedBy());
        vo.setStartedAt(po.getStartedAt());
        vo.setFinishedAt(po.getFinishedAt());
        vo.setCreateTime(po.getCreateTime());
        vo.setUpdateTime(po.getUpdateTime());
        return vo;
    }

    public DatasetVO toDatasetVO(MultimodalDatasetPO po) {
        DatasetConfig config = parseConfig(po.getConfigJson());
        DatasetVO vo = new DatasetVO();
        vo.setId(po.getId());
        vo.setProjectCode(po.getProjectCode());
        vo.setName(po.getName());
        vo.setDescription(po.getDescription());
        vo.setVisibility(po.getVisibility());
        vo.setOwner(po.getOwner());
        vo.setEmbeddingProviderId(po.getEmbeddingProviderId());
        vo.setAsrProviderId(po.getAsrProviderId());
        vo.setIndexDataSourceId(po.getIndexDataSourceId());
        vo.setChunkMaxChars(config.getChunkMaxChars());
        vo.setChunkOverlap(config.getChunkOverlap());
        vo.setOcrEnabled(config.getOcrEnabled());
        vo.setVideoKeyframeIntervalSeconds(config.getVideoKeyframeIntervalSeconds());
        vo.setIndexGeneration(po.getIndexGeneration());
        vo.setIndexTable(po.getIndexTable());
        vo.setStatus(po.getStatus());
        vo.setRetrievalMode(po.getEmbeddingProviderId() == null ? "LEXICAL" : "HYBRID");
        vo.setCreateTime(po.getCreateTime());
        vo.setUpdateTime(po.getUpdateTime());
        return vo;
    }

    public SourceVO toSourceVO(MultimodalSourcePO po) {
        SourceVO vo = new SourceVO();
        vo.setId(po.getId());
        vo.setProjectCode(po.getProjectCode());
        vo.setName(po.getName());
        vo.setType(po.getType());
        vo.setEndpoint(po.getEndpoint());
        vo.setRegion(po.getRegion());
        vo.setBucket(po.getBucket());
        vo.setBasePrefix(po.getBasePrefix());
        vo.setAccessKeyMasked(mask(po.getAccessKey()));
        vo.setSecretKeyMasked(mask(po.getSecretKey()));
        vo.setDescription(po.getDescription());
        vo.setOwner(po.getOwner());
        vo.setScheduleEnabled(Boolean.TRUE.equals(po.getScheduleEnabled()));
        vo.setScheduleCron(po.getScheduleCron());
        ImportRequest schedule = parseImportRequest(po.getScheduleConfigJson());
        if (schedule != null) {
            vo.setScheduleDatasetId(schedule.getDatasetId());
            vo.setSchedulePrefix(schedule.getPrefix());
            vo.setScheduleIncludeExtensions(schedule.getIncludeExtensions());
            vo.setScheduleExcludeExtensions(schedule.getExcludeExtensions());
            vo.setScheduleMaxObjects(schedule.getMaxObjects());
            vo.setScheduleDeleteMissing(Boolean.TRUE.equals(schedule.getDeleteMissing()));
        } else {
            vo.setScheduleDeleteMissing(false);
        }
        vo.setLastScanTime(po.getLastScanTime());
        vo.setNextScanTime(po.getNextScanTime());
        vo.setLastScanStatus(po.getLastScanStatus());
        vo.setLastScanMessage(po.getLastScanMessage());
        vo.setLastScanRunId(po.getLastScanRunId());
        vo.setCreateTime(po.getCreateTime());
        vo.setUpdateTime(po.getUpdateTime());
        return vo;
    }

    public ProviderVO toProviderVO(MultimodalProviderPO po) {
        ProviderVO vo = new ProviderVO();
        vo.setId(po.getId());
        vo.setProjectCode(po.getProjectCode());
        vo.setName(po.getName());
        vo.setType(po.getType());
        vo.setProtocol(po.getProtocol());
        vo.setBaseUrl(po.getBaseUrl());
        vo.setModel(po.getModel());
        vo.setApiKeyMasked(mask(po.getApiKey()));
        vo.setDimensions(po.getDimensions());
        vo.setDescription(po.getDescription());
        vo.setOwner(po.getOwner());
        vo.setCreateTime(po.getCreateTime());
        vo.setUpdateTime(po.getUpdateTime());
        return vo;
    }

    public AssetVO toAssetVO(MultimodalAssetPO po, MultimodalAssetVersionPO currentVersion) {
        AssetVO vo = new AssetVO();
        vo.setId(po.getId());
        vo.setProjectCode(po.getProjectCode());
        vo.setDatasetId(po.getDatasetId());
        vo.setName(po.getName());
        vo.setModality(po.getModality());
        vo.setMimeType(po.getMimeType());
        vo.setExtension(po.getExtension());
        vo.setSourceType(po.getSourceType());
        vo.setSourceId(po.getSourceId());
        vo.setSourcePath(po.getSourcePath());
        vo.setStatus(po.getStatus());
        vo.setSensitivity(po.getSensitivity());
        vo.setTags(parseStringList(po.getTagsJson()));
        vo.setOwner(po.getOwner());
        vo.setCurrentVersionId(po.getCurrentVersionId());
        vo.setCurrentVersionNo(po.getCurrentVersionNo());
        if (currentVersion != null) {
            vo.setSize(currentVersion.getSize());
            vo.setSha256(currentVersion.getSha256());
        }
        vo.setLastError(po.getLastError());
        vo.setCreateTime(po.getCreateTime());
        vo.setUpdateTime(po.getUpdateTime());
        return vo;
    }

    public RunVO toRunVO(MultimodalRunPO po) {
        RunVO vo = new RunVO();
        vo.setId(po.getId());
        vo.setDatasetId(po.getDatasetId());
        vo.setTriggerType(po.getTriggerType());
        vo.setStatus(po.getStatus());
        vo.setCounters(parseMap(po.getCountersJson()));
        vo.setError(po.getError());
        vo.setCreatedBy(po.getCreatedBy());
        vo.setStartedAt(po.getStartedAt());
        vo.setFinishedAt(po.getFinishedAt());
        vo.setCreateTime(po.getCreateTime());
        return vo;
    }

    public JobVO toJobVO(MultimodalJobPO po) {
        JobVO vo = new JobVO();
        vo.setId(po.getId());
        vo.setRunId(po.getRunId());
        vo.setDatasetId(po.getDatasetId());
        vo.setAssetId(po.getAssetId());
        vo.setVersionId(po.getVersionId());
        vo.setJobType(po.getJobType());
        vo.setStatus(po.getStatus());
        vo.setAttempts(po.getAttempts());
        vo.setMaxAttempts(po.getMaxAttempts());
        vo.setError(po.getError());
        vo.setStartedAt(po.getStartedAt());
        vo.setFinishedAt(po.getFinishedAt());
        vo.setCreateTime(po.getCreateTime());
        return vo;
    }

    public Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) {
            return new HashMap<>();
        }
        try {
            Map<String, Object> value = JSONUtils.parseObject(json, new TypeReference<Map<String, Object>>() {
            });
            return value == null ? new HashMap<>() : value;
        } catch (RuntimeException exception) {
            return new HashMap<>();
        }
    }

    public List<String> parseStringList(String json) {
        if (StringUtils.isBlank(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> values = JSONUtils.parseObject(json, new TypeReference<List<String>>() {
            });
            return values == null ? new ArrayList<>() : values;
        } catch (RuntimeException exception) {
            return new ArrayList<>();
        }
    }

    public Object parseJson(String json) {
        if (StringUtils.isBlank(json)) {
            return Collections.emptyMap();
        }
        try {
            return JSONUtils.parseObject(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (RuntimeException exception) {
            return Collections.emptyMap();
        }
    }

    public String mask(String value) {
        return StringUtils.isBlank(value) ? "" : "******";
    }
}
