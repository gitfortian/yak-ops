package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.utils.Result;
import io.yak.ops.multimodal.api.dto.WorkerClaimRequest;
import io.yak.ops.multimodal.api.dto.WorkerCompleteRequest;
import io.yak.ops.multimodal.api.dto.WorkerFailRequest;
import io.yak.ops.multimodal.api.dto.WorkerHeartbeatRequest;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.storage.BlobStorageService;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

@Hidden
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/multimodal")
public class MultimodalInternalController {

    private static final String TOKEN_HEADER = "X-Multimodal-Worker-Token";

    private final MultimodalJobService jobService;
    private final BlobStorageService blobStorageService;
    private final MultimodalProperties properties;

    @PostMapping("/jobs/claim")
    public ResponseEntity<Result<WorkerJobVO>> claim(
                                                     @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                     @RequestBody WorkerClaimRequest request) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        WorkerJobVO job = jobService.claimWorkerJob(request == null ? null : request.getWorkerId());
        return ResponseEntity.ok(Result.success(job));
    }

    @PostMapping("/jobs/{jobId}/heartbeat")
    public ResponseEntity<Result<Boolean>> heartbeat(
                                                     @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                     @PathVariable("jobId") long jobId,
                                                     @RequestBody WorkerHeartbeatRequest request) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        jobService.heartbeatWorkerJob(jobId, request == null ? null : request.getWorkerId());
        return ResponseEntity.ok(Result.success(true));
    }

    @PostMapping("/jobs/{jobId}/complete")
    public ResponseEntity<Result<Boolean>> complete(
                                                    @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                    @PathVariable("jobId") long jobId,
                                                    @RequestBody WorkerCompleteRequest request) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        jobService.completeWorkerJob(jobId, request == null ? null : request.getWorkerId(),
                request == null ? null : request.getResult());
        return ResponseEntity.ok(Result.success(true));
    }

    @PostMapping("/jobs/{jobId}/fail")
    public ResponseEntity<Result<Boolean>> fail(
                                                @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                @PathVariable("jobId") long jobId,
                                                @RequestBody WorkerFailRequest request) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        jobService.failWorkerJob(jobId, request == null ? null : request.getWorkerId(),
                request == null ? null : request.getError());
        return ResponseEntity.ok(Result.success(true));
    }

    @GetMapping("/blobs")
    public ResponseEntity<StreamingResponseBody> downloadBlob(
                                                              @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                              @RequestParam("key") String key) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        blobStorageService.validateKey(key);
        File temp = blobStorageService.downloadToTemp(key);
        StreamingResponseBody body = outputStream -> {
            try (InputStream input = new FileInputStream(temp)) {
                copy(input, outputStream);
            } finally {
                if (temp.exists()) {
                    temp.delete();
                }
            }
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"blob\"")
                .contentLength(temp.length())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(body);
    }

    @PostMapping("/blobs")
    public ResponseEntity<Result<Map<String, Object>>> uploadBlob(
                                                                  @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                                                  @RequestParam("key") String key,
                                                                  HttpServletRequest request) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        blobStorageService.validateKey(key);
        try {
            BlobStorageService.StoredBlob blob = blobStorageService.store(request.getInputStream(), key);
            Map<String, Object> result = new HashMap<>();
            result.put("key", blob.getKey());
            result.put("sha256", blob.getSha256());
            result.put("size", blob.getSize());
            return ResponseEntity.ok(Result.success(result));
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("读取请求流失败", exception);
        }
    }

    private boolean validToken(String token) {
        if (StringUtils.isBlank(token) || StringUtils.isBlank(properties.getWorkerToken())) {
            return false;
        }
        return MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                properties.getWorkerToken().getBytes(StandardCharsets.UTF_8));
    }

    private void copy(InputStream input, OutputStream output) throws java.io.IOException {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (read > 0) {
                output.write(buffer, 0, read);
            }
        }
        output.flush();
    }
}
