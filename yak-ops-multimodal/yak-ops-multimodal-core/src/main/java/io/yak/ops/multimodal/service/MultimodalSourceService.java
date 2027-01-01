package io.yak.ops.multimodal.service;

import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.source.RemoteObject;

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
}
