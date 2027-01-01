package io.yak.ops.api.service.impl;

import io.yak.ops.api.service.MultimodalWorkerService;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.storage.BlobStorageService;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

import javax.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MultimodalWorkerServiceImpl implements MultimodalWorkerService {

    private final MultimodalJobService jobService;
    private final BlobStorageService blobStorageService;

    @Override
    public WorkerJobVO claimJob(String workerId) {
        return jobService.claimWorkerJob(workerId);
    }

    @Override
    public void heartbeat(long jobId, String workerId) {
        jobService.heartbeatWorkerJob(jobId, workerId);
    }

    @Override
    public void complete(long jobId, String workerId, Map<String, Object> result) {
        jobService.completeWorkerJob(jobId, workerId, result);
    }

    @Override
    public void fail(long jobId, String workerId, String error) {
        jobService.failWorkerJob(jobId, workerId, error);
    }

    @Override
    public void downloadBlob(String key, HttpServletResponse response) {
        validateWorkerKey(key, false);
        File temp = blobStorageService.downloadToTemp(key);
        try {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"blob\"");
            response.setContentLengthLong(temp.length());
            try (InputStream input = new FileInputStream(temp);
                    OutputStream output = response.getOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) {
                        output.write(buffer, 0, read);
                    }
                }
                output.flush();
            }
        } catch (IOException exception) {
            throw new IllegalStateException("读取文件流失败", exception);
        } finally {
            if (temp.exists()) {
                temp.delete();
            }
        }
    }

    @Override
    public Map<String, Object> uploadBlob(String key, InputStream inputStream) {
        validateWorkerKey(key, true);
        BlobStorageService.StoredBlob blob = blobStorageService.store(inputStream, key);
        Map<String, Object> result = new HashMap<>();
        result.put("key", blob.getKey());
        result.put("sha256", blob.getSha256());
        result.put("size", blob.getSize());
        return result;
    }

    private void validateWorkerKey(String key, boolean artifactOnly) {
        blobStorageService.validateKey(key);
        if (artifactOnly) {
            if (!key.matches("multimodal/\\d+/artifacts/.+")) {
                throw new IllegalArgumentException("Worker 仅允许写入解析产物目录");
            }
            return;
        }
        if (!key.matches("multimodal/\\d+/(raw|artifacts)/.+")) {
            throw new IllegalArgumentException("Worker 仅允许读取多模态文件");
        }
    }
}
