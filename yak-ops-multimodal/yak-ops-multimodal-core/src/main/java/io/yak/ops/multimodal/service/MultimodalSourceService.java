package io.yak.ops.multimodal.service;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.dto.SourceScheduleRequest;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.source.RemoteObject;

import java.util.Date;
import java.util.List;
import java.util.Map;

public interface MultimodalSourceService {

    List<SourceVO> listSources(long projectCode);

    SourceVO createSource(long projectCode, SourceRequest request, String userName);

    SourceVO updateSource(long projectCode, long id, SourceRequest request, String userName);

    void deleteSource(long projectCode, long id);

    Map<String, Object> testSource(long projectCode, long id);

    List<RemoteObject> listObjects(long projectCode, long id, String prefix, Integer maxObjects);

    RunVO importObjects(long projectCode, long id, ImportRequest request, String userName);

    SourceVO updateSchedule(long projectCode, long id, SourceScheduleRequest request, String userName);

    List<MultimodalSourcePO> listDueScheduledSources(Date now, int limit);

    boolean claimScheduledScan(long sourceId, Date now, Date nextScanTime);

    RunVO runScheduledScan(long projectCode, long sourceId);

    void recordScheduledScan(long sourceId, String status, String message, Long runId);
}
