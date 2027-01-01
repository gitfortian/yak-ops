package io.yak.ops.api.service;

import io.yak.ops.multimodal.api.vo.WorkerJobVO;

import java.io.InputStream;
import java.util.Map;

import javax.servlet.http.HttpServletResponse;

public interface MultimodalWorkerService {

    WorkerJobVO claimJob(String workerId);

    void heartbeat(long jobId, String workerId);

    void complete(long jobId, String workerId, Map<String, Object> result);

    void fail(long jobId, String workerId, String error);

    void downloadBlob(String key, HttpServletResponse response);

    Map<String, Object> uploadBlob(String key, InputStream inputStream);
}
